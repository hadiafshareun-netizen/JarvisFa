package ir.jarvis.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.view.KeyEvent

/** مغز دستیار: فهمیدن منظور (آفلاین)، گفتگوی چندمرحله‌ای، و کمک گرفتن از وب فقط برای جستجو. */
object Assistant {
    data class Reply(val say: String, val listen: Boolean = false)

    private enum class Step { NONE, NAME, PICK, APP, SIM, CONFIRM, TEXT, REVIEW, SEARCH, ALARM_TIME, ALARM_LABEL, ALARM_CONFIRM }

    private var step = Step.NONE
    private var isCall = false
    private var confirmed = false
    private var name = ""
    private var cands: List<Contacts.C> = emptyList()
    private var contact: Contacts.C? = null
    private var sim: Int? = null
    private var msgr: Messenger.App? = null
    private var text = ""
    private var pending = ""
    private var alH = 0
    private var alM = 0
    private val alLabel = StringBuilder()
    private var lastAnswer = ""
    private var lastRest: List<String> = emptyList()
    private val history = ArrayDeque<Pair<String, String>>()

    val inDialog: Boolean get() = step != Step.NONE

    @Synchronized fun cancel() { reset() }

    private fun reset() {
        step = Step.NONE; isCall = false; confirmed = false; name = ""; cands = emptyList()
        contact = null; sim = null; msgr = null; text = ""; pending = ""
        alH = 0; alM = 0; alLabel.setLength(0)
    }

    // ---------- واژه‌های ثابت (همه با Fa.norm یکدست) ----------
    private fun set(vararg w: String) = w.map { Fa.norm(it) }.toSet()
    private val YES = set("بله", "آره", "اره", "باشه", "درسته", "تایید", "اوکی", "ok", "اوهوم", "بزن", "بفرما")
    private val NO = set("نه", "نخیر", "خیر")
    private val CANCEL = set("کنسل", "لغو", "ولش", "بیخیال", "انصراف", "cancel")
    private val SEND = set("ارسال", "بفرست", "بفرستش", "بله", "آره", "اره", "درسته", "بزن", "بفرستید")
    private val REDO = set("دوباره", "مجدد", "عوض", "تغییر", "اصلاح")
    private val CALL_NOISE = set("به", "با", "برای", "زنگ", "بزن", "بزنید", "تماس", "بگیر", "بگیرید", "تلفن", "کن", "رو", "را", "لطفا", "یه")
    private val MSG_NOISE = set("به", "برای", "پیام", "پیامک", "بده", "بدید", "بفرست", "بفرستید", "ارسال", "کن", "بنویس",
        "در", "توی", "تو", "با", "داخل", "روی", "از", "رو", "را", "لطفا", "یه", "واتساپ", "واتس", "اپ", "واتساب",
        "تلگرام", "روبیکا", "ایتا", "بله", "که", "بگو", "متن")
    private val SIM_RE = Regex("(?:سیمکارت|سیم)\\s+\\S+")

    private fun prep(c: String) = c.replace("سیم کارت", "سیمکارت").replace("اس ام اس", "پیامک")
        .replace("پیام کوتاه", "پیامک").replace("واتس اپ", "واتساپ")

    private fun tokens(c: String) = c.split(" ").filter { it.isNotBlank() }
    private fun anyTok(c: String, w: Set<String>) = tokens(c).any { it in w }
    private fun isCancel(c: String) = tokens(c).size <= 3 && (anyTok(c, CANCEL) || c.contains("بی خیال"))
    private fun cleanName(c: String, noise: Set<String>) = tokens(c).filter { it !in noise }.joinToString(" ")

    private fun simDesignator(t: String): Int? = when (t) {
        "1", "یک", "اول", "یکم", "اولی" -> 1
        "2", "دو", "دوم", "دومی" -> 2
        else -> null
    }

    private fun simOf(c: String, loose: Boolean): Int? {
        val m = Regex("(?:سیمکارت|سیم)\\s+(\\S+)").find(c)
        val s = m?.let { simDesignator(it.groupValues[1]) }
        if (s != null) return s
        return if (loose) tokens(c).firstNotNullOfOrNull { simDesignator(it) } else null
    }

