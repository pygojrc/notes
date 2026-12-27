package dev.islan.notes.core.voice

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = "968ef38e-949d-4985-bd5d-4bd92813a521"
    private val other = "9e6d2674-2021-489e-88df-d125960d4aaf"
    private val draft get() = VoiceDraft(folder.root, id)
    private val raw get() = File(folder.root, "$id.pcm")
    private val example = "524946462401000057415645666d74201000000001000100803e0000007d0000020010006461746100010000"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray() + ByteArray(256)

    @Test
    fun strictPcmHeaderAndWholeSamples() {
        val file = folder.newFile()
        file.writeBytes(example)
        assertEquals(8L, validateVoice(file))
        for (index in 0 until 44) {
            file.writeBytes(example.clone().also { it[index] = (it[index] + 1).toByte() })
            assertThrows(IllegalArgumentException::class.java) { validateVoice(file) }
        }
        for (bad in listOf(example.copyOf(45), example.copyOf(200), example + 0, byteArrayOf())) {
            file.writeBytes(bad)
            assertThrows(IllegalArgumentException::class.java) { validateVoice(file) }
        }
        assertThrows(IllegalArgumentException::class.java) { validateVoice(folder.root) }
    }

    @Test
    fun littleEndianPcmSurvivesPauseAndPartialFrameAfterCrash() {
        val samples = ShortArray(1600) { if (it % 2 == 0) 0x1234 else Short.MIN_VALUE }
        draft.writer().use { it.append(samples, samples.size) }
        raw.appendBytes(byteArrayOf(42))
        val recovered = draft.inspect()
        assertEquals(100L, recovered.durationMs)
        assertEquals(100, recovered.peaks.maxOrNull())
        draft.writer().use { it.append(ShortArray(800), 800) }
        val result = draft.export()
        assertEquals(150L, validateVoice(result.file))
        assertEquals(150L, result.info.durationMs)
        assertArrayEquals(byteArrayOf(0x34, 0x12, 0, -128), result.file.readBytes().copyOfRange(44, 48))
        assertEquals(0, result.info.peaks.last())
        assertEquals(result.info, draft.inspect())
    }

    @Test
    fun immutableHandoffRetriesAndClearsOnlyRequestedDraft() {
        val second = VoiceDraft(folder.root, other)
        for (voice in listOf(draft, second)) {
            voice.writer().use { it.append(ShortArray(800) { 16384 }, 800) }
        }
        val failed = draft.export()
        val contents = failed.file.readBytes()
        failed.file.delete()
        assertArrayEquals(contents, draft.export().file.readBytes())
        assertEquals(setOf(id, other), VoiceDraft.available(folder.root).toSet())
        draft.clear()
        assertFalse(raw.exists())
        assertFalse(failed.file.exists())
        assertEquals(listOf(other), VoiceDraft.available(folder.root))
        assertEquals(50L, second.inspect().durationMs)
    }

    @Test
    fun recoversWithoutUnboundedWaveMemoryAndStopsAtLimit() {
        val samples = ShortArray(1600) { (it * 37).toShort() }
        draft.writer().use { writer ->
            repeat(350) { writer.append(samples, samples.size) }
            assertTrue(writer.info.peaks.size in 1..128)
            assertTrue(writer.info.peaks.all { it in 0..100 })
            assertEquals(35000L, writer.info.durationMs)
        }
        val size = 16L * 1024 * 1024
        RandomAccessFile(raw, "rw").use { it.setLength(size - 44 - 10) }
        draft.writer().use {
            it.append(samples, samples.size)
            assertTrue(it.info.full)
        }
        val complete = draft.export()
        assertEquals(size, complete.file.length())
        assertEquals((size - 44) / 32, validateVoice(complete.file))
        complete.file.appendBytes(byteArrayOf(0, 0))
        assertThrows(IllegalArgumentException::class.java) { validateVoice(complete.file) }
    }

    @Test
    fun concurrentWritesCannotClobberAndCleanupStaysInItsBoundary() {
        val unrelated = folder.newFile("other-data.bin")
        draft.writer().use {
            it.append(ShortArray(800), 800)
            assertTrue(runCatching { draft.writer().close() }.isFailure)
        }
        assertEquals(50L, draft.inspect().durationMs)
        val wave = draft.export().file
        VoiceDraft.clearAll(folder.root)
        assertTrue(unrelated.isFile)
        assertFalse(wave.exists())
        assertFalse(raw.exists())
    }

    @Test
    fun missingEmptyOversizedAndUnsafeDraftsCannotExport() {
        assertThrows(IllegalArgumentException::class.java) { VoiceDraft(folder.root, "../oops") }
        assertThrows(IllegalArgumentException::class.java) { draft.export() }
        draft.writer().use { it.append(ShortArray(10), 10) }
        assertThrows(IllegalArgumentException::class.java) { draft.export() }
        RandomAccessFile(raw, "rw").use { it.setLength(16L * 1024 * 1024) }
        assertThrows(IllegalArgumentException::class.java) { draft.inspect() }
    }
}
