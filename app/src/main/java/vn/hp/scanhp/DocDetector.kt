package vn.hp.scanhp

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Nhận diện tờ giấy / thẻ. Trả về 8 số (TL,TR,BR,BL) theo toạ độ ảnh vào.
 *
 * v1.3: nhiều chiến lược (Canny xám, Canny theo kênh Lab, khoảng cách màu so với nền ở viền ảnh, Otsu)
 * -> mỗi chiến lược cho vài tứ giác ứng viên -> chấm điểm theo:
 *   diện tích, độ chữ nhật, và ĐỘ TƯƠNG PHẢN thật sự hai bên cạnh (6px trong/ngoài).
 * Độ tương phản giúp chọn đúng mép tờ giấy thay vì khung in bên trong, và mép thẻ thay vì màng ép nhựa.
 * Các tham số đã chỉnh trên ảnh thật (CCCD, đăng ký xe, giấy A4, màn hình).
 */
object DocDetector {

    /** Điểm của kết quả gần nhất (0..1) – dùng để lọc khung yếu khi xem trước. */
    @Volatile var lastScore: Double = 0.0

    fun detectBitmap(bmp: Bitmap, strict: Boolean = false): FloatArray? {
        if (!App.cvReady) return null
        val side = 900
        val s = min(1f, side.toFloat() / max(bmp.width, bmp.height))
        val small = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1),
            (bmp.height * s).toInt().coerceAtLeast(1), true) else bmp
        val rgba = Mat()
        Utils.bitmapToMat(small, rgba)
        if (small !== bmp) small.recycle()
        val q = detect(rgba, strict)
        rgba.release()
        if (q != null) for (i in q.indices) q[i] = q[i] / s
        return q
    }

    private class Cand(val q: FloatArray, val score: Double)

    /** src: 1, 3 hoặc 4 kênh. maxSide: cạnh dài khi phân tích (nhỏ hơn = nhanh hơn). */
    fun detect(src: Mat, strict: Boolean, maxSide: Double = 480.0): FloatArray? {
        val s = min(1.0, maxSide / max(src.cols(), src.rows()))
        val tmp = Mat()
        if (s < 1.0) Imgproc.resize(src, tmp, Size(src.cols() * s, src.rows() * s), 0.0, 0.0, Imgproc.INTER_AREA)
        else src.copyTo(tmp)
        val rgb = Mat()
        when (tmp.channels()) {
            1 -> Imgproc.cvtColor(tmp, rgb, Imgproc.COLOR_GRAY2RGB)
            4 -> Imgproc.cvtColor(tmp, rgb, Imgproc.COLOR_RGBA2RGB)
            else -> tmp.copyTo(rgb)
        }
        tmp.release()
        val w = rgb.cols(); val h = rgb.rows()
        val area = w.toDouble() * h

        val gray = Mat(); Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
        val gb = Mat(); Imgproc.GaussianBlur(gray, gb, Size(5.0, 5.0), 0.0)
        val lab = Mat(); Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
        val labF = Mat(); lab.convertTo(labF, CvType.CV_32FC3)
        Imgproc.GaussianBlur(labF, labF, Size(0.0, 0.0), 1.5)
        val labArr = FloatArray(w * h * 3); labF.get(0, 0, labArr)
        labF.release()

        val k3 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        val k7 = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
        val masks = ArrayList<Pair<Mat, Boolean>>() // (mask, isEdge)

        val bin = Mat()
        val otsu = Imgproc.threshold(gb, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        for (p in arrayOf(doubleArrayOf(otsu * 0.5, otsu), doubleArrayOf(30.0, 90.0), doubleArrayOf(75.0, 200.0))) {
            val e = Mat(); Imgproc.Canny(gb, e, p[0], p[1]); Imgproc.dilate(e, e, k3)
            Imgproc.morphologyEx(e, e, Imgproc.MORPH_CLOSE, k7); masks.add(e to true)
        }
        // Khoảng cách màu so với màu nền ước lượng từ viền ảnh
        masks.add(bgDistMask(labArr, w, h, k7) to false)
        // Canny theo từng kênh Lab (bắt được viền thẻ vàng/xanh trên nền gỗ, vải)
        run {
            val ch = ArrayList<Mat>(); Core.split(lab, ch)
            val ec = Mat.zeros(h, w, CvType.CV_8UC1)
            for (c in ch) {
                val b = Mat(); Imgproc.GaussianBlur(c, b, Size(5.0, 5.0), 0.0)
                val e = Mat(); Imgproc.Canny(b, e, 20.0, 60.0)
                Core.max(ec, e, ec); b.release(); e.release(); c.release()
            }
            Imgproc.dilate(ec, ec, k3); Imgproc.morphologyEx(ec, ec, Imgproc.MORPH_CLOSE, k7)
            masks.add(ec to true)
        }
        val closed = Mat(); Imgproc.morphologyEx(bin, closed, Imgproc.MORPH_CLOSE, k7); masks.add(closed to false)
        val inv = Mat(); Core.bitwise_not(bin, inv); Imgproc.morphologyEx(inv, inv, Imgproc.MORPH_CLOSE, k7); masks.add(inv to false)

        val cands = ArrayList<Cand>()
        for ((m, isEdge) in masks) collect(m, isEdge, labArr, w, h, area, cands)

        masks.forEach { it.first.release() }
        bin.release(); k3.release(); k7.release(); gray.release(); gb.release(); lab.release(); rgb.release()

        val minScore = if (strict) 0.55 else 0.35
        val best = cands.maxByOrNull { it.score }
        if (best == null || best.score < minScore) { lastScore = 0.0; return null }
        lastScore = best.score
        return FloatArray(8) { i -> (best.q[i] / s).toFloat() }
    }

    /** Tương thích cũ: ảnh xám. */
    fun detectGray(gray: Mat, strict: Boolean, maxSide: Double = 320.0): FloatArray? = detect(gray, strict, maxSide)

    private fun bgDistMask(lab: FloatArray, w: Int, h: Int, k7: Mat): Mat {
        val b = max(4, (min(h, w) * 0.04).toInt())
        val n = (2 * b * w + 2 * b * (h - 2 * b))
        val ls = FloatArray(n); val aS = FloatArray(n); val bS = FloatArray(n)
        var k = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (y < b || y >= h - b || x < b || x >= w - b) {
                val i = (y * w + x) * 3
                if (k < n) { ls[k] = lab[i]; aS[k] = lab[i + 1]; bS[k] = lab[i + 2]; k++ }
            }
        }
        ls.sort(0, k); aS.sort(0, k); bS.sort(0, k)
        val ml = ls[k / 2]; val ma = aS[k / 2]; val mb = bS[k / 2]
        val d = FloatArray(w * h)
        for (i in 0 until w * h) {
            val dl = lab[i * 3] - ml; val da = lab[i * 3 + 1] - ma; val db = lab[i * 3 + 2] - mb
            d[i] = sqrt(dl * dl + da * da + db * db)
        }
        val dm = Mat(h, w, CvType.CV_32FC1); dm.put(0, 0, d)
        Imgproc.GaussianBlur(dm, dm, Size(0.0, 0.0), 2.0)
        val d8 = Mat(); dm.convertTo(d8, CvType.CV_8UC1, 4.0); dm.release()
        val m = Mat(); Imgproc.threshold(d8, m, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        d8.release()
        Imgproc.morphologyEx(m, m, Imgproc.MORPH_OPEN, k7)
        return m
    }

    private fun collect(mask: Mat, isEdge: Boolean, lab: FloatArray, w: Int, h: Int, imgArea: Double, out: MutableList<Cand>) {
        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(mask, contours, hier, if (isEdge) Imgproc.RETR_LIST else Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        val sorted = contours.map { it to Imgproc.contourArea(it) }.sortedByDescending { it.second }
        for ((c, a) in sorted.take(6)) {
            if (a < imgArea * 0.06) break
            if (a > imgArea * 0.985) continue
            val q = quadFromContour(c) ?: continue
            val mp = MatOfPoint(*q.map { Point(it.x, it.y) }.toTypedArray())
            val qa = Imgproc.contourArea(mp); mp.release()
            if (qa < imgArea * 0.06) continue
            var rect = if (qa > 0) a / qa else 0.0
            if (rect > 1.2) rect = 1 / rect
            if (!angleOk(q, 0.55)) continue
            val sup = contrastSupport(lab, w, h, q)
            var touch = 0
            for (p in q) if (p.x < 3 || p.y < 3 || p.x > w - 4 || p.y > h - 4) touch++
            val score = sqrt(qa / imgArea) * 0.3 + min(1.0, rect) * 0.2 + sup * 0.5 - touch * 0.04
            out.add(Cand(order(q), score))
        }
        contours.forEach { it.release() }
    }

    private fun quadFromContour(c: MatOfPoint): Array<Point>? {
        val c2f = MatOfPoint2f(*c.toArray())
        val peri = Imgproc.arcLength(c2f, true)
        for (eps in doubleArrayOf(0.015, 0.025, 0.04, 0.06)) {
            val ap = MatOfPoint2f()
            Imgproc.approxPolyDP(c2f, ap, eps * peri, true)
            if (ap.total() == 4L) {
                val pts = ap.toArray(); val mp = MatOfPoint(*pts)
                val ok = Imgproc.isContourConvex(mp); mp.release(); ap.release()
                if (ok) { c2f.release(); return pts }
            } else ap.release()
        }
        // Bao lồi rồi xấp xỉ lại
        val hullIdx = MatOfInt(); Imgproc.convexHull(c, hullIdx)
        val src = c.toArray(); val hp = hullIdx.toArray().map { src[it] }.toTypedArray()
        hullIdx.release()
        if (hp.size >= 4) {
            val h2 = MatOfPoint2f(*hp); val hperi = Imgproc.arcLength(h2, true)
            for (eps in doubleArrayOf(0.015, 0.025, 0.04, 0.06, 0.08)) {
                val ap = MatOfPoint2f()
                Imgproc.approxPolyDP(h2, ap, eps * hperi, true)
                if (ap.total() == 4L) { val pts = ap.toArray(); ap.release(); h2.release(); c2f.release(); return pts }
                ap.release()
            }
            h2.release()
        }
        val r = Imgproc.minAreaRect(c2f); c2f.release()
        val pts = arrayOfNulls<Point>(4); r.points(pts)
        return pts.map { it!! }.toTypedArray()
    }

    /** Tỉ lệ điểm dọc 4 cạnh có khác biệt màu rõ rệt giữa trong/ngoài (6px). Cạnh chạy ra khỏi khung tính 0.6. */
    private fun contrastSupport(lab: FloatArray, w: Int, h: Int, q: Array<Point>, off: Double = 5.0, thr: Double = 14.0): Double {
        var cx = 0.0; var cy = 0.0
        for (p in q) { cx += p.x / 4; cy += p.y / 4 }
        val o = order(q)
        var tot = 0; var hit = 0.0
        for (i in 0 until 4) {
            val ax = o[i * 2].toDouble(); val ay = o[i * 2 + 1].toDouble()
            val bx = o[((i + 1) % 4) * 2].toDouble(); val by = o[((i + 1) % 4) * 2 + 1].toDouble()
            val dx = bx - ax; val dy = by - ay
            val len = sqrt(dx * dx + dy * dy)
            if (len < 1) return 0.0
            var nx = -dy / len; var ny = dx / len
            if ((cx - (ax + bx) / 2) * nx + (cy - (ay + by) / 2) * ny < 0) { nx = -nx; ny = -ny }
            val n = max(10, (len / 3).toInt())
            for (j in 0 until n) {
                val t = 0.08 + 0.84 * j / (n - 1).toDouble()
                val px = ax + dx * t; val py = ay + dy * t
                val xi = (px + nx * off).toInt(); val yi = (py + ny * off).toInt()
                val xo = (px - nx * off).toInt(); val yo = (py - ny * off).toInt()
                tot++
                if (xi in 0 until w && yi in 0 until h && xo in 0 until w && yo in 0 until h) {
                    val a = (yi * w + xi) * 3; val b = (yo * w + xo) * 3
                    val dl = lab[a] - lab[b]; val da = lab[a + 1] - lab[b + 1]; val db = lab[a + 2] - lab[b + 2]
                    if (sqrt(dl * dl + da * da + db * db) > thr) hit += 1.0
                } else hit += 0.6
            }
        }
        return if (tot == 0) 0.0 else hit / tot
    }

    /** Loại các tứ giác méo quá. */
    private fun angleOk(p: Array<Point>, lim: Double): Boolean {
        val o = order(p)
        for (i in 0 until 4) {
            val ax = o[((i + 3) % 4) * 2] - o[i * 2]; val ay = o[((i + 3) % 4) * 2 + 1] - o[i * 2 + 1]
            val cx = o[((i + 1) % 4) * 2] - o[i * 2]; val cy = o[((i + 1) % 4) * 2 + 1] - o[i * 2 + 1]
            val n = sqrt(((ax * ax + ay * ay) * (cx * cx + cy * cy)).toDouble())
            if (n == 0.0) return false
            if (abs((ax * cx + ay * cy) / n) > lim) return false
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
