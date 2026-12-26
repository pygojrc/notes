package dev.islan.notes.core.archive

import dev.islan.notes.core.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ArchiveTest {
    @get:Rule val root = TemporaryFolder()
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    )
    private fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(data).joinToString("") { "%02x".format(it) }
    private val hash = sha(png)
    private val blob = Blob(hash, png.size.toLong(), "image/png")
    private val img = Block(kind = Kind.IMAGE, hash = hash)
    private val text = Block(
        text = "中文🌿\n<script> & ![bad](https://invalid)",
        marks = listOf(Mark(Style.BOLD, 0, 2), Mark(Style.ITALIC, 1, 4), Mark(Style.UNDERLINE, 0, 4))
    )
    private val doc = Document(blocks = listOf(
        text, Block(kind = Kind.CHECK, text = "已完成", checked = true),
        Block(kind = Kind.CHECK, text = "待办"), img
    ))
    private val folder = Folder(name = "相册")
    private val note = Note(
        title = "../../野餐记录", document = doc, pinned = true, color = 5,
        folderId = folder.id, createdAt = 1000, updatedAt = 2000, reminderAt = 3000
    )
    private val history = Revision(noteId = note.id, title = "历史勿导出", document = doc, savedAt = 1600)
    private val snapshot = Snapshot(
        notes = listOf(note, Note(title = "归档", archived = true), Note(title = "已删勿导出", deletedAt = 4000), Note()),
        folders = listOf(folder), history = listOf(history), blobs = listOf(blob)
    )
    private val blobs get() = root.root.resolve("blobs")
    private val input get() = root.root.resolve("backup.zip")
    private val staging get() = root.root.resolve("stage")

    @Before fun prepare() {
        blobs.mkdir()
        blobs.resolve(hash).writeBytes(png)
    }

    private class Sink : ByteArrayOutputStream() {
        var closed = false
        override fun close() { closed = true }
    }

    private fun backup(value: Snapshot = snapshot): ByteArray {
        val bytes = Sink()
        Archive.write(value, blobs, bytes)
        assertFalse(bytes.closed)
        return bytes.toByteArray()
    }

    @Test fun mediaIsStoredWithExplicitLengthAndCrcInBackupAndMarkdown() {
        for (markdown in listOf(false, true)) {
            input.outputStream().use {
                if (markdown) Archive.markdown(snapshot, blobs, it) else Archive.write(snapshot, blobs, it)
            }
            ZipFile(input).use { zip ->
                val image = zip.entries().asSequence().single { it.name.contains(hash) }
                assertEquals(ZipEntry.STORED, image.method)
                assertEquals(blob.size, image.compressedSize)
                assertEquals(java.util.zip.CRC32().apply { update(png) }.value, image.crc)
                assertContentEquals(png, zip.getInputStream(image).use { it.readBytes() })
            }
        }
    }

    private fun unpack(zip: ByteArray): MutableMap<String, ByteArray> {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { source ->
            while (true) {
                val item = source.nextEntry ?: break
                assertNull(entries.put(item.name, source.readBytes()))
            }
        }
        return entries
    }

    private fun repack(entries: Map<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun reject(bytes: ByteArray) {
        input.writeBytes(bytes)
        assertFailsWith<Exception> { Archive.read(input, staging) }
        assertTrue(staging.listFiles().isNullOrEmpty())
        assertContentEquals(png, blobs.resolve(hash).readBytes())
    }

    private fun forged(json: String): ByteArray {
        val entries = unpack(backup())
        val data = json.toByteArray()
        val old = entries.getValue("snapshot.json")
        entries["snapshot.json"] = data
        entries["manifest.json"] = entries.getValue("manifest.json").decodeToString()
            .replace(sha(old), sha(data)).toByteArray()
        return repack(entries)
    }

    @Test fun roundTripRetainsEveryFieldAndDeduplicatesImages() {
        input.writeBytes(backup())
        ZipFile(input).use {
            assertEquals(3, it.size())
            assertNotNull(it.getEntry("blobs/$hash"))
        }
        assertEquals(snapshot, Archive.read(input, staging))
        assertContentEquals(png, staging.resolve(hash).readBytes())
    }

    @Test fun emptyAndHistoryOnlyPhotosRoundTrip() {
        listOf(
            Snapshot(emptyList(), emptyList(), emptyList(), emptyList()),
            snapshot.copy(notes = listOf(note.copy(document = Document())))
        ).forEach { expected ->
            input.writeBytes(backup(expected))
            assertEquals(expected, Archive.read(input, root.newFolder()))
        }
    }

    @Test fun rejectsCentralDirectoryDamageTruncationAndTrailingJunk() {
        val zip = backup()
        reject(zip.copyOf(zip.size - 5))
        reject(zip + byteArrayOf(0))
        reject(zip.copyOf(5))
        val index = zip.toString(Charsets.ISO_8859_1).lastIndexOf("manifest.json")
        assertTrue(index > 0)
        reject(zip.clone().apply { this[index] = 'x'.code.toByte() })
    }

    @Test fun rejectsUnknownVersionMissingExtraDuplicateAndUnsafeEntries() {
        val source = unpack(backup())
        val manifest = source.getValue("manifest.json").decodeToString()
        assertContains(manifest, "\"version\":1")
        reject(repack(source + ("manifest.json" to manifest.replace("\"version\":1", "\"version\":2").toByteArray())))
        source.keys.forEach { reject(repack(source - it)) }
        listOf("../escape", "/escape", "blobs/../escape", "blobs\\escape", "other", "blobs/${"a".repeat(64)}").forEach {
            reject(repack(source + (it to png)))
        }
        assertFalse(root.root.resolve("escape").exists())
        val zip = repack(source + ("manifesz.json" to source.getValue("manifest.json")))
        reject(zip.toString(Charsets.ISO_8859_1).replace("manifesz.json", "manifest.json").toByteArray(Charsets.ISO_8859_1))
    }

    @Test fun verifiesBothSnapshotAndImageHashesEvenWhenZipCrcIsValid() {
        val source = unpack(backup())
        val json = source.getValue("snapshot.json").decodeToString()
        reject(repack(source + ("snapshot.json" to json.replace("野餐记录", "篡改内容").toByteArray())))
        reject(repack(source + ("blobs/$hash" to png.clone().apply { this[40]++ })))
        reject(repack(source + ("blobs/$hash" to png.copyOf(4))))
    }

    @Test fun refusesInconsistentGraphsAndInvalidDocumentsWithRecomputedHashes() {
        val docs = listOf(
            doc.copy(version = 2), doc.copy(blocks = emptyList()), Document(blocks = listOf(text, text)),
            Document(blocks = listOf(text.copy(checked = true))), Document(blocks = listOf(img.copy(hash = null))),
            Document(blocks = listOf(text.copy(hash = hash))), Document(blocks = listOf(img.copy(text = "bad"))),
            Document(blocks = listOf(text.copy(marks = listOf(Mark(Style.BOLD, 0, 999))))),
            Document(blocks = listOf(text.copy(marks = listOf(Mark(Style.BOLD, 3, 4))))),
            Document(blocks = listOf(text.copy(marks = listOf(Mark(Style.ITALIC, 2, 2)))))
        )
        val bad = listOf(
            snapshot.copy(notes = listOf(note, note)), snapshot.copy(notes = listOf(note.copy(id = "../note"))),
            snapshot.copy(notes = listOf(note.copy(color = 6))), snapshot.copy(folders = emptyList()),
            snapshot.copy(folders = listOf(folder.copy(name = "  "))),
            snapshot.copy(history = listOf(history.copy(noteId = newId()))),
            snapshot.copy(history = listOf(history, history)), snapshot.copy(blobs = emptyList()),
            snapshot.copy(blobs = listOf(blob, blob)), snapshot.copy(blobs = listOf(blob.copy(mime = "image/jpeg"))),
            snapshot.copy(blobs = listOf(blob.copy(hash = "../escape"))),
            snapshot.copy(blobs = listOf(blob.copy(size = 0L)))
        ) + docs.map { snapshot.copy(notes = listOf(note.copy(document = it))) }
        bad.forEach {
            assertFailsWith<Exception> { backup(it) }
            reject(forged(wire.encodeToString(it)))
        }
    }

    @Test fun rejectsUnknownMissingAndRepeatedJsonMembers() {
        val json = wire.encodeToString(snapshot)
        reject(forged(json.replaceFirst("{", "{\"unsafe\":1,")))
        reject(forged(json.replaceFirst("\"pinned\":true,", "")))
        reject(forged(json.replaceFirst("\"color\":5", "\"color\":1,\"color\":5")))
        reject(forged(json.replaceFirst("中文", "\\ud800")))
    }

    @Test fun enforcesSizeBudgetBeforeExtracting() {
        val source = unpack(backup())
        reject(repack(source + ("snapshot.json" to ByteArray(8 * 1024 * 1024 + 1))))
        reject(repack(source + ("blobs/$hash" to ByteArray(16 * 1024 * 1024 + 1))))
        assertFailsWith<Exception> { backup(snapshot.copy(blobs = listOf(blob.copy(size = 16L * 1024 * 1024 + 1)))) }
        assertFailsWith<Exception> { backup(snapshot.copy(folders = listOf(folder.copy(name = "a".repeat(101))))) }
        val tooLong = note.copy(title = "文".repeat(44000))
        reject(forged(wire.encodeToString(snapshot.copy(notes = listOf(tooLong)))))
        val tooLarge = note.copy(document = Document(blocks = listOf(Block(text = "x".repeat(1024 * 1024)))))
        assertFailsWith<Exception> { backup(snapshot.copy(notes = listOf(tooLarge))) }
        val title = note.copy(title = "a".repeat(128 * 1024))
        input.writeBytes(backup(snapshot.copy(notes = listOf(title))))
        assertEquals(title, Archive.read(input, staging).notes.single())
    }

    @Test fun neverOverwritesExistingStagingFiles() {
        input.writeBytes(backup())
        staging.mkdir()
        val before = "existing".toByteArray()
        staging.resolve(hash).writeBytes(before)
        assertFailsWith<Exception> { Archive.read(input, staging) }
        assertContentEquals(before, staging.resolve(hash).readBytes())
    }

    @Test fun exportDetectsMissingAndCorruptedFilesAndWriteFailures() {
        blobs.resolve(hash).delete()
        assertFailsWith<Exception> { backup() }
        blobs.resolve(hash).writeBytes(png.clone().apply { this[42]++ })
        assertFailsWith<Exception> { backup() }
        blobs.resolve(hash).writeBytes(png)
        assertFailsWith<IOException> {
            Archive.write(snapshot, blobs, object : java.io.OutputStream() {
                override fun write(b: Int) { throw IOException("设备空间不足") }
            })
        }
    }

    @Test fun markdownExportsVisibleNotesOnlyWithSafeNamesRichTextAndRelativeImages() {
        val sink = Sink()
        Archive.markdown(snapshot, blobs, sink)
        assertFalse(sink.closed)
        val entries = unpack(sink.toByteArray())
        assertEquals(4, entries.size)
        assertTrue(entries.keys.none { ".." in it || it.startsWith("/") })
        val markdown = entries.filterKeys { it.endsWith(".md") }.values.joinToString { it.decodeToString() }
        assertContains(markdown, "- [x] 已完成")
        assertContains(markdown, "- [ ] 待办")
        assertContains(markdown, "归档")
        assertFalse("历史勿导出" in markdown)
        assertFalse("已删勿导出" in markdown)
        assertFalse("<script>" in markdown)
        assertFalse("![bad](https://invalid)" in markdown)
        assertContains(markdown, "<u>")
        assertContains(markdown, "<strong>")
        assertContains(markdown, "<em>")
        assertContains(markdown, "(images/$hash.png)")
        assertContentEquals(png, entries.getValue("images/$hash.png"))
    }

    @Test fun rejectsUnusableFolderRowsBeforeDatabaseInsert() {
        val invalid = listOf(
            listOf(folder, Folder(name = folder.name)),
            listOf(folder.copy(name = " 相册 ")),
            listOf(folder.copy(name = "清\u0000单"))
        )
        for (folders in invalid) {
            val value = snapshot.copy(folders = folders)
            reject(forged(wire.encodeToString(value)))
            assertFailsWith<Exception> { backup(value) }
        }
    }

    @Test fun rejectsWrongCentralOffsetEvenIfPayloadStillMatches() {
        val bytes = backup()
        val entryName = bytes.toString(Charsets.ISO_8859_1).lastIndexOf("snapshot.json")
        assertTrue(entryName > 46)
        bytes[entryName - 4]++
        reject(bytes)
    }

    @Test fun rollsBackEarlierImagesIfLastHashFailsAndKeepsPrivateHistoryOutOfMarkdown() {
        val other = png.clone().apply { this[50]++ }
        val checksum = sha(other)
        val otherBlob = Blob(checksum, other.size.toLong(), "image/png")
        blobs.resolve(checksum).writeBytes(other)
        val value = snapshot.copy(
            blobs = listOf(blob, otherBlob),
            history = listOf(history.copy(document = Document(blocks = listOf(img.copy(hash = checksum)))))
        )
        val parts = unpack(backup(value))
        reject(repack(parts + ("blobs/$checksum" to png)))
        val markdown = Sink()
        Archive.markdown(value, blobs, markdown)
        assertEquals(setOf("images/$hash.png"), unpack(markdown.toByteArray()).keys.filter { it.startsWith("images/") }.toSet())
    }

    @Test fun markdownNamesAreDescriptiveAndDistinctWithoutUsingPathsFromTitles() {
        val value = snapshot.copy(notes = listOf(note, note.copy(id = newId())))
        val sink = Sink()
        Archive.markdown(value, blobs, sink)
        val files = unpack(sink.toByteArray()).keys.filter { it.endsWith(".md") }
        assertEquals(2, files.size)
        assertTrue(files.all { "野餐记录" in it && "/" !in it && ".." !in it && "\\" !in it })
    }

    @Test fun rejectsMetadataBudgetExhaustionOnExportAndImport() {
        val text = "a".repeat(980000)
        val document = Document(blocks = listOf(Block(text = text)))
        val notes = List(9) { Note(document = document) }
        assertFailsWith<Exception> { backup(Snapshot(notes, emptyList(), emptyList(), emptyList())) }
        val nested = "[".repeat(80) + "]".repeat(80)
        reject(forged(nested))
        val tooMany = "[" + List(60001) { "{}" }.joinToString(",") + "]"
        reject(forged(tooMany))
    }

    @Test fun exportingNeverCreatesAnUnreadableArchiveForExcessiveEmptyFolders() {
        val folders = List(60000) { Folder(name = it.toString()) }
        assertFailsWith<Exception> { backup(Snapshot(emptyList(), folders, emptyList(), emptyList())) }
    }

    @Test fun malformedUtf16NeverBecomesQuietReplacementCharacters() {
        val broken = "x\ud800y"
        val invalid = listOf(
            snapshot.copy(notes = listOf(note.copy(title = broken))),
            snapshot.copy(folders = listOf(folder.copy(name = broken))),
            snapshot.copy(history = listOf(history.copy(title = broken))),
            snapshot.copy(notes = listOf(note.copy(document = Document(blocks = listOf(Block(text = broken))))))
        )
        invalid.forEach { value -> assertFailsWith<Exception> { backup(value) } }
        val long = "🌿\t\\\"\n".repeat(3000)
        val valid = snapshot.copy(notes = listOf(note.copy(title = long)))
        input.writeBytes(backup(valid))
        assertEquals(valid, Archive.read(input, staging))
    }
}
