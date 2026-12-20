package ir.jarvis.assistant

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val PERMS = arrayOf(
    Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS,
    Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
    Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.BLUETOOTH_CONNECT
)

// راه ارتباطی که در پنجره «تماس با ما» نشان داده می‌شود (خالی = هنوز تعیین نشده)
private const val CONTACT = ""

private val PERMS_FIRST = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

private val Cyan = Color(0xFF4FE3FF)
private val Ink = Color(0xFFE6FAFF)

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        DataUsage.init(applicationContext)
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
    Status.SPEAKING -> "در حال صحبت (برای قطع، دستیار را لمس کن)"
    Status.ERROR -> "خطا"
}

@Composable
fun TabBtn(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, modifier = modifier) { Text(label) }
    else OutlinedButton(onClick = onClick, modifier = modifier) { Text(label) }
}

// ---------------------------------------------------------------- ساعت انیمیشن
@Composable
fun rememberClock(): State<Float> {
    val t = remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            t.value = (((now - start) / 1_000_000_000.0) % 3600.0).toFloat()
        }
    }
    return t
}

// ---------------------------------------------------------------- پس‌زمینه هولوگرامی
@Composable
fun HoloBackground(clock: State<Float>) {
    val pts = remember {
        val r = kotlin.random.Random(11)
        List(40) { floatArrayOf(r.nextFloat(), r.nextFloat(), (1 + r.nextInt(3)).toFloat(), r.nextFloat() * 6.28f, 1f + r.nextFloat() * 2f) }
    }
    Canvas(Modifier.fillMaxSize()) {
        val t = clock.value
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF010612), Color(0xFF051233), Color(0xFF020A1E))))
        drawCircle(
            Brush.radialGradient(listOf(Color(0xFF1B6BFF).copy(alpha = 0.28f), Color.Transparent), center = Offset(w * 0.5f, h * 0.36f), radius = w * 0.95f),
            radius = w * 0.95f, center = Offset(w * 0.5f, h * 0.36f)
        )
        // حلقه‌های چرخان پایین صفحه
        for (i in 0..2) {
            val rad = w * (0.55f + i * 0.22f)
            drawArc(
                Cyan.copy(alpha = 0.22f - i * 0.05f), t * (10f + 7f * i) + i * 70f, 70f, false,
                Offset(w * 0.5f - rad, h * 1.05f - rad), Size(rad * 2, rad * 2), style = Stroke(2.dp.toPx())
            )
            drawArc(
                Color(0xFF3B7BFF).copy(alpha = 0.2f), -t * (8f + 5f * i) + i * 130f, 50f, false,
                Offset(w * 0.5f - rad, h * 1.05f - rad), Size(rad * 2, rad * 2), style = Stroke(2.dp.toPx())
            )
        }
        // ذرات شناور
        pts.forEach { p ->
            val y = 1f - ((p[1] + (t / 30f) * p[2]) % 1f)
            val x = p[0] * w + sin(t * 0.5f + p[3]) * 14.dp.toPx()
            val a = 0.12f + 0.38f * ((sin(t * 1.5f + p[3]) + 1f) / 2f)
            drawCircle(Cyan.copy(alpha = a), p[4].dp.toPx(), Offset(x, y * h))
        }
    }
}

// ---------------------------------------------------------------- آیکن‌های نئونی
enum class IconKind { USER, GEAR, POWER, BELL, CHAT, MSG, MIC, PREV, NEXT, PLAY, PAUSE, DOWNLOAD, HELP }

@Composable
fun HoloIcon(kind: IconKind, tint: Color, dp: Dp) {
    Canvas(Modifier.size(dp)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val st = Stroke(sw, cap = StrokeCap.Round)
        when (kind) {
            IconKind.USER -> {
                drawCircle(tint, w * 0.19f, Offset(w * 0.5f, h * 0.32f), style = st)
                drawArc(tint, 200f, 140f, false, Offset(w * 0.16f, h * 0.58f), Size(w * 0.68f, h * 0.62f), style = st)
            }
            IconKind.GEAR -> {
                val c = Offset(w / 2f, h / 2f)
                drawCircle(tint, w * 0.18f, c, style = st)
                drawCircle(tint, w * 0.31f, c, style = Stroke(sw * 0.8f))
                for (i in 0 until 8) {
                    val a = i * (PI.toFloat() / 4f)
                    drawLine(
                        tint, Offset(c.x + cos(a) * w * 0.34f, c.y + sin(a) * w * 0.34f),
                        Offset(c.x + cos(a) * w * 0.46f, c.y + sin(a) * w * 0.46f), sw * 1.5f, StrokeCap.Round
                    )
                }
            }
            IconKind.POWER -> {
                drawArc(tint, -60f, 300f, false, Offset(w * 0.16f, h * 0.2f), Size(w * 0.68f, h * 0.68f), style = st)
                drawLine(tint, Offset(w * 0.5f, h * 0.06f), Offset(w * 0.5f, h * 0.48f), sw, StrokeCap.Round)
            }
            IconKind.BELL -> {
                drawArc(tint, 180f, 180f, false, Offset(w * 0.2f, h * 0.14f), Size(w * 0.6f, h * 0.56f), style = st)
                drawLine(tint, Offset(w * 0.2f, h * 0.42f), Offset(w * 0.14f, h * 0.7f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.8f, h * 0.42f), Offset(w * 0.86f, h * 0.7f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.1f, h * 0.72f), Offset(w * 0.9f, h * 0.72f), sw, StrokeCap.Round)
                drawCircle(tint, w * 0.07f, Offset(w * 0.5f, h * 0.86f))
                drawLine(tint, Offset(w * 0.5f, h * 0.06f), Offset(w * 0.5f, h * 0.14f), sw, StrokeCap.Round)
            }
            IconKind.CHAT -> {
                drawRoundRect(tint, Offset(w * 0.1f, h * 0.12f), Size(w * 0.8f, h * 0.56f), CornerRadius(w * 0.14f, w * 0.14f), style = st)
                drawLine(tint, Offset(w * 0.3f, h * 0.68f), Offset(w * 0.24f, h * 0.88f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.24f, h * 0.88f), Offset(w * 0.46f, h * 0.68f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.32f), Offset(w * 0.72f, h * 0.32f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.48f), Offset(w * 0.56f, h * 0.48f), sw, StrokeCap.Round)
            }
            IconKind.MSG -> {
                drawRoundRect(tint, Offset(w * 0.08f, h * 0.14f), Size(w * 0.84f, h * 0.54f), CornerRadius(w * 0.27f, w * 0.27f), style = st)
                drawLine(tint, Offset(w * 0.62f, h * 0.68f), Offset(w * 0.72f, h * 0.88f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.88f), Offset(w * 0.46f, h * 0.68f), sw, StrokeCap.Round)
                for (i in 0..2) drawCircle(tint, w * 0.05f, Offset(w * (0.32f + 0.18f * i), h * 0.41f))
            }
            IconKind.HELP -> {
                drawCircle(tint, w * 0.42f, Offset(w / 2f, h / 2f), style = st)
                drawArc(tint, 200f, 250f, false, Offset(w * 0.36f, h * 0.27f), Size(w * 0.28f, h * 0.27f), style = st)
                drawLine(tint, Offset(w * 0.5f, h * 0.54f), Offset(w * 0.5f, h * 0.6f), sw, StrokeCap.Round)
                drawCircle(tint, w * 0.045f, Offset(w * 0.5f, h * 0.73f))
            }
            IconKind.PREV -> {
                drawLine(tint, Offset(w * 0.2f, h * 0.25f), Offset(w * 0.2f, h * 0.75f), sw * 1.3f, StrokeCap.Round)
                drawPath(Path().apply { moveTo(w * 0.8f, h * 0.22f); lineTo(w * 0.36f, h * 0.5f); lineTo(w * 0.8f, h * 0.78f); close() }, tint)
            }
            IconKind.NEXT -> {
                drawLine(tint, Offset(w * 0.8f, h * 0.25f), Offset(w * 0.8f, h * 0.75f), sw * 1.3f, StrokeCap.Round)
                drawPath(Path().apply { moveTo(w * 0.2f, h * 0.22f); lineTo(w * 0.64f, h * 0.5f); lineTo(w * 0.2f, h * 0.78f); close() }, tint)
            }
            IconKind.PLAY -> {
                drawPath(Path().apply { moveTo(w * 0.32f, h * 0.18f); lineTo(w * 0.82f, h * 0.5f); lineTo(w * 0.32f, h * 0.82f); close() }, tint)
            }
            IconKind.PAUSE -> {
                drawRoundRect(tint, Offset(w * 0.26f, h * 0.2f), Size(w * 0.17f, h * 0.6f), CornerRadius(w * 0.05f, w * 0.05f))
                drawRoundRect(tint, Offset(w * 0.57f, h * 0.2f), Size(w * 0.17f, h * 0.6f), CornerRadius(w * 0.05f, w * 0.05f))
            }
            IconKind.DOWNLOAD -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.1f), Offset(w * 0.5f, h * 0.58f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.5f, h * 0.58f), Offset(w * 0.3f, h * 0.38f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.5f, h * 0.58f), Offset(w * 0.7f, h * 0.38f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.64f), Offset(w * 0.18f, h * 0.88f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.88f), Offset(w * 0.82f, h * 0.88f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.82f, h * 0.88f), Offset(w * 0.82f, h * 0.64f), sw, StrokeCap.Round)
            }
            IconKind.MIC -> {
                drawRoundRect(tint, Offset(w * 0.36f, h * 0.06f), Size(w * 0.28f, h * 0.5f), CornerRadius(w * 0.14f, w * 0.14f), style = st)
                drawArc(tint, 0f, 180f, false, Offset(w * 0.2f, h * 0.28f), Size(w * 0.6f, h * 0.52f), style = st)
                drawLine(tint, Offset(w * 0.5f, h * 0.8f), Offset(w * 0.5f, h * 0.93f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.93f), Offset(w * 0.66f, h * 0.93f), sw, StrokeCap.Round)
            }
        }
    }
}

