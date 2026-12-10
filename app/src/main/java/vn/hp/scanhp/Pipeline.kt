package vn.hp.scanhp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object Pipeline {
    /** Cảnh báo chất lượng của ảnh vừa xử lý gần nhất (mờ/chói), null nếu ổn. */
    @Volatile var lastWarn: String? = null

    /** Ảnh gốc → nắn phẳng → bộ lọc → xoay (chưa có chữ ký). Người gọi tự recycle. */
    fun renderBase(doc: Doc, p: Page): Bitmap? {
        return try {
            val orig = BitmapFactory.decodeFile(doc.orig(p).path) ?: return null
            val q = FloatArray(8) { i -> p.quad[i] * (if (i % 2 == 0) orig.width else orig.height) }
            var b = ImageProc.warp(orig, q, doc.isCard || p.card)
            if (b !== orig) orig.recycle()
            val f = ImageProc.filter(b, Filter.of(p.filter))
            if (f !== b) b.recycle()
            b = f
            if (p.adj.any { it != 0 }) {
                val a = ImageProc.adjust(b, p.adj[0], p.adj[1], p.adj[2])
                if (a !== b) b.recycle()
                b = a
            }
            if (p.rot % 360 != 0) {
                val r = Img.rotate(b, p.rot)
                if (r !== b) b.recycle()
                b = r
            }
            b
        } catch (e: Throwable) {
            Reporter.error("Pipeline.renderBase", e)
            null
        }
    }

    /** ảnh gốc → nắn phẳng → bộ lọc → xoay → chữ ký → lưu. */
    fun render(doc: Doc, p: Page): Boolean {
        return try {
            var b = renderBase(doc, p) ?: return false
            if (p.overlays.isNotEmpty()) b = drawOverlays(b, p)
            Img.save(b, doc.proc(p), 92)
            b.recycle()
            true
        } catch (e: Throwable) {
            Reporter.error("Pipeline.render", e)
            false
        }
    }

    fun drawOverlays(src: Bitmap, p: Page): Bitmap {
        val b = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
        val c = Canvas(b)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        for (o in p.overlays) {
            val s = BitmapFactory.decodeFile(File(Store.sigDir, o.file).path) ?: continue
            val w = o.w * b.width
            val h = w * s.height / s.width
            val cx = o.cx * b.width; val cy = o.cy * b.height
            c.drawBitmap(s, null, RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), paint)
            s.recycle()
        }
        return b
    }

    fun addRaw(doc: Doc, raw: File, quadNorm: FloatArray, filter: String, rot: Int, card: Boolean = false): Page {
        val p = Page(Store.newId(), quadNorm, filter, rot, mutableListOf(), card)
        raw.copyTo(doc.orig(p), true)
        render(doc, p)
        doc.pages.add(p)
        return p
    }

    /**
     * Thêm 1 ảnh vào tài liệu: tự dò 4 góc, nắn phẳng, áp bộ lọc mặc định.
     * Ở chế độ "auto" tự nhận ra thẻ (tỉ lệ ID-1) hay giấy.
     * Trả về (trang, đã dò được góc hay chưa).
     */
    fun addAuto(doc: Doc, raw: File): Pair<Page, Boolean> {
        var quad = Store.fullQuad()
        var ok = false
        var isCard = doc.isCard
        val bmp = Img.decodeSampled(raw, 1000)
        lastWarn = null
        if (bmp != null) {
            val (blur, glare) = ImageProc.quality(bmp)
            if (blur < 40.0) lastWarn = "Ảnh bị mờ — nên chụp lại cho nét"
            else if (glare > 0.12) lastWarn = "Ảnh bị chói sáng — nghiêng nhẹ để tránh phản quang"
            val q = DocDetector.detectBitmap(bmp, strict = false)
            if (q != null) {
                val n = FloatArray(8) { i -> (q[i] / (if (i % 2 == 0) bmp.width else bmp.height)).coerceIn(0f, 1f) }
                if (doc.isCard) {
                    if (cardAspectOk(n, bmp.width, bmp.height)) { quad = n; ok = true }
                } else {
                    quad = n; ok = true
                    if (doc.type == Store.TYPE_AUTO && cardAspectOk(n, bmp.width, bmp.height, 0.1f)) isCard = true
                }
            }
            bmp.recycle()
        }
        val filter = if (isCard) Prefs.cardFilter else Prefs.filterFor(doc.type)
        val page = addRaw(doc, raw, quad, filter, 0, isCard && !doc.isCard)
        return Pair(page, ok)
    }

    /** Thẻ ID-1 có tỉ lệ ≈ 1.586; tol là độ lệch cho phép. */
    fun cardAspectOk(qn: FloatArray, w: Int, h: Int, tol: Float = 0.35f): Boolean {
        fun d(a: Int, b: Int): Float {
            val dx = (qn[a] - qn[b]) * w; val dy = (qn[a + 1] - qn[b + 1]) * h
            return Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        }
        val top = d(0, 2); val bottom = d(6, 4); val left = d(0, 6); val right = d(2, 4)
        val wd = (top + bottom) / 2; val ht = (left + right) / 2
        if (wd <= 0f || ht <= 0f) return false
        val r = max(wd, ht) / min(wd, ht)
        return abs(r - 1.586f) < tol
    }
}
