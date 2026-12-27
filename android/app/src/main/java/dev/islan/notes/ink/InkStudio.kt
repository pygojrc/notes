package dev.islan.notes.ink

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.islan.notes.core.ink.Brush
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
fun InkStudio(
    noteId: String,
    original: File?,
    onCancel: () -> Unit,
    onSave: suspend (source: ByteArray, png: ByteArray) -> Unit
) = key(noteId, original) {
    val application = LocalContext.current.applicationContext
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    var board by remember { mutableStateOf<InkBoard?>(null) }
    var error by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val active = board

    LaunchedEffect(Unit) {
        keyboard?.hide()
        try {
            val draft = InkDraft(application, noteId, original)
            val loaded = draft.load(landscape)
            val layer = withContext(Dispatchers.Default) { (loaded.draft ?: loaded.original).raster() }
            board = InkBoard(loaded, layer, draft, scope)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { active?.lift() }

    fun leave() {
        if (active?.busy == true) return
        active?.lift()
        if (active?.dirty == true) confirm = true else onCancel()
    }

    BackHandler { leave() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            error -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("原稿损坏或无法读取，已保留原文件。")
                Spacer(Modifier.height(16.dp))
                Button(onClick = onCancel) { Text("返回笔记") }
            }
            active == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            else -> Column(Modifier.fillMaxSize()) {
                StudioHeader(active, ::leave) { active.save(onSave) }
                active.warning?.let {
                    Text(
                        it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
                    )
                }
                if (!active.dirty) active.previous?.let { previous ->
                    TextButton(
                        onClick = { active.recover(previous) },
                        enabled = !active.busy && !active.drawing,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) { Text("找回上次草稿") }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    if (maxWidth > maxHeight && maxWidth >= 540.dp) {
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            Paper(active, Modifier.weight(1f).fillMaxHeight())
                            Palette(active, Modifier.width(294.dp))
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Paper(active, Modifier.fillMaxWidth().weight(1f))
                            Palette(active, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
    if (confirm && active != null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("离开涂鸦？") },
            text = { Text("当前更改还没有写入笔记。放弃后将移除这份草稿。") },
            confirmButton = {
                TextButton(onClick = { confirm = false }) { Text("继续绘制") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirm = false
                    active.discard(onCancel)
                }) { Text("放弃更改", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

@Composable
private fun StudioHeader(board: InkBoard, close: () -> Unit, save: () -> Unit) {
    val enabled = !board.busy && !board.drawing
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(close, enabled = !board.busy) { Icon(Icons.Filled.Close, "关闭涂鸦") }
        Column(Modifier.weight(1f)) {
            Text("涂鸦", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (board.status.isNotBlank()) {
                Text(board.status, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(
            onClick = { board.step(false) }, enabled = enabled && board.canUndo,
            modifier = Modifier.semantics { contentDescription = "撤销笔画" }
        ) {
            LineIcon("M9 5L3 11L9 17 M4 11H14Q21 11 21 19")
        }
        IconButton(
            onClick = { board.step(true) }, enabled = enabled && board.canRedo,
            modifier = Modifier.semantics { contentDescription = "重做笔画" }
        ) {
            LineIcon("M15 5L21 11L15 17 M20 11H10Q3 11 3 19")
        }
        Spacer(Modifier.width(4.dp))
        Button(onClick = save, enabled = enabled && board.canUndo,
            contentPadding = PaddingValues(horizontal = 20.dp)) {
            if (board.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text("完成")
        }
    }
}

@Composable
private fun Paper(board: InkBoard, modifier: Modifier) {
    Box(modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
        DrawingArea(board)
    }
}

private val labels = mapOf(
    Brush.PENCIL to "铅笔", Brush.PEN to "钢笔", Brush.HIGHLIGHTER to "荧光笔",
    Brush.SOFT to "柔边画笔", Brush.ERASER to "橡皮擦"
)

private val shapes = mapOf(
    Brush.PENCIL to "M4 20L5 14L16 3L21 8L10 19Z M13 6L18 11 M5 14L10 19 M4 20H7",
    Brush.PEN to "M3 21L6 10L14 6L18 10L14 18Z M14 6L17 3L21 7L18 10 M4 20L10 14 M10 14L11 13",
    Brush.HIGHLIGHTER to "M8 12L17 3L22 8L13 17Z M9 13L5 17L8 20L12 16 M3 21H20",
    Brush.SOFT to "M8 14Q9 10 19 3Q22 2 21 5Q16 15 12 16 M8 14Q5 14 5 17Q5 20 2 20Q10 23 12 16Z",
    Brush.ERASER to "M3 14L14 3L22 11L13 20H9Z M8 9L16 17 M13 20H22"
)

@Composable
private fun LineIcon(data: String) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    val color = LocalContentColor.current
    Canvas(Modifier.size(23.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun Palette(board: InkBoard, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val enabled = !board.busy && !board.drawing
    Surface(modifier, shape = RoundedCornerShape(22.dp), color = colors.surface) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Brush.entries.forEach { item ->
                    val current = item == board.brush
                    val name = labels.getValue(item)
                    val selected = if (current) colors.primaryContainer else Color.Transparent
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(selected)
                            .selectable(current, enabled = enabled, role = Role.RadioButton) { board.brush = item }
                            .semantics { contentDescription = name }.padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CompositionLocalProvider(LocalContentColor provides
                            if (current) colors.onPrimaryContainer else colors.onSurfaceVariant) {
                            LineIcon(shapes.getValue(item))
                            Text(name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                inkColors.forEach { (label, value) ->
                    val current = board.brush != Brush.ERASER && board.color == value
                    Box(
                        Modifier.weight(1f).height(48.dp).clip(CircleShape)
                            .selectable(current, enabled = enabled, role = Role.RadioButton) {
                                if (board.brush == Brush.ERASER) board.brush = Brush.PEN
                                board.color = value
                            }.semantics { contentDescription = label },
                        contentAlignment = Alignment.Center
                    ) {
                        val ring = if (current) colors.onSurface else Color.Transparent
                        Box(Modifier.size(34.dp).border(2.dp, ring, CircleShape).padding(5.dp)
                            .background(Color(value), CircleShape))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    val swatch = if (board.brush == Brush.ERASER) colors.outline else Color(board.color)
                    Box(Modifier.size((3f + sqrt(board.width.toFloat()) * 2f).dp).background(swatch, CircleShape))
                }
                val description = "粗细 ${board.width}"
                Slider(
                    value = sqrt(board.width.toFloat()),
                    onValueChange = { board.width = (it * it).roundToInt() },
                    enabled = enabled,
                    valueRange = 1f..sqrt(128f),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics {
                        contentDescription = "笔画粗细"
                        stateDescription = description
                    }
                )
                Text(board.width.toString(), Modifier.width(29.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