@Composable
fun RoundBtn(kind: IconKind, alpha: Float, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp).clip(CircleShape)
            .background(Cyan.copy(alpha = 0.12f), CircleShape)
            .border(1.2.dp, Cyan.copy(alpha = 0.6f * alpha), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { HoloIcon(kind, Cyan.copy(alpha = alpha), 24.dp) }
}

@Composable
fun GlassTile(modifier: Modifier, selected: Boolean, label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val border = Brush.verticalGradient(
        listOf(Cyan.copy(alpha = if (selected) 0.95f else 0.45f), Color(0xFF2B6BFF).copy(alpha = if (selected) 0.8f else 0.25f))
    )
    Column(
        modifier.height(86.dp).clip(shape)
            .background(Brush.verticalGradient(listOf(Cyan.copy(alpha = if (selected) 0.22f else 0.10f), Color(0xFF0A2A6B).copy(alpha = 0.35f))), shape)
            .border(1.2.dp, border, shape)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        icon()
        if (label.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(label, color = Color(0xFFD8F6FF), fontSize = 12.sp)
        }
        if (selected) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.width(34.dp).height(3.dp).background(Cyan, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
fun SpeechBubble(text: String, modifier: Modifier) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.clip(shape)
            .background(Brush.verticalGradient(listOf(Cyan.copy(alpha = 0.16f), Color(0xFF0A2A6B).copy(alpha = 0.4f))), shape)
            .border(1.4.dp, Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.9f), Color(0xFF2B6BFF).copy(alpha = 0.5f), Cyan.copy(alpha = 0.9f))), shape)
            .padding(horizontal = 22.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Ink, fontSize = 18.sp, textAlign = TextAlign.Center, maxLines = 4) }
}

// ---------------------------------------------------------------- شخصیت دستیار (گوی خندان)
@Composable
fun Avatar(status: Status, clock: State<Float>, singing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val understoodAt by JarvisState.understood.collectAsState()
    val confusedAt by JarvisState.confused.collectAsState()
    val boost = remember { Animatable(0f) }
    val spinExtra = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    val ring = remember { mutableStateOf(0f) }
    val speed by rememberUpdatedState(if (status == Status.THINKING) 260f else if (status == Status.OFF) 12f else 55f)

    LaunchedEffect(understoodAt) {
        if (understoodAt > 0L && System.currentTimeMillis() - understoodAt < 2000) {
            boost.snapTo(1f)
            launch { spinExtra.animateTo(spinExtra.value + 360f, tween(900)) }
            boost.animateTo(0f, tween(1500))
        }
    }
    LaunchedEffect(confusedAt) {
        if (confusedAt > 0L && System.currentTimeMillis() - confusedAt < 2000) {
            repeat(3) { shake.animateTo(1f, tween(70)); shake.animateTo(-1f, tween(70)) }
            shake.animateTo(0f, tween(70))
        }
    }
    var isRed by remember { mutableStateOf(false) }
    LaunchedEffect(confusedAt) {
        if (confusedAt > 0L && System.currentTimeMillis() - confusedAt < 2000) { isRed = true; delay(1700); isRed = false }
    }
    // رنگ گوی: آبی (آماده) ← نارنجی (منتظر دستور) ← سبز (در حال اجرا/پاسخ) ← قرمز (نفهمید)
    val base = when {
        isRed || status == Status.ERROR -> Color(0xFFFF4D4D)
        status == Status.AWAKE -> Color(0xFFFFA726)
        status == Status.THINKING || status == Status.SPEAKING -> Color(0xFF2ECC71)
        status == Status.OFF -> Color(0xFF5B7A99)
        else -> Color(0xFF2F8CFF)
    }
    val tint by animateColorAsState(base, tween(450), label = "tint")
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            ring.value = (ring.value + (now - last) / 1e9f * speed) % 360f
            last = now
        }
    }
    Canvas(modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)) {
        drawAvatar(clock.value, ring.value + spinExtra.value, status, boost.value, shake.value, singing, tint)
    }
}

