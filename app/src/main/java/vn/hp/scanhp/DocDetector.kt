package vn.hp.scanhp

import android.graphics.Bitmap
import org.opencv.android.Utils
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

    fun detect(gray: Mat, strict: Boolean): FloatArray? {
        val maxSide = 480.0
        val s = min(1.0, maxSide / max(gray.cols(), gray.rows()))
        val small = Mat()
        if (s < 1.0) Imgproc.resize(gray, small, Size(gray.cols() * s, gray.rows() * s), 0.0, 0.0, Imgproc.INTER_AREA)
        else gray.copyTo(small)
        Imgproc.GaussianBlur(small, small, Size(5.0, 5.0), 0.0)
        val area = small.rows().toDouble() * small.cols()

        val bin = Mat()
        val otsu = Imgproc.threshold(small, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        val edges = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        var result: FloatArray? = null
        val params = arrayOf(doubleArrayOf(otsu * 0.5, otsu), doubleArrayOf(30.0, 90.0), doubleArrayOf(75.0, 200.0))
        for (p in params) {
            Imgproc.Canny(small, edges, p[0], p[1])
            Imgproc.dilate(edges, edges, kernel)
            result = findQuad(edges, area, 0.12)
            if (result != null) break
        }
        if (result == null) {
            // giấy sáng trên nền tối
            Imgproc.morphologyEx(bin, bin, Imgproc.MORPH_CLOSE, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0)))
            result = findQuad(bin, area, 0.15)
        }
        if (result == null && !strict) result = largestRect(edges, area)

        small.release(); bin.release(); edges.release(); kernel.release()
        if (result != null) for (i in result.indices) result[i] = (result[i] / s).toFloat()
        return result
    }

    private fun findQuad(bin: Mat, imgArea: Double, minFrac: Double): FloatArray? {
        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(bin, contours, hier, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        val sorted = contours.map { it to Imgproc.contourArea(it) }.sortedByDescending { it.second }
        var best: FloatArray? = null
        for ((c, a) in sorted.take(12)) {
            if (a < imgArea * minFrac) break
            val c2f = MatOfPoint2f(*c.toArray())
            val peri = Imgproc.arcLength(c2f, true)
            for (eps in doubleArrayOf(0.02, 0.03, 0.045)) {
                val ap = MatOfPoint2f()
                Imgproc.approxPolyDP(c2f, ap, eps * peri, true)
                if (ap.total() == 4L) {
                    val pts = ap.toArray()
                    val mp = MatOfPoint(*pts)
                    val ok = Imgproc.isContourConvex(mp) && Imgproc.contourArea(mp) > imgArea * minFrac && angleOk(pts)
                    mp.release()
                    if (ok) { best = order(pts); ap.release(); break }
                }
                ap.release()
            }
            c2f.release()
            if (best != null) break
        }
        contours.forEach { it.release() }
        return best
    }

    private fun largestRect(edges: Mat, imgArea: Double): FloatArray? {
        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(edges, contours, hier, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        val big = contours.maxByOrNull { Imgproc.contourArea(it) }
        var res: FloatArray? = null
        if (big != null) {
            val c2f = MatOfPoint2f(*big.toArray())
            val r = Imgproc.minAreaRect(c2f)
            if (r.size.width * r.size.height > imgArea * 0.25) {
                val pts = arrayOfNulls<Point>(4)
                r.points(pts)
                res = order(pts.map { it!! }.toTypedArray())
            }
            c2f.release()
        }
        contours.forEach { it.release() }
        return res
    }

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
