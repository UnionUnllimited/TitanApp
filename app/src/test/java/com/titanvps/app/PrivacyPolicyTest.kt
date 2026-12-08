package com.titanvps.app

import com.titanvps.app.ui.PolicyMarkdown
import com.titanvps.app.ui.PolicyMarkdown.Block
import com.titanvps.app.ui.PolicyMarkdown.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The privacy policy the app shows: docs/PRIVACY-ANDROID.md (an asset, see app/build.gradle.kts). */
class PrivacyPolicyTest {

    private val policy: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "docs/PRIVACY-ANDROID.md") }
            .first { it.isFile }
            .readText()
    }

    @Test
    fun theShippedPolicyNamesNoGitHub() {
        assertFalse(policy.contains("github", ignoreCase = true))
    }

    @Test
    fun theShippedPolicyReadsAsBlocks() {
        val blocks = PolicyMarkdown.parse(policy)
        assertEquals(Block.Heading(1, "Политика конфиденциальности Titan VPS для Android"), blocks.first())
        val sections = blocks.filterIsInstance<Block.Heading>().filter { it.level == 2 }.map { it.text }
        assertTrue(sections.toString(), sections.containsAll(listOf("Коротко", "Что передаётся и кому", "Изменения")))
        // No Markdown left over: list marks, heading marks, bold marks.
        for (block in blocks) {
            val text = when (block) {
                is Block.Heading -> block.text
                is Block.Paragraph -> block.text
                is Block.Item -> block.text
            }
            assertFalse(text, text.startsWith("- ") || text.startsWith("#") || text.contains("\n"))
            assertFalse(text, PolicyMarkdown.spans(text).any { "**" in it.text })
        }
        // The update item, joined from its lines, with its name in bold.
        val updates = blocks.filterIsInstance<Block.Item>().single { it.text.startsWith("**Обновления приложения**") }
        assertTrue(updates.text, updates.text.contains("Yandex Object Storage (Yandex Cloud) напрямую"))
        assertEquals(Span("Обновления приложения", bold = true), PolicyMarkdown.spans(updates.text).first())
    }

    @Test
    fun blocks() {
        val md = """
            # Title

            First line of a paragraph
            and its second line.

            ## Section
            - **One** — an item
              that goes on.
            - Two
            * Three
            Not an item: the item's text goes on.

            Last paragraph.
        """.trimIndent()
        assertEquals(
            listOf(
                Block.Heading(1, "Title"),
                Block.Paragraph("First line of a paragraph and its second line."),
                Block.Heading(2, "Section"),
                Block.Item("**One** — an item that goes on."),
                Block.Item("Two"),
                Block.Item("Three Not an item: the item's text goes on."),
                Block.Paragraph("Last paragraph."),
            ),
            PolicyMarkdown.parse(md),
        )
        assertEquals(listOf(Block.Paragraph("a b")), PolicyMarkdown.parse("a\r\nb\r\n"))
        assertTrue(PolicyMarkdown.parse("\n \n").isEmpty())
    }

    @Test
    fun spans() {
        assertEquals(
            listOf(Span("Серверу подписки", true), Span(" — ключ и ", false), Span("модель", true)),
            PolicyMarkdown.spans("**Серверу подписки** — ключ и **модель**"),
        )
        assertEquals(listOf(Span("plain", false)), PolicyMarkdown.spans("plain"))
        // A link is its text only; code loses its backticks.
        assertEquals(listOf(Span("see the bot and code", false)), PolicyMarkdown.spans("see [the bot](https://example.com) and `code`"))
        // An unpaired ** stays as it is.
        assertEquals(listOf(Span("a ", false), Span("b", true), Span(" c ** d", false)), PolicyMarkdown.spans("a **b** c ** d"))
        assertEquals(listOf(Span("2 ** 3", false)), PolicyMarkdown.spans("2 ** 3"))
    }
}