private fun DrawScope.drawAvatar(t: Float, ringDeg: Float, status: Status, boost: Float, shake: Float, singing: Boolean, tint: Color) {
    val w = size.width
    val h = size.height
    val r = minOf(w * 0.30f, h * 0.30f)
    val bob = sin(t * 1.7f) * 7.dp.toPx()
    val c = Offset(w / 2f + shake * r * 0.08f, h * 0.42f + bob)
    val off = status == Status.OFF
    val dim = if (off) 0.35f else 1f
    val purple = Color(0xFFB388FF)

    // پایه هولوگرام
    val by = h * 0.90f
    for (i in 0..3) {
        val rx = r * (1.45f - i * 0.28f)
        val pulse = 0.5f + 0.5f * sin(t * 2f - i * 0.7f)
        drawOval(
            Cyan.copy(alpha = (0.15f + 0.35f * pulse) * dim), Offset(w / 2f - rx, by - rx * 0.22f),
            Size(rx * 2f, rx * 0.44f), style = Stroke(1.6.dp.toPx())
        )
    }
    if (singing) {
        // ستون‌های اکولایزر روی پایه
        for (i in 0 until 40) {
            val x = w / 2f + (i - 19.5f) * r * 0.085f
            val hgt = r * (0.1f + 0.75f * abs(sin(t * 5f + i * 0.4f)) * (1f - abs(i - 19.5f) / 26f))
            drawLine((if (i % 3 == 0) purple else Cyan).copy(alpha = 0.6f), Offset(x, by), Offset(x, by - hgt), 3.dp.toPx(), StrokeCap.Round)
        }
    }
    val beam = Path().apply {
        moveTo(c.x - r * 0.55f, c.y + r * 0.75f)
        lineTo(c.x + r * 0.55f, c.y + r * 0.75f)
        lineTo(w / 2f + r * 1.2f, by)
        lineTo(w / 2f - r * 1.2f, by)
        close()
    }
    drawPath(beam, Brush.verticalGradient(listOf(Color.Transparent, Cyan.copy(alpha = 0.28f * dim)), startY = c.y + r * 0.75f, endY = by))

    // هاله
    drawCircle(
        Brush.radialGradient(listOf(tint.copy(alpha = (0.35f + 0.3f * boost) * dim), Color.Transparent), center = c, radius = r * 1.9f),
        radius = r * 1.9f, center = c
    )
    if (singing) {
        // ستون‌های اکولایزر پشت گوی
        for (i in 0 until 26) {
            val x = c.x + (i - 12.5f) * r * 0.1f
            val hgt = r * (0.15f + 0.5f * abs(sin(t * 4.2f + i * 0.55f)) * (1f - abs(i - 12.5f) / 16f))
            drawLine((if (i % 3 == 0) purple else Cyan).copy(alpha = 0.55f), Offset(x, c.y - r * 1.05f), Offset(x, c.y - r * 1.05f - hgt), 3.dp.toPx(), StrokeCap.Round)
        }
    }

    // حلقه مداری
    val tilt = -0.24f
    val a = r * 1.6f
    val b = r * 0.42f
    fun pt(th: Float): Offset {
        val x = a * cos(th)
        val y = b * sin(th)
        return Offset(c.x + x * cos(tilt) - y * sin(tilt), c.y + x * sin(tilt) + y * cos(tilt))
    }
    fun ringPass(front: Boolean) {
        val path = Path()
        val steps = 48
        for (i in 0..steps) {
            val th = (if (front) 0f else PI.toFloat()) + PI.toFloat() * i / steps
            val p = pt(th)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, Cyan.copy(alpha = (if (front) 0.55f else 0.25f) * dim), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        val base = ringDeg * PI.toFloat() / 180f
        for (k in 0..2) {
            val head = base + k * 2.0944f
            for (j in 0..14) {
                val th = head - j * 0.07f
                if ((sin(th) > 0f) == front) {
                    val rad = (3.6f - j * 0.17f).coerceAtLeast(0.8f)
                    drawCircle(Color(0xFFBFF4FF).copy(alpha = (1f - j / 15f) * 0.9f * dim), rad.dp.toPx(), pt(th))
                }
            }
        }
    }
    ringPass(false)

    // کره شیشه‌ای
    drawCircle(
        Brush.radialGradient(
            listOf(lerp(tint, Color.White, 0.8f).copy(alpha = 0.95f * dim), lerp(tint, Color.White, 0.25f).copy(alpha = 0.8f * dim), lerp(tint, Color.Black, 0.5f).copy(alpha = 0.88f * dim)),
            center = Offset(c.x - r * 0.3f, c.y - r * 0.35f), radius = r * 1.35f
        ),
        radius = r, center = c
    )
    drawCircle(lerp(tint, Color.White, 0.6f).copy(alpha = 0.6f * dim), r, c, style = Stroke(2.dp.toPx()))
    drawOval(Color.White.copy(alpha = 0.35f * dim), Offset(c.x - r * 0.62f, c.y - r * 0.8f), Size(r * 0.7f, r * 0.34f))

    // چهره
    val sway = sin(t * 0.9f) * r * 0.05f + shake * r * 0.03f
    val fx = c.x + sway
    val faceC = Color(0xFFF2FDFF)
    val sw = 3.6.dp.toPx()
    val blinking = (t % 4.2f) in 3.95f..4.1f && !singing
    val eyeY = c.y - r * 0.05f
    val eyeDx = r * 0.36f
    val ew = r * 0.30f
    val look = if (status == Status.THINKING) sin(t * 3f) * r * 0.07f else 0f
    for (side in intArrayOf(-1, 1)) {
        val ex = fx + side * eyeDx + look
        when {
            off || blinking -> drawLine(faceC.copy(alpha = if (off) 0.6f else 1f), Offset(ex - ew / 2f, eyeY), Offset(ex + ew / 2f, eyeY), sw, StrokeCap.Round)
            status == Status.ERROR -> drawArc(faceC, 20f, 140f, false, Offset(ex - ew / 2f, eyeY - ew * 0.1f), Size(ew, ew * 0.7f), style = Stroke(sw, cap = StrokeCap.Round))
            else -> drawArc(faceC, 200f, 140f, false, Offset(ex - ew / 2f, eyeY - ew * 0.35f), Size(ew, ew * (0.8f + 0.25f * boost)), style = Stroke(sw, cap = StrokeCap.Round))
        }
        drawCircle(Color(0xFFFF8FD8).copy(alpha = (0.2f + 0.3f * boost + (if (singing) 0.2f else 0f)) * dim), r * 0.09f, Offset(fx + side * r * 0.52f + look, c.y + r * 0.14f))
    }
    val mc = Offset(fx, c.y + r * 0.28f)
    val mouthColor = Color(0xFFFFC857).copy(alpha = dim)
    val happy = ((when (status) {
        Status.LISTENING, Status.AWAKE -> 0.7f
        Status.THINKING -> 0.4f
        Status.SPEAKING -> 0.9f
        else -> 0.3f
    }) + boost * 0.4f).coerceIn(0f, 1f)
    when {
        status == Status.SPEAKING || singing -> {
            val speed = if (singing) 9f else 22f
            val open = (0.06f + 0.16f * ((sin(t * speed) + 1f) / 2f)) * r
            drawOval(mouthColor, Offset(mc.x - r * 0.15f, mc.y - open / 2f), Size(r * 0.30f, open))
            if (singing) drawOval(Color(0xFFFF7FA8).copy(alpha = 0.9f), Offset(mc.x - r * 0.09f, mc.y + open * 0.05f), Size(r * 0.18f, open * 0.5f))
        }
        status == Status.ERROR -> drawArc(mouthColor, 210f, 120f, false, Offset(mc.x - r * 0.14f, mc.y), Size(r * 0.28f, r * 0.2f), style = Stroke(sw, cap = StrokeCap.Round))
        off -> drawLine(mouthColor, Offset(mc.x - r * 0.08f, mc.y), Offset(mc.x + r * 0.08f, mc.y), sw, StrokeCap.Round)
        else -> {
            val mw = r * (0.22f + 0.20f * happy)
            drawArc(mouthColor, 20f, 140f, false, Offset(mc.x - mw / 2f, mc.y - mw * 0.35f), Size(mw, mw * 0.8f), style = Stroke(sw, cap = StrokeCap.Round))
        }
    }

    if (singing) {
        // میکروفون و دست‌ها
        val skin = Color(0xFF9FE0FF)
        val lean = -0.55f
        val dir = Offset(sin(lean), cos(lean))
        val micHead = Offset(c.x - r * 0.52f, c.y + r * 0.42f)
        val handle = Offset(micHead.x + dir.x * r * 0.42f, micHead.y + dir.y * r * 0.42f)
        val hand = Offset(micHead.x + dir.x * r * 0.26f, micHead.y + dir.y * r * 0.26f)
        val armFrom = Offset(c.x - r * 0.95f, c.y + r * 0.55f)
        drawLine(skin.copy(alpha = 0.95f), armFrom, hand, r * 0.1f, StrokeCap.Round)
        drawLine(Color(0xFFB9C8E8), micHead, handle, r * 0.09f, StrokeCap.Round)
        drawCircle(skin, r * 0.095f, hand)
        drawCircle(Brush.radialGradient(listOf(Color.White, Cyan, Color(0xFF2B7BFF)), center = micHead, radius = r * 0.16f), r * 0.14f, micHead)
        drawCircle(Cyan.copy(alpha = 0.35f), r * 0.2f, micHead, style = Stroke(2.dp.toPx()))
        val wave = -0.85f + sin(t * 3.2f) * 0.22f
        val sh = Offset(c.x + r * 0.95f, c.y + r * 0.1f)
        val hd = Offset(sh.x + cos(wave) * r * 0.8f, sh.y + sin(wave) * r * 0.8f)
        drawLine(skin.copy(alpha = 0.95f), sh, hd, r * 0.1f, StrokeCap.Round)
        drawCircle(skin, r * 0.1f, hd)
        for (f in -2..1) {
            val fa = wave + (f + 0.5f) * 0.28f
            drawLine(skin, hd, Offset(hd.x + cos(fa) * r * 0.17f, hd.y + sin(fa) * r * 0.17f), r * 0.04f, StrokeCap.Round)
        }
    }

    ringPass(true)

    if (singing) {
        // نت‌های موسیقی شناور
        val ns = 16.dp.toPx()
        val spots = arrayOf(
            floatArrayOf(-1.2f, -0.55f), floatArrayOf(-1.35f, 0.05f), floatArrayOf(1.15f, -0.7f),
            floatArrayOf(1.3f, 0.35f), floatArrayOf(-0.75f, -1.25f)
        )
        for ((k, sp) in spots.withIndex()) {
            val nx = c.x + sp[0] * r
            val ny = c.y + sp[1] * r + sin(t * 2f + k) * 7.dp.toPx()
            val col = Cyan.copy(alpha = 0.55f + 0.4f * ((sin(t * 3f + k * 1.7f) + 1f) / 2f))
            drawCircle(col, ns * 0.32f, Offset(nx, ny))
            drawLine(col, Offset(nx + ns * 0.3f, ny), Offset(nx + ns * 0.3f, ny - ns * 1.1f), 2.dp.toPx(), StrokeCap.Round)
            drawLine(col, Offset(nx + ns * 0.3f, ny - ns * 1.1f), Offset(nx + ns * 0.75f, ny - ns * 0.7f), 2.dp.toPx(), StrokeCap.Round)
        }
    }

    // جرقه‌های «فهمیدم»
    if (boost > 0.05f) {
        for (k in 0..3) {
            val ang = k * 1.5708f + t * 1.5f
            val p = Offset(c.x + cos(ang) * r * 1.25f, c.y + sin(ang) * r * 1.1f)
            val s = 8.dp.toPx() * boost
            val col = Color(0xFFFFE9A8).copy(alpha = boost)
            drawLine(col, Offset(p.x - s, p.y), Offset(p.x + s, p.y), 2.dp.toPx(), StrokeCap.Round)
            drawLine(col, Offset(p.x, p.y - s), Offset(p.x, p.y + s), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

// ---------------------------------------------------------------- میکروفون و موج صدا
@Composable
fun MicArea(status: Status, clock: State<Float>, music: Boolean, onClick: () -> Unit) {
    val amp = if (music) 0.85f else when (status) {
        Status.OFF -> 0.06f
        Status.LISTENING -> 0.22f
        Status.AWAKE -> 0.7f
        Status.THINKING -> 0.4f
        Status.SPEAKING -> 0.95f
        else -> 0.1f
    }
    Box(Modifier.fillMaxWidth().height(130.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = clock.value
            val cx = size.width / 2f
            val cy = size.height / 2f
            for (side in intArrayOf(-1, 1)) for (i in 0 until 14) {
                val x = cx + side * (62.dp.toPx() + i * 11.dp.toPx())
                val fall = 1f - i / 16f
                val hgt = 6.dp.toPx() + size.height * 0.55f * amp * fall * (0.35f + 0.65f * abs(sin(t * 5f + i * 0.8f + (if (side > 0) 0f else 1.3f))))
                drawLine(Cyan.copy(alpha = 0.25f + 0.6f * fall), Offset(x, cy - hgt / 2f), Offset(x, cy + hgt / 2f), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        Box(
            Modifier.size(92.dp).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Cyan.copy(alpha = 0.35f), Color(0xFF0A2A6B).copy(alpha = 0.6f))), CircleShape)
                .border(2.dp, Cyan.copy(alpha = 0.9f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) { HoloIcon(IconKind.MIC, Color(0xFFEAFBFF), 40.dp) }
    }
}

// ---------------------------------------------------------------- نوار پخش موسیقی
@Composable
fun RoundIcon(kind: IconKind, size: Dp, tint: Color, glow: Boolean, onClick: () -> Unit, loading: Boolean = false) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.radialGradient(listOf(Cyan.copy(alpha = if (glow) 0.32f else 0.14f), Color(0xFF0A2A6B).copy(alpha = 0.5f))), CircleShape)
            .border(if (glow) 2.dp else 1.2.dp, Cyan.copy(alpha = if (glow) 0.95f else 0.6f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(30.dp), color = Cyan, strokeWidth = 2.dp)
        else HoloIcon(kind, tint, size * 0.45f)
    }
}

@Composable
fun PlayerBar(playing: Boolean, loading: Boolean, canDownload: Boolean, onPrev: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit, onDownload: () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val shape = RoundedCornerShape(40.dp)
        Row(
            Modifier.fillMaxWidth().height(96.dp).clip(shape)
                .background(Brush.horizontalGradient(listOf(Color(0xFF0A2A6B).copy(alpha = 0.45f), Cyan.copy(alpha = 0.10f), Color(0xFF0A2A6B).copy(alpha = 0.45f))), shape)
                .border(1.4.dp, Brush.horizontalGradient(listOf(Cyan.copy(alpha = 0.9f), Color(0xFF6A5CFF).copy(alpha = 0.7f), Cyan.copy(alpha = 0.9f))), shape)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            RoundIcon(IconKind.PREV, 56.dp, Cyan, false, onPrev)
            RoundIcon(if (playing) IconKind.PAUSE else IconKind.PLAY, 72.dp, Color(0xFFEAFBFF), true, onToggle, loading)
            RoundIcon(IconKind.NEXT, 56.dp, Cyan, false, onNext)
            if (canDownload) {
                Box(Modifier.width(1.5.dp).height(52.dp).background(Cyan.copy(alpha = 0.6f)))
                RoundIcon(IconKind.DOWNLOAD, 52.dp, Cyan, false, onDownload)
            }
        }
    }
}

// ---------------------------------------------------------------- صفحه اصلی
@Composable
fun HomeScreen(clock: State<Float>, onChat: () -> Unit, onSettings: () -> Unit, onReminders: () -> Unit, onGuide: () -> Unit, onProfile: () -> Unit) {
    val ctx = LocalContext.current
    val status by JarvisState.status.collectAsState()
    val log by JarvisState.log.collectAsState()
    val ttsOk by JarvisState.ttsOk.collectAsState()
    val voice by JarvisState.voice.collectAsState()
    val track by Music.current.collectAsState()
    val isPlaying by Music.playing.collectAsState()
    val loadingM by Music.loading.collectAsState()
    val musicMsg by Music.message.collectAsState()
    val musicMode = track != null
    val singing = musicMode && isPlaying
    var hint by remember { mutableStateOf("") }
    var pendingStart by remember { mutableStateOf(false) }
    var lastToggle by remember { mutableStateOf(0L) }
    var showAbout by remember { mutableStateOf(false) }
    LaunchedEffect(musicMsg) { if (musicMsg.isNotEmpty()) { hint = musicMsg; Music.message.value = "" } }
    LaunchedEffect(hint) { if (hint.isNotEmpty()) { delay(2200); hint = "" } }
    // اگر سرویس در واقع اجرا نیست ولی وضعیت قدیمی مانده، درست می‌شود
    LaunchedEffect(Unit) { if (!JarvisService.alive && JarvisState.status.value != Status.OFF) JarvisState.status.value = Status.OFF }
    val on = status != Status.OFF

    fun micOk() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun startSvc() {
        if (!Gate.isOpen()) { hint = "اینترنت لازم است"; Gate.check(ctx); return }
        try { ctx.startForegroundService(Intent(ctx, JarvisService::class.java)) }
        catch (e: Exception) { hint = "روشن شدن ممکن نشد: " + (e.message ?: "") }
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (pendingStart) {
            pendingStart = false
            if (micOk()) startSvc() else hint = "برای کار کردن دستیار، اجازه میکروفون لازم است"
        }
    }
    fun togglePower() {
        if (AntiTheft.isStolen(ctx)) { hint = "گوشی در حالت ضد سرقت است"; return }
        val now = System.currentTimeMillis()
        if (now - lastToggle < 900) return
        lastToggle = now
        if (JarvisState.status.value != Status.OFF) {
            ctx.stopService(Intent(ctx, JarvisService::class.java))
            JarvisState.status.value = Status.OFF
        } else if (!micOk()) {
            pendingStart = true
            perm.launch(PERMS_FIRST)
        } else startSvc()
    }
    fun talk() {
        if (AntiTheft.isStolen(ctx)) { hint = "گوشی در حالت ضد سرقت است"; return }
        val st = JarvisState.status.value
        if (st == Status.OFF) togglePower()
        else if (st == Status.SPEAKING) JarvisState.stopRequest = true
        else JarvisState.wakeRequest = true
    }

    if (showAbout) {
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
        AlertDialog(
            onDismissRequest = { showAbout = false },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("بستن") } },
            title = { Text("دستیار گوشی") },
            text = {
                Column {
                    Text("نسخه: " + ver)
                    Spacer(Modifier.height(10.dp))
                    Text("تماس با ما", color = Cyan)
                    Spacer(Modifier.height(4.dp))
                    Text(if (CONTACT.isBlank()) "راه تماس هنوز اضافه نشده است." else CONTACT)
                }
            }
        )
    }

    val bubble = when {
        hint.isNotEmpty() -> hint
        musicMode -> (if (loadingM) "در حال آماده‌سازی: " else "در حال پخش: ") + (track?.title ?: "") +
            (track?.artist?.takeIf { it.isNotBlank() }?.let { " - $it" } ?: "")
        status == Status.OFF -> "برای شروع، دکمه روشن را بزن"
        log.isBlank() -> "سلام! چطور کمک کنم؟"
        else -> log
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundBtn(IconKind.GEAR, 1f, onSettings)
            Text("دستیار", Modifier.weight(1f), color = Ink, fontSize = 24.sp, textAlign = TextAlign.Center)
            RoundBtn(IconKind.USER, 1f) { onProfile() }
        }
        Avatar(status, clock, singing, Modifier.weight(1f).fillMaxWidth()) { if (musicMode) Music.stop() else talk() }
        SpeechBubble(bubble, Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Text(
            (if (musicMode) "موسیقی فعال؛ برای دستور صوتی گوی را لمس کن" else if (status == Status.LISTENING && Cfg.tapMode(ctx)) "برای دستور، میکروفون را لمس کن" else statusText(status)) + (if (voice.isNotEmpty()) "  •  " + voice else ""),
            color = Color(0xFF7FA8C8), fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )
        if (ttsOk == false) {
            Text(
                "صدای فارسی روی گوشی نیست؛ برای راهنما ضربه بزن", color = Color(0xFFFFC857), fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().clickable {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/org.woheller69.ttsengine/")))
                }.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        if (musicMode) {
            PlayerBar(
                playing = isPlaying, loading = loadingM, canDownload = track?.downloadable == true,
                onPrev = { Music.prev() }, onToggle = { Music.toggle() }, onNext = { Music.next() },
                onDownload = { hint = Music.download(ctx) }
            )
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassTile(Modifier.weight(1f), true, "مکالمه", onChat) { HoloIcon(IconKind.CHAT, Cyan, 30.dp) }
            GlassTile(Modifier.weight(1f), false, "راهنما", onGuide) { HoloIcon(IconKind.HELP, Cyan, 30.dp) }
            GlassTile(Modifier.weight(1f), false, "یادآوری‌ها", onReminders) { HoloIcon(IconKind.BELL, Cyan, 30.dp) }
            GlassTile(Modifier.weight(1f), on, "", { togglePower() }) {
                HoloIcon(IconKind.POWER, if (on) Cyan else Color(0xFF7FA8C8), 34.dp)
            }
        }
        MicArea(status, clock, isPlaying) { if (musicMode) hint = "برای دستور صوتی، گوی را لمس کن تا موسیقی قطع شود" else talk() }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun ScreenFrame(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onBack, shape = RoundedCornerShape(14.dp)) { Text("بازگشت") }
            Text(title, Modifier.weight(1f), color = Ink, fontSize = 20.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.width(88.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

@Composable
fun RemindersScreen() {
    val ctx = LocalContext.current
    val list by Alarms.list.collectAsState()
    LaunchedEffect(Unit) { Alarms.load(ctx) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (list.isEmpty()) {
            Text(
                "هنوز یادآوری‌ای نداری. بگو: «گوشی، ساعت شش بعد از ظهر آلارم بزار»",
                color = Color(0xFF90A4AE), fontSize = 14.sp, modifier = Modifier.padding(16.dp)
            )
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list) { r ->
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF0E1A26), RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(String.format("%02d:%02d", r.hour, r.minute), color = Cyan, fontSize = 22.sp)
                        Text(if (r.label.isBlank()) "بدون عنوان" else r.label, color = Color.White, fontSize = 14.sp)
                    }
                    OutlinedButton(onClick = { Alarms.remove(ctx, r) }) { Text("حذف از فهرست", fontSize = 11.sp) }
                }
            }
        }
        Text(
            "آلارم‌ها در برنامه ساعت گوشی تنظیم می‌شوند. حذف از اینجا فقط از این فهرست برمی‌دارد.",
            color = Color(0xFF546E7A), fontSize = 11.sp, modifier = Modifier.padding(vertical = 10.dp)
        )
    }
}

@Composable
fun PriceBox(title: String, price: String, button: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF0E1A26), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp)
            Text(price, color = Color(0xFFFFC857), fontSize = 14.sp)
        }
        Button(onClick = onClick, enabled = enabled) { Text(button) }
    }
}

