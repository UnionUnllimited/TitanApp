package com.titanvps.app.data

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URLDecoder

/** A QR or an OS launch must contain one whole link. Only a manual paste can search arbitrary text. */
internal object SubscriptionImport {
    const val PREFIX = "titan://import/"
    private val action = Regex("""^titan(?:vps)?://(?:import|add)(?=[/?])""", RegexOption.IGNORE_CASE)

    fun parse(text: String, allowed: (String) -> Boolean): String? {
        if (text.length > 8192) return null
        val raw = text.trim()
        val match = action.find(raw)
        val candidate = if (match == null) raw else {
            val value = raw.substring(match.value.length).removePrefix("/")
            when {
                value.startsWith("?url=") -> decode(value.substring(5).substringBefore('&'))
                value.startsWith("https%3A", ignoreCase = true) -> decode(value)
                else -> value
            }
        }
        return candidate?.takeIf { it.startsWith("https://", true) && allowed(it) }
    }

    // Preserve literal + in subscription tokens, and never decode a raw https path twice.
    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrNull()

    fun qr(url: String): BitMatrix? = runCatching {
        QRCodeWriter().encode(
            PREFIX + url, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 4),
        )
    }.getOrNull()

    fun read(width: Int, height: Int, pixels: IntArray): String? {
        val source = RGBLuminanceSource(width, height, pixels)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        for (frame in listOf(source, source.invert())) {
            val result = runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(frame)), hints) }
            result.getOrNull()?.let { return it.text }
        }
        return null
    }
}
