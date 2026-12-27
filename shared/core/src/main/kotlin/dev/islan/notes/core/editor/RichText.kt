package dev.islan.notes.core.editor

import dev.islan.notes.core.Block
import dev.islan.notes.core.Kind
import dev.islan.notes.core.media
import dev.islan.notes.core.Mark
import dev.islan.notes.core.Style

fun String.isTextBoundary(index: Int): Boolean =
    index in 0..length && (index == 0 || index == length || !this[index].isLowSurrogate())

fun CharSequence.hasValidPairs(start: Int = 0, end: Int = length): Boolean {
    var at = start
    while (at < end) {
        val char = this[at++]
        if (char.isLowSurrogate()) return false
        if (char.isHighSurrogate() && (at >= end || !this[at++].isLowSurrogate())) return false
    }
    return true
}

private fun Block.requireSelection(start: Int, end: Int) {
    require(!kind.media && kind != Kind.MIND && start <= end && text.isTextBoundary(start) && text.isTextBoundary(end))
}

private val markOrder = compareBy<Mark> { it.style }.thenBy { it.start }

private fun List<Mark>.merged(): List<Mark> {
    if (size < 2) return this
    val result = mutableListOf<Mark>()
    for (mark in sortedWith(markOrder)) {
        val last = result.lastOrNull()
        if (last != null && last.style == mark.style && mark.start <= last.end) {
            result[result.lastIndex] = last.copy(end = maxOf(mark.end, last.end))
        } else {
            result += mark
        }
    }
    return result
}

fun Block.activeStyles(start: Int, end: Int): Set<Style> {
    requireSelection(start, end)
    val position = if (start == end && start > 0) start - 1 else start
    return marks.merged().filter { it.start <= position && it.end > position && it.end >= end }
        .mapTo(mutableSetOf()) { it.style }
}

fun Block.toggleStyle(style: Style, start: Int, end: Int): Block {
    requireSelection(start, end)
    if (start == end) return this
    if (style !in activeStyles(start, end)) {
        return copy(marks = (marks + Mark(style, start, end)).merged())
    }
    val remaining = buildList {
        for (mark in marks) {
            if (mark.style != style || mark.end <= start || mark.start >= end) add(mark)
            else {
                if (mark.start < start) add(mark.copy(end = start))
                if (mark.end > end) add(mark.copy(start = end))
            }
        }
    }
    return copy(marks = remaining.merged())
}

fun Block.replaceText(start: Int, end: Int, inserted: String, typing: Set<Style>? = null): Block {
    requireSelection(start, end)
    require(inserted.hasValidPairs())
    val updated = text.replaceRange(start, end, inserted)
    if (updated == text) return this
    if (marks.isEmpty() && typing.isNullOrEmpty()) return copy(text = updated)
    val shift = inserted.length - (end - start)
    val adjusted = buildList {
        for (mark in marks) {
            if (mark.start < start) add(mark.copy(end = minOf(mark.end, start)))
            if (mark.end > end) {
                add(mark.copy(start = maxOf(mark.start, end) + shift, end = mark.end + shift))
            }
        }
        if (inserted.isNotEmpty()) {
            val inherited = typing ?: if (start == end) activeStyles(start, end)
            else marks.filter { start in it.start until it.end }.map { it.style }
            inherited.forEach { add(Mark(it, start, start + inserted.length)) }
        }
    }
    return copy(text = updated, marks = adjusted.merged())
}
