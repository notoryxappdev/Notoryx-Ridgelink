package app.ridgelink.ui

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

object QrBitmaps {
    fun encode(text: String, size: Int = 512): Bitmap {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        return bitmap
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun parseHex(value: String): ByteArray {
    val clean = value.trim().removePrefix("0x").replace(" ", "")
    if (clean.isEmpty()) return ByteArray(0)
    require(clean.length % 2 == 0) { "PSK hex must have an even length" }
    return clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
