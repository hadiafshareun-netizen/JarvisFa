package ir.jarvis.assistant

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

class PiperVoice(ctx: Context) : LocalVoice {
    private val tts: OfflineTts

    init {
        val dir = File(ctx.filesDir, "piper")
        val ok = File(dir, ".done")
        if (!ok.exists()) {
            dir.deleteRecursively(); dir.mkdirs()
            copy(ctx, "piper", dir)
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
        tts = OfflineTts(null, cfg)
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

    override fun synth(text: String): LocalVoice.Audio? = try {
        val a = tts.generate(text, 0, 1.0f)
        LocalVoice.Audio(a.samples, a.sampleRate)
    } catch (e: Throwable) { null }
}
