package ir.jarvis.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PERMS = arrayOf(
    Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS,
    Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
    Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE
)

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme()) { Root() }
            }
        }
    }
}

private fun statusText(s: Status) = when (s) {
    Status.OFF -> "خاموش"
    Status.LOADING -> "در حال بارگذاری مدل..."
    Status.LISTENING -> "گوش می‌دهم… بگو «گوشی»"
    Status.AWAKE -> "بفرمایید"
    Status.THINKING -> "در حال فکر کردن…"
    Status.SPEAKING -> "در حال صحبت (برای قطع، گوی را لمس کن)"
    Status.ERROR -> "خطا"
}

@Composable
fun TabBtn(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, modifier = modifier) { Text(label) }
    else OutlinedButton(onClick = onClick, modifier = modifier) { Text(label) }
}

@Composable
fun Root() {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF02060C), Color(0xFF0A1622)))).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TabBtn("خانه", tab == 0, Modifier.weight(1f)) { tab = 0 }
            TabBtn("گفتگو", tab == 1, Modifier.weight(1f)) { tab = 1 }
            TabBtn("⚙️", tab == 2, Modifier.width(64.dp)) { tab = 2 }
        }
        when (tab) {
            0 -> HomeTab()
            1 -> ChatTab()
            else -> SettingsTab()
        }
    }
}