    // ---------- نقطه ورود ----------
    @Synchronized fun handle(ctx: Context, input: String): Reply {
        if (AntiTheft.isStolen(ctx)) return Reply("")   // در حالت سرقت به هیچ دستوری عمل نمی‌کند
        val c = Fa.norm(input).replace(Regex("\\s+"), " ").trim()
        if (c.isEmpty()) return Reply("")
        return if (step != Step.NONE) dialog(ctx, c, input) else newCommand(ctx, c, input)
    }

    // ---------- دستور تازه ----------
    private fun newCommand(ctx: Context, c0: String, raw: String): Reply {
        val c = prep(c0)
        fun has(vararg w: String) = w.any { c.contains(Fa.norm(it)) }
        val toks = tokens(c)
        return when {
            has("الارم", "هشدار", "بیدارم کن") && has("بزار", "بذار", "تنظیم", "بزن", "بزنید", "درست کن", "بگذار", "بیدارم کن") -> startAlarm(c)
            has("اموزش", "راهنما") -> {
                val t = Guide.find(c)
                Reply(if (t != null) t.body else "آموزش کدام بخش؟ " + Guide.titlesSpeech())
            }
            toks.size >= 2 && toks[0] in set("برنامه", "اپ", "اپلیکیشن") -> Reply(Apps.open(ctx, toks.drop(1).joinToString("")))
            toks.size >= 3 && toks[0] == Fa.norm("نرم") && toks[1] == Fa.norm("افزار") -> Reply(Apps.open(ctx, toks.drop(2).joinToString("")))
            has("وای فای", "وایفای", "wifi") && has("خاموش") -> Reply(DeviceControl.set(ctx, DeviceControl.Toggle.WIFI, false))
            has("وای فای", "وایفای", "wifi") && has("روشن", "فعال") -> Reply(DeviceControl.set(ctx, DeviceControl.Toggle.WIFI, true))
            has("بلوتوث") && has("خاموش") -> Reply(DeviceControl.set(ctx, DeviceControl.Toggle.BLUETOOTH, false))
            has("بلوتوث") && has("روشن", "فعال") -> Reply(DeviceControl.set(ctx, DeviceControl.Toggle.BLUETOOTH, true))
            has("اینترنت همراه", "دیتا", "داده همراه", "اینترنت گوشی", "اینترنت") && has("خاموش") && toks.last() != Fa.norm("اینترنت") ->
                Reply(DeviceControl.set(ctx, DeviceControl.Toggle.DATA, false))
            has("اینترنت همراه", "دیتا", "داده همراه", "اینترنت گوشی", "اینترنت") && has("روشن", "فعال") && toks.last() != Fa.norm("اینترنت") ->
                Reply(DeviceControl.set(ctx, DeviceControl.Toggle.DATA, true))
            has("سایلنت", "بی صدا", "بیصدا", "صامت") && has("دربیار", "خارج", "برگردون", "غیرفعال", "صدادار") -> Reply(DeviceControl.silent(ctx, false))
            has("سایلنت", "بی صدا", "بیصدا", "صامت") -> Reply(DeviceControl.silent(ctx, true))
            has("صدادار") -> Reply(DeviceControl.silent(ctx, false))
            has("قیمت") && has("دلار", "طلا", "سکه", "نقره", "ارز") -> pricesReply(ctx)
            toks.size >= 3 && toks.last() == Fa.norm("اینترنت") -> internetReply(ctx, toks.dropLast(1).joinToString(" "))
            has("خلاصه") && has("نمی خوام", "نمیخوام") && lastAnswer.isNotBlank() -> Reply(lastAnswer.take(3000))
            has("کامل بگو", "کاملش") && lastAnswer.isNotBlank() -> Reply(lastAnswer.take(3000))
            (has("زنگ") && has("بزن", "بزنید", "بزنی")) || (has("تماس") && has("بگیر", "بگیرید", "بزن")) || has("تلفن بزن") ->
                startCall(ctx, c)
            has("پیام", "پیامک") && has("بده", "بدید", "بفرست", "بفرستید", "بنویس", "ارسال") -> startMessage(ctx, c, raw)
            "اخبار" in toks || "خبر" in toks || "خبرها" in toks -> newsReply(ctx, c)
            has("دوباره بگو", "تکرار کن", "چی گفتی", "چه گفتی") && lastAnswer.isNotBlank() -> Reply(lastAnswer.take(1500))
            lastRest.isNotEmpty() && has("بیشتر", "ادامه بده", "ادامه مطلب", "توضیح بیشتر") -> more()
            has("صفحه") && has("بخون", "بخوان", "بخونی", "چی نوشته", "چیه") -> readScreen(ctx)
            has("باز کن", "بازکن", "باز کنید", "اجرا کن") -> Reply(Apps.open(ctx, appName(c)))
            has("چراغ", "فلاش") && has("روشن") -> { torch(ctx, true); Reply("چراغ روشن شد") }
            has("چراغ", "فلاش") && has("خاموش") -> { torch(ctx, false); Reply("چراغ خاموش شد") }
            has("صدا", "ولوم") && has("زیاد", "بلند", "بالا") -> { vol(ctx, AudioManager.ADJUST_RAISE); Reply("صدا بیشتر شد") }
            has("صدا", "ولوم") && has("کم", "اهسته", "پایین") -> { vol(ctx, AudioManager.ADJUST_LOWER); Reply("صدا کمتر شد") }
            has("باتری", "شارژ") -> Reply(battery(ctx))
            has("خانه") && has("برو", "برگرد") -> Reply(global(AccessibilityService.GLOBAL_ACTION_HOME, "رفتم صفحه اصلی"))
            has("برگرد", "عقب") -> Reply(global(AccessibilityService.GLOBAL_ACTION_BACK, "برگشتم"))
            has("دانلود") && Music.hasTrack() -> Reply(Music.download(ctx))
            has("بعدی") && (has("اهنگ", "موسیقی") || Music.hasTrack()) -> {
                if (Music.hasTrack()) Music.next() else Media.key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
                Reply("آهنگ بعدی")
            }
            has("قبلی") && (has("اهنگ", "موسیقی") || Music.hasTrack()) -> {
                if (Music.hasTrack()) Music.prev() else Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                Reply("آهنگ قبلی")
            }
            has("قطع", "توقف", "بایست", "پاز", "مکث") -> {
                if (Music.hasTrack()) Music.pause() else Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
                Reply("متوقف شد")
            }
            has("ادامه") -> {
                if (Music.hasTrack()) Music.resume() else Media.key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
                Reply("ادامه می‌دهم")
            }
            has("پخش", "اهنگ", "موسیقی", "موزیک") -> premiumLocked() ?: Reply(Music.playQuery(ctx, musicQuery(c)))
            has("تاریخ", "چندمه", "چندم") -> Reply(Fa.dateSpeech())
            has("ساعت") && has("چنده", "چند", "چیه", "بگو") -> Reply(Fa.nowSpeech())
            has("چه کارهایی", "چکار می", "کمک", "راهنما") -> Reply(HELP)
            has("اسمت", "تو کی", "کی هستی") -> Reply("من دستیار گوشی هستم")
            has("سلام", "درود") -> Reply("سلام! چه کاری برایت انجام بدهم؟")
            has("حالت", "خوبی", "چطوری") -> Reply("خوبم، ممنون. شما چطورید؟")
            has("ممنون", "مرسی", "دستت درد نکنه") -> Reply("خواهش می‌کنم")
            isQuestion(c) -> webReply(ctx, searchQuery(c))
            toks.size >= 3 -> {
                if (LocalLlmLoader.get(ctx) != null || Cfg.aiReady(ctx)) webReply(ctx, searchQuery(c))
                else { pending = searchQuery(c); step = Step.SEARCH; Reply("دستور را متوجه نشدم. می‌خواهی در اینترنت جستجو کنم؟", true) }
            }
            else -> Reply("متوجه نشدم، دوباره بگو")
        }
    }

