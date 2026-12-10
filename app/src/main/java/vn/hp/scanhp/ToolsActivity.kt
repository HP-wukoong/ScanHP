package vn.hp.scanhp

import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.ScrollView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/** Công cụ PDF: ghép, tách trang, nén, PDF → ảnh, ảnh → PDF. Không cần đưa vào thư viện. */
class ToolsActivity : AppCompatActivity() {
    private lateinit var busy: Busy
    private var action = ""

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) handle(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Công cụ PDF"
        busy = Busy(this)
        val v = vbox(16)
        val both = arrayOf("application/pdf", "image/*")
        fun add(text: String, desc: String, key: String, mimes: Array<String>) {
            v.addView(button(text) { action = key; picker.launch(mimes) }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
            v.addView(label(desc, 12f, false, 0xFF666666.toInt()))
        }
        add("Ghép PDF / ảnh", "Chọn nhiều file, nối theo thứ tự chọn", "merge", both)
        add("Tách / lấy trang PDF", "Nhập khoảng trang, ví dụ 1-3,5", "split", arrayOf("application/pdf"))
        add("Nén PDF cho nhẹ", "Vẽ lại từng trang để gửi Zalo, email", "compress", arrayOf("application/pdf"))
        add("PDF → ảnh JPG", "Mỗi trang một ảnh", "toimg", arrayOf("application/pdf"))
        add("Ảnh → PDF", "Chọn nhiều ảnh, ghép thành 1 PDF", "img2pdf", arrayOf("image/*"))
        setContentView(ScrollView(this).apply { addView(v) })
        when (val a = intent.getStringExtra("act")) {
            "merge", "img2pdf", "split", "compress", "toimg" -> {
                action = a
                picker.launch(when (a) {
                    "merge" -> both
                    "img2pdf" -> arrayOf("image/*")
                    else -> arrayOf("application/pdf")
                })
            }
        }
    }

    private fun progress(label: String) = { i: Int, n: Int -> runOnUiThread { busy.text("$label ${minOf(i + 1, n)}/$n…") } }

    private fun handle(uris: List<Uri>) {
        when (action) {
            "merge", "img2pdf" -> runBg(busy, "Đang ghép…", {
                val parts = ArrayList<File>()
                for ((i, u) in uris.withIndex()) {
                    progress("Đang đọc file")(i, uris.size)
                    parts.add(PdfTools.toTempPdf(this, u) ?: throw IllegalStateException("Không đọc được ${PdfTools.nameOf(this, u)}"))
                }
                val out = File(Exporter.exportDir(this), "Ghep " + Exporter.stamp() + ".pdf")
                if (parts.size == 1) parts[0].copyTo(out, true) else PdfTools.merge(parts, out)
                parts.forEach { it.delete() }
                out
            }) { f -> offerFiles(listOf(f), "application/pdf", "PDF ${f.length() / 1024} KB") }

            "split" -> {
                val u = uris[0]
                val src = File(PdfTools.workDir(this), "split_${System.nanoTime()}.pdf")
                runBg(busy, "Đang mở PDF…", {
                    if (!PdfTools.copyUri(this, u, src)) throw IllegalStateException("Không đọc được file")
                    PdfTools.pageCount(src)
                }) { total ->
                    val et = EditText(this).apply { hint = "Ví dụ: 1-3,5"; setSingleLine() }
                    AlertDialog.Builder(this).setTitle("File có $total trang. Lấy trang nào?").setView(et)
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Tách") { _, _ ->
                            val idx = PdfTools.parseRanges(et.text.toString(), total)
                            if (idx.isEmpty()) { toast("Khoảng trang không hợp lệ"); return@setPositiveButton }
                            val out = File(Exporter.exportDir(this), PdfTools.baseName(PdfTools.nameOf(this, u)) + " (tách).pdf")
                            runBg(busy, "Đang tách…", { PdfTools.extract(src, idx, out); out }) { f ->
                                offerFiles(listOf(f), "application/pdf", "PDF ${idx.size} trang")
                            }
                        }.show()
                }
            }

            "compress" -> {
                val u = uris[0]
                AlertDialog.Builder(this).setTitle("Mức nén")
                    .setItems(arrayOf("Vừa (đọc tốt)", "Nhỏ (gửi Zalo)")) { _, w ->
                        val q = w + 1
                        runBg(busy, "Đang nén…", {
                            val src = File(PdfTools.workDir(this), "cmp_${System.nanoTime()}.pdf")
                            if (!PdfTools.copyUri(this, u, src)) throw IllegalStateException("Không đọc được file")
                            val out = File(Exporter.exportDir(this), PdfTools.baseName(PdfTools.nameOf(this, u)) + " (nén).pdf")
                            PdfTools.compress(src, out, q, progress("Đang nén trang"))
                            val before = src.length(); src.delete()
                            Pair(out, before)
                        }) { r ->
                            toast("${r.second / 1024} KB → ${r.first.length() / 1024} KB")
                            offerFiles(listOf(r.first), "application/pdf", "PDF đã nén")
                        }
                    }.show()
            }

            "toimg" -> {
                val u = uris[0]
                runBg(busy, "Đang chuyển…", {
                    val src = File(PdfTools.workDir(this), "t2i_${System.nanoTime()}.pdf")
                    if (!PdfTools.copyUri(this, u, src)) throw IllegalStateException("Không đọc được file")
                    val r = PdfTools.toImages(this, src, PdfTools.baseName(PdfTools.nameOf(this, u)), progress("Đang vẽ trang"))
                    src.delete(); r
                }) { files -> offerFiles(files, "image/jpeg", "${files.size} ảnh") }
            }
        }
    }
}
