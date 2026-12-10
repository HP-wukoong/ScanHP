package vn.hp.scanhp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import kotlin.math.max

object PdfTools {
    fun isPdf(ctx: Context, uri: Uri): Boolean {
        val t = ctx.contentResolver.getType(uri) ?: ""
        return t == "application/pdf" || nameOf(ctx, uri).lowercase().endsWith(".pdf")
    }

    fun nameOf(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0) ?: "file"
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "file"
    }

    fun baseName(n: String): String = n.substringBeforeLast('.', n)

    fun copyUri(ctx: Context, uri: Uri, dst: File): Boolean = try {
        ctx.contentResolver.openInputStream(uri)?.use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
        dst.exists() && dst.length() > 0
    } catch (e: Exception) {
        false
    }

    fun workDir(ctx: Context): File = File(ctx.cacheDir, "work").apply { mkdirs() }

    /** PDF → file tạm; ảnh → PDF 1 trang. Trả về null nếu đọc lỗi. */
    fun toTempPdf(ctx: Context, uri: Uri): File? {
        val out = File(workDir(ctx), "src_${System.nanoTime()}.pdf")
        if (isPdf(ctx, uri)) return if (copyUri(ctx, uri, out)) out else null
        val raw = Img.newRaw(ctx)
        if (!Img.importTo(ctx, uri, raw, 2480)) return null
        val b = BitmapFactory.decodeFile(raw.path) ?: return null
        val jpg = Img.jpegBytes(b, 88)
        val pi = Exporter.layout(b.width, b.height, Prefs.pageSize, jpg)
        b.recycle(); raw.delete()
        JpegPdf.write(out, 1) { pi }
        return out
    }

    fun merge(files: List<File>, out: File) {
        val m = PDFMergerUtility()
        for (f in files) m.addSource(f)
        m.setDestinationFileName(out.path)
        m.mergeDocuments(MemoryUsageSetting.setupMixed(32L * 1024 * 1024))
    }

    fun pageCount(src: File): Int {
        val d = PDDocument.load(src)
        try { return d.numberOfPages } finally { d.close() }
    }

    /** "1-3,5,8-" → chỉ số trang 0-based, giữ thứ tự, bỏ trang ngoài phạm vi. */
    fun parseRanges(spec: String, total: Int): List<Int> {
        val res = ArrayList<Int>()
        for (part in spec.split(',', ';', ' ')) {
            val t = part.trim()
            if (t.isEmpty()) continue
            val ab = t.split('-')
            val a = ab[0].trim().toIntOrNull() ?: (if (t.startsWith("-")) 1 else continue)
            val b = if (ab.size > 1) (ab[1].trim().toIntOrNull() ?: total) else a
            for (p in a..b) if (p in 1..total) res.add(p - 1)
        }
        return res
    }

    fun extract(src: File, idx: List<Int>, out: File) {
        val s = PDDocument.load(src)
        try {
            val d = PDDocument()
            try {
                for (i in idx) d.importPage(s.getPage(i))
                d.save(out)
            } finally {
                d.close()
            }
        } finally {
            s.close()
        }
    }

    /** Vẽ từng trang PDF ra ảnh. each(chỉ số, ảnh, rộng pt, cao pt, tổng). Người gọi tự recycle ảnh. */
    fun renderPages(src: File, maxSide: Int, each: (Int, Bitmap, Float, Float, Int) -> Unit) {
        val fd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(fd)
        try {
            val n = r.pageCount
            for (i in 0 until n) {
                val pg = r.openPage(i)
                try {
                    val s = maxSide.toFloat() / max(pg.width, pg.height)
                    val w = max(1, (pg.width * s).toInt()); val h = max(1, (pg.height * s).toInt())
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    each(i, bmp, pg.width.toFloat(), pg.height.toFloat(), n)
                } finally {
                    pg.close()
                }
            }
        } finally {
            r.close()
            fd.close()
        }
    }

    fun toImages(ctx: Context, src: File, base: String, onProgress: (Int, Int) -> Unit): List<File> {
        val dir = File(Exporter.exportDir(ctx), "pdfimg_${System.nanoTime()}").apply { mkdirs() }
        val out = ArrayList<File>()
        renderPages(src, 2480) { i, b, _, _, n ->
            onProgress(i, n)
            val f = File(dir, if (n == 1) "$base.jpg" else "$base - ${i + 1}.jpg")
            Img.save(b, f, 90)
            b.recycle()
            out.add(f)
        }
        return out
    }

    /** Nén: vẽ lại từng trang thành ảnh JPEG rồi ghép lại (mất phần chữ chọn được, đổi lại nhẹ file). */
    fun compress(src: File, out: File, quality: Int, onProgress: (Int, Int) -> Unit) {
        val q = Exporter.QUALITIES[quality.coerceIn(0, Exporter.QUALITIES.size - 1)]
        val tmpDir = File(out.parentFile, "cmp_${System.nanoTime()}").apply { mkdirs() }
        val files = ArrayList<File>()
        val dims = ArrayList<FloatArray>()
        renderPages(src, q.maxSide) { i, b, wpt, hpt, n ->
            onProgress(i, n)
            val f = File(tmpDir, "$i.jpg")
            Img.save(b, f, q.jpeg)
            files.add(f); dims.add(floatArrayOf(b.width.toFloat(), b.height.toFloat(), wpt, hpt))
            b.recycle()
        }
        JpegPdf.write(out, files.size) { i ->
            val d = dims[i]
            JpegPdf.PageImg(files[i].readBytes(), d[0].toInt(), d[1].toInt(), d[2], d[3], 0f, 0f, d[2], d[3])
        }
        tmpDir.deleteRecursively()
    }

    /** Nhập PDF vào thư viện: mỗi trang thành 1 trang ảnh để ký, OCR, xuất lại. */
    fun importToLibrary(ctx: Context, uri: Uri, onProgress: (Int, Int) -> Unit): Doc? {
        val tmp = File(workDir(ctx), "imp_${System.nanoTime()}.pdf")
        if (!copyUri(ctx, uri, tmp)) return null
        val name = baseName(nameOf(ctx, uri))
        val doc = Store.create(name, Store.TYPE_PAPER)
        try {
            renderPages(tmp, 2400) { i, b, _, _, n ->
                onProgress(i, n)
                val raw = Img.newRaw(ctx)
                Img.save(b, raw, 93)
                b.recycle()
                Pipeline.addRaw(doc, raw, Store.fullQuad(), Filter.ORIGINAL.name, 0)
                raw.delete()
            }
        } catch (e: Exception) {
            if (doc.pages.isEmpty()) { Store.delete(doc); throw e }
        } finally {
            tmp.delete()
        }
        if (doc.pages.isEmpty()) { Store.delete(doc); return null }
        Store.save(doc)
        return doc
    }

    /** Nhập ảnh từ Uri vào tài liệu: tự dò góc, nắn phẳng. Trả về số trang thêm vào. */
    fun importImages(ctx: Context, doc: Doc, uris: List<Uri>, onProgress: (Int, Int) -> Unit): Int {
        var n = 0
        for ((i, u) in uris.withIndex()) {
            onProgress(i, uris.size)
            val raw = Img.newRaw(ctx)
            if (!Img.importTo(ctx, u, raw)) continue
            Pipeline.addAuto(doc, raw)
            raw.delete()
            n++
            Store.save(doc)
        }
        return n
    }
}

// ---------- Hộp thoại chia sẻ / lưu kết quả ----------

fun AppCompatActivity.offerFiles(files: List<File>, mime: String, title: String) {
    if (files.isEmpty()) return
    Fx.burst(this, "XONG!")
    val canPrint = files.size == 1 && mime == "application/pdf"
    val items = ArrayList<String>()
    items.add("Chia sẻ (Zalo, Gmail…)")
    items.add("Lưu vào máy")
    if (canPrint) items.add("In")
    AlertDialog.Builder(this)
        .setTitle(title)
        .setItems(items.toTypedArray()) { _, which ->
            when (which) {
                0 -> Exporter.share(this, files, mime)
                1 -> runBg(Busy(this), "Đang lưu…", {
                    var where = ""
                    for (f in files) where = Exporter.saveToDevice(this, f, mime)
                    where
                }) { toast("Đã lưu: $it") }
                2 -> Exporter.printPdf(this, files[0], files[0].name)
            }
        }
        .setNegativeButton("Đóng", null)
        .show()
}
