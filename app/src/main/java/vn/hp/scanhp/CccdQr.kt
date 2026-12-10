package vn.hp.scanhp

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.TimeUnit

/** Đọc mã QR trên CCCD gắn chip: số|số CMND cũ|họ tên|ngày sinh|giới tính|địa chỉ|ngày cấp */
object CccdQr {
    class Info(val id: String, val oldId: String, val name: String, val dob: String, val sex: String, val addr: String, val issued: String) {
        fun summary(): String = buildString {
            append("Số CCCD: ").append(id)
            if (oldId.isNotBlank()) append("\nSố CMND cũ: ").append(oldId)
            append("\nHọ tên: ").append(name)
            append("\nNgày sinh: ").append(dob).append("   Giới tính: ").append(sex)
            append("\nNơi thường trú: ").append(addr)
            if (issued.isNotBlank()) append("\nNgày cấp: ").append(issued)
        }
    }

    fun parse(s: String): Info? {
        val p = s.trim().split("|")
        if (p.size < 6 || !p[0].trim().matches(Regex("\\d{9,12}"))) return null
        return Info(p[0].trim(), p.getOrElse(1) { "" }.trim(), p.getOrElse(2) { "" }.trim(), fmt(p.getOrElse(3) { "" }),
            p.getOrElse(4) { "" }.trim(), p.getOrElse(5) { "" }.trim(), fmt(p.getOrElse(6) { "" }))
    }

    private fun fmt(d: String): String {
        val t = d.trim()
        return if (t.length == 8 && t.all { it.isDigit() }) "${t.substring(0, 2)}/${t.substring(2, 4)}/${t.substring(4)}" else t
    }

    fun scan(bmp: Bitmap): Info? {
        val scanner = BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        )
        try {
            val res = Tasks.await(scanner.process(InputImage.fromBitmap(bmp, 0)), 10, TimeUnit.SECONDS)
            for (b in res) {
                val info = b.rawValue?.let { parse(it) }
                if (info != null) return info
            }
        } catch (e: Exception) {
        } finally {
            scanner.close()
        }
        return null
    }
}
