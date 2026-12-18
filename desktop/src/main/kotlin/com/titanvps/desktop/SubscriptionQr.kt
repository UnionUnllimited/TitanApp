package com.titanvps.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max

internal object QrImages {
    fun choose(): File? {
        val window = Frame.getFrames().firstOrNull { it.isShowing && it.title == "Titan VPS" }
        val dialog = FileDialog(window, "Выберите изображение с QR-кодом", FileDialog.LOAD)
        return try {
            dialog.isVisible = true
            dialog.files.firstOrNull()
        } finally { dialog.dispose() }
    }

    /** Read only on request, and keep the screenshot in memory. */
    fun clipboard(): String? {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (!clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
            return clipboard.getData(DataFlavor.stringFlavor) as? String
        }
        val img = clipboard.getData(DataFlavor.imageFlavor) as? Image ?: return null
        val w = img.getWidth(null)
        val h = img.getHeight(null)
        if (w !in 1..65536 || h !in 1..65536) return null
        val ratio = minOf(1.0, 2560.0 / max(w, h))
        val buffer = BufferedImage(max(1, (w * ratio).toInt()), max(1, (h * ratio).toInt()), BufferedImage.TYPE_INT_RGB)
        val graphics = buffer.createGraphics()
        try {
            graphics.drawImage(img, 0, 0, buffer.width, buffer.height, java.awt.Color.WHITE, null)
        } finally { graphics.dispose() }
        return read(buffer)
    }

    fun file(file: File): String? {
        if (!file.isFile || file.length() !in 1L..64L * 1024 * 1024) return null
        val input = ImageIO.createImageInputStream(file) ?: return null
        input.use {
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                val side = max(reader.getWidth(0), reader.getHeight(0))
                if (side !in 1..65536) return null
                val step = (side + 2559) / 2560
                val params = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
                return read(reader.read(0, params))
            } finally { reader.dispose() }
        }
    }

    private fun read(image: BufferedImage): String? {
        val w = image.width
        val h = image.height
        val pixels = image.getRGB(0, 0, w, h, null, 0, w)
        return SubscriptionImport.read(w, h, pixels)
    }
}

@Composable
internal fun SubscriptionQrButton(state: AppState, modifier: Modifier = Modifier) {
    val current = state.subscription?.url
    var menu by remember { mutableStateOf(false) }
    var display by remember(current) { mutableStateOf(false) }
    SecondaryButton(
        when {
            state.readingQr -> "Читаем…"
            current != null -> "QR-код подписки"
            else -> "QR-код"
        },
        { menu = true }, modifier, icon = Icons.Default.QrCodeScanner, height = 50.dp,
        enabled = !state.busy && !state.readingQr,
    )
    if (menu) TitanDialog(
        { menu = false }, "QR-код подписки",
        "Откройте QR-код в кабинете и сделайте снимок экрана. Можно вставить снимок из буфера обмена или выбрать картинку.",
        icon = Icons.Default.QrCodeScanner,
        buttons = {
            PrimaryButton("Вставить из буфера", { menu = false; state.importQr() })
            SecondaryButton("Выбрать изображение", {
                menu = false
                QrImages.choose()?.let { state.importQr(it) }
            })
            if (current != null) SecondaryButton("Показать мой QR-код", { menu = false; display = true })
            SecondaryButton("Отмена", { menu = false }, tint = Palette.colors.secondary)
        },
    )
    if (display && current != null) TitanDialog(
        { display = false }, "Мой QR-код",
        "Отсканируйте в Titan VPS на своём устройстве. Код даёт доступ к вашей подписке.",
        content = { SubscriptionCode(current) },
        buttons = { SecondaryButton("Закрыть", { display = false }) },
    )
}

@Composable
internal fun ConfirmSubscriptionImport(state: AppState) {
    if (state.replacingSubscription) TitanDialog(
        { state.finishImport(false) }, "Заменить подписку?",
        "После проверки нового ключа Titan VPS переключится на него. Если ключ не подойдёт, текущая подписка сохранится.",
        buttons = {
            PrimaryButton("Заменить", { state.finishImport(true) })
            SecondaryButton("Отмена", { state.finishImport(false) }, tint = Palette.colors.secondary)
        },
    )
}

@Composable
private fun SubscriptionCode(url: String) {
    val code = remember(url) { SubscriptionImport.qr(url) }
    if (code == null) {
        Text("Ссылка слишком длинная для QR-кода")
        return
    }
    Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
        drawRect(Color.White)
        val cell = (size.minDimension / code.width).toInt().coerceAtLeast(1).toFloat()
        val left = ((size.width - cell * code.width) / 2).toInt().toFloat()
        val top = ((size.height - cell * code.height) / 2).toInt().toFloat()
        for (y in 0 until code.height) for (x in 0 until code.width) {
            if (code[x, y]) drawRect(Color.Black, Offset(left + cell * x, top + cell * y), Size(cell, cell))
        }
    }
}