    private const val HELP = "من دستیار گوشی هستم و این کارها را بلدم. تماس گرفتن با انتخاب سیم کارت. فرستادن پیامک و پیام در واتساپ، تلگرام، روبیکا، ایتا و بله " +
        "با خواندن متن قبل از ارسال. تنظیم آلارم و یادآوری. خواندن اخبار و قیمت دلار، طلا، سکه و نقره. " +
        "پاسخ به سؤال‌ها از اینترنت، و اگر آخر جمله بگویی اینترنت، جستجو و خلاصه می‌کنم. " +
        "پخش موسیقی با دانلود و کنترل پخش. خواندن صفحه گوشی. باز کردن برنامه‌ها، فقط بگو برنامه و اسمش. " +
        "روشن و خاموش کردن وای‌فای، اینترنت همراه، بلوتوث و حالت بی‌صدا. چراغ قوه، صدا، باتری، ساعت و تاریخ."

    private fun isQuestion(c: String): Boolean = listOf("کیست", "چیست", "چیه", "کی بود", "کجاست", "چطور", "چگونه", "چرا",
        "چند", "کدام", "آیا", "جستجو", "سرچ", "بگرد", "توضیح بده", "درباره", "یعنی چی", "چی هست", "کی هست", "چی بود")
        .any { c.contains(Fa.norm(it)) }

