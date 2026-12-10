package vn.hp.scanhp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Màn chỉnh 4 góc: kéo góc, có kính lúp khi đang kéo. */
class QuadView(ctx: Context) : View(ctx) {
    private var bmp: Bitmap? = null
    private val pts = FloatArray(8)
    private val dst = RectF()
    private var drag = -1
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00C896.toInt(); strokeWidth = context.dp(2).toFloat(); style = Paint.Style.STROKE
    }
    private val fill = Paint().apply { color = 0x2200C896 }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00C896.toInt(); style = Paint.Style.STROKE; strokeWidth = context.dp(3).toFloat()
    }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun set(b: Bitmap, quadNorm: FloatArray) {
        bmp = b
        for (i in 0 until 8) pts[i] = quadNorm[i].coerceIn(0f, 1f)
        computeRect()
        invalidate()
    }

    fun setQuad(q: FloatArray) {
        for (i in 0 until 8) pts[i] = q[i].coerceIn(0f, 1f)
        invalidate()
    }

    fun quad(): FloatArray = pts.copyOf()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        computeRect()
    }

    private fun computeRect() {
        val b = bmp ?: return
        if (width == 0 || height == 0) return
        val m = context.dp(28).toFloat()
        val aw = width - 2 * m; val ah = height - 2 * m
        val s = min(aw / b.width, ah / b.height)
        val w = b.width * s; val h = b.height * s
        dst.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    private fun px(i: Int) = dst.left + pts[i * 2] * dst.width()
    private fun py(i: Int) = dst.top + pts[i * 2 + 1] * dst.height()

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        c.drawBitmap(b, null, dst, bmpPaint)
        val path = Path()
        path.moveTo(px(0), py(0))
        for (i in 1..3) path.lineTo(px(i), py(i))
        path.close()
        c.drawPath(path, fill)
        c.drawPath(path, line)
        val r = context.dp(11).toFloat()
        for (i in 0..3) {
            c.drawCircle(px(i), py(i), r, handle)
            c.drawCircle(px(i), py(i), r, ring)
        }
        if (drag >= 0) drawLoupe(c, b)
    }

    private fun drawLoupe(c: Canvas, b: Bitmap) {
        val rad = context.dp(56).toFloat()
        val x = px(drag); val y = py(drag)
        val cx = if (x < width / 2f) width - rad - context.dp(12) else rad + context.dp(12)
        val cy = rad + context.dp(12)
        val scale = dst.width() / b.width
        val zoom = 3f
        val half = rad / (scale * zoom)
        val sx = pts[drag * 2] * b.width; val sy = pts[drag * 2 + 1] * b.height
        val src = Rect((sx - half).toInt(), (sy - half).toInt(), (sx + half).toInt(), (sy + half).toInt())
        val clip = Path().apply { addCircle(cx, cy, rad, Path.Direction.CW) }
        c.save()
        c.clipPath(clip)
        c.drawColor(Color.BLACK)
        c.drawBitmap(b, src, RectF(cx - rad, cy - rad, cx + rad, cy + rad), bmpPaint)
        c.restore()
        c.drawCircle(cx, cy, rad, ring)
        val k = context.dp(8).toFloat()
        c.drawLine(cx - k, cy, cx + k, cy, line)
        c.drawLine(cx, cy - k, cx, cy + k, line)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1; var bd = context.dp(48).toFloat()
                for (i in 0..3) {
                    val d = hypot(e.x - px(i), e.y - py(i))
                    if (d < bd) { bd = d; best = i }
                }
                drag = best
                if (drag >= 0) { parent?.requestDisallowInterceptTouchEvent(true); invalidate() }
                return drag >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (drag >= 0 && dst.width() > 0) {
                    pts[drag * 2] = ((e.x - dst.left) / dst.width()).coerceIn(0f, 1f)
                    pts[drag * 2 + 1] = ((e.y - dst.top) / dst.height()).coerceIn(0f, 1f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drag = -1; invalidate() }
        }
        return true
    }
}

