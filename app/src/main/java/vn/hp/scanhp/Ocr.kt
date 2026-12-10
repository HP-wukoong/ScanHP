package vn.hp.scanhp

import android.content.Context
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/** Nhận dạng chữ tiếng Việt chạy hoàn toàn trên máy (Tesseract LSTM). */
object Ocr {
    fun available(ctx: Context): Boolean = try {
        ctx.assets.list("tessdata")?.contains("vie.traineddata") == true
    } catch (e: Exception) {
        false
    }

    private fun dataRoot(ctx: Context): File {
        val root = File(ctx.filesDir, "tess")
        val td = File(root, "tessdata").apply { mkdirs() }
        val f = File(td, "vie.traineddata")
        if (!f.exists() || f.length() < 1000) {
            val tmp = File(f.path + ".tmp")
            ctx.assets.open("tessdata/vie.traineddata").use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            tmp.renameTo(f)
        }
        return root
    }

    /** Nhận dạng lần lượt từng ảnh. onProgress(đã xong, tổng) gọi từ luồng nền. */
    fun run(ctx: Context, files: List<File>, onProgress: (Int, Int) -> Unit): List<String> {
        val api = TessBaseAPI()
        try {
            if (!api.init(dataRoot(ctx).path, "vie")) throw IllegalStateException("Không khởi tạo được bộ nhận dạng chữ")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            val out = ArrayList<String>()
            for ((i, f) in files.withIndex()) {
                onProgress(i, files.size)
                val b = Img.decodeSampled(f, 2600)
                if (b == null) {
                    out.add("")
                } else {
                    api.setImage(b)
                    out.add((api.getUTF8Text() ?: "").trim())
                    b.recycle()
                }
            }
            onProgress(files.size, files.size)
            return out
        } finally {
            api.recycle()
        }
    }
}
