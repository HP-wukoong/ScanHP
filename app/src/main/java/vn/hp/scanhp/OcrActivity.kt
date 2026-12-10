package vn.hp.scanhp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/** Nhận dạng chữ tiếng Việt offline. page = -1: cả tài liệu. */
class OcrActivity : AppCompatActivity() {
    companion object {
        const val X_DOC = "doc"
        const val X_PAGE = "page"
    }

    private lateinit var et: EditText
    private lateinit var busy: Busy
    private var name = "OCR"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Nhận dạng chữ"
        busy = Busy(this)
        val d = Store.load(intent.getStringExtra(X_DOC))
        if (d == null || d.pages.isEmpty()) { finish(); return }
        name = d.name

        val root = vbox(10)
        et = EditText(this).apply {
            gravity = android.view.Gravity.TOP
            setHorizontallyScrolling(false)
            hint = "Kết quả sẽ hiện ở đây, có thể sửa trực tiếp"
        }
        root.addView(et, lp(MATCH, 0, 1f))
        val bar = hbox()
        bar.addView(button("Sao chép") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("OCR", et.text.toString())); toast("Đã sao chép")
        }, lp(0, WRAP, 1f))
        bar.addView(button("Chia sẻ", false) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, et.text.toString()), "Chia sẻ văn bản"))
        }, lp(0, WRAP, 1f))
        bar.addView(button("Lưu .txt", false) { saveTxt() }, lp(0, WRAP, 1f))
        bar.addView(button("Word", false) { saveDocx() }, lp(0, WRAP, 1f))
        bar.addView(button("Đọc lại (Tesseract)", false) { recognize(true) }, lp(0, WRAP, 1f))
        root.addView(bar, lp(MATCH, WRAP))
        setContentView(root)

        recognize(false)
    }

    private fun recognize(tess: Boolean) {
        val d = Store.load(intent.getStringExtra(X_DOC)) ?: return
        if (tess && !Ocr.available(this)) { toast("Bản này chưa kèm dữ liệu tiếng Việt cho Tesseract"); return }
        val pi = intent.getIntExtra(X_PAGE, -1)
        val pages = if (pi < 0) d.pages else listOf(d.pages[pi.coerceIn(0, d.pages.size - 1)])
        val files = pages.map { d.proc(it) }.filter { it.exists() }
        runBg(busy, "Đang nhận dạng chữ…", {
            val prog = { i: Int, n: Int -> runOnUiThread { busy.text("Đang đọc trang ${minOf(i + 1, n)}/$n…") } }
            if (tess) Ocr.run(this, files, prog)
            else try { Ocr.runMl(files, prog) } catch (e: Throwable) {
                Reporter.error("Ocr.runMl", e)
                if (Ocr.available(this)) Ocr.run(this, files, prog) else throw e
            }
        }) { res ->
            et.setText(if (res.size == 1) res[0] else res.withIndex().joinToString("\n\n") { "--- Trang ${it.index + 1} ---\n${it.value}" })
            if (et.text.isBlank()) toast("Không đọc được chữ. Thử chụp rõ nét hơn hoặc bấm Đọc lại (Tesseract).")
        }
    }

    private fun saveDocx() {
        val f = File(Exporter.exportDir(this), Exporter.safeName(name) + ".docx")
        Exporter.writeDocx(f, et.text.toString())
        runBg(busy, "Đang lưu…", { Exporter.saveToDevice(this, f, "application/vnd.openxmlformats-officedocument.wordprocessingml.document") }) { toast("Đã lưu: $it") }
    }

    private fun saveTxt() {
        val f = File(Exporter.exportDir(this), Exporter.safeName(name) + ".txt")
        f.writeText(et.text.toString())
        runBg(busy, "Đang lưu…", { Exporter.saveToDevice(this, f, "text/plain") }) { toast("Đã lưu: $it") }
    }
}