    private fun searchQuery(c: String): String = c.replace(Regex("(جستجو کن|سرچ کن|بگرد|در اینترنت|توی اینترنت|لطفا|برام|برای من)"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun appName(c: String): String {
        val stop = set("باز", "کن", "کنید", "بازکن", "رو", "را", "برنامه", "اپ", "اپلیکیشن", "نرم", "افزار", "اجرا", "لطفا")
        return tokens(c).filter { it !in stop }.joinToString("")
    }

    private fun musicQuery(c: String): String {
        val stop = set("پخش", "کن", "کنید", "اهنگ", "موسیقی", "موزیک", "رو", "را", "از", "لطفا", "یه", "یک", "برام", "برای", "من")
        return tokens(c).filter { it !in stop }.joinToString(" ")
    }

    private fun remember(q: String, a: String) {
        history.addLast("user" to q)
        history.addLast("assistant" to a.take(400))
        while (history.size > 8) history.removeFirst()
    }

    /** پاسخ طولانی را تکه‌تکه می‌گوید و بقیه را برای «بیشتر بگو» نگه می‌دارد. */
    private fun speakLong(full: String): Reply {
        val s = full.split(Regex("(?<=[.؟!])\\s+")).filter { it.isNotBlank() }
        lastAnswer = full
        if (s.size <= 3) { lastRest = emptyList(); return Reply(full) }
        lastRest = s.drop(3)
        return Reply(s.take(3).joinToString(" ") + " . اگر بخواهی بیشتر بگویم، بگو بیشتر")
    }

    private fun more(): Reply {
        val next = lastRest.take(3)
        lastRest = lastRest.drop(3)
        return Reply(next.joinToString(" ") + if (lastRest.isNotEmpty()) " . بازهم بگویم؟" else "")
    }

    private fun webReply(ctx: Context, q: String): Reply {
        premiumLocked()?.let { return it }
        if (Cfg.aiReady(ctx) && Net.online(ctx)) {
            val online = OnlineAi.ask(ctx, history.toList(), q)
            if (!online.isNullOrBlank()) { remember(q, online); return speakLong(online) }
        }
        val ai = LocalLlmLoader.get(ctx)
        if (ai != null) {
            val a = try { ai.chat(history.toList(), q) } catch (e: Throwable) { null }
            if (!a.isNullOrBlank()) { remember(q, a); return speakLong(a) }
        }
        premiumLocked()?.let { return it }
        blocked(ctx)?.let { return it }
        val a = Web.answer(q)
        remember(q, a)
        return speakLong(a)
    }

    private fun newsReply(ctx: Context, c: String): Reply {
        premiumLocked()?.let { return it }
        blocked(ctx)?.let { return it }
        val topic = tokens(c).filter { it !in set("اخبار", "خبر", "خبرها", "رو", "را", "برام", "بخون", "بخوان", "امروز", "بگو", "لطفا", "من", "برای", "درباره", "از", "مهم", "مهمترین", "روز") }
            .joinToString(" ")
        var n = Web.news(topic)
        if (topic.isBlank()) {
            val p = try { Prices.summary() } catch (e: Exception) { "" }
            if (p.isNotBlank()) n += " . قیمت‌ها: " + p
        }
        lastAnswer = n; lastRest = emptyList()
        return Reply(n)
    }

    /** ویژگی‌های اینترنتی (اخبار، قیمت‌ها، پاسخ از اینترنت، موسیقی) مخصوص مشترکین است. */
    private fun premiumLocked(): Reply? =
        if (Billing.allowed()) null else Reply("این بخش مخصوص مشترکین است. از بخش پروفایل، اشتراک بخر")

    private fun blocked(ctx: Context): Reply? =
        if (!Net.online(ctx)) Reply("اینترنت وصل نیست")
        else if (!DataUsage.allowed(ctx)) Reply("مصرف اینترنت برنامه به حد تنظیم‌شده رسیده است")
        else null

    private fun sents(s: String): List<String> = s.split(Regex("(?<=[.؟!])\\s+")).filter { it.isNotBlank() }

    /** سؤالی که آخرش «اینترنت» گفته شده: جستجو و جواب خلاصه. */
    private fun internetReply(ctx: Context, q: String): Reply {
        premiumLocked()?.let { return it }
        blocked(ctx)?.let { return it }
        val full = Web.answer(q)
        remember(q, full)
        lastAnswer = full; lastRest = emptyList()
        val s = sents(full)
        return Reply(if (s.size <= 2) full else s.take(2).joinToString(" ") + " . اگر کامل را می‌خواهی بگو خلاصه نمی‌خوام")
    }

    private fun pricesReply(ctx: Context): Reply {
        premiumLocked()?.let { return it }
        blocked(ctx)?.let { return it }
        val p = try { Prices.summary() } catch (e: Exception) { "" }
        return Reply(if (p.isBlank()) "قیمت‌ها در دسترس نبود. شاید فیلترشکن مشکل دارد" else p)
    }

    // ---------- آلارم ----------
    private fun startAlarm(c: String): Reply {
        reset()
        val t = Alarms.parseTime(c)
        if (t == null) { step = Step.ALARM_TIME; return Reply("ساعت چند تنظیم کنم؟", true) }
        alH = t.first; alM = t.second; step = Step.ALARM_LABEL
        return Reply("برای چی می‌خوای تنظیمش کنم؟", true)
    }

    private fun alarmConfirm(): Reply {
        step = Step.ALARM_CONFIRM
        val lab = alLabel.toString().trim()
        return Reply("آلارم " + Fa.timeWords(alH, alM) + (if (lab.isNotEmpty()) " برای $lab" else "") + ". درسته؟", true)
    }

    /** اگر کاربر بعد از گفتن عنوان ساکت ماند، بدون گفتن «تمام» هم به مرحله تأیید می‌رویم. */
    @Synchronized fun onTimeout(): Reply? =
        if (step == Step.ALARM_LABEL && alLabel.isNotBlank()) alarmConfirm() else null

    private fun readScreen(ctx: Context): Reply {
        if (!Security.unlocked(ctx)) return Reply("گوشی قفل است. اول قفل را باز کن")
        val svc = ScreenReaderService.instance ?: return Reply("سرویس خواندن صفحه فعال نیست. از دکمه‌های تنظیمات پایین صفحه روشنش کن")
        val t = svc.readScreen()
        return if (t.isBlank()) Reply("متنی روی صفحه پیدا نکردم") else Reply(t.take(3000))
    }

    // ---------- کارهای ساده ----------
    private fun torch(ctx: Context, on: Boolean) {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return
        cm.setTorchMode(id, on)
    }

    private fun vol(ctx: Context, dir: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        repeat(3) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI) }
    }