/** Ảnh phóng to / kéo bằng cử chỉ. */
class ZoomImageView(ctx: Context) : AppCompatImageView(ctx) {
    private val mat = Matrix()
    private var base = 1f
    private var cur = 1f
    private val sd = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom(d.scaleFactor, d.focusX, d.focusY); return true
        }
    })
    private val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            mat.postTranslate(-dx, -dy); fix(); imageMatrix = mat; return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (cur > base * 1.2f) reset() else zoom(2.5f, e.x, e.y)
            return true
        }
    })

    init { scaleType = ScaleType.MATRIX }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        reset()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        reset()
    }

    private fun reset() {
        val d = drawable ?: return
        if (width == 0 || height == 0) return
        val dw = d.intrinsicWidth.toFloat(); val dh = d.intrinsicHeight.toFloat()
        base = min(width / dw, height / dh)
        mat.reset()
        mat.postScale(base, base)
        mat.postTranslate((width - dw * base) / 2, (height - dh * base) / 2)
        cur = base
        imageMatrix = mat
    }

    private fun zoom(f: Float, fx: Float, fy: Float) {
        val ns = (cur * f).coerceIn(base, base * 8f)
        val ff = ns / cur
        mat.postScale(ff, ff, fx, fy)
        cur = ns
        fix()
        imageMatrix = mat
    }

    private fun fix() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        mat.mapRect(r)
        var dx = 0f; var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2 - r.left
        else { if (r.left > 0) dx = -r.left; if (r.right < width) dx = width - r.right }
        if (r.height() <= height) dy = (height - r.height()) / 2 - r.top
        else { if (r.top > 0) dy = -r.top; if (r.bottom < height) dy = height - r.bottom }
        mat.postTranslate(dx, dy)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        sd.onTouchEvent(e)
        if (!sd.isInProgress) gd.onTouchEvent(e)
        return true
    }
}

/** Vùng vẽ chữ ký bằng ngón tay. */
class SigView(ctx: Context) : View(ctx) {
    private class Stroke(val path: Path, val color: Int, val width: Float)

    private val strokes = ArrayList<Stroke>()
    private var curPath: Path? = null
    private var lx = 0f
    private var ly = 0f
    var penColor = Color.rgb(20, 20, 20)
    var penWidth = context.dp(3).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val guide = Paint().apply {
        color = 0xFFBBBBBB.toInt(); strokeWidth = context.dp(1).toFloat()
    }

    fun hasInk() = strokes.isNotEmpty()
    fun clear() { strokes.clear(); curPath = null; invalidate() }
    fun undo() { if (strokes.isNotEmpty()) { strokes.removeAt(strokes.size - 1); invalidate() } }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.WHITE)
        val y = height * 0.72f
        c.drawLine(width * 0.06f, y, width * 0.94f, y, guide)
        for (s in strokes) {
            paint.color = s.color; paint.strokeWidth = s.width
            c.drawPath(s.path, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val p = Path(); p.moveTo(x, y); p.lineTo(x + 0.1f, y + 0.1f)
                curPath = p; lx = x; ly = y
                strokes.add(Stroke(p, penColor, penWidth))
            }
            MotionEvent.ACTION_MOVE -> {
                val p = curPath ?: return true
                for (i in 0 until e.historySize) {
                    val hx = e.getHistoricalX(i); val hy = e.getHistoricalY(i)
                    p.quadTo(lx, ly, (lx + hx) / 2, (ly + hy) / 2); lx = hx; ly = hy
                }
                p.quadTo(lx, ly, (lx + x) / 2, (ly + y) / 2); lx = x; ly = y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { curPath?.lineTo(x, y); curPath = null }
        }
        invalidate()
        return true
    }

    /** Xuất PNG nền trong suốt, cắt sát nét vẽ. */
    fun toBitmap(): Bitmap? {
        if (strokes.isEmpty()) return null
        val u = RectF()
        var first = true
        for (s in strokes) {
            val r = RectF(); s.path.computeBounds(r, true)
            r.inset(-s.width, -s.width)
            if (first) { u.set(r); first = false } else u.union(r)
        }
        val scale = 2f
        val w = max(8, (u.width() * scale).toInt()); val h = max(8, (u.height() * scale).toInt())
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.scale(scale, scale)
        c.translate(-u.left, -u.top)
        for (s in strokes) {
            paint.color = s.color; paint.strokeWidth = s.width
            c.drawPath(s.path, paint)
        }
        return out
    }
}

/** Đặt chữ ký lên trang: kéo để di chuyển, chụm 2 ngón để đổi cỡ. */
class OverlayView(ctx: Context) : View(ctx) {
    class Item(val file: String, val bmp: Bitmap, var cx: Float, var cy: Float, var w: Float)

