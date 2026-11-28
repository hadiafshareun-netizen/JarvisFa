package ir.jarvis.assistant

import android.content.Context
import java.io.File

object ModelLoader {
    /** مدل از assets/model-fa به حافظه داخلی برنامه کپی می‌شود (فقط بار اول). */
    fun prepare(ctx: Context): File {
        val dst = File(ctx.filesDir, "model-fa")
        val ok = File(dst, ".done")
        if (ok.exists()) return dst
        dst.deleteRecursively(); dst.mkdirs()
        copy(ctx, "model-fa", dst)
        ok.writeText("1")
        return dst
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
}