    private fun battery(ctx: Context): String {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return "باتری " + bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " درصد است"
    }

    private fun global(action: Int, ok: String): String {
        val s = ScreenReaderService.instance ?: return "سرویس خواندن صفحه فعال نیست"
        s.global(action)
        return ok
    }

    // ---------- تماس و پیام ----------
    private fun startCall(ctx: Context, c: String): Reply {
        reset(); isCall = true
        sim = simOf(c, false)
        name = cleanName(c.replace(SIM_RE, " "), CALL_NOISE)
        return advance(ctx)
    }

    private fun startMessage(ctx: Context, c0: String, raw: String): Reply {
        reset(); isCall = false
        val n = Persian.normalize(raw)
        val m = Regex("\\s(?:که|بنویس|بگو|متن)\\s+(.+)$").find(n)
        val head = if (m != null) n.substring(0, m.range.first) else n
        if (m != null) text = m.groupValues[1].trim()
        val c = prep(Fa.norm(head))
        sim = simOf(c, false)
        msgr = Messenger.parse(c, false)
        name = cleanName(c.replace(SIM_RE, " "), MSG_NOISE)
        return advance(ctx)
    }

    private fun simText(): String = if (sim != null) " با سیم کارت " + (if (sim == 1) "یک" else "دو") else ""

