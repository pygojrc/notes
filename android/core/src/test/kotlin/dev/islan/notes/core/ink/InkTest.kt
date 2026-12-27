package dev.islan.notes.core.ink

import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.test.*

class InkTest {
    private val trace = InkStroke(
        Brush.PEN, 0xff006b4e.toInt(), 15,
        listOf(InkPoint(0, 0, 4), InkPoint(316, 547, 255), InkPoint(1200, 1600, 93))
    )
    private val drawing = InkPage(false, listOf(trace))

    @Test fun allToolsReplayIdenticallyAndUseStableBigEndianHeader() {
        val page = drawing.copy(strokes = Brush.entries.map { trace.copy(brush = it) })
        val bytes = page.encode()
        assertEquals("ISLNINK1", bytes.copyOfRange(0, 8).decodeToString())
        assertEquals(1200, ByteBuffer.wrap(bytes).getShort(8).toInt())
        assertEquals(1600, ByteBuffer.wrap(bytes).getShort(10).toInt())
        validateInk(bytes)
        assertEquals(page, decodeInk(bytes))
        assertContentEquals(bytes, decodeInk(bytes).encode())
    }

    @Test fun landscapeAndSingleDotKeepTheirLocation() {
        val page = InkPage(true, listOf(trace.copy(points = listOf(InkPoint(1600, 1200, 0)))))
        assertEquals(page, decodeInk(page.encode()))
        assertEquals(1600, page.width)
        assertEquals(1200, page.height)
    }

    @Test fun invalidInputNeverEscapesAsIndexOrEofError() {
        val bytes = drawing.encode()
        for (size in bytes.indices) {
            assertFailsWith<IllegalArgumentException> { validateInk(bytes.copyOf(size)) }
        }
        for (offset in bytes.indices) {
            val changed = bytes.clone()
            changed[offset] = (changed[offset].toInt() xor 1).toByte()
            assertFailsWith<IllegalArgumentException> { validateInk(changed) }
        }
        assertFailsWith<IllegalArgumentException> { validateInk(ByteArray(4 * 1024 * 1024 + 1)) }
        assertFailsWith<IllegalArgumentException> { validateInk("ISLNINK1".encodeToByteArray()) }
    }

    private fun ByteArray.withChecksum(): ByteArray {
        val checksum = CRC32().also { it.update(this, 0, size - 4) }
        ByteBuffer.wrap(this).putInt(size - 4, checksum.value.toInt())
        return this
    }

    @Test fun rejectsForgedCoordinatesDimensionsToolAndCountsEvenWithCorrectChecksum() {
        val valid = drawing.encode()
        val mutations = listOf<(ByteBuffer) -> Unit>(
            { it.put(0, 0) }, { it.putShort(8, 17) }, { it.putShort(10, 17) },
            { it.putInt(12, -1) }, { it.putInt(12, Int.MAX_VALUE) }, { it.putInt(12, 0) },
            { it.put(16, 99) }, { it.putInt(17, 0x00ff1122) },
            { it.putShort(21, 0) }, { it.putShort(21, 129) },
            { it.putInt(23, Int.MAX_VALUE) }, { it.putInt(23, 0) },
            { it.putShort(27, 1201) }, { it.putShort(29, 1601) }
        )
        for (change in mutations) {
            val bytes = valid.clone()
            change(ByteBuffer.wrap(bytes))
            assertFailsWith<IllegalArgumentException> { validateInk(bytes.withChecksum()) }
        }
        assertFailsWith<IllegalArgumentException> { validateInk((valid + byteArrayOf(0)).withChecksum()) }
    }

    @Test fun invalidGeometryAndComplexityCannotBeEncoded() {
        val invalid = listOf(
            trace.copy(points = emptyList()), trace.copy(width = -1), trace.copy(width = 129),
            trace.copy(points = listOf(InkPoint(-1, 0, 1))),
            trace.copy(points = listOf(InkPoint(8, 9, 256))),
            trace.copy(points = List(16_385) { InkPoint(10, 10, 1) })
        )
        invalid.forEach {
            assertFailsWith<IllegalArgumentException> { InkPage(false, listOf(it)).encode() }
        }
        assertFailsWith<IllegalArgumentException> { InkPage().encode() }
        assertFailsWith<IllegalArgumentException> { InkPage(false, List(8193) { trace }).encode() }
    }

    @Test fun reopeningThenUndoRedoAndBranchKeepOtherStrokes() {
        val history = InkHistory(decodeInk(drawing.encode()))
        assertTrue(history.canUndo)
        val erase = trace.copy(brush = Brush.ERASER)
        history.add(erase)
        assertEquals(listOf(trace, erase), history.page.strokes)
        history.undo()
        assertEquals(drawing, history.page)
        assertTrue(history.canRedo)
        history.redo()
        assertEquals(erase, history.page.strokes.last())
        history.undo()
        history.add(trace.copy(brush = Brush.PENCIL))
        assertFalse(history.canRedo)
        repeat(3) { history.undo() }
        assertFalse(history.canUndo)
        assertTrue(history.page.strokes.isEmpty())
        repeat(3) { history.redo() }
        assertEquals(listOf(Brush.PEN, Brush.PENCIL), history.page.strokes.map { it.brush })
    }

    @Test fun rejectedStrokeDoesNotDestroyRedoOrOriginal() {
        val history = InkHistory(drawing)
        history.undo()
        assertFailsWith<IllegalArgumentException> { history.add(trace.copy(width = 900)) }
        assertTrue(history.canRedo)
        history.redo()
        assertEquals(drawing, history.page)
    }
}
