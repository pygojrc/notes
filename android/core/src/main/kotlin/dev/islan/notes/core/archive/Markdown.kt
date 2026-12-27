package dev.islan.notes.core.archive

import dev.islan.notes.core.*

internal fun Blob.markdownPath() = (if (mime == VOICE_MIME) "audio/" else "images/") + "$hash.${extensions.getValue(mime)}"

internal fun Note.markdownName(): String {
    val shortTitle = title.asSequence().filter { it.isLetterOrDigit() }.take(36).joinToString("")
    return if (shortTitle.isBlank()) "$id.md" else "$shortTitle-$id.md"
}

internal fun Note.renderMarkdown(mediaPath: (String) -> String) = buildString {
    if (title.isNotEmpty()) {
        append("# ")
        escape(title, 0, title.length)
        append("\n\n")
    }
    for (block in document.blocks) {
        if (block.kind == Kind.VOICE) {
            append("[录音](").append(mediaPath(requireNotNull(block.hash))).append(')')
        } else if (block.kind == Kind.IMAGE || block.kind == Kind.INK) {
            append(if (block.kind == Kind.INK) "![涂鸦](" else "![图片](").append(mediaPath(requireNotNull(block.hash))).append(')')
        } else {
            if (block.kind == Kind.CHECK) append(if (block.checked) "- [x] " else "- [ ] ")
            styledText(block)
        }
        append("\n\n")
    }
}

private fun StringBuilder.escape(s: String, start: Int, end: Int) {
    for (index in start until end) {
        when (val c = s[index]) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '\n' -> append("<br>\n")
            '\r' -> append("&#13;")
            '\\', '`', '*', '_', '{', '}', '[', ']', '(', ')', '#', '+', '-', '.', '!', '|', '~' -> append('\\').append(c)
            else -> append(c)
        }
    }
}

private val tags = mapOf(Style.BOLD to "strong", Style.ITALIC to "em", Style.UNDERLINE to "u")

private fun StringBuilder.styledText(block: Block) {
    val changes = sortedMapOf<Int, IntArray>()
    fun change(index: Int, style: Style, delta: Int) {
        changes.getOrPut(index) { IntArray(Style.entries.size) }[style.ordinal] += delta
    }
    for (mark in block.marks) {
        change(mark.start, mark.style, 1)
        change(mark.end, mark.style, -1)
    }
    val active = IntArray(Style.entries.size)
    var start = 0
    for ((end, delta) in changes) {
        if (start < end) {
            val styles = Style.entries.filter { active[it.ordinal] > 0 }
            for (style in styles) append('<').append(tags.getValue(style)).append('>')
            escape(block.text, start, end)
            for (style in styles.asReversed()) append("</").append(tags.getValue(style)).append('>')
        }
        for (i in active.indices) active[i] += delta[i]
        start = end
    }
    escape(block.text, start, block.text.length)
}
