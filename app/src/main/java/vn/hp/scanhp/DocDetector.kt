package vn.hp.scanhp

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/** Nhận diện tờ giấy / thẻ trong ảnh xám. Trả về 8 số (TL,TR,BR,BL) theo toạ độ ảnh vào. */
object DocDetector {

    fun detectBitmap(bmp: Bitmap, strict: Boolean = false): FloatArray? {
        if (!App.cvReady) return null
        val side = 900
        val s = min(1f, side.toFloat() / max(bmp.width, bmp.height))
        val small = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1),
            (bmp.height * s).toInt().coerceAtLeast(1), true) else bmp
        val rgba = Mat()
        Utils.bitmapToMat(small, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        if (small !== bmp) small.recycle()
        val q = detect(gray, strict)
        gray.release()
        if (q != null) for (i in q.indices) q[i] = q[i] / s
        return q
    }

    private class Cand(val q: FloatArray, val score: Double)

    /** Dò tứ giác bằng nhiều cách tiền xử lý, chấm điểm theo diện tích rồi chọn khung tốt nhất. */
    fun detect(gray: Mat, strict: Boolean): FloatArray? {
        val maxSide = 480.0
        val s = min(1.0, maxSide / max(gray.cols(), gray.rows()))
        val small = Mat()
        if (s < 1.0) Imgproc.resize(gray, small, Size(gray.cols() * s, gray.rows() * s), 0.0, 0.0, Imgproc.INTER_AREA)
        else gray.copyTo(small)
        Imgproc.GaussianBlur(small, small, Size(5.0, 5.0), 0.0)
        val area = small.rows().toDouble() * small.cols()
        val minFrac = 0.06
        val cands = ArrayList<Cand>()

        val bin = Mat()
        val otsu = Imgproc.threshold(small, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        val edges = Mat()
        val k3 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        val k7 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))

        val params = arrayOf(doubleArrayOf(otsu * 0.5, otsu), doubleArrayOf(30.0, 90.0), doubleArrayOf(75.0, 200.0))
        for (p in params) {
            Imgproc.Canny(small, edges, p[0], p[1])
            Imgproc.dilate(edges, edges, k3)
            collect(edges, area, minFrac, strict, cands)
        }
        val closed = Mat()
        Imgproc.morphologyEx(bin, closed, Imgproc.MORPH_CLOSE, k7)
        collect(closed, area, minFrac, strict, cands)
        val inv = Mat()
        Core.bitwise_not(bin, inv)
        Imgproc.morphologyEx(inv, inv, Imgproc.MORPH_CLOSE, k7)
        collect(inv, area, minFrac, strict, cands)
        val ad = Mat()
        Imgproc.adaptiveThreshold(small, ad, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY_INV, 31, 8.0)
        Imgproc.morphologyEx(ad, ad, Imgproc.MORPH_CLOSE, k7)
        collect(ad, area, minFrac, strict, cands)

        small.release(); bin.release(); edges.release(); k3.release(); k7.release()
        closed.release(); inv.release(); ad.release()

        val best = cands.maxByOrNull { it.score } ?: return null
        return FloatArray(8) { i -> (best.q[i] / s).toFloat() }
    }

    private fun collect(bin: Mat, imgArea: Double, minFrac: Double, strict: Boolean, out: MutableList<Cand>) {
        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(bin, contours, hier, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        val sorted = contours.map { it to Imgproc.contourArea(it) }.sortedByDescending { it.second }
        for ((c, a) in sorted.take(8)) {
            if (a < imgArea * minFrac) break
            if (a > imgArea * 0.96) continue
            val c2f = MatOfPoint2f(*c.toArray())
            val peri = Imgproc.arcLength(c2f, true)
            var found = false
            for (eps in doubleArrayOf(0.02, 0.03, 0.045)) {
                val ap = MatOfPoint2f()
                Imgproc.approxPolyDP(c2f, ap, eps * peri, true)
                if (ap.total() == 4L) {
                    val pts = ap.toArray()
                    val mp = MatOfPoint(*pts)
                    val ok = Imgproc.isContourConvex(mp) && angleOk(pts)
                    val pa = Imgproc.contourArea(mp)
                    mp.release()
                    if (ok && pa > imgArea * minFrac && pa < imgArea * 0.96) {
                        out.add(Cand(doubleOrder(pts), pa / imgArea)); found = true
                    }
                }
                ap.release()
                if (found) break
            }
            if (!found) {
                val r = Imgproc.minAreaRect(c2f)
                val ra = r.size.width * r.size.height
                val sol = if (ra > 0) a / ra else 0.0
                if (sol > (if (strict) 0.9 else 0.8) && ra > imgArea * minFrac && ra < imgArea * 1.1) {
                    val pts = arrayOfNulls<Point>(4)
                    r.points(pts)
                    out.add(Cand(doubleOrder(pts.map { it!! }.toTypedArray()), a / imgArea * 0.85))
                }
            }
            c2f.release()
        }
        contours.forEach { it.release() }
    }

    private fun doubleOrder(pts: Array<Point>): FloatArray = order(pts)

    /** Loại các tứ giác méo quá (góc < 45° hoặc > 135°). */
    private fun angleOk(p: Array<Point>): Boolean {
        for (i in 0 until 4) {
            val a = p[(i + 3) % 4]; val b = p[i]; val c = p[(i + 1) % 4]
            val v1x = a.x - b.x; val v1y = a.y - b.y; val v2x = c.x - b.x; val v2y = c.y - b.y
            val n = Math.sqrt((v1x * v1x + v1y * v1y) * (v2x * v2x + v2y * v2y))
            if (n == 0.0) return false
            val cos = (v1x * v2x + v1y * v2y) / n
            if (Math.abs(cos) > 0.72) return false
        }
        return true
    }

    fun order(pts: Array<Point>): FloatArray {
        val tl = pts.minByOrNull { it.x + it.y }!!
        val br = pts.maxByOrNull { it.x + it.y }!!
        val tr = pts.minByOrNull { it.y - it.x }!!
        val bl = pts.maxByOrNull { it.y - it.x }!!
        return floatArrayOf(tl.x.toFloat(), tl.y.toFloat(), tr.x.toFloat(), tr.y.toFloat(),
            br.x.toFloat(), br.y.toFloat(), bl.x.toFloat(), bl.y.toFloat())
    }
}
