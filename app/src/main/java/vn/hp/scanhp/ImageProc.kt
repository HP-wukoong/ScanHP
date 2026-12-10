package vn.hp.scanhp

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object ImageProc {
    /** Thẻ ID-1 (CCCD, GPLX, BHYT…) 85.6 × 53.98 mm ở 600 dpi. */
    const val CARD_W = 2022
    const val CARD_H = 1275
    private const val MAX_OUT = 3508

    /** Nắn phẳng phối cảnh theo 4 góc (toạ độ pixel). */
    fun warp(src: Bitmap, q: FloatArray, card: Boolean): Bitmap {
        var p = q
        var w = max(hypot(p[2] - p[0], p[3] - p[1]), hypot(p[4] - p[6], p[5] - p[7])).toDouble()
        var h = max(hypot(p[6] - p[0], p[7] - p[1]), hypot(p[4] - p[2], p[5] - p[3])).toDouble()
        if (card) {
            if (h > w) {
                // xoay để cạnh dài nằm ngang: BL,TL,TR,BR
                p = floatArrayOf(p[6], p[7], p[0], p[1], p[2], p[3], p[4], p[5])
            }
            w = CARD_W.toDouble(); h = CARD_H.toDouble()
        } else {
            val isFull = isFullRect(p, src.width, src.height)
            if (isFull) return Img.scaleDown(src.copy(Bitmap.Config.ARGB_8888, true), MAX_OUT)
            val m = max(w, h)
            if (m > MAX_OUT) { val r = MAX_OUT / m; w *= r; h *= r }
        }
        val wi = w.toInt().coerceAtLeast(8); val hi = h.toInt().coerceAtLeast(8)
        if (!App.cvReady) return Bitmap.createScaledBitmap(src, wi, hi, true)

        val srcM = Mat()
        Utils.bitmapToMat(src, srcM)
        val from = MatOfPoint2f(Point(p[0].toDouble(), p[1].toDouble()), Point(p[2].toDouble(), p[3].toDouble()),
            Point(p[4].toDouble(), p[5].toDouble()), Point(p[6].toDouble(), p[7].toDouble()))
        val to = MatOfPoint2f(Point(0.0, 0.0), Point(wi - 1.0, 0.0), Point(wi - 1.0, hi - 1.0), Point(0.0, hi - 1.0))
        val m = Imgproc.getPerspectiveTransform(from, to)
        val dst = Mat()
        Imgproc.warpPerspective(srcM, dst, m, Size(wi.toDouble(), hi.toDouble()), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        val out = Bitmap.createBitmap(wi, hi, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(dst, out)
        srcM.release(); from.release(); to.release(); m.release(); dst.release()
        return out
    }

    private fun isFullRect(p: FloatArray, w: Int, h: Int): Boolean {
        val tol = 2f
        return p[0] <= tol && p[1] <= tol && p[2] >= w - tol && p[3] <= tol &&
                p[4] >= w - tol && p[5] >= h - tol && p[6] <= tol && p[7] >= h - tol
    }

    fun filter(bmp: Bitmap, f: Filter): Bitmap {
        if (f == Filter.ORIGINAL || !App.cvReady) return bmp
        val rgba = Mat()
        Utils.bitmapToMat(bmp, rgba)
        val rgb = Mat()
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        rgba.release()
        val out: Mat = when (f) {
            Filter.AUTO -> {
                val ch = ArrayList<Mat>()
                Core.split(rgb, ch)
                val res = ArrayList<Mat>()
                val lut = contrastLut(55.0, 1.35)
                for (c in ch) { val d = bgDivide(c); Core.LUT(d, lut, d); res.add(d); c.release() }
                lut.release()
                val m = Mat(); Core.merge(res, m); res.forEach { it.release() }; m
            }
            Filter.ENHANCE -> {
                val lab = Mat()
                Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
                val ch = ArrayList<Mat>()
                Core.split(lab, ch)
                val clahe = Imgproc.createCLAHE(2.0, Size(8.0, 8.0))
                clahe.apply(ch[0], ch[0])
                Core.merge(ch, lab); ch.forEach { it.release() }
                val m = Mat()
                Imgproc.cvtColor(lab, m, Imgproc.COLOR_Lab2RGB); lab.release()
                val blur = Mat()
                Imgproc.GaussianBlur(m, blur, Size(0.0, 0.0), 2.2)
                Core.addWeighted(m, 1.6, blur, -0.6, 0.0, m); blur.release()
                m
            }
            Filter.GRAY -> {
                val g = Mat(); Imgproc.cvtColor(rgb, g, Imgproc.COLOR_RGB2GRAY)
                val d = bgDivide(g); g.release()
                val lut = contrastLut(50.0, 1.3); Core.LUT(d, lut, d); lut.release()
                d
            }
            Filter.BW -> {
                val g = Mat(); Imgproc.cvtColor(rgb, g, Imgproc.COLOR_RGB2GRAY)
                val d = bgDivide(g); g.release()
                var block = (min(d.cols(), d.rows()) / 45) or 1
                if (block < 15) block = 15
                val t = Mat()
                Imgproc.adaptiveThreshold(d, t, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 12.0)
                d.release(); t
            }
            Filter.ORIGINAL -> rgb.clone()
        }
        rgb.release()
        val res = Bitmap.createBitmap(out.cols(), out.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(out, res)
        out.release()
        return res
    }

    /** Ước lượng nền (bóng, giấy ngả màu) ở 1/4 độ phân giải rồi chia để làm trắng nền. */
    private fun bgDivide(ch: Mat): Mat {
        val small = Mat()
        val sw = max(1.0, ch.cols() / 4.0); val sh = max(1.0, ch.rows() / 4.0)
        Imgproc.resize(ch, small, Size(sw, sh), 0.0, 0.0, Imgproc.INTER_AREA)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(7.0, 7.0))
        Imgproc.dilate(small, small, k); k.release()
        Imgproc.medianBlur(small, small, 21)
        val bg = Mat()
        Imgproc.resize(small, bg, ch.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
        small.release()
        val out = Mat()
        Core.divide(ch, bg, out, 255.0)
        bg.release()
        return out
    }

    /** Đường cong tương phản: kéo mực đậm hơn, nền giữ trắng. */
    private fun contrastLut(lo: Double, gamma: Double): Mat {
        val b = ByteArray(256)
        for (i in 0 until 256) {
            val v = ((i - lo) / (255.0 - lo)).coerceIn(0.0, 1.0)
            b[i] = (255.0 * v.pow(gamma)).toInt().coerceIn(0, 255).toByte()
        }
        val lut = Mat(1, 256, CvType.CV_8UC1)
        lut.put(0, 0, b)
        return lut
    }
}
