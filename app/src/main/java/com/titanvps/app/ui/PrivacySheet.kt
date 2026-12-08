package com.titanvps.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.titanvps.app.ui.theme.ProvideTitanTextScale
import com.titanvps.app.ui.theme.Titan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** docs/PRIVACY-ANDROID.md, put into the app's assets by Gradle (app/build.gradle.kts). */
internal const val PRIVACY_ASSET = "privacy-android.md"

/** Политика конфиденциальности, inside the app (Настройки and О приложении). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PrivacySheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val palette = Titan.palette
    // null while it is read; empty: it couldn't be.
    val blocks by produceState<List<PolicyMarkdown.Block>?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open(PRIVACY_ASSET).bufferedReader().use { it.readText() } }
                .map(PolicyMarkdown::parse)
                .getOrDefault(emptyList())
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.background,
    ) {
        // The sheet is a window of its own: the app's text size inside it too.
        ProvideTitanTextScale {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val list = blocks
                when {
                    list == null -> Unit
                    list.isEmpty() -> Text(
                        "Не удалось открыть политику конфиденциальности",
                        color = palette.textSecondary,
                        fontSize = 15.sp,
                    )
                    else -> list.forEach { PolicyBlock(it) }
                }
            }
        }
    }
}

@Composable
private fun PolicyBlock(block: PolicyMarkdown.Block) {
    when (block) {
        is PolicyMarkdown.Block.Heading -> Text(
            styled(block.text),
            Modifier.padding(top = 8.dp),
            fontSize = if (block.level == 1) 22.sp else 17.sp,
            lineHeight = if (block.level == 1) 28.sp else 22.sp,
            fontWeight = FontWeight.Bold,
        )
        is PolicyMarkdown.Block.Paragraph -> Text(styled(block.text), fontSize = 15.sp, lineHeight = 21.sp)
        is PolicyMarkdown.Block.Item -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("•", color = Titan.palette.primary, fontSize = 15.sp, lineHeight = 21.sp)
            Text(styled(block.text), fontSize = 15.sp, lineHeight = 21.sp)
        }
    }
}

private fun styled(text: String): AnnotatedString = buildAnnotatedString {
    PolicyMarkdown.spans(text).forEach { span ->
        if (span.bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) } else append(span.text)
    }
}
