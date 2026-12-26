package dev.islan.notes.core

import org.junit.Test
import kotlin.test.*

class ChangesTest {
    private val note = Note(title = "晨光", createdAt = 31, reminderAt = 71)

    @Test fun trashIsRecoverableAndDoesNotKeepAlarm() {
        val original = note.copy(archived = true, pinned = true)
        val trashed = original.applyChange(Change.Trash, 42)
        assertNull(trashed.reminderAt)
        assertEquals(42L, trashed.deletedAt)
        val restored = trashed.applyChange(Change.Restore, 51)
        assertEquals(original.copy(reminderAt = null, updatedAt = 51), restored)
    }

    @Test fun movesNeverChangeContentAndColorsAreBounded() {
        val folder = newId()
        val modified = note.applyChange(Change.Move(folder), 44)
            .applyChange(Change.Pin(true), 45)
            .applyChange(Change.Paint(5), 46)
            .applyChange(Change.Archive(true), 47)
        assertEquals(note.copy(folderId = folder, pinned = true, color = 5, archived = true, updatedAt = 47), modified)
        assertFalse(note.changedContent(modified))
        assertFailsWith<IllegalArgumentException> { note.applyChange(Change.Paint(6), 49) }
    }

    @Test fun historyPreservesIdentityAndCannotCrossNotes() {
        val old = Revision(noteId = note.id, title = "旧标题", document = Document(), savedAt = 31)
        val restored = note.withRevision(old, 80)
        assertTrue(note.changedContent(restored))
        assertEquals(note.copy(title = old.title, document = old.document, updatedAt = 80), restored)
        assertFailsWith<IllegalArgumentException> { note.withRevision(old.copy(noteId = newId()), 81) }
    }

    @Test fun sizeGuardNeverTruncatesInput() {
        note.validateSize()
        assertFailsWith<java.nio.charset.CharacterCodingException> { note.copy(title = "\uD800").validateSize() }
        assertFailsWith<IllegalArgumentException> { note.copy(title = "岛".repeat(50_000)).validateSize() }
        val big = Document(blocks = listOf(Block(text = "笺".repeat(400_000))))
        assertFailsWith<IllegalArgumentException> { note.copy(document = big).validateSize() }
        assertFalse(Note().hasContent())
        assertTrue(Note(document = Document(blocks = listOf(Block(kind = Kind.CHECK)))).hasContent())
    }
}