    /** اولین مورد کم را از کاربر می‌پرسد و وقتی همه چیز کامل شد ادامه می‌دهد. */
    private fun advance(ctx: Context): Reply {
        if (!Security.unlocked(ctx)) { reset(); return Reply("گوشی قفل است. اول قفل را باز کن") }
        if (contact == null) {
            if (name.isBlank()) {
                step = Step.NAME
                return Reply(if (isCall) "به چه کسی زنگ بزنم؟" else "به چه کسی پیام بدهم؟", true)
            }
            if (!Contacts.has(ctx)) { reset(); return Reply("اجازه دسترسی به مخاطبین را در برنامه بده") }
            val r = Contacts.find(ctx, name)
            when {
                r.isEmpty() -> {
                    val n = name; name = ""; step = Step.NAME
                    return Reply("مخاطبی به اسم $n پیدا نکردم. اسم دقیق را دوباره بگو", true)
                }
                r.size == 1 -> contact = r[0]
                else -> {
                    cands = r.take(3); step = Step.PICK
                    return Reply("چند مخاطب پیدا کردم: " + cands.joinToString("، ") { it.name } + ". کدام را می‌خواهی؟", true)
                }
            }
        }
        val ct = contact ?: return Reply("مشکلی پیش آمد")
        if (!isCall && msgr == null) {
            step = Step.APP
            return Reply("در کدام پیام‌رسان؟ واتساپ، تلگرام، روبیکا، ایتا، بله یا پیامک", true)
        }
        if ((isCall || msgr == Messenger.App.SMS) && sim == null && Telephony.simCount(ctx) >= 2) {
            step = Step.SIM
            return Reply("با کدام سیم کارت؟ یک یا دو", true)
        }
        if (!confirmed) {
            step = Step.CONFIRM
            return Reply(
                if (isCall) "با ${ct.name}${simText()} تماس بگیرم؟"
                else "به ${ct.name} در ${msgr?.fa}${simText()} پیام بدهم؟", true)
        }
        if (isCall) {
            val r = Telephony.call(ctx, ct.number, sim)
            reset(); return Reply(r)
        }
        if (text.isBlank()) { step = Step.TEXT; return Reply("متن پیام را بگو", true) }
        step = Step.REVIEW
        return Reply("متن پیام: $text . بگو ارسال کن، یا دوباره برای نوشتن از اول، یا کنسل", true)
    }

    private fun sendNow(ctx: Context): Reply {
        if (!Security.unlocked(ctx)) { reset(); return Reply("گوشی قفل است. اول قفل را باز کن") }
        val ct = contact; val app = msgr
        if (ct == null || app == null) { reset(); return Reply("مشکلی پیش آمد") }
        val r = Messenger.send(ctx, app, ct, text, sim)
        reset()
        return Reply(r)
    }

