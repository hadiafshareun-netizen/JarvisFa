package ir.jarvis.assistant

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/** صدای مرد از assets/piper و صدای زن (اختیاری) از assets/piper_f بارگذاری می‌شود. */
class PiperVoice(ctx: Context) : LocalVoice {
    private val male: OfflineTts = load(ctx, "piper") ?: throw IllegalStateException("male voice missing")
    private val fem: OfflineTts? = try { load(ctx, "piper_f") } catch (e: Throwable) { null }

    override val hasFemale: Boolean get() = fem != null

    private fun load(ctx: Context, asset: String): OfflineTts? {
        if ((ctx.assets.list(asset) ?: emptyArray()).isEmpty()) return null
        val dir = File(ctx.filesDir, asset)
        val ok = File(dir, ".done")
        if (!ok.exists()) {
            dir.deleteRecursively(); dir.mkdirs()
            copy(ctx, asset, dir)
            ok.writeText("1")
        }
        val sub = dir.listFiles()!!.first { it.isDirectory }
        val onnx = sub.listFiles()!!.first { it.name.endsWith(".onnx") }
        val cfg = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = onnx.absolutePath,
                    tokens = File(sub, "tokens.txt").absolutePath,
                    dataDir = File(sub, "espeak-ng-data").absolutePath
                ),
                numThreads = 4
            )
        )
        return OfflineTts(null, cfg)
    }

    private fun copy(ctx: Context, path: String, out: File) {
        val list = ctx.assets.list(path) ?: return
        if (list.isEmpty()) {
            ctx.assets.open(path).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        } else {
            out.mkdirs()
            list.forEach { copy(ctx, "$path/$it", File(out, it)) }
        }
    }

    override fun synth(text: String, female: Boolean): LocalVoice.Audio? = try {
        val e = if (female && fem != null) fem else male
        val a = e.generate(text, 0, 1.0f)
        LocalVoice.Audio(a.samples, a.sampleRate)
    } catch (t: Throwable) { null }
}
