package dev.islan.notes.data

import dev.islan.notes.core.Note
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SaveSessionTest {
    @Test fun coalescePreservesTheLatestEditAndOneCheckpoint() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val original = Note(title = "旧")
        val writes = mutableListOf<Pair<String, Boolean>>()
        val session = SaveSession(original, this) { note, checkpoint ->
            entered.complete(Unit)
            release.await()
            writes += note.title to checkpoint
        }
        session.change(original.copy(title = "甲"))
        assertTrue(session.pending)
        withTimeout(3000) { entered.await() }
        session.change(original.copy(title = "乙"))
        session.change(original.copy(title = "丙"))
        release.complete(Unit)
        assertTrue(session.flush())
        assertEquals(listOf("甲" to true, "丙" to false), writes)
        assertFalse(session.pending)
        assertNull(session.error)
    }

    @Test fun failedWriteNeedsRetryAndCannotAcknowledgeLoss() = runBlocking {
        val note = Note()
        var fail = true
        val writes = mutableListOf<String>()
        val session = SaveSession(note, this) { next, _ ->
            check(!fail) { "磁盘已满" }
            writes += next.title
        }
        session.change(note.copy(title = "重要草稿"))
        assertFalse(session.flush())
        assertTrue(session.error.orEmpty().contains("磁盘已满"))
        assertTrue(writes.isEmpty())
        fail = false
        session.retry()
        assertTrue(session.flush())
        assertEquals(listOf("重要草稿"), writes)
        assertNull(session.error)
    }
}
