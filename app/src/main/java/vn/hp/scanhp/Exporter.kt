package vn.hp.scanhp

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object Exporter {
    const val A4_W = 595.28f
    const val A4_H = 841.89f

    class Quality(val label: String, val maxSide: Int, val jpeg: Int)
    val QUALITIES = listOf(Quality("Cao (in ấn)", 3508, 90), Quality("Vừa", 2480, 80), Quality("Nhỏ (gửi Zalo)", 1654, 65))

    fun exportDir(ctx: Context) = File(ctx.cacheDir, "export").apply { mkdirs() }

    fun safeName(s: String): String {
        val t = s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim()
        return if (t.isEmpty()) "ScanHP" else t.take(80)
    }

    fun stamp(): String = SimpleDateFormat("dd-MM-yyyy HH.mm", Locale.US).format(Date())

    /** Xuất tài liệu ra PDF. pageMode: "A4" (vừa khổ A4) hoặc "FIT" (khổ theo ảnh). */
    fun exportPdf(ctx: Context, doc: Doc, quality: Int, pageMode: String, watermark: String?, password: String?): File {
        val q = QUALITIES[quality.coerceIn(0, QUALITIES.size - 1)]
        val out = File(exportDir(ctx), safeName(doc.name) + ".pdf")
        val pages = doc.pages.filter { doc.proc(it).exists() }
        JpegPdf.write(out, pages.size) { i ->
            var b = Img.decodeSampled(doc.proc(pages[i]), q.maxSide)
                ?: Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            if (!watermark.isNullOrBlank()) b = drawWatermark(b, watermark)
            val jpg = Img.jpegBytes(b, q.jpeg)
            val pi = layout(b.width, b.height, pageMode, jpg)
            b.recycle()
            pi
        }
        if (!password.isNullOrEmpty()) protect(out, password)
        return out
    }

    fun layout(iw: Int, ih: Int, pageMode: String, jpg: ByteArray): JpegPdf.PageImg {
        return if (pageMode == "FIT") {
            val pw = A4_W
            val ph = pw * ih / iw
            JpegPdf.PageImg(jpg, iw, ih, pw, ph, 0f, 0f, pw, ph)
        } else {
            val land = iw > ih
            val pw = if (land) A4_H else A4_W
            val ph = if (land) A4_W else A4_H
            val margin = 0f
            val s = min((pw - 2 * margin) / iw, (ph - 2 * margin) / ih)
            val w = iw * s; val h = ih * s
            JpegPdf.PageImg(jpg, iw, ih, pw, ph, (pw - w) / 2, (ph - h) / 2, w, h)
        }
    }

    fun drawWatermark(src: Bitmap, text: String): Bitmap {
        val b = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 120, 120, 120)
            textSize = max(b.width, b.height) / 22f
            isFakeBoldText = true
        }
        val tw = p.measureText(text) + p.textSize * 2
        c.save()
        c.rotate(-30f, b.width / 2f, b.height / 2f)
        val diag = Math.hypot(b.width.toDouble(), b.height.toDouble()).toFloat()
        var y = -diag / 2
        var row = 0
        while (y < b.height + diag / 2) {
            var x = -diag / 2 + (if (row % 2 == 0) 0f else tw / 2)
            while (x < b.width + diag / 2) { c.drawText(text, x, y, p); x += tw }
            y += p.textSize * 4; row++
        }
        c.restore()
        return b
    }

    fun protect(file: File, password: String) {
        val tmp = File(file.path + ".enc")
        PDDocument.load(file).use { d ->
            val ap = AccessPermission()
            val pol = StandardProtectionPolicy(password, password, ap)
            pol.encryptionKeyLength = 128
            d.protect(pol)
            d.save(tmp)
        }
        file.delete(); tmp.renameTo(file)
    }

    /** Bản A4 photo thẻ đúng kích thước thật 85.6×54 mm (300 dpi). */
    fun cardSheet(front: Bitmap, back: Bitmap?, copies: Int, border: Boolean): Bitmap {
        val W = 2480; val H = 3508
        val cw = 1011; val ch = 638
        val sheet = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        sheet.eraseColor(Color.WHITE)
        val c = Canvas(sheet)
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.rgb(170, 170, 170) }
        fun put(b: Bitmap, x: Float, y: Float) {
            val r = RectF(x, y, x + cw, y + ch)
            c.drawBitmap(b, null, r, p)
            if (border) c.drawRoundRect(r, 30f, 30f, bp)
        }
        val n = copies.coerceIn(1, 4)
        if (n == 1) {
            val x = (W - cw) / 2f
            put(front, x, 300f)
            if (back != null) put(back, x, 300f + ch + 150f)
        } else {
            val gap = 120f
            val rowW = if (back != null) cw * 2 + gap else cw.toFloat()
            val x0 = (W - rowW) / 2f
            for (i in 0 until n) {
                val y = 250f + i * (ch + gap)
                put(front, x0, y)
                if (back != null) put(back, x0 + cw + gap, y)
            }
        }
        return sheet
    }

    fun exportCardSheet(ctx: Context, doc: Doc, copies: Int, border: Boolean, asPdf: Boolean): File {
        val all = doc.pages.filter { doc.proc(it).exists() }
        val pages = if (doc.isCard) all else all.filter { it.card }.ifEmpty { all }
        require(pages.isNotEmpty()) { "Tài liệu chưa có trang" }
        val f = BitmapFactory.decodeFile(doc.proc(pages[0]).path)
        val b = if (pages.size > 1) BitmapFactory.decodeFile(doc.proc(pages[1]).path) else null
        val sheet = cardSheet(f, b, copies, border)
        f.recycle(); b?.recycle()
        val base = safeName(doc.name) + " - A4"
        val out: File
        if (asPdf) {
            out = File(exportDir(ctx), "$base.pdf")
            val jpg = Img.jpegBytes(sheet, 92)
            JpegPdf.write(out, 1) { JpegPdf.PageImg(jpg, sheet.width, sheet.height, A4_W, A4_H, 0f, 0f, A4_W, A4_H) }
        } else {
            out = File(exportDir(ctx), "$base.jpg")
            Img.save(sheet, out, 93)
        }
        sheet.recycle()
        return out
    }

    fun exportImages(ctx: Context, doc: Doc): List<File> {
        val dir = File(exportDir(ctx), "img_" + doc.id).apply { deleteRecursively(); mkdirs() }
        val base = safeName(doc.name)
        return doc.pages.filter { doc.proc(it).exists() }.mapIndexed { i, p ->
            val f = File(dir, if (doc.pages.size == 1) "$base.jpg" else "$base - ${i + 1}.jpg")
            doc.proc(p).copyTo(f, true); f
        }
    }

    // ---------- Lưu / chia sẻ / in ----------

    fun uriFor(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    fun share(act: Activity, files: List<File>, mime: String) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uriFor(act, it) })
        val it = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_STREAM, uris[0]) }
        else Intent(Intent.ACTION_SEND_MULTIPLE).apply { putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) }
        it.type = mime
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        act.startActivity(Intent.createChooser(it, "Chia sẻ qua"))
    }

    /** Lưu vào Tải xuống/ScanHP (PDF) hoặc Ảnh/ScanHP (JPG). Trả về đường dẫn hiển thị. */
    fun saveToDevice(ctx: Context, src: File, mime: String): String {
        val isImg = mime.startsWith("image/")
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, src.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH,
                    (if (isImg) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS) + "/ScanHP")
            }
            val col = if (isImg) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri = ctx.contentResolver.insert(col, cv) ?: throw IllegalStateException("Không tạo được file")
            ctx.contentResolver.openOutputStream(uri)?.use { o -> FileInputStream(src).use { it.copyTo(o) } }
            return (if (isImg) "Ảnh" else "Tải xuống") + "/ScanHP/" + src.name
        } else {
            val dir = File(ctx.getExternalFilesDir(if (isImg) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOCUMENTS), "ScanHP")
            dir.mkdirs()
            val f = File(dir, src.name)
            src.copyTo(f, true)
            return f.path
        }
    }

    fun printPdf(act: Activity, file: File, jobName: String) {
        val pm = act.getSystemService(Context.PRINT_SERVICE) as PrintManager
        pm.print(jobName, object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, cs: CancellationSignal?,
                                  cb: LayoutResultCallback, extras: Bundle?) {
                if (cs?.isCanceled == true) { cb.onLayoutCancelled(); return }
                cb.onLayoutFinished(PrintDocumentInfo.Builder(file.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true)
            }

            override fun onWrite(pages: Array<out PageRange>?, dest: ParcelFileDescriptor, cs: CancellationSignal?,
                                 cb: WriteResultCallback) {
                try {
                    FileInputStream(file).use { i -> FileOutputStream(dest.fileDescriptor).use { o -> i.copyTo(o) } }
                    cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    cb.onWriteFailed(e.message)
                }
            }
        }, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
    }

    /** Ghi văn bản ra .docx tối giản (mỗi dòng là một đoạn). Word/Google Docs/WPS đều mở được, giữ tiếng Việt. */
    fun writeDocx(out: File, text: String) {
        fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val body = StringBuilder()
        for (line in text.split("\n")) body.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(esc(line)).append("</w:t></w:r></w:p>")
        val doc = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
            body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
        val types = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>"
        val rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>"
        java.util.zip.ZipOutputStream(out.outputStream()).use { z ->
            fun put(n: String, c: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(c.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", types); put("_rels/.rels", rels); put("word/document.xml", doc)
        }
    }
}
