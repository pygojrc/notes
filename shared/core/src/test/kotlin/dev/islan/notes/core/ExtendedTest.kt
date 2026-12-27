package dev.islan.notes.core

import dev.islan.notes.core.archive.Archive
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.test.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ExtendedTest {
    @get:Rule val root = TemporaryFolder()
    private val parent = Folder(name = "项目")
    private val child = Folder(name = "旅程", parentId = parent.id)
    private val a = Block(kind = Kind.MIND, text = "路线")
    private val b = Block(kind = Kind.MIND, text = "沿江", parentId = a.id)
    private val note = Note(document = Document(blocks = listOf(a, b)), tags = listOf("工作"), favorite = true, openedAt = 2)
    private val base = Snapshot(listOf(note), listOf(parent, child), emptyList(), emptyList())

    private fun archive(data: Snapshot): ByteArray = ByteArrayOutputStream().also { Archive.write(data, root.root, it) }.toByteArray()

    @Test fun preservesPreviousEncoding() {
        val old = wire.encodeToString(Note())
        assertFalse(old.contains("tags"))
        assertFalse(old.contains("sourceHash"))
        assertFalse(wire.encodeToString(parent).contains("parentId"))
    }

    @Test fun extendedRoundTripUsesV2() {
        val bytes = archive(base)
        ZipInputStream(bytes.inputStream()).use {
            it.nextEntry
            assertContains(it.readBytes().decodeToString(), "\"version\":2")
        }
        val src = root.newFile().apply { writeBytes(bytes) }
        assertEquals(base, Archive.read(src,root.newFolder()))
    }

    @Test fun rejectFolderLoopsTagsAndOrphanNodes() {
        val invalid = listOf(base.copy(folders = listOf(parent.copy(parentId = child.id),child)),
            base.copy(notes = listOf(note.copy(tags = listOf("A","A")))),
            base.copy(notes = listOf(note.copy(document = Document(blocks = listOf(a,b.copy(parentId = newId())))))),
            base.copy(notes = listOf(note.copy(document = Document(blocks = listOf(a,Block()))))))
        invalid.forEach { assertFailsWith<IllegalArgumentException> { archive(it) } }
    }

    @Test fun everyAttachmentParticipatesInLifetime() {
        val ink = Block(kind = Kind.INK, hash = "a".repeat(64), sourceHash = "b".repeat(64))
        val clip = Block(kind = Kind.VOICE, hash = "c".repeat(64), durationMs = 3200, peaks = listOf(10, 30))
        assertEquals(setOf(ink.hash,ink.sourceHash,clip.hash),Document(blocks = listOf(ink,clip)).hashes().toSet<String?>())
    }
}