    private fun pickContact(c: String): Contacts.C? {
        val ord = listOf(set("اول", "اولی", "یک", "1"), set("دوم", "دومی", "دو", "2"), set("سوم", "سومی", "سه", "3"))
        val t = tokens(c)
        ord.forEachIndexed { i, ws -> if (i < cands.size && t.any { it in ws }) return cands[i] }
        val hit = cands.filter { cd ->
            val nn = Fa.norm(cd.name)
            t.filter { it.length > 1 }.any { nn.contains(it) }
        }
        return if (hit.size == 1) hit[0] else null
    }

    private fun dialog(ctx: Context, c: String, raw: String): Reply {
        if (step != Step.TEXT && step != Step.ALARM_LABEL && isCancel(c)) { reset(); return Reply("باشه، لغو شد") }
        if ((step == Step.TEXT || step == Step.ALARM_LABEL) && tokens(c).size <= 2 && anyTok(c, CANCEL)) { reset(); return Reply("باشه، لغو شد") }
        return when (step) {
            Step.NAME -> {
                name = cleanName(c, if (isCall) CALL_NOISE else MSG_NOISE)
                advance(ctx)
            }
            Step.PICK -> {
                val p = pickContact(c)
                if (p == null) Reply("متوجه نشدم. اسم کامل را بگو، یا بگو اولی، دومی، سومی", true)
                else { contact = p; advance(ctx) }
            }
            Step.APP -> {
                val a = Messenger.parse(c, true)
                if (a == null) Reply("متوجه نشدم. واتساپ، تلگرام، روبیکا، ایتا، بله یا پیامک؟", true)
                else { msgr = a; advance(ctx) }
            }
            Step.SIM -> {
                val s = simOf(c, true)
                if (s == null) Reply("یک یا دو؟", true) else { sim = s; advance(ctx) }
            }
            Step.CONFIRM -> when {
                anyTok(c, NO) -> { reset(); Reply("باشه، لغو شد") }
                anyTok(c, YES) -> { confirmed = true; advance(ctx) }
                else -> Reply("بله یا نه؟", true)
            }
            Step.TEXT -> {
                text = Persian.normalize(raw)
                advance(ctx)
            }
            Step.REVIEW -> when {
                anyTok(c, CANCEL) -> { reset(); Reply("باشه، لغو شد") }
                anyTok(c, REDO) || c.contains("از اول") -> { text = ""; step = Step.TEXT; Reply("باشه، متن پیام را دوباره بگو", true) }
                anyTok(c, SEND) -> sendNow(ctx)
                else -> Reply("ارسال کن، دوباره یا کنسل؟", true)
            }
            Step.SEARCH -> when {
                anyTok(c, YES) -> { val q = pending; reset(); webReply(ctx, q) }
                else -> { reset(); Reply("باشه") }
            }
            Step.ALARM_TIME -> {
                val t = Alarms.parseTime(c)
                if (t == null) Reply("متوجه ساعت نشدم. مثلاً بگو شش و چهل دقیقه بعد از ظهر", true)
                else { alH = t.first; alM = t.second; step = Step.ALARM_LABEL; Reply("برای چی می‌خوای تنظیمش کنم؟", true) }
            }
            Step.ALARM_LABEL -> {
                val done = "تمام" in tokens(c)
                val part = Persian.normalize(raw).split(" ").filter { Fa.norm(it) != "تمام" }.joinToString(" ")
                if (part.isNotBlank()) { if (alLabel.isNotEmpty()) alLabel.append(' '); alLabel.append(part) }
                if (done) alarmConfirm() else Reply("", true)
            }
            Step.ALARM_CONFIRM -> when {
                anyTok(c, NO) -> { reset(); Reply("باشه، آلارم لغو شد") }
                anyTok(c, YES) -> {
                    val lab = alLabel.toString().trim()
                    val ok = Alarms.set(ctx, alH, alM, lab)
                    if (ok) Alarms.add(ctx, Alarms.Reminder(alH, alM, lab, System.currentTimeMillis()))
                    reset()
                    Reply(if (ok) "آلارم تنظیم شد و به یادآوری‌ها اضافه شد" else "نتوانستم آلارم را تنظیم کنم")
                }
                else -> Reply("درسته یا نه؟", true)
            }
            Step.NONE -> Reply("")
        }
    }
}
