package dev.islan.notes.core.editor

import dev.islan.notes.core.*
import kotlin.test.*

class EditingTest {
    private val first = Block(text = "旅行")
    private val item = Block(kind = Kind.CHECK, text = "买火车票", checked = true, marks = listOf(Mark(Style.BOLD, 1, 4)))
    private val image = Block(kind = Kind.IMAGE, hash = "a".repeat(64))
    private val doc = Document(blocks = listOf(first, item, image))

    @Test fun splitChecklistPreservesMarksAndIdentity() {
        val split = doc.splitCheck(item.id, 2)
        val (old, next) = split.blocks.drop(1)
        assertEquals(item.copy(text = "买火", marks = listOf(Mark(Style.BOLD, 1, 2))), old)
        assertTrue(next.id != old.id && !next.checked)
        assertEquals(Kind.CHECK, next.kind)
        assertEquals("车票", next.text)
        assertEquals(listOf(Mark(Style.BOLD, 0, 2)), next.marks)
        assertEquals(image, split.blocks.last())
        val empty = doc.splitCheck(item.id, 4).blocks[2]
        assertEquals(Kind.TEXT, doc.insertAfter(item.id, empty).splitCheck(empty.id, 0).blocks[2].kind)
    }

    @Test fun insertingCheckboxOnEmptyAndNonemptyParagraphs() {
        val blank = Block()
        val transformed = Document(blocks = listOf(blank)).addCheck(blank.id)
        assertEquals(listOf(blank.copy(kind = Kind.CHECK)), transformed.blocks)
        val added = doc.addCheck(first.id)
        assertEquals(Kind.CHECK, added.blocks[1].kind)
        assertEquals(doc, added.removeBlock(added.blocks[1].id))
        assertEquals(listOf(first, item.copy(checked = false), image), doc.updateBlock(item.copy(checked = false)).blocks)
    }

    @Test fun insertionAndDeletionNeverDiscardNeighboursOrFinalEditableBlock() {
        val original = Document(blocks = listOf(first))
        assertEquals(listOf(first, image), original.insertAfter(first.id, image).blocks)
        val onlyPicture = original.insertAfter(first.id, image).removeBlock(first.id)
        assertTrue(onlyPicture.blocks.contains(image))
        assertEquals(Kind.TEXT, onlyPicture.blocks.last().kind)
        assertEquals(Kind.TEXT, original.removeBlock(first.id).blocks.single().kind)
        assertEquals(doc, doc.removeBlock("missing"))
        assertFailsWith<IllegalArgumentException> { doc.insertAfter(first.id, item) }
    }

    @Test fun undoRedoMovesOnlyContentsAndAChangeDropsRedo() {
        val a = Note(document = doc, title = "行程")
        val b = a.copy(title = "钟楼", document = doc.removeBlock(image.id))
        val history = EditHistory(a)
        assertFalse(history.canUndo || history.canRedo)
        assertTrue(history.push(b))
        assertFalse(history.push(b.copy(color = 1)))
        assertEquals(a.copy(color = 2), history.undo(b.copy(color = 2)))
        assertEquals(b.copy(pinned = true), history.redo(a.copy(pinned = true)))
        history.undo(b)
        assertTrue(history.push(a.copy(title = "临时")))
        assertFalse(history.canRedo)
        assertFailsWith<IllegalArgumentException> { history.push(Note()) }
    }

    @Test fun historyRespectsEntryLimit() {
        val original = Note()
        val history = EditHistory(original, limit = 2)
        repeat(4) { history.push(original.copy(title = it.toString())) }
        assertEquals("2", history.undo(original).title)
        assertEquals("1", history.undo(original).title)
        assertFalse(history.canUndo)
        assertEquals("1", history.undo(original).title)
        assertEquals("2", history.redo(original).title)
        assertEquals("3", history.redo(original).title)
        assertFalse(history.canRedo)
    }

    @Test fun largeNotesBoundTheMemoryRetainedByUndo() {
        val original = Note(document = Document(blocks = listOf(Block(text = "x".repeat(900_000)))))
        val history = EditHistory(original)
        repeat(25) { history.push(original.copy(title = "版本$it")) }
        var count = 0
        while (history.canUndo) {
            history.undo(original)
            count++
        }
        assertTrue(count in 1..5)
    }
}
