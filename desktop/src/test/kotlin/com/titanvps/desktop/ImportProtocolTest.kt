package com.titanvps.desktop

import java.awt.image.BufferedImage
import java.io.*
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test

class ImportProtocolTest {
    private val url = "https://api.titanvps.vip/sub/ExampleKey_QR?x=A%2Fb&test=01"

    @Test fun installerArgumentsAndUntrustedCommands() {
        for (scheme in listOf("titan", "titanvps")) {
            assertEquals(url, ImportProtocol.fromArgs(arrayOf("--import-url", "$scheme://import/$url")))
        }
        assertNull(ImportProtocol.fromArgs(arrayOf("--import-url", "titan://import/$url", "--elevated")))
        assertNull(ImportProtocol.fromArgs(arrayOf("--import-url", "file:///test")))
        assertNull(ImportProtocol.fromArgs(arrayOf("--import-url", "titan://import/https://wrong.test/key")))
        assertNull(ImportProtocol.fromArgs(arrayOf("--import-url", url)))
        assertNull(ImportProtocol.fromArgs(arrayOf("--autostart")))
    }

    @Test fun encryptedWindowsHandoff() {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val buffer = ByteArrayOutputStream()
        ImportProtocol.send(DataOutputStream(buffer), url)
        val data = buffer.toByteArray()
        assertFalse(String(data, Charsets.ISO_8859_1).contains("ExampleKey_QR"))
        assertEquals(url, ImportProtocol.receive(DataInputStream(ByteArrayInputStream(data))))
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        assertNull(ImportProtocol.receive(DataInputStream(ByteArrayInputStream(data))))
        assertNull(ImportProtocol.receive(DataInputStream(ByteArrayInputStream(byteArrayOf(1, 0, 0, 0)))))
    }

    @Test fun readsPlainCabinetQrFromScreenshot() {
        val screenshot = BufferedImage(1600, 900, BufferedImage.TYPE_INT_RGB)
        val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(url, com.google.zxing.BarcodeFormat.QR_CODE, 290, 290)
        for (y in 0 until 290) for (x in 0 until 290) screenshot.setRGB(x + 830, y + 320, if (matrix[x, y]) 0 else -1)
        val file = File.createTempFile("titan-test-qr", ".png")
        try {
            ImageIO.write(screenshot, "png", file)
            assertEquals(url, QrImages.file(file))
        } finally { file.delete() }
    }
}