@Composable
fun ProfileScreen() {
    val ctx = LocalContext.current
    val ready by Billing.ready.collectAsState()
    val premium by Billing.premium.collectAsState()
    val prices by Billing.prices.collectAsState()
    val status by Billing.status.collectAsState()
    var pendingType by remember { mutableStateOf("subs") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        Billing.onResult(ctx, res.data, pendingType)
    }
    LaunchedEffect(Unit) { Billing.connect(ctx) }
    fun buy(sku: String, type: String) {
        pendingType = type
        Billing.startPurchase(ctx, sku, type) { sender -> launcher.launch(IntentSenderRequest.Builder(sender).build()) }
    }
    fun price(sku: String, fallback: String): String = prices[sku] ?: fallback
    val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
    val canBuy = ready && Billing.enforced

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        InfoCard {
            Text("دستیار گوشی", color = Color.White, fontSize = 16.sp)
            Text("نسخه: " + ver, color = Color(0xFFB8D4E8), fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text("تماس با ما", color = Cyan, fontSize = 14.sp)
            Text(if (CONTACT.isBlank()) "راه تماس هنوز اضافه نشده است." else CONTACT, color = Color(0xFFB8D4E8), fontSize = 13.sp)
        }
        InfoCard {
            Text("اشتراک", color = Color.White, fontSize = 16.sp)
            Text(
                if (!Billing.enforced) "پرداخت هنوز تنظیم نشده است؛ فعلاً همه بخش‌ها باز است."
                else if (premium) "اشتراک تو فعال است ✅"
                else "اشتراک فعال نیست",
                color = Color(0xFFFFC857), fontSize = 13.sp
            )
            Text("با اشتراک: اخبار و قیمت‌ها، پاسخ از اینترنت و پخش موسیقی.", color = Color(0xFFB8D4E8), fontSize = 12.sp)
        }
        PriceBox("اشتراک یک‌ماهه", price(Billing.SKU_SUB_1M, "۶۰ هزار تومان"), "خرید", canBuy) { buy(Billing.SKU_SUB_1M, "subs") }
        PriceBox("اشتراک سه‌ماهه", price(Billing.SKU_SUB_3M, "۱۴۰ هزار تومان"), "خرید", canBuy) { buy(Billing.SKU_SUB_3M, "subs") }
        InfoCard {
            Text("حمایت از توسعه‌دهندگان این نرم‌افزار", color = Color.White, fontSize = 16.sp)
            Text("حمایت مالی اختیاری است و ویژگی اضافه‌ای باز نمی‌کند. ممنون که پشتیبان این کار هستی.", color = Color(0xFFB8D4E8), fontSize = 12.sp)
        }
        PriceBox("حمایت صدهزارتومانی", price(Billing.SKU_D1, "۱۰۰ هزار تومان"), "حمایت", canBuy) { buy(Billing.SKU_D1, "inapp") }
        PriceBox("حمایت پانصدهزارتومانی", price(Billing.SKU_D2, "۵۰۰ هزار تومان"), "حمایت", canBuy) { buy(Billing.SKU_D2, "inapp") }
        PriceBox("حمایت یک‌میلیون‌تومانی", price(Billing.SKU_D3, "یک میلیون تومان"), "حمایت", canBuy) { buy(Billing.SKU_D3, "inapp") }
        if (status.isNotEmpty()) Text(status, color = Color(0xFFFFC857), fontSize = 13.sp)
        Text("پرداخت‌ها از طریق برنامه مایکت انجام می‌شود؛ مایکت باید روی گوشی نصب و وارد حساب باشد.", color = Color(0xFF546E7A), fontSize = 11.sp)
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun GuideScreen() {
    var open by remember { mutableStateOf(-1) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "روی هر بخش بزن تا توضیح کامل را ببینی. می‌توانی هم بگویی «آموزش تماس گرفتن» تا دستیار برایت بخواند.",
                color = Color(0xFF90A4AE), fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)
            )
        }
        itemsIndexed(Guide.topics) { i, t ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF0E1A26))
                    .clickable { open = if (open == i) -1 else i }.padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(if (open == i) "▲" else "▼", color = Cyan)
                }
                if (open == i) {
                    Spacer(Modifier.height(8.dp))
                    Text(t.body, color = Color(0xFFB8D4E8), fontSize = 13.sp)
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
fun PermItem(title: String, why: String, ok: Boolean, action: String, onFix: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF0E1A26), RoundedCornerShape(14.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (ok) "✅ " else "⬜ ") + title, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (!ok) OutlinedButton(onClick = onFix, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) { Text(action, fontSize = 11.sp) }
        }
        Spacer(Modifier.height(4.dp))
        Text(why, color = Color(0xFFB8D4E8), fontSize = 12.sp)
    }
}

