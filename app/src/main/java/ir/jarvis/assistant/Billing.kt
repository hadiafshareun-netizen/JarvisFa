package ir.jarvis.assistant

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import com.android.vending.billing.IInAppBillingService
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import kotlin.concurrent.thread

/** بررسی اینکه برنامه با همان کلید امضای اصلی ساخته شده و دستکاری/بازبسته‌بندی نشده است. */
object Integrity {
    /** اثر انگشت SHA-256 گواهی امضا. هنگام انتشار با کلید جدید، اثر انگشت آن را هم اینجا اضافه کن. */
    private val EXPECTED = listOf("b0a91b65b17956fe6896a2b9f81b44ed1a1002eba56be4471c736e197434edf0")

    fun certOk(ctx: Context): Boolean {
        if (EXPECTED.isEmpty()) return true
        return try {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signers = info.signingInfo?.apkContentsSigners ?: return false
            signers.any { s -> hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) in EXPECTED }
        } catch (e: Exception) { false }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/**
 * پرداخت درون‌برنامه‌ای مایکت (رابط نسخه ۳ مشابه گوگل). وضعیت اشتراک فقط در حافظه نگه داشته می‌شود
 * و با امضای RSA پاسخ مایکت تأیید می‌شود؛ چیزی روی حافظه ذخیره نمی‌شود که بشود دستی عوضش کرد.
 */
object Billing {
    /** کلید عمومی RSA (Base64) را از پنل توسعه‌دهندگان مایکت کپی و اینجا بگذار. تا خالی است، قفل اشتراک اعمال نمی‌شود. */
    const val RSA_KEY = ""

    // شناسه محصول‌ها؛ باید دقیقاً همین‌ها را در پنل مایکت بسازی (یا اینجا را با شناسه‌های خودت عوض کن)
    const val SKU_SUB_1M = "sub_1month"
    const val SKU_SUB_3M = "sub_3month"
    const val SKU_D1 = "donate_100k"
    const val SKU_D2 = "donate_500k"
    const val SKU_D3 = "donate_1m"

    private const val MARKET_PKG = "ir.mservices.market"
    private const val BIND = "ir.mservices.market.InAppBillingService.BIND"
    private val subSkus = setOf(SKU_SUB_1M, SKU_SUB_3M)

    val enforced: Boolean get() = RSA_KEY.isNotBlank()

    val ready = MutableStateFlow(false)
    val premium = MutableStateFlow(false)
    val prices = MutableStateFlow<Map<String, String>>(emptyMap())
    val status = MutableStateFlow("")

    @Volatile private var verifiedAt = 0L
    @Volatile private var service: IInAppBillingService? = null
    @Volatile private var conn: ServiceConnection? = null

    /** اشتراک فقط تا ۶ ساعت بعد از آخرین تأیید معتبر است؛ بعد از آن باید دوباره از مایکت تأیید شود. */
    fun isPremium(): Boolean = premium.value && SystemClock.elapsedRealtime() - verifiedAt < 6 * 3_600_000L

    /** اگر پرداخت تنظیم نشده باشد قفلی اعمال نمی‌شود. */
    fun allowed(): Boolean = !enforced || isPremium()

