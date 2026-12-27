package dev.islan.notes.ink

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.islan.notes.core.ink.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

internal val inkColors = listOf(
    "墨黑" to 0xff20372f.toInt(), "松绿" to 0xff158366.toInt(),
    "蔚蓝" to 0xff2e73c0.toInt(), "藤紫" to 0xff8257b7.toInt(),
    "莓红" to 0xffcf3e56.toInt(), "柿橙" to 0xfff17a32.toInt(),
    "日光" to 0xffffcb24.toInt()
)

internal class InkBoard(
    loaded: LoadedInk,
    initialLayer: Bitmap,
    private val draft: InkDraft,
    private val scope: CoroutineScope
) {
    private val original = loaded.original
    private var history = InkHistory(loaded.draft ?: original)
    private val input = mutableStateListOf<InkPoint>()
    private val widths = mutableStateMapOf(
        Brush.PENCIL to 7, Brush.PEN to 13, Brush.HIGHLIGHTER to 58, Brush.SOFT to 45, Brush.ERASER to 72
    )
    private var normalColor by mutableIntStateOf(inkColors.first().second)
    private var markerColor by mutableIntStateOf(inkColors.last().second)
    var brush by mutableStateOf(Brush.PEN)
    var width: Int
        get() = widths.getValue(brush)
        set(value) { widths[brush] = value.coerceIn(1, 128) }
    var color: Int
        get() = if (brush == Brush.HIGHLIGHTER) markerColor else normalColor
        set(value) {
            if (brush == Brush.HIGHLIGHTER) markerColor = value else normalColor = value
        }
    var previous by mutableStateOf(loaded.previous)
        private set
    var page by mutableStateOf(history.page)
        private set
    var layer by mutableStateOf(initialLayer)
        private set
    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf(if (loaded.draft != null) "已恢复草稿" else "")
        private set
    var warning by mutableStateOf(loaded.warning)
    val drawing get() = input.isNotEmpty()
    val canUndo get() = page.strokes.isNotEmpty()
    val canRedo get() = history.canRedo
    val dirty get() = page != original
    val pending get() = if (drawing) InkStroke(brush, color, width, input.toList()) else null

    fun point(change: PointerInputChange, area: IntSize) {
        if (busy || area.width <= 0 || area.height <= 0) return
        if (input.size == MAX_STROKE_POINTS) {
            warning = "这笔已达上限，请抬手后继续绘制。"
            return
        }
        val x = (change.position.x * page.width / area.width).roundToInt().coerceIn(0, page.width)
        val y = (change.position.y * page.height / area.height).roundToInt().coerceIn(0, page.height)
        val before = input.lastOrNull()
        if (before != null && abs(before.x - x) + abs(before.y - y) < 2) return
        val pressure = if (change.pressed && change.pressure.isFinite()) {
            (change.pressure.coerceIn(0f, 1f) * 255).roundToInt()
        } else before?.pressure ?: 255
        input.add(InkPoint(x, y, pressure))
    }

    fun lift() {
        val stroke = pending ?: return
        input.clear()
        if (stroke.brush == Brush.ERASER && !canUndo) return
        try {
            history.add(stroke)
        } catch (_: IllegalArgumentException) {
            warning = "画布已达笔迹上限。这一笔未加入，请撤销部分笔画或新建涂鸦。"
            return
        }
        AndroidCanvas(layer).drawStroke(stroke)
        changed()
    }

    private fun changed() {
        page = history.page
        val updated = page
        val keep = dirty && updated.strokes.isNotEmpty()
        val write = draft.update(updated.takeIf { keep })
        status = if (keep) "正在暂存" else ""
        scope.launch {
            try {
                write.await()
                if (page === updated && keep) status = "草稿已存"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (page === updated) {
                    status = "未暂存"
                    warning = "草稿暂存失败，请点完成保存到笔记。"
                }
            }
        }
    }

    fun step(redo: Boolean) {
        if (busy || drawing || if (redo) !canRedo else !canUndo) return
        if (redo) history.redo() else history.undo()
        changed()
        val next = page
        busy = true
        scope.launch {
            try {
                layer = withContext(Dispatchers.Default) { next.raster() }
            } finally {
                busy = false
            }
        }
    }

    fun recover(candidate: File) {
        if (busy || drawing || dirty) return
        busy = true
        scope.launch {
            try {
                val recovered = draft.adopt(candidate)
                val restored = withContext(Dispatchers.Default) { recovered.raster() }
                history = InkHistory(recovered)
                layer = restored
                previous = null
                changed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                warning = "无法读取这份草稿，可继续绘制新内容。"
            } finally {
                busy = false
            }
        }
    }

    fun discard(onCancel: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            draft.discard()
            onCancel()
        }
    }

    fun save(onSave: suspend (ByteArray, ByteArray) -> Unit) {
        if (busy || drawing || !canUndo) return
        busy = true
        warning = null
        val snapshot = page
        val previewLayer = layer
        scope.launch {
            try {
                val (source, png) = withContext(Dispatchers.Default) {
                    snapshot.encode() to snapshot.preview(previewLayer)
                }
                onSave(source, png)
                draft.discard()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                warning = "保存失败，笔迹已保留。请检查存储空间后再点完成。"
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun DrawingArea(board: InkBoard) {
    val paper = board.page
    val filtering = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    Canvas(
        Modifier.aspectRatio(paper.width.toFloat() / paper.height)
            .clip(RoundedCornerShape(14.dp))
            .testTag("ink-canvas")
            .semantics { contentDescription = "涂鸦画布" }
            .pointerInput(board) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (board.busy) return@awaitEachGesture
                    down.consume()
                    board.point(down, size)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            board.point(change, size)
                            change.consume()
                            if (!change.pressed) break
                        }
                    } finally {
                        board.lift()
                    }
                }
            }
    ) {
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val saved = canvas.save()
            canvas.scale(size.width / paper.width, size.height / paper.height)
            canvas.drawPaper(paper)
            val pending = board.pending
            if (pending?.brush == Brush.ERASER) {
                canvas.saveLayer(0f, 0f, paper.width.toFloat(), paper.height.toFloat(), null)
            }
            canvas.drawBitmap(board.layer, 0f, 0f, filtering)
            if (pending != null) canvas.drawStroke(pending)
            canvas.restoreToCount(saved)
        }
    }
}