@Composable
fun PermissionsScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1500); tick++ } }
    val unusedTick = tick
    val rp = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun ask(vararg p: String) { rp.launch(arrayOf(*p)) }
    fun open(i: Intent) { try { ctx.startActivity(i) } catch (e: Exception) { } }
    val pkg = Uri.parse("package:" + ctx.packageName)
    val nm = ctx.getSystemService(NotificationManager::class.java)
    val pm = ctx.getSystemService(PowerManager::class.java)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "هیچ مجوزی اجباری نیست. هر مجوز را فقط وقتی لازم داری بده؛ بدون هر کدام فقط همان ویژگی کار نمی‌کند.",
            color = Color(0xFF90A4AE), fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp)
        )
        PermItem("میکروفون", "برای شنیدن کلمه «گوشی» و دستورهای صوتی. صدا فقط روی همین گوشی پردازش می‌شود.",
            has(Manifest.permission.RECORD_AUDIO), "اجازه") { ask(Manifest.permission.RECORD_AUDIO) }
        PermItem("اعلان‌ها", "برای نمایش اعلان فعال بودن دستیار (اندروید آن را برای کار در پس‌زمینه لازم می‌داند).",
            has(Manifest.permission.POST_NOTIFICATIONS), "اجازه") { ask(Manifest.permission.POST_NOTIFICATIONS) }
        PermItem("مخاطبین", "برای پیدا کردن اسمی که می‌گویی (مثلاً علی) هنگام تماس و پیام. مخاطبین جایی فرستاده نمی‌شوند.",
            has(Manifest.permission.READ_CONTACTS), "اجازه") { ask(Manifest.permission.READ_CONTACTS) }
        PermItem("تماس تلفنی", "برای شماره‌گیری وقتی می‌گویی به فلانی زنگ بزن؛ قبل از تماس از تو تأیید می‌گیرم.",
            has(Manifest.permission.CALL_PHONE), "اجازه") { ask(Manifest.permission.CALL_PHONE) }
        PermItem("وضعیت تلفن", "برای تشخیص دو سیم کارت و پرسیدن اینکه با کدام تماس یا پیامک بفرستم.",
            has(Manifest.permission.READ_PHONE_STATE), "اجازه") { ask(Manifest.permission.READ_PHONE_STATE) }
        PermItem("پیامک", "برای فرستادن پیامک با دستور تو، و برای دریافت کد در بخش ضد سرقت.",
            has(Manifest.permission.SEND_SMS) && has(Manifest.permission.RECEIVE_SMS), "اجازه") {
            ask(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)
        }
        PermItem("بلوتوث (خواندن وضعیت)", "برای اینکه بدانم بلوتوث الان روشن است یا خاموش.",
            if (android.os.Build.VERSION.SDK_INT >= 31) has(Manifest.permission.BLUETOOTH_CONNECT) else true, "اجازه") {
            ask(Manifest.permission.BLUETOOTH_CONNECT)
        }
        PermItem("موقعیت مکانی", "فقط برای بخش ضد سرقت و فقط وقتی خودت آن را فعال کرده‌ای.",
            has(Manifest.permission.ACCESS_FINE_LOCATION), "اجازه") {
            ask(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        PermItem("موقعیت در پس‌زمینه", "تا وقتی گوشی دزدیده شده، موقعیتش با برنامه بسته هم فرستاده شود. گزینه همیشه مجاز را انتخاب کن.",
            AntiTheft.hasBackgroundLocation(ctx), "اجازه") { ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        PermItem("نمایش روی برنامه‌ها", "برای باز کردن برنامه‌ها، تماس و موسیقی وقتی دستیار در پس‌زمینه است.",
            Settings.canDrawOverlays(ctx), "فعال‌سازی") { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        PermItem("خواندن صفحه (دسترسی‌پذیری)", "برای خواندن متن صفحه، زدن دکمه ارسال پیام‌رسان‌ها و روشن و خاموش کردن وای‌فای و بلوتوث. فقط با دستور تو استفاده می‌شود.",
            ScreenReaderService.instance != null, "فعال‌سازی") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        PermItem("مدیر دستگاه", "فقط برای قفل کردن صفحه در بخش ضد سرقت.",
            AntiTheft.adminActive(ctx), "فعال‌سازی") {
            open(Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(ctx, AdminReceiver::class.java)))
        }
        PermItem("مزاحم نشوید", "برای فعال کردن حالت کاملاً بی‌صدا با دستور.",
            nm.isNotificationPolicyAccessGranted, "فعال‌سازی") { open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        PermItem("زنگ دقیق", "برای ارسال به‌موقع موقعیت در ضد سرقت.",
            AntiTheft.canExactAlarm(ctx), "فعال‌سازی") { open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)) }
        PermItem("بدون محدودیت باتری", "تا اندروید دستیار را در پس‌زمینه نبندد.",
            pm.isIgnoringBatteryOptimizations(ctx.packageName), "فعال‌سازی") {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
        }
        PermItem("شروع خودکار (شیائومی)", "در گوشی‌های شیائومی برای ادامه کار در پس‌زمینه لازم است.", false, "باز کردن") {
            try {
                ctx.startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")))
            } catch (e: Exception) { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF0E1A26), RoundedCornerShape(14.dp)).padding(12.dp), content = content)
}

