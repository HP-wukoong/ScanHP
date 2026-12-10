package vn.hp.scanhp

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Hiệu ứng kiểu anime (squash & overshoot, nổ va chạm, tia, khói, chữ tượng thanh).
 * Tắt khi người dùng tắt hoạt ảnh hệ thống.
 */
object Fx {
    fun reduced(ctx: Context): Boolean = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (e: Exception) {
        false
    }

    /** Nhấn thì co dẹt, thả ra thì bật lò xo vượt quá rồi về. Không chặn sự kiện bấm. */
    @SuppressLint("ClickableViewAccessibility")
    fun spring(v: View) {
        if (reduced(v.context)) return
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    view.animate().scaleX(0.9f).scaleY(0.84f).setDuration(90)
                        .setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(420)
                        .setInterpolator(OvershootInterpolator(3.4f)).start()
            }
            false
        }
    }

    fun burst(act: Activity, word: String, x: Float = -1f, y: Float = -1f, color: Int = 0xFF2E9E7E.toInt()) {
        if (reduced(act) || act.isFinishing || act.isDestroyed) return
        val root = act.window.decorView as? ViewGroup ?: return
        val cx = if (x >= 0) x else root.width / 2f
        val cy = if (y >= 0) y else root.height / 2.4f
        val v = BurstView(act, word, cx, cy, color)
        root.addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 640
            addUpdateListener { v.t = it.animatedValue as Float; v.invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { root.removeView(v) }
            })
            start()
        }
    }

    /** Nổ tại vị trí của một view (ví dụ nút chụp). */
    fun burstAt(act: Activity, anchor: View, word: String, color: Int = 0xFF2E9E7E.toInt()) {
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        burst(act, word, loc[0] + anchor.width / 2f, loc[1] + anchor.height / 2f, color)
    }
}

class BurstView(ctx: Context, private val word: String, private val cx: Float, private val cy: Float, private val col: Int) : View(ctx) {
    var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        textSize = 34f * resources.displayMetrics.scaledDensity
    }
    private val jit = FloatArray(16).also { val r = Random(11); for (i in it.indices) it[i] = r.nextFloat() }
    private val path = Path()
    private val ease = DecelerateInterpolator(2f)
    private val over = OvershootInterpolator(2.6f)

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val e = ease.getInterpolation(t)
        val twoPi = (Math.PI * 2).toFloat()

        // khói
        p.style = Paint.Style.FILL
        for (i in 0 until 7) {
            val a = i * (twoPi / 7) + jit[i]
            val r = (26 + 70 * e) * d
            p.color = 0xFF9AA5B1.toInt()
            p.alpha = ((1 - t) * 110).toInt()
            c.drawCircle(cx + cos(a) * r, cy + sin(a) * r * 0.8f - 20 * e * d, (8 + 26 * e) * d * (0.6f + jit[i] * 0.6f), p)
        }
        // vòng xung kích
        p.style = Paint.Style.STROKE
        p.strokeWidth = (7 * (1 - e) + 1) * d
        p.color = col
        p.alpha = ((1 - t) * 255).toInt()
        c.drawCircle(cx, cy, (24 + 140 * e) * d, p)
        // tia
        p.style = Paint.Style.FILL
        p.color = col
        p.alpha = ((1 - t * t) * 255).toInt()
        for (i in 0 until 14) {
            val a = i * (twoPi / 14) + jit[i] * 0.2f
            val inner = (38 + 70 * e) * d
            val len = (22 + 60 * jit[(i + 3) % 16]) * d * (1 - 0.5f * t)
            val w = 4.5f * d
            val bx = cx + cos(a) * inner; val by = cy + sin(a) * inner
            val px = -sin(a) * w / 2; val py = cos(a) * w / 2
            path.reset()
            path.moveTo(bx + px, by + py)
            path.lineTo(bx - px, by - py)
            path.lineTo(cx + cos(a) * (inner + len), cy + sin(a) * (inner + len))
            path.close()
            c.drawPath(path, p)
        }
        // chữ tượng thanh
        val s = over.getInterpolation(min(1f, t * 2.4f))
        val fade = if (t > 0.72f) 1f - (t - 0.72f) / 0.28f else 1f
        c.save()
        c.translate(cx, cy - 8 * d - 12 * d * e)
        c.rotate(-8f)
        c.scale(s, s)
        txt.style = Paint.Style.STROKE
        txt.strokeWidth = 7 * d
        txt.strokeJoin = Paint.Join.ROUND
        txt.color = 0xFF1B1B1B.toInt()
        txt.alpha = (fade * 255).toInt()
        c.drawText(word, 0f, 0f, txt)
        txt.style = Paint.Style.FILL
        txt.color = 0xFFFFE14A.toInt()
        txt.alpha = (fade * 255).toInt()
        c.drawText(word, 0f, 0f, txt)
        c.restore()
    }
}
