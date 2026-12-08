package com.titanvps.app.ui

/**
 * The little Markdown docs/PRIVACY-ANDROID.md is written in, as blocks [PrivacySheet] shows:
 * `#` headings, paragraphs (their lines joined), `- ` list items (continued by the lines under
 * them) and **bold**. A link shows only its text: nothing opens from the policy.
 */
internal object PolicyMarkdown {

    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Paragraph(val text: String) : Block
        data class Item(val text: String) : Block
    }

    /** A run of text, bold or not. */
    data class Span(val text: String, val bold: Boolean)

    private val HEADING = Regex("^(#{1,6})\\s+(.+)$")
    private val ITEM = Regex("^ {0,3}[-*+]\\s+(.+)$")
    private val LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")

    fun parse(markdown: String): List<Block> {
        val blocks = mutableListOf<Block>()
        var text: StringBuilder? = null
        var item = false
        fun flush() {
            val t = text?.toString()?.trim()
            if (!t.isNullOrEmpty()) blocks += if (item) Block.Item(t) else Block.Paragraph(t)
            text = null
        }
        for (raw in markdown.replace("\r\n", "\n").split('\n')) {
            val line = raw.trimEnd()
            val heading = HEADING.matchEntire(line)
            val listItem = ITEM.matchEntire(line)
            when {
                line.isBlank() -> flush()
                heading != null -> {
                    flush()
                    blocks += Block.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
                }
                listItem != null -> {
                    flush()
                    text = StringBuilder(listItem.groupValues[1].trim())
                    item = true
                }
                text != null -> text?.append(' ')?.append(line.trim())
                else -> {
                    text = StringBuilder(line.trim())
                    item = false
                }
            }
        }
        flush()
        return blocks
    }

    /** [text] as plain and **bold** runs; a link as its text, `code` without the backticks. */
    fun spans(text: String): List<Span> {
        val plain = LINK.replace(text, "$1").replace("`", "")
        val parts = plain.split("**")
        // An unpaired ** stays as it is.
        val paired = if (parts.size % 2 == 0) parts.dropLast(2) + (parts[parts.size - 2] + "**" + parts.last()) else parts
        return paired.mapIndexedNotNull { i, part -> part.takeIf { it.isNotEmpty() }?.let { Span(it, bold = i % 2 == 1) } }
    }
}
