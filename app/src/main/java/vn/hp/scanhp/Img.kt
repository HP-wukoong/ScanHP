package vn.hp.scanhp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object Img {
    const val RAW_MAX = 3200

    fun decodeSampled(file: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
        val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        return scaleDown(b, maxSide)
    }

    fun scaleDown(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val r = maxSide.toFloat() / m
        val out = Bitmap.createScaledBitmap(b, (b.width * r).roundToInt().coerceAtLeast(1),
            (b.height * r).roundToInt().coerceAtLeast(1), true)
        if (out !== b) b.recycle()
        return out
    }

    /** Đọc ảnh từ Uri, xoay theo EXIF, thu nhỏ, lưu JPEG vào dst. */
    fun importTo(ctx: Context, uri: Uri, dst: File, maxSide: Int = RAW_MAX): Boolean {
        return try {
            val cr = ctx.contentResolver
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // inJustDecodeBounds luôn trả về null, chỉ đọc o.outWidth/outHeight
            var opened = false
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o); opened = true }
            if (!opened || o.outWidth <= 0) {
                Reporter.note("importTo: không đọc được kích thước (opened=$opened w=${o.outWidth}) $uri")
                return false
            }
            var s = 1
            while (max(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
            var b = cr.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
            } ?: return false
            val orient = try {
                cr.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (e: Exception) { ExifInterface.ORIENTATION_NORMAL }
            b = applyOrientation(b, orient)
            b = scaleDown(b, maxSide)
            save(b, dst, 95)
            b.recycle()
            true
        } catch (e: Throwable) {
            Reporter.error("Img.importTo", e)
            false
        }
    }

    fun applyOrientation(b: Bitmap, o: Int): Bitmap {
        val m = Matrix()
        when (o) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return b
        }
        val r = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        if (r !== b) b.recycle()
        return r
    }

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        if (deg % 360 == 0) return b
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    fun save(b: Bitmap, f: File, q: Int) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { b.compress(Bitmap.CompressFormat.JPEG, q, it) }
        if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
    }

    fun jpegBytes(b: Bitmap, q: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, q, bos)
        return bos.toByteArray()
    }

    fun rawDir(ctx: Context): File = File(ctx.cacheDir, "raw").apply { mkdirs() }
    fun newRaw(ctx: Context): File = File(rawDir(ctx), "img_${System.nanoTime()}.jpg")
}
