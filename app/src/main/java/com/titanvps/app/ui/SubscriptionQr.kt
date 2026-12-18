package com.titanvps.app.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.titanvps.app.data.SubscriptionImport
import com.titanvps.app.ui.kit.SecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ConfirmSubscriptionImport(viewModel: MainViewModel) {
    val replacement by viewModel.replacement.collectAsState()
    if (replacement != null) AlertDialog(
        onDismissRequest = { viewModel.finishImport(false) },
        title = { Text("Заменить подписку?") },
        text = { Text("После проверки нового ключа Titan VPS переключится на него. Если ключ не подойдёт, текущая подписка сохранится.") },
        confirmButton = { TextButton({ viewModel.finishImport(true) }) { Text("Заменить") } },
        dismissButton = { TextButton({ viewModel.finishImport(false) }) { Text("Отмена") } },
    )
}

@Composable
internal fun SubscriptionQrButton(
    viewModel: MainViewModel,
    busy: Boolean,
    current: String? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var display by remember(current) { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(viewModel::importSubscription)
    }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            reading = true
            try {
                val text = withContext(Dispatchers.IO) {
                    runCatching { readQr(context.contentResolver, uri) }.getOrNull()
                }
                if (text == null) viewModel.qrError() else viewModel.importSubscription(text)
            } finally { reading = false }
        }
    }
    SecondaryButton(
        when {
            reading -> "Читаем…"
            current != null -> "QR-код подписки"
            else -> "QR-код"
        },
        { menu = true }, modifier, icon = Icons.Filled.QrCodeScanner, enabled = !busy && !reading,
    )
    if (menu) AlertDialog(
        onDismissRequest = { menu = false },
        title = { Text("QR-код подписки") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Откройте QR-код в личном кабинете или на другом устройстве. После сканирования подписка добавится в Titan VPS.")
                SecondaryButton("Сканировать камерой", {
                    menu = false
                    scanner.launch(
                        ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setOrientationLocked(false).setBeepEnabled(false).setBarcodeImageEnabled(false)
                            .setPrompt("Наведите камеру на QR-код подписки Titan VPS"),
                    )
                })
                SecondaryButton("Выбрать изображение", {
                    menu = false
                    images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
                if (current != null) SecondaryButton("Показать мой QR-код", { menu = false; display = true })
            }
        },
        confirmButton = { TextButton({ menu = false }) { Text("Отмена") } },
    )
    if (display && current != null) AlertDialog(
        onDismissRequest = { display = false },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("Мой QR-код") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SubscriptionCode(current)
                Text("Отсканируйте в Titan VPS на своём устройстве. Код даёт доступ к вашей подписке.")
            }
        },
        confirmButton = { TextButton({ display = false }) { Text("Закрыть") } },
    )
}

// Sample before allocating pixels, even for an original high-resolution camera photo.
private fun readQr(resolver: ContentResolver, uri: Uri): String? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    if (opts.outWidth !in 1..65536 || opts.outHeight !in 1..65536) return null
    opts.inJustDecodeBounds = false
    opts.inSampleSize = 1
    opts.inPreferredConfig = Bitmap.Config.ARGB_8888
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
    val image = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    val w = image.width
    val h = image.height
    val pixels = try {
        IntArray(w * h).also { image.getPixels(it, 0, w, 0, 0, w, h) }
    } finally { image.recycle() }
    return SubscriptionImport.read(w, h, pixels)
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