@Composable
fun HomeTab() {
    val ctx = LocalContext.current
    val src = remember { MutableInteractionSource() }
    val status by JarvisState.status.collectAsState()
    val log by JarvisState.log.collectAsState()
    val ttsOk by JarvisState.ttsOk.collectAsState()
    val voice by JarvisState.voice.collectAsState()
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val color = when (status) {
        Status.AWAKE -> Color(0xFFFFB300); Status.SPEAKING -> Color(0xFF69F0AE)
        Status.THINKING -> Color(0xFFB388FF); Status.ERROR -> Color(0xFFFF5252)
        Status.OFF -> Color(0xFF546E7A); else -> Color(0xFF00E5FF)
    }
    val t = rememberInfiniteTransition(label = "o")
    val pulse by t.animateFloat(0.92f, 1.08f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "s")

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(8.dp))
        Text("دستیار گوشی", fontSize = 26.sp, color = color)
        Spacer(Modifier.height(20.dp))
        Canvas(Modifier.size(240.dp).clickable(interactionSource = src, indication = null) {
            if (JarvisState.status.value == Status.SPEAKING) JarvisState.stopRequest = true
            else if (JarvisState.status.value != Status.OFF) JarvisState.wakeRequest = true
        }) {
            val c = center; val r = size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .9f), color.copy(alpha = .05f)), c, r * pulse), r * .6f * pulse, c)
            drawCircle(color, r * .62f * pulse, c, style = Stroke(3f))
            for (i in 0 until 3) {
                val rr = r * (.75f + i * .12f)
                drawArc(color.copy(alpha = .8f - i * .2f), spin * (if (i % 2 == 0) 1 else -1) + i * 40, 90f, false,
                    Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(4f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(statusText(status), color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(log, color = Color(0xFF90A4AE), fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 5)
        Spacer(Modifier.height(4.dp))
        Text("صدا: " + voice, color = Color(0xFF546E7A), fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))

        val on = status != Status.OFF
        Button(
            onClick = {
                perm.launch(PERMS)
                val i = Intent(ctx, JarvisService::class.java)
                if (on) ctx.stopService(i) else ctx.startForegroundService(i)
            },
            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.Black)
        ) { Text(if (on) "خاموش کردن" else "فعال کردن", fontSize = 18.sp) }

        if (ttsOk == false) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().background(Color(0xFF3A1F1F), RoundedCornerShape(12.dp)).padding(12.dp)) {
                Text("صدای فارسی روی گوشی نیست. برنامه SherpaTTS را از F-Droid نصب کن و صدای فارسی را داخلش دانلود کن، یا آخرین نسخه دستیار را نصب کن.",
                    color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallBtn("نصب SherpaTTS (F-Droid)") {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/org.woheller69.ttsengine/")))
                    }
                    SmallBtn("تنظیمات تبدیل متن به گفتار") {
                        try { ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                        catch (e: Exception) { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("برای انتخاب صدای زن یا مرد و دسترسی‌ها، از ⚙️ بالای صفحه استفاده کن", color = Color(0xFF546E7A), fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun SettingsTab() {
    val ctx = LocalContext.current
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    var female by remember { mutableStateOf(AppPrefs.female(ctx)) }
    val femaleOk by JarvisState.femaleOk.collectAsState()
    val sample = "سلام، من دستیار گوشی هستم. این صدای من است."
    var eco by remember { mutableStateOf(AppPrefs.eco(ctx)) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(8.dp))
        Text("تنظیمات", fontSize = 22.sp, color = Color.White)
        Spacer(Modifier.height(16.dp))

        Column(Modifier.fillMaxWidth().background(Color(0xFF0E1A26), RoundedCornerShape(14.dp)).padding(12.dp)) {
            Text("صدای دستیار", color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabBtn("صدای مرد", !female, Modifier.weight(1f)) {
                    female = false; AppPrefs.setFemale(ctx, false); JarvisState.sayRequest = sample
                }
                TabBtn("صدای زن", female, Modifier.weight(1f)) {
                    female = true; AppPrefs.setFemale(ctx, true); JarvisState.sayRequest = sample
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (femaleOk == false) "صدای زن در این نسخه ساخته نشد؛ فعلاً با صدای مرد حرف می‌زند."
                else "با انتخاب هر صدا یک نمونه پخش می‌شود (دستیار باید فعال باشد).",
                color = Color(0xFF90A4AE), fontSize = 12.sp
            )
        }

        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().background(Color(0xFF0E1A26), RoundedCornerShape(14.dp)).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("حالت کم‌مصرف (تشخیص هوشمند «گوشی»)", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = eco, onCheckedChange = { eco = it; AppPrefs.setEco(ctx, it) })
            }
            Spacer(Modifier.height(4.dp))
            Text("باتری کمتر مصرف می‌شود و کمتر اشتباه بیدار می‌شود. برای اعمال، دستیار را خاموش و دوباره روشن کن.",
                color = Color(0xFF90A4AE), fontSize = 12.sp)
        }

        Spacer(Modifier.height(16.dp))
        Text("دسترسی‌ها و تنظیمات لازم (یک بار)", color = Color(0xFF78909C), fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallBtn("خواندن صفحه") { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            SmallBtn("باتری") {
                val pm = ctx.getSystemService(PowerManager::class.java)
                if (!pm.isIgnoringBatteryOptimizations(ctx.packageName))
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            }
            SmallBtn("نمایش روی برنامه‌ها") {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            }
            SmallBtn("شروع خودکار") {
                try {
                    ctx.startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity")))
                } catch (e: Exception) { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallBtn("اجازه محدودشده (اگر خواندن صفحه خاکستری بود)") {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
            }
            SmallBtn("اجازه مخاطبین، تماس و پیامک") { perm.launch(PERMS) }
        }
        Spacer(Modifier.height(16.dp))
        Text("دستیار گوشی - نسخه ۴.۰", color = Color(0xFF546E7A), fontSize = 12.sp)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun ChatTab() {
    val ctx = LocalContext.current
    val msgs by ChatLog.msgs.collectAsState()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(msgs.size) { if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size - 1) }

    Column(Modifier.fillMaxSize()) {
        if (msgs.isEmpty()) {
            Text("اینجا می‌توانی تایپ کنی. پیام‌های صوتی با 🎙 و نوشتاری با ⌨ مشخص می‌شوند.",
                color = Color(0xFF78909C), fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = listState,
            contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(msgs) { m -> Bubble(m) }
        }
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true,
                placeholder = { Text("پیام بنویس…") }, modifier = Modifier.weight(1f))
            Button(enabled = !busy && input.isNotBlank(), onClick = {
                val text = input.trim()
                input = ""
                busy = true
                ChatLog.add(ChatMsg(true, text, false))
                Thread {
                    val r = try { Assistant.handle(ctx.applicationContext, text) }
                    catch (e: Exception) { Assistant.Reply("مشکلی پیش آمد") }
                    if (r.say.isNotBlank()) ChatLog.add(ChatMsg(false, r.say, false))
                    busy = false
                }.start()
            }) { Text("ارسال") }
        }
    }
}

@Composable
fun Bubble(m: ChatMsg) {
    val bg = if (m.fromUser) Color(0xFF16324A) else Color(0xFF1B2733)
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.fromUser) Alignment.CenterStart else Alignment.CenterEnd) {
        Column(Modifier.fillMaxWidth(0.85f).background(bg, RoundedCornerShape(14.dp)).padding(10.dp)) {
            Text(if (m.voice) "🎙 صوتی" else "⌨ نوشتاری", color = Color(0xFF78909C), fontSize = 11.sp)
            Spacer(Modifier.height(2.dp))
            Text(m.text, color = Color.White, fontSize = 15.sp)
        }
    }
}

@Composable
fun RowScope.SmallBtn(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.weight(1f), contentPadding = PaddingValues(4.dp), shape = RoundedCornerShape(12.dp)) {
        Text(text, fontSize = 11.sp, textAlign = TextAlign.Center)
    }
}
