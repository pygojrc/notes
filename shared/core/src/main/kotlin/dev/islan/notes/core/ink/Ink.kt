package dev.islan.notes.core.ink

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.abs

const val MAX_INK_BYTES = 4 * 1024 * 1024
const val MAX_STROKE_POINTS = 16_384
private const val MAX_STROKES = 8192
private const val MAX_POINTS = 500_000
private const val MAX_TRAVEL = 3_000_000L
private const val HEADER_SIZE = 16
private const val FOOTER_SIZE = 4
private const val STROKE_SIZE = 11
private const val POINT_SIZE = 5
private val magic = "ISLNINK1".encodeToByteArray()

enum class Brush(val code: Int) {
    PENCIL(1), PEN(2), HIGHLIGHTER(3), SOFT(4), ERASER(5)
}

data class InkPoint(val x: Int, val y: Int, val pressure: Int)

data class InkStroke(
    val brush: Brush,
    val color: Int,
    val width: Int,
    val points: List<InkPoint>
)

data class InkPage(val landscape: Boolean = false, val strokes: List<InkStroke> = emptyList()) {
    val width get() = if (landscape) 1600 else 1200
    val height get() = if (landscape) 1200 else 1600

    fun encode(): ByteArray {
        require(strokes.isNotEmpty())
        val budget = checkPage(this)
        val data = ByteBuffer.allocate(budget.bytes)
        data.put(magic)
        data.putShort(width.toShort())
        data.putShort(height.toShort())
        data.putInt(strokes.size)
        for (stroke in strokes) {
            data.put(stroke.brush.code.toByte())
            data.putInt(stroke.color)
            data.putShort(stroke.width.toShort())
            data.putInt(stroke.points.size)
            for (point in stroke.points) {
                data.putShort(point.x.toShort())
                data.putShort(point.y.toShort())
                data.put(point.pressure.toByte())
            }
        }
        data.putInt(data.array().checksum())
        return data.array()
    }
}

private data class Budget(val strokes: Int = 0, val points: Int = 0, val travel: Long = 0) {
    val bytes get() = HEADER_SIZE + strokes * STROKE_SIZE + points * POINT_SIZE + FOOTER_SIZE

    fun append(page: InkPage, stroke: InkStroke): Budget {
        require(strokes < MAX_STROKES && stroke.points.size in 1..MAX_STROKE_POINTS)
        require(stroke.color ushr 24 == 255 && stroke.width in 1..128)
        require(points + stroke.points.size <= MAX_POINTS)
        var length = travel
        var previous = stroke.points.first()
        for (point in stroke.points) {
            require(point.x in 0..page.width && point.y in 0..page.height && point.pressure in 0..255)
            length += abs(point.x - previous.x) + abs(point.y - previous.y)
            previous = point
        }
        require(length <= MAX_TRAVEL)
        return Budget(strokes + 1, points + stroke.points.size, length).also {
            require(it.bytes <= MAX_INK_BYTES)
        }
    }
}

private fun checkPage(page: InkPage): Budget {
    require(page.strokes.size <= MAX_STROKES)
    return page.strokes.fold(Budget()) { budget, stroke -> budget.append(page, stroke) }
}

private fun ByteArray.checksum(): Int {
    val crc = CRC32()
    crc.update(this, 0, size - FOOTER_SIZE)
    return crc.value.toInt()
}

fun validateInk(bytes: ByteArray) {
    parseInk(bytes, keep = false)
}

fun decodeInk(bytes: ByteArray): InkPage = parseInk(bytes, keep = true)

private fun parseInk(bytes: ByteArray, keep: Boolean): InkPage {
    require(bytes.size in (HEADER_SIZE + STROKE_SIZE + POINT_SIZE + FOOTER_SIZE)..MAX_INK_BYTES)
    val data = ByteBuffer.wrap(bytes)
    require(data.getInt(bytes.size - FOOTER_SIZE) == bytes.checksum())
    data.limit(bytes.size - FOOTER_SIZE)
    require(magic.all { data.get() == it })
    val width = data.short.toInt()
    val height = data.short.toInt()
    val page = InkPage(landscape = width > height)
    require(width == page.width && height == page.height)
    val count = data.int
    require(count in 1..MAX_STROKES)
    val strokes = ArrayList<InkStroke>(if (keep) count else 0)
    var budget = Budget()
    try {
        repeat(count) {
            val code = data.get().toInt()
            val brush = requireNotNull(Brush.entries.firstOrNull { it.code == code })
            val color = data.int
            val thickness = data.short.toInt()
            val size = data.int
            require(size in 1..MAX_STROKE_POINTS && size * POINT_SIZE <= data.remaining())
            val points = List(size) {
                InkPoint(data.short.toInt(), data.short.toInt(), data.get().toInt() and 255)
            }
            val stroke = InkStroke(brush, color, thickness, points)
            budget = budget.append(page, stroke)
            if (keep) strokes.add(stroke)
        }
    } catch (e: BufferUnderflowException) {
        throw IllegalArgumentException("笔迹不完整", e)
    }
    require(!data.hasRemaining())
    return page.copy(strokes = strokes)
}

class InkHistory(initial: InkPage) {
    var page: InkPage = initial
        private set
    private var budget = checkPage(initial)
    private val undone = ArrayDeque<InkStroke>()
    val canUndo get() = page.strokes.isNotEmpty()
    val canRedo get() = undone.isNotEmpty()

    fun add(stroke: InkStroke) {
        val stable = stroke.copy(points = stroke.points.toList())
        budget = budget.append(page, stable)
        page = page.copy(strokes = page.strokes + stable)
        undone.clear()
    }

    fun undo() {
        if (!canUndo) return
        undone.addLast(page.strokes.last())
        page = page.copy(strokes = page.strokes.dropLast(1))
        budget = checkPage(page)
    }

    fun redo() {
        if (!canRedo) return
        val stroke = undone.removeLast()
        budget = budget.append(page, stroke)
        page = page.copy(strokes = page.strokes + stroke)
    }
}
