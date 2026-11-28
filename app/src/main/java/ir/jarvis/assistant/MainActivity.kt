package ir.jarvis.assistant

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = darkColorScheme()) { Home() }
            }
        }
    }
}

private fun statusText(s: Status) = when (s) {
    Status.OFF -> "خاموش"; Status.LOADING -> "در حال بارگذاری مدل..."
    Status.LISTENING -> "گوش می‌دهم… بگو «جارویس»"; Status.AWAKE -> "بفرمایید"
    Status.SPEAKING -> "در حال صحبت"; Status.ERROR -> "خطا"
}

@Composable
fun Home() {
    val ctx = LocalContext.current
    val status by JarvisState.status.collectAsState()
    val log by JarvisState.log.collectAsState()
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val color = when (status) {
        Status.AWAKE -> Color(0xFFFFB300); Status.SPEAKING -> Color(0xFF69F0AE)
        Status.ERROR -> Color(0xFFFF5252); Status.OFF -> Color(0xFF546E7A); else -> Color(0xFF00E5FF)
    }
    val t = rememberInfiniteTransition(label = "o")
    val pulse by t.animateFloat(0.92f, 1.08f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "s")

    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF02060C), Color(0xFF0A1622))))
            .padding(24.dp).statusBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))
        Text("J.A.R.V.I.S", fontSize = 28.sp, color = color, letterSpacing = 6.sp)
        Spacer(Modifier.height(40.dp))
        Canvas(Modifier.size(260.dp)) {
            val c = center; val r = size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .9f), color.copy(alpha = .05f)), c, r * pulse), r * .6f * pulse, c)
            drawCircle(color, r * .62f * pulse, c, style = Stroke(3f))
            for (i in 0 until 3) {
                val rr = r * (.75f + i * .12f)
                drawArc(color.copy(alpha = .8f - i * .2f), spin * (if (i % 2 == 0) 1 else -1) + i * 40, 90f, false,
                    Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(4f))
            }
        }
        Spacer(Modifier.height(32.dp))
        Text(statusText(status), color = Color.White, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))
        Text(log, color = Color(0xFF90A4AE), fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 4)
        Spacer(Modifier.weight(1f))

        val on = status != Status.OFF
        Button(
            onClick = {
                perm.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                val i = Intent(ctx, JarvisService::class.java)
                if (on) ctx.stopService(i) else ctx.startForegroundService(i)
            },
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.Black)
        ) { Text(if (on) "خاموش کردن" else "فعال کردن", fontSize = 18.sp) }

        Spacer(Modifier.height(12.dp))
        Text("تنظیمات لازم (یک بار)", color = Color(0xFF78909C), fontSize = 12.sp)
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
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun RowScope.SmallBtn(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.weight(1f), contentPadding = PaddingValues(4.dp), shape = RoundedCornerShape(12.dp)) {
        Text(text, fontSize = 11.sp, textAlign = TextAlign.Center)
    }
}
