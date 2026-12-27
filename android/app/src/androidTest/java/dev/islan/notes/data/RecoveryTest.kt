package dev.islan.notes.data

import android.database.sqlite.SQLiteFullException
import androidx.test.platform.app.InstrumentationRegistry
import dev.islan.notes.core.*
import dev.islan.notes.core.archive.Archive
import dev.islan.notes.core.voice.VoiceDraft
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = newId() + ".db"
    private val root = File(context.cacheDir, newId())

    private fun isolated(test: suspend (Store) -> Unit) {
        try {
            root.mkdirs()
            runBlocking { openStore(context, name).use { test(it) } }
        } finally {
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    @Test fun recoveryWhenSpaceRunsOutAfterPublishingAndWhenImportIsInterrupted() = isolated { store ->
        val before = Note(title = "必须保留", tags = listOf("原标签"))
        store.save(before, false)
        val normal = Transfer(root,store)
        val source = VoiceDraft(root,newId())
        source.writer().use { it.append(ShortArray(16000),16000) }
        val clip = source.export()
        val hash = normal.addVoice(clip.file,1000)
        val block = Block(kind = Kind.VOICE, hash = hash, durationMs = 1000, peaks = clip.info.peaks)
        val note = Note(document = Document(blocks = listOf(block)))
        val input = Snapshot(listOf(note),emptyList(),emptyList(),listOf(Blob(hash,clip.file.length(),VOICE_MIME)))
        val zip = File(root,"backup.zip")
        val images = normal.image(hash).parentFile!!
        zip.outputStream().use { Archive.write(input,images,it) }
        val invalid = File(root,"mismatch.zip")
        invalid.outputStream().use {
            val wrong = note.copy(document = Document(blocks = listOf(block.copy(durationMs = 500))))
            Archive.write(input.copy(notes = listOf(wrong)),images,it)
        }
        assertTrue(runCatching { invalid.inputStream().use { normal.prepare(it) } }.isFailure)
        assertTrue(normal.image(hash).delete())
        val staged = zip.inputStream().use { normal.prepare(it) }
        val restarted = Transfer(root,store)
        restarted.clearStaging()
        assertFalse(staged.stage.exists())
        assertEquals(listOf(before),store.snapshot().notes)
        val noSpace = Transfer(root, object : Store by store {
            override suspend fun replace(snapshot: Snapshot) {
                assertTrue(normal.image(hash).isFile)
                throw SQLiteFullException("测试写满")
            }
        })
        zip.inputStream().use { noSpace.prepare(it) }.use { ready ->
            assertTrue(runCatching { noSpace.restore(ready) }.exceptionOrNull() is SQLiteFullException)
        }
        assertEquals(listOf(before),store.snapshot().notes)
        assertFalse(normal.image(hash).exists())
        val interrupted = Transfer(root, object : Store by store {
            override suspend fun replace(snapshot: Snapshot) { throw Error("模拟进程离开，跳过正常回滚") }
        })
        val pending = zip.inputStream().use { interrupted.prepare(it) }
        assertTrue(runCatching { interrupted.restore(pending) }.exceptionOrNull() is Error)
        assertTrue(normal.image(hash).exists())
        val reopen = Transfer(root,store)
        reopen.clearStaging()
        assertFalse(normal.image(hash).exists())
        assertEquals(listOf(before),store.snapshot().notes)
        zip.inputStream().use { reopen.prepare(it) }.use { ready -> reopen.restore(ready) }
        assertEquals(note, store.get(note.id))
        assertTrue(normal.image(hash).isFile)
    }

    @Test fun placeholderParagraphDoesNotTurnAMediaNoteIntoText() = isolated { store ->
        val transfer = Transfer(root,store)
        val source = VoiceDraft(root,newId())
        source.writer().use { it.append(ShortArray(16000),16000) }
        val recording = source.export()
        val id = transfer.addVoice(recording.file,1000)
        val audio = Block(kind = Kind.VOICE, hash = id, durationMs = 1000, peaks = recording.info.peaks)
        val note = Note(document = Document(blocks = listOf(Block(),audio,Block())))
        store.save(note,false)
        assertTrue(store.watch(Query(type = ContentFilter.TEXT)).first().isEmpty())
        assertEquals(note.id,store.watch(Query(type = ContentFilter.VOICE)).first().single().id)
        store.save(note.copy(document = Document(blocks = listOf(audio,Block(text = "海风")))),false)
        assertEquals(note.id,store.watch(Query(type = ContentFilter.TEXT)).first().single().id)
    }

    @Test fun batchLabelsAreAtomicAndDeletedTagsAreHidden() = isolated { store ->
        val first = Note(title = "清晨",tags = listOf("草稿"))
        val full = Note(title = "黄昏",tags = (1..20).map(Int::toString))
        store.save(first,false)
        store.save(full,false)
        val ids = linkedSetOf(first.id,full.id)
        assertTrue(runCatching { store.batch(ids,Change.Labels(listOf("海浪"),add = true)) }.isFailure)
        assertEquals(first, store.get(first.id))
        store.batch(ids,Change.Labels(listOf("20"),add = true))
        assertEquals(listOf("草稿","20"),store.get(first.id)?.tags)
        store.batch(setOf(first.id),Change.Trash)
        assertFalse("草稿" in store.labels().first())
    }
}
