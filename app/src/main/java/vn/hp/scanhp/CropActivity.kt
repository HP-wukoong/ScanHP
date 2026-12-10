package vn.hp.scanhp

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** Chỉnh 4 góc của một trang (kéo từng góc, có kính lúp). */
class CropActivity : AppCompatActivity() {
    companion object {
        const val X_DOC = "doc"
        const val X_PAGE = "page"
    }

    private var doc: Doc? = null
    private var page: Page? = null
    private lateinit var qv: QuadView
    private lateinit var busy: Busy
    private var bmp: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Chỉnh góc"
        busy = Busy(this)
        val d = Store.load(intent.getStringExtra(X_DOC))
        val p = d?.pages?.getOrNull(intent.getIntExtra(X_PAGE, 0))
        if (d == null || p == null) { finish(); return }
        doc = d; page = p

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        qv = QuadView(this)
        root.addView(qv, lp(MATCH, 0, 1f))
        val bar = hbox()
        bar.gravity = Gravity.CENTER
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        bar.addView(button("Tự động", false) { auto() }, lp(0, WRAP, 1f))
        bar.addView(button("Toàn ảnh", false) { qv.setQuad(Store.fullQuad()) }, lp(0, WRAP, 1f))
        bar.addView(button("Xong") { save() }, lp(0, WRAP, 1f))
        root.addView(bar, lp(MATCH, WRAP))
        setContentView(root)

        runBg(busy, "Đang mở ảnh…", { Img.decodeSampled(d.orig(p), 1800) }) { b ->
            if (b == null) { toast("Không đọc được ảnh gốc"); finish() } else { bmp = b; qv.set(b, p.quad) }
        }
    }

    private fun auto() {
        val b = bmp ?: return
        runBg(busy, "Đang dò viền…", { DocDetector.detectBitmap(b, strict = false) }) { q ->
            if (q == null) toast("Không dò được viền, hãy kéo 4 góc bằng tay")
            else qv.setQuad(FloatArray(8) { i -> (q[i] / (if (i % 2 == 0) b.width else b.height)).coerceIn(0f, 1f) })
        }
    }

    private fun save() {
        val d = doc ?: return
        val p = page ?: return
        p.quad = qv.quad()
        runBg(busy, "Đang nắn phẳng…", {
            Store.save(d)
            Pipeline.render(d, p)
        }) { ok ->
            if (!ok) toast("Không xử lý được trang")
            setResult(RESULT_OK)
            finish()
        }
    }
}