    @Synchronized fun connect(ctx: Context) {
        if (service != null) { refreshAsync(ctx); return }
        if (conn != null) return
        val app = ctx.applicationContext
        val c = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) {
                service = IInAppBillingService.Stub.asInterface(b)
                ready.value = true
                refreshAsync(app)
            }
            override fun onServiceDisconnected(n: ComponentName) { service = null; ready.value = false; conn = null }
        }
        conn = c
        val ok = try { app.bindService(Intent(BIND).setPackage(MARKET_PKG), c, Context.BIND_AUTO_CREATE) } catch (e: Exception) { false }
        if (!ok) { conn = null; status.value = "برنامه مایکت روی گوشی پیدا نشد یا پرداخت آن در دسترس نیست" }
    }

    fun refreshAsync(ctx: Context) { val app = ctx.applicationContext; thread(name = "billing-refresh") { refresh(app) } }

    fun refresh(ctx: Context) {
        val s = service ?: return
        val pkg = ctx.packageName
        try {
            loadPrices(s, pkg, "subs", arrayListOf(SKU_SUB_1M, SKU_SUB_3M))
            loadPrices(s, pkg, "inapp", arrayListOf(SKU_D1, SKU_D2, SKU_D3))
            if (!Integrity.certOk(ctx)) {
                premium.value = false
                status.value = "نسخه برنامه دستکاری شده است؛ نسخه اصلی را از مایکت نصب کن"
                return
            }
            val active = hasActiveSub(s, pkg)
            if (active) verifiedAt = SystemClock.elapsedRealtime()
            premium.value = active
        } catch (e: Exception) { }
    }

    private fun loadPrices(s: IInAppBillingService, pkg: String, type: String, ids: ArrayList<String>) {
        val q = Bundle().apply { putStringArrayList("ITEM_ID_LIST", ids) }
        val r = s.getSkuDetails(3, pkg, type, q)
        if (r.getInt("RESPONSE_CODE") != 0) return
        val list = r.getStringArrayList("DETAILS_LIST") ?: return
        val m = prices.value.toMutableMap()
        for (d in list) { val o = JSONObject(d); m[o.optString("productId")] = o.optString("price") }
        prices.value = m
    }

    private fun hasActiveSub(s: IInAppBillingService, pkg: String): Boolean {
        val r = s.getPurchases(3, pkg, "subs", null)
        if (r.getInt("RESPONSE_CODE") != 0) return false
        val datas = r.getStringArrayList("INAPP_PURCHASE_DATA_LIST") ?: return false
        val sigs = r.getStringArrayList("INAPP_DATA_SIGNATURE_LIST") ?: return false
        for (i in datas.indices) {
            val d = datas[i]
            val sg = sigs.getOrNull(i) ?: continue
            if (!verify(d, sg)) continue
            val o = JSONObject(d)
            if (o.optString("productId") in subSkus && o.optInt("purchaseState", 0) == 0 && o.optString("packageName") == pkg) return true
        }
        return false
    }

    /** امضای SHA1withRSA پاسخ مایکت را با کلید عمومی تأیید می‌کند. بدون کلید همیشه رد می‌شود. */
    private fun verify(data: String, sig: String): Boolean {
        if (RSA_KEY.isBlank() || sig.isBlank()) return false
        return try {
            val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(RSA_KEY, Base64.DEFAULT)))
            val v = Signature.getInstance("SHA1withRSA")
            v.initVerify(pub)
            v.update(data.toByteArray())
            v.verify(Base64.decode(sig, Base64.DEFAULT))
        } catch (e: Exception) { false }
    }

    fun startPurchase(ctx: Context, sku: String, type: String, onSender: (IntentSender) -> Unit) {
        if (!enforced) { status.value = "پرداخت هنوز تنظیم نشده است"; return }
        if (!Integrity.certOk(ctx)) { status.value = "نسخه برنامه دستکاری شده است؛ نسخه اصلی را از مایکت نصب کن"; return }
        val s = service
        if (s == null) { connect(ctx); status.value = "اتصال به مایکت برقرار نشد. برنامه مایکت باید نصب و وارد حساب باشد"; return }
        val pkg = ctx.packageName
        thread(name = "billing-buy") {
            try {
                val r = s.getBuyIntent(3, pkg, sku, type, java.util.UUID.randomUUID().toString())
                val code = r.getInt("RESPONSE_CODE")
                @Suppress("DEPRECATION") val pi = r.getParcelable<PendingIntent>("BUY_INTENT")
                if (code == 0 && pi != null) Handler(Looper.getMainLooper()).post { onSender(pi.intentSender) }
                else status.value = if (code == 7) "این محصول قبلاً خریداری شده است" else "شروع خرید ممکن نشد"
            } catch (e: Exception) { status.value = "خطا در ارتباط با مایکت" }
        }
    }

    fun onResult(ctx: Context, data: Intent?, type: String) {
        val code = data?.getIntExtra("RESPONSE_CODE", -1) ?: -1
        val d = data?.getStringExtra("INAPP_PURCHASE_DATA")
        val sig = data?.getStringExtra("INAPP_DATA_SIGNATURE")
        if (code != 0 || d == null || sig == null) { status.value = "خرید انجام نشد"; return }
        if (!verify(d, sig)) { status.value = "تأیید خرید ناموفق بود"; return }
        val o = JSONObject(d)
        if (o.optString("packageName") != ctx.packageName) { status.value = "تأیید خرید ناموفق بود"; return }
        val app = ctx.applicationContext
        thread(name = "billing-result") {
            if (type == "inapp") {
                try { service?.consumePurchase(3, app.packageName, o.optString("purchaseToken")) } catch (e: Exception) { }
                status.value = "از حمایتت سپاسگزارم"
            } else {
                refresh(app)
                status.value = if (isPremium()) "اشتراک فعال شد" else "خرید ثبت شد؛ چند لحظه بعد دوباره بررسی می‌شود"
            }
        }
    }
}
