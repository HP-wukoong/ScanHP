package vn.hp.scanhp

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Trình ghi PDF tối giản: mỗi trang là 1 ảnh JPEG nhúng trực tiếp (DCTDecode),
 * không nén lại → nhanh, nhẹ, giữ đúng chất lượng đã chọn.
 */
object JpegPdf {
    class PageImg(
        val jpeg: ByteArray, val iw: Int, val ih: Int,
        val pageW: Float, val pageH: Float,
        val x: Float, val y: Float, val w: Float, val h: Float
    )

    fun write(file: File, count: Int, provider: (Int) -> PageImg) {
        file.parentFile?.mkdirs()
        val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
        var pos = 0L
        val offsets = LongArray(2 + 3 * count)
        fun w(s: String) { val b = s.toByteArray(Charsets.ISO_8859_1); out.write(b); pos += b.size }
        fun f(v: Float) = String.format(Locale.US, "%.2f", v)
        try {
            w("%PDF-1.4\n")
            val bin = byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte())
            out.write(bin); pos += bin.size

            offsets[0] = pos
            w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
            val kids = (0 until count).joinToString(" ") { "${3 + it * 3} 0 R" }
            offsets[1] = pos
            w("2 0 obj\n<< /Type /Pages /Kids [$kids] /Count $count >>\nendobj\n")

            for (i in 0 until count) {
                val pg = provider(i)
                val po = 3 + i * 3; val co = po + 1; val io = po + 2
                offsets[po - 1] = pos
                w("$po 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(pg.pageW)} ${f(pg.pageH)}] " +
                        "/Resources << /XObject << /Im0 $io 0 R >> >> /Contents $co 0 R >>\nendobj\n")
                val content = "q ${f(pg.w)} 0 0 ${f(pg.h)} ${f(pg.x)} ${f(pg.y)} cm /Im0 Do Q"
                offsets[co - 1] = pos
                w("$co 0 obj\n<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
                offsets[io - 1] = pos
                w("$io 0 obj\n<< /Type /XObject /Subtype /Image /Width ${pg.iw} /Height ${pg.ih} " +
                        "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${pg.jpeg.size} >>\nstream\n")
                out.write(pg.jpeg); pos += pg.jpeg.size
                w("\nendstream\nendobj\n")
            }
            val xref = pos
            val total = offsets.size + 1
            val sb = StringBuilder()
            sb.append("xref\n0 $total\n0000000000 65535 f \n")
            for (o in offsets) sb.append(String.format(Locale.US, "%010d 00000 n \n", o))
            sb.append("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
            w(sb.toString())
        } finally {
            out.close()
        }
    }
}
