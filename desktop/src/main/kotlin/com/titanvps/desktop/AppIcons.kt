package com.titanvps.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.image.BufferedImage
import java.awt.image.MultiResolutionImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.swing.ImageIcon
import javax.swing.filechooser.FileSystemView

/**
 * Programs' own icons for «Раздельное туннелирование», as Explorer shows them
 * (FileSystemView.getSystemIcon), one per path for as long as the app runs; read off the UI
 * thread. None (not Windows, no such file, no icon): the row keeps its generic tile.
 */
object AppIcons {
    private const val SIZE = 32
    private val NONE = Any()
    private val cache = ConcurrentHashMap<String, Any>()

    /** The icon already read for [path]; null when it isn't (yet) or there is none. */
    fun cached(path: String): ImageBitmap? = cache[path.lowercase()] as? ImageBitmap

    /** The icon of the file or folder at [path], read once. */
    fun load(path: String): ImageBitmap? {
        val key = path.lowercase()
        cache[key]?.let { return it as? ImageBitmap }
        val icon = if (isWindows) runCatching { read(File(path)) }.getOrNull() else null
        cache[key] = icon ?: NONE
        return icon
    }

    private fun read(file: File): ImageBitmap? {
        if (!file.exists()) return null
        val icon = FileSystemView.getFileSystemView().getSystemIcon(file, SIZE * 2, SIZE * 2) ?: return null
        // The sharpest variant Windows has up to twice the row's size (high-DPI screens).
        val image = ((icon as? ImageIcon)?.image as? MultiResolutionImage)?.getResolutionVariant(SIZE * 2.0, SIZE * 2.0)
        val w = image?.getWidth(null)?.takeIf { it > 0 } ?: icon.iconWidth
        val h = image?.getHeight(null)?.takeIf { it > 0 } ?: icon.iconHeight
        if (w <= 0 || h <= 0) return null
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            if (image != null) g.drawImage(image, 0, 0, w, h, null) else icon.paintIcon(null, g, 0, 0)
        } finally {
            g.dispose()
        }
        return out.toComposeImageBitmap()
    }
}