    var base: Bitmap? = null
        set(v) { field = v; computeRect(); invalidate() }
    val items = ArrayList<Item>()
    var sel: Item? = null
    var onSelect: ((Item?) -> Unit)? = null
    private val dst = RectF()
    private val pb = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00C896.toInt(); style = Paint.Style.STROKE; strokeWidth = context.dp(2).toFloat()
    }
    private var lastX = 0f
    private var lastY = 0f
    private val sd = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val s = sel ?: return true
            s.w = (s.w * d.scaleFactor).coerceIn(0.04f, 1f)
            invalidate(); return true
        }
    })

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh); computeRect()
    }

    private fun computeRect() {
        val b = base ?: return
        if (width == 0 || height == 0) return
        val s = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * s; val h = b.height * s
        dst.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    private fun rectOf(it: Item): RectF {
        val w = it.w * dst.width()
        val h = w * it.bmp.height / it.bmp.width
        val cx = dst.left + it.cx * dst.width(); val cy = dst.top + it.cy * dst.height()
        return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    fun add(file: String, bmp: Bitmap) {
        val it = Item(file, bmp, 0.5f, 0.8f, 0.3f)
        items.add(it); select(it); invalidate()
    }

    fun removeSelected() {
        val s = sel ?: return
        items.remove(s); select(null); invalidate()
    }

    private fun select(i: Item?) { sel = i; onSelect?.invoke(i) }

    override fun onDraw(c: Canvas) {
        val b = base ?: return
        c.drawBitmap(b, null, dst, pb)
        for (it in items) {
            val r = rectOf(it)
            c.drawBitmap(it.bmp, null, r, pb)
            if (it === sel) { r.inset(-context.dp(4).toFloat(), -context.dp(4).toFloat()); c.drawRect(r, box) }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        sd.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y
                val hit = items.lastOrNull { rectOf(it).contains(e.x, e.y) }
                select(hit)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val s = sel
                if (s != null && e.pointerCount == 1 && !sd.isInProgress && dst.width() > 0) {
                    s.cx = (s.cx + (e.x - lastX) / dst.width()).coerceIn(0f, 1f)
                    s.cy = (s.cy + (e.y - lastY) / dst.height()).coerceIn(0f, 1f)
                    invalidate()
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val i = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(i); lastY = e.getY(i)
            }
        }
        return true
    }
}

/** Khung dò thẻ / giấy hiển thị trên camera. Toạ độ chuẩn hoá theo khung hình 3:4 (dọc). */
class ScanOverlay(ctx: Context) : View(ctx) {
    private var quad: FloatArray? = null
    var card = false
    var steady = false
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = context.dp(3).toFloat(); style = Paint.Style.STROKE
    }
    private val fill = Paint()
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFFFFF.toInt(); strokeWidth = context.dp(2).toFloat(); style = Paint.Style.STROKE
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(24f, 16f), 0f)
    }

    /** Hình chữ nhật của khung xem trước (4:3 xoay dọc → 3:4) đặt giữa view. */
    fun content(): RectF {
        val ar = 3f / 4f
        var w = width.toFloat(); var h = w / ar
        if (h > height) { h = height.toFloat(); w = h * ar }
        return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    fun setQuad(q: FloatArray?) {
        val o = quad
        quad = if (q == null) null else if (o == null) q.copyOf() else FloatArray(8) { o[it] * 0.4f + q[it] * 0.6f }
        postInvalidateOnAnimation()
    }

    override fun onDraw(c: Canvas) {
        val r = content()
        if (card) {
            val gw = r.width() * 0.88f; val gh = gw / 1.586f
            val rect = RectF(r.centerX() - gw / 2, r.centerY() - gh / 2, r.centerX() + gw / 2, r.centerY() + gh / 2)
            c.drawRoundRect(rect, 24f, 24f, guide)
        }
        val q = quad ?: return
        val path = Path()
        path.moveTo(r.left + q[0] * r.width(), r.top + q[1] * r.height())
        for (i in 1..3) path.lineTo(r.left + q[i * 2] * r.width(), r.top + q[i * 2 + 1] * r.height())
        path.close()
        val col = if (steady) 0xFF00E676.toInt() else 0xFFFFC107.toInt()
        fill.color = (col and 0x00FFFFFF) or 0x33000000
        line.color = col
        c.drawPath(path, fill)
        c.drawPath(path, line)
    }
}
