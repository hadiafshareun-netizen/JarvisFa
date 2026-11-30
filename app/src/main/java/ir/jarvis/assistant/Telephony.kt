package ir.jarvis.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

object Telephony {
    private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun simCount(ctx: Context): Int = try {
        if (!granted(ctx, Manifest.permission.READ_PHONE_STATE)) 1
        else (ctx.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoCount ?: 1).coerceAtLeast(1)
    } catch (e: Exception) { 1 }

    private fun subId(ctx: Context, sim: Int): Int? = try {
        ctx.getSystemService(SubscriptionManager::class.java)
            ?.getActiveSubscriptionInfoForSimSlotIndex(sim - 1)?.subscriptionId
    } catch (e: Exception) { null }

    /** شماره را برای لینک‌های بین‌المللی (مثل واتساپ) آماده می‌کند: فقط ارقام با کد کشور. */
    fun intl(number: String): String {
        val d = number.filter { it.isDigit() || it == '+' }
        return when {
            d.startsWith("+") -> d.drop(1)
            d.startsWith("00") -> d.drop(2)
            d.startsWith("0") -> "98" + d.drop(1)
            else -> d
        }
    }

    private fun handleFor(ctx: Context, tm: TelecomManager, sim: Int): PhoneAccountHandle? = try {
        val want = subId(ctx, sim)
        val accounts = tm.callCapablePhoneAccounts
        var found: PhoneAccountHandle? = null
        if (want != null && Build.VERSION.SDK_INT >= 30) {
            val tel = ctx.getSystemService(TelephonyManager::class.java)
            for (h in accounts) {
                val t = tel?.createForPhoneAccountHandle(h)
                if (t != null && t.subscriptionId == want) { found = h; break }
            }
        }
        found ?: accounts.getOrNull(sim - 1)
    } catch (e: Exception) { null }

    fun call(ctx: Context, number: String, sim: Int?): String {
        if (!granted(ctx, Manifest.permission.CALL_PHONE)) return "اجازه تماس را در برنامه بده"
        return try {
            val tm = ctx.getSystemService(TelecomManager::class.java)
            val extras = Bundle()
            if (sim != null) handleFor(ctx, tm, sim)?.let { extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
            tm.placeCall(Uri.fromParts("tel", number, null), extras)
            "در حال تماس"
        } catch (e: Exception) { "نتوانستم تماس بگیرم" }
    }

    @Suppress("DEPRECATION")
    fun sms(ctx: Context, number: String, text: String, sim: Int?): String {
        if (!granted(ctx, Manifest.permission.SEND_SMS)) return "اجازه ارسال پیامک را در برنامه بده"
        return try {
            val id = if (sim != null) subId(ctx, sim) else null
            val sm = if (id != null) SmsManager.getSmsManagerForSubscriptionId(id) else SmsManager.getDefault()
            sm.sendMultipartTextMessage(number, null, sm.divideMessage(text), null, null)
            "پیامک ارسال شد"
        } catch (e: Exception) { "ارسال پیامک انجام نشد" }
    }
}