@Composable
fun StatusRow(label: String, ok: Boolean, action: String, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((if (ok) "✅ " else "⬜ ") + label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (!ok) OutlinedButton(onClick = onFix, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text(action, fontSize = 11.sp) }
    }
}

@Composable
fun AntiTheftScreen() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1500); tick++ } }
    val unusedTick = tick
    var enabled by remember { mutableStateOf(AntiTheft.isEnabled(ctx)) }
    var trig by remember { mutableStateOf(AntiTheft.triggerNumber(ctx)) }
    var rep by remember { mutableStateOf(AntiTheft.reportNumber(ctx)) }
    var codeIn by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var pickFor by remember { mutableStateOf(0) }
    val stolen = AntiTheft.isStolen(ctx)
    val admin = AntiTheft.adminActive(ctx)
    val sms = AntiTheft.hasSms(ctx)
    val loc = AntiTheft.hasLocation(ctx)
    val bg = AntiTheft.hasBackgroundLocation(ctx)
    val exact = AntiTheft.canExactAlarm(ctx)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = res.data?.data
        if (res.resultCode == Activity.RESULT_OK && uri != null) {
            val num = try {
                ctx.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            } catch (e: Exception) { null }
            if (num != null) {
                if (pickFor == 1) { trig = num; AntiTheft.setTriggerNumber(ctx, num) }
                else { rep = num; AntiTheft.setReportNumber(ctx, num) }
            }
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    fun pick(which: Int) {
        pickFor = which
        picker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        InfoCard {
            Text("چطور کار می‌کند", color = Cyan, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "وقتی از «شماره فرستنده» پیامکی شامل کد هشت‌رقمی زیر برسد، گوشی قفل می‌شود، دستیار تلاش می‌کند موقعیت مکانی و اینترنت را روشن کند " +
                    "و تقریباً هر ۵ دقیقه موقعیت را با پیامک برای «شماره دریافت موقعیت» می‌فرستد. در این حالت دستیار هیچ دستوری را اجرا نمی‌کند. " +
                    "برای پایان، همان شخص پیامکِ «پیدا شد» را همراه کد می‌فرستد. برای گوشی حتماً رمز یا الگوی قفل بگذار.",
                color = Color(0xFFB8D4E8), fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(10.dp))
        InfoCard {
            Text("کد هشت‌رقمی این گوشی (همیشگی)", color = Color.White, fontSize = 13.sp)
            Text(AntiTheft.deviceCode(ctx), color = Color(0xFFFFC857), fontSize = 30.sp, letterSpacing = 4.sp)
            Text("این کد را جایی امن یادداشت کن و به شخص مورد اعتماد بده.", color = Color(0xFF90A4AE), fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        InfoCard {
            Text("شماره‌ها", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = trig, onValueChange = { trig = it; AntiTheft.setTriggerNumber(ctx, it) }, singleLine = true, readOnly = enabled,
                label = { Text("شماره فرستنده کد (مخاطب اول)", fontSize = 12.sp) }, modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(onClick = { pick(1) }, enabled = !enabled) { Text("انتخاب از مخاطبین", fontSize = 11.sp) }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = rep, onValueChange = { rep = it; AntiTheft.setReportNumber(ctx, it) }, singleLine = true, readOnly = enabled,
                label = { Text("شماره دریافت موقعیت (مخاطب دوم)", fontSize = 12.sp) }, modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(onClick = { pick(2) }, enabled = !enabled) { Text("انتخاب از مخاطبین", fontSize = 11.sp) }
            if (Telephony.simCount(ctx) >= 2) {
                Spacer(Modifier.height(8.dp))
                Text("ارسال پیامک موقعیت با", color = Color.White, fontSize = 12.sp)
                var simSel by remember { mutableStateOf(Cfg.atSim(ctx)) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TabBtn("پیش‌فرض", simSel == 0, Modifier.weight(1f)) { simSel = 0; Cfg.setAtSim(ctx, 0) }
                    TabBtn("سیم ۱", simSel == 1, Modifier.weight(1f)) { simSel = 1; Cfg.setAtSim(ctx, 1) }
                    TabBtn("سیم ۲", simSel == 2, Modifier.weight(1f)) { simSel = 2; Cfg.setAtSim(ctx, 2) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        InfoCard {
            Text("مجوزهای لازم (یک بار)", color = Color.White, fontSize = 13.sp)
            StatusRow("مدیر دستگاه (برای قفل کردن)", admin, "فعال‌سازی") {
                ctx.startActivity(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(ctx, AdminReceiver::class.java))
                        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "برای قفل کردن گوشی هنگام سرقت لازم است")
                )
            }
            StatusRow("دریافت و ارسال پیامک", sms, "اجازه") {
                permLauncher.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS))
            }
            StatusRow("موقعیت مکانی", loc, "اجازه") {
                permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            StatusRow("موقعیت در پس‌زمینه (گزینه همیشه مجاز)", bg, "اجازه") {
                if (!loc) msg = "اول اجازه موقعیت مکانی را بده"
                else permLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
            StatusRow("زنگ دقیق (برای ارسال هر ۵ دقیقه)", exact, "اجازه") {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
            }
        }
        Spacer(Modifier.height(10.dp))
        InfoCard {
            if (stolen) {
                Text("گوشی در حالت سرقت است و ردیابی فعال است.", color = Color(0xFFFF6B6B), fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = codeIn, onValueChange = { codeIn = it }, singleLine = true,
                    label = { Text("کد هشت‌رقمی", fontSize = 12.sp) }, modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = {
                    msg = if (AntiTheft.foundWithCode(ctx, codeIn)) "ردیابی متوقف شد" else "کد اشتباه است"
                }) { Text("پیدا شد (پایان ردیابی)") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("فعال‌سازی ضد سرقت", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { want ->
                        if (want) {
                            val problems = listOfNotNull(
                                if (trig.isBlank()) "شماره فرستنده کد را وارد کن" else null,
                                if (rep.isBlank()) "شماره دریافت موقعیت را وارد کن" else null,
                                if (!admin) "دسترسی مدیر دستگاه را فعال کن" else null,
                                if (!sms) "اجازه پیامک را بده" else null,
                                if (!loc) "اجازه موقعیت مکانی را بده" else null
                            )
                            if (problems.isEmpty()) { enabled = true; AntiTheft.setEnabled(ctx, true); msg = "ضد سرقت فعال شد" }
                            else msg = problems.joinToString("، ")
                        } else {
                            if (Fa.norm(codeIn).trim() == AntiTheft.deviceCode(ctx)) {
                                enabled = false; AntiTheft.setEnabled(ctx, false); msg = "ضد سرقت خاموش شد"
                            } else msg = "برای خاموش کردن، کد هشت‌رقمی را در کادر پایین وارد کن"
                        }
                    })
                }
                if (enabled) {
                    OutlinedTextField(
                        value = codeIn, onValueChange = { codeIn = it }, singleLine = true,
                        label = { Text("کد هشت‌رقمی (فقط برای خاموش کردن)", fontSize = 12.sp) }, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (msg.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(msg, color = Color(0xFFFFC857), fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        InfoCard {
            Text(
                "روشن شدن خودکار موقعیت مکانی بدون مجوز ویژه همیشه ممکن نیست؛ در آن صورت پیامک «نتوانستم موقعیت مکانی را روشن کنم» می‌آید. " +
                    "برای روشن شدن خودکار، یک بار این دستور را با adb اجرا کن: adb shell pm grant ir.jarvis.assistant android.permission.WRITE_SECURE_SETTINGS",
                color = Color(0xFF90A4AE), fontSize = 11.sp
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun LockScreen(state: GateState, onRetry: () -> Unit) {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(28.dp),
        Arrangement.Center, Alignment.CenterHorizontally
    ) {
        if (state == GateState.CHECKING) {
            CircularProgressIndicator(color = Cyan)
            Spacer(Modifier.height(16.dp))
            Text("در حال بررسی…", color = Ink, fontSize = 16.sp)
        } else {
            Text("برای استفاده از دستیار، اینترنت باید روشن باشد", color = Ink, fontSize = 18.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("تلاش دوباره") }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = {
                try { ctx.startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
                catch (e: Exception) { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
            }, modifier = Modifier.fillMaxWidth()) { Text("باز کردن تنظیمات اینترنت") }
        }
    }
}

@Composable
fun Root() {
    var screen by remember { mutableStateOf(0) }
    BackHandler(enabled = screen != 0) { screen = 0 }
    val clock = rememberClock()
    val ctx = LocalContext.current
    val gate by Gate.state.collectAsState()
    LaunchedEffect(Unit) { SpeakerHolder.get(ctx); Gate.check(ctx) }
    LaunchedEffect(gate) {
        if (gate == GateState.OK) {
            Billing.connect(ctx)
            while (true) { delay(30 * 60_000L); Billing.connect(ctx) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        HoloBackground(clock)
        if (gate != GateState.OK) {
            LockScreen(gate) { Gate.check(ctx) }
        } else when (screen) {
            0 -> HomeScreen(clock, { screen = 1 }, { screen = 2 }, { screen = 3 }, { screen = 5 }, { screen = 7 })
            1 -> ScreenFrame("مکالمه", { screen = 0 }) { ChatTab() }
            3 -> ScreenFrame("یادآوری‌ها", { screen = 0 }) { RemindersScreen() }
            4 -> ScreenFrame("ضد سرقت", { screen = 2 }) { AntiTheftScreen() }
            7 -> ScreenFrame("پروفایل و حمایت", { screen = 0 }) { ProfileScreen() }
            5 -> ScreenFrame("راهنمای دستیار", { screen = 0 }) { GuideScreen() }
            6 -> ScreenFrame("مجوزها", { screen = 2 }) { PermissionsScreen() }
            else -> ScreenFrame("تنظیمات", { screen = 0 }) { SettingsTab({ screen = 4 }, { screen = 6 }) }
        }
    }
}

@Composable
fun SettingsTab(onAntiTheft: () -> Unit, onPermissions: () -> Unit) {
    val ctx = LocalContext.current
    var female by remember { mutableStateOf(AppPrefs.female(ctx)) }
    val femaleOk by JarvisState.femaleOk.collectAsState()
    var eco by remember { mutableStateOf(AppPrefs.eco(ctx)) }
    var focus by remember { mutableStateOf(AppPrefs.focus(ctx)) }
    var aiOnline by remember { mutableStateOf(Cfg.aiOnline(ctx)) }
    var aiKey by remember { mutableStateOf(Cfg.aiKey(ctx)) }
    var aiModel by remember { mutableStateOf(Cfg.aiModel(ctx)) }
    var showWarn by remember { mutableStateOf(false) }
    var tap by remember { mutableStateOf(Cfg.tapMode(ctx)) }
    var single by remember { mutableStateOf(Cfg.single(ctx)) }
    var wifiOnly by remember { mutableStateOf(Cfg.wifiOnly(ctx)) }
    var limit by remember { mutableStateOf(Cfg.limitMb(ctx).let { if (it > 0) it.toString() else "" }) }
    val sample = "سلام، من دستیار گوشی هستم. این صدای من است."

    if (showWarn) {
        AlertDialog(
            onDismissRequest = { showWarn = false },
            title = { Text("هوش آنلاین") },
            text = {
                Text(
                    "با فعال کردن این گزینه، متن حرف‌هایت (فقط وقتی سؤال می‌پرسی) برای سرور شرکت Anthropic فرستاده می‌شود. " +
                        "کلید API را خودت از حساب خودت می‌گیری و رمزنگاری‌شده فقط روی همین گوشی می‌ماند. " +
                        "ممکن است دسترسی به این سرویس در برخی کشورها ممکن نباشد. ادامه می‌دهی؟"
                )
            },
            confirmButton = { TextButton(onClick = { aiOnline = true; Cfg.setAiOnline(ctx, true); showWarn = false }) { Text("موافقم") } },
            dismissButton = { TextButton(onClick = { showWarn = false }) { Text("انصراف") } }
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAntiTheft, modifier = Modifier.weight(1f)) { Text("🛡 ضد سرقت") }
            Button(onClick = onPermissions, modifier = Modifier.weight(1f)) { Text("🔐 مجوزها") }
        }
        Spacer(Modifier.height(12.dp))

        InfoCard {
            Text("صدای دستیار", color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabBtn("صدای مرد", !female, Modifier.weight(1f)) { female = false; AppPrefs.setFemale(ctx, false); JarvisState.sayRequest = sample }
                TabBtn("صدای زن", female, Modifier.weight(1f)) { female = true; AppPrefs.setFemale(ctx, true); JarvisState.sayRequest = sample }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (femaleOk == false) "صدای زن در این نسخه ساخته نشد؛ فعلاً با صدای مرد حرف می‌زند."
                else "با انتخاب هر صدا یک نمونه پخش می‌شود (دستیار باید فعال باشد).",
                color = Color(0xFF90A4AE), fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(12.dp))

        InfoCard {
            Text("هوش دستیار", color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabBtn("آفلاین (پیش‌فرض)", !aiOnline, Modifier.weight(1f)) { aiOnline = false; Cfg.setAiOnline(ctx, false) }
                TabBtn("آنلاین (Claude)", aiOnline, Modifier.weight(1f)) { if (!aiOnline) showWarn = true }
            }
            Spacer(Modifier.height(6.dp))
            if (aiOnline) {
                OutlinedTextField(
                    value = aiKey, onValueChange = { aiKey = it; Cfg.setAiKey(ctx, it) }, singleLine = true,
                    label = { Text("کلید API", fontSize = 12.sp) }, visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = aiModel, onValueChange = { aiModel = it; Cfg.setAiModel(ctx, it) }, singleLine = true,
                    label = { Text("نام مدل", fontSize = 12.sp) }, modifier = Modifier.fillMaxWidth()
                )
                Text("جواب سؤال‌ها و دستورهای نامشخص با هوش Claude داده می‌شود.", color = Color(0xFF90A4AE), fontSize = 12.sp)
            } else {
                Text("در حالت آفلاین، دستیار دستورها را خودش می‌فهمد و برای سؤال‌ها در اینترنت جستجو می‌کند.", color = Color(0xFF90A4AE), fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))

        InfoCard {
            Text("حالت میکروفون", color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabBtn("همیشه گوش بده", !tap, Modifier.weight(1f)) { tap = false; Cfg.setTapMode(ctx, false) }
                TabBtn("فقط با لمس", tap, Modifier.weight(1f)) { tap = true; Cfg.setTapMode(ctx, true) }
            }
            Text("در حالت «فقط با لمس» میکروفون بسته است و فقط بعد از لمس گوی یا دکمه میکروفون چند ثانیه باز می‌شود.", color = Color(0xFF90A4AE), fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("هر بار «گوشی» فقط یک دستور", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = single, onCheckedChange = { single = it; Cfg.setSingle(ctx, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("حالت کم‌مصرف (تشخیص سبک «گوشی»)", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = eco, onCheckedChange = { eco = it; AppPrefs.setEco(ctx, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("تمرکز روی صدای نزدیک", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = focus, onCheckedChange = { focus = it; AppPrefs.setFocus(ctx, it) })
            }
            Text("برای اعمال این تنظیم‌ها، دستیار را خاموش و دوباره روشن کن.", color = Color(0xFF90A4AE), fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))

        InfoCard {
            Text("مصرف اینترنت", color = Color.White, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("فقط با وای‌فای", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it; Cfg.setWifiOnly(ctx, it) })
            }
            OutlinedTextField(
                value = limit, onValueChange = { v -> limit = v.filter { it.isDigit() }.take(5); Cfg.setLimitMb(ctx, limit.toIntOrNull() ?: 0) },
                singleLine = true, label = { Text("سقف مصرف روزانه (مگابایت، خالی = نامحدود)", fontSize = 12.sp) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "مصرف امروز: " + (DataUsage.usedBytes(ctx) / 1_000_000) + " مگابایت (پخش آنلاین موسیقی شمرده نمی‌شود)",
                color = Color(0xFF90A4AE), fontSize = 12.sp
            )
        }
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
