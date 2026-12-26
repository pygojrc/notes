package dev.islan.notes.core.editor

import dev.islan.notes.core.Block
import dev.islan.notes.core.Document
import dev.islan.notes.core.Kind
import dev.islan.notes.core.media
import dev.islan.notes.core.Note
import dev.islan.notes.core.newId

fun Document.updateBlock(block: Block): Document {
    val index = blocks.indexOfFirst { it.id == block.id }
    if (index < 0 || blocks[index] == block) return this
    return copy(blocks = blocks.toMutableList().apply { set(index, block) })
}

fun Document.insertAfter(id: String?, block: Block): Document {
    require(blocks.none { it.id == block.id })
    val index = blocks.indexOfFirst { it.id == id }
    val target = if (index == -1) blocks.size else index + 1
    return copy(blocks = blocks.toMutableList().apply { add(target, block) })
}

fun Document.addCheck(id: String?): Document {
    val current = blocks.firstOrNull { it.id == id }
    if (current?.kind == Kind.TEXT && current.text.isEmpty()) {
        return updateBlock(current.copy(kind = Kind.CHECK))
    }
    return insertAfter(id, Block(kind = Kind.CHECK))
}

fun Document.splitCheck(id: String, position: Int): Document {
    val current = blocks.first { it.id == id }
    require(current.kind == Kind.CHECK && current.text.isTextBoundary(position))
    if (current.text.isEmpty()) return updateBlock(current.copy(kind = Kind.TEXT, checked = false))
    val left = current.replaceText(position, current.text.length, "")
    val right = current.replaceText(0, position, "").copy(id = newId(), checked = false)
    return updateBlock(left).insertAfter(id, right)
}

fun Document.removeBlock(id: String): Document {
    val kept = blocks.filterNot { it.id == id }
    if (kept.size == blocks.size) return this
    return copy(blocks = if (kept.any { !it.kind.media }) kept else kept + Block())
}

class EditHistory(note: Note, private val limit: Int = 64) {
    private val id = note.id
    private var current = note
    private val past = ArrayDeque<Note>()
    private val future = ArrayDeque<Note>()
    private var cost = 0L
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    init { require(limit > 0) }

    fun push(note: Note): Boolean {
        require(note.id == id)
        if (note.title == current.title && note.document == current.document) return false
        future.clear()
        remember(current)
        current = note
        return true
    }

    private fun Note.weight() = title.length + document.blocks.sumOf {
        it.text.length.toLong() + 64L + it.marks.size * 24L
    }

    private fun remember(note: Note) {
        past.addLast(note)
        cost += note.weight()
        while (past.size > limit || past.size > 1 && cost > 4_000_000L) {
            cost -= past.removeFirst().weight()
        }
    }

    private fun content(base: Note) = base.copy(title = current.title, document = current.document)

    fun undo(base: Note): Note {
        require(base.id == id)
        if (canUndo) {
            future.addLast(current)
            current = past.removeLast()
            cost -= current.weight()
        }
        return content(base)
    }

    fun redo(base: Note): Note {
        require(base.id == id)
        if (canRedo) {
            remember(current)
            current = future.removeLast()
        }
        return content(base)
    }
}
