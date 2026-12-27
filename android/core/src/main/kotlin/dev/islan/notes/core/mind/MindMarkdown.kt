package dev.islan.notes.core.mind

import dev.islan.notes.core.Note

fun mindMarkdown(note: Note): String = buildString {
    val tree = MindTree(note.document)
    if (note.title.isNotEmpty()) {
        append("# ")
        literal(note.title)
        append("\n\n")
    }
    for (node in note.document.blocks) {
        repeat(tree.level(node.id) - 1) { append("  ") }
        append("- ")
        literal(node.text)
        append('\n')
    }
}

private fun StringBuilder.literal(value: String) {
    for (char in value) when (char) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '\n' -> append("<br>")
        '\r' -> append("&#13;")
        '\\', '`', '*', '_', '{', '}', '[', ']', '(', ')', '#', '+', '-', '.', '!', '|', '~' -> append('\\').append(char)
        else -> append(char)
    }
}
