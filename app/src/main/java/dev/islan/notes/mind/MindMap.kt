package dev.islan.notes.mind

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.islan.notes.core.mind.*
import kotlin.math.abs
import kotlin.math.roundToInt

private const val CARD = 146f
private const val PITCH = 184f
private const val HEIGHT = 78f
private val MindBox.left get() = (depth - 1) * PITCH
private val MindBox.y get() = top + height / 2

@Composable
internal fun MindMap(
    tree: MindTree,
    selected: String,
    editing: String?,
    select: (String) -> Unit,
    onText: (String, String) -> Unit,
    reorder: (String, String) -> Unit,
    dismiss: () -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val latestReorder by rememberUpdatedState(reorder)
    var target by remember(tree) { mutableStateOf<String?>(null) }
    val boxes = remember(tree) { tree.layout { HEIGHT } }
    val lookup = remember(boxes) { boxes.associateBy { it.block.id } }
    val width = boxes.maxOf { it.left + CARD }
    val height = boxes.maxOf { it.top + it.height }
    val active = lookup.getValue(selected)
    val density = LocalDensity.current.density
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Unspecified) }
    BoxWithConstraints(modifier.clipToBounds().background(colors.background)) {
        val w = maxWidth.value
        val h = (maxHeight.value - 58f).coerceAtLeast(1f)
        val center = Offset(w / 2, h / 2)
        val initial = Offset(18f, center.y - boxes.first().y)
        val origin = if (offset.isSpecified) offset else initial
        fun clamp(value: Offset, s: Float) = Offset(
            value.x.coerceIn(center.x - width * s, center.x),
            value.y.coerceIn(center.y - height * s, center.y)
        )
        fun transform(anchor: Offset, pan: Offset, factor: Float) {
            val start = if (offset.isSpecified) offset else initial
            val next = (scale * factor).coerceIn(.35f, 2.2f)
            offset = clamp(anchor + (start - anchor) * (next / scale) + pan, next)
            scale = next
        }
        fun locate(target: MindBox, zoom: Float) {
            scale = zoom
            val x = if (target.depth == 1) 18f else center.x - (target.left + CARD / 2) * zoom
            offset = clamp(Offset(x, center.y - target.y * zoom), zoom)
        }
        LaunchedEffect(selected, active.top, active.depth, editing, h, w) {
            val left = origin.x + active.left * scale
            val top = origin.y + active.top * scale
            if (editing != null && scale < .9f) locate(active, 1f)
            else if (left < 4f || left + CARD * scale > w - 4f ||
                top < 4f || top + HEIGHT * scale > h - 4f) locate(active, scale)
        }
        Canvas(
            Modifier.fillMaxSize().testTag("mind-map")
                .pointerInput(w, h, width, height) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        transform(centroid / density, pan / density, zoom)
                    }
                }.pointerInput(Unit) { detectTapGestures { dismiss() } }
        ) {
            val grid = 22.dp.toPx()
            var gx = (origin.x * density) % grid
            while (gx < size.width) {
                var gy = (origin.y * density) % grid
                while (gy < size.height) {
                    drawCircle(colors.outlineVariant.copy(alpha = .72f), .85.dp.toPx(), Offset(gx, gy))
                    gy += grid
                }
                gx += grid
            }
            for (child in boxes) {
                val parent = lookup[child.block.parentId] ?: continue
                val x1 = (origin.x + (parent.left + CARD) * scale) * density
                val x2 = (origin.x + child.left * scale) * density
                val y1 = (origin.y + parent.y * scale) * density
                val y2 = (origin.y + child.y * scale) * density
                if (x2 < 0f || x1 > size.width || minOf(y1, y2) > size.height || maxOf(y1, y2) < 0f) continue
                val mid = (x1 + x2) / 2
                val curve = Path().apply {
                    moveTo(x1, y1)
                    cubicTo(mid, y1, mid, y2, x2, y2)
                }
                drawPath(curve, colors.primary.copy(alpha = if (selected == child.block.id) .95f else .44f),
                    style = Stroke(width = 2.dp.toPx() * scale, cap = StrokeCap.Round))
            }
        }
        for (box in boxes) {
            val x = origin.x + box.left * scale
            val y = origin.y + box.top * scale
            val node = box.block
            val id = node.id
            val isEditing = id == editing
            val chosen = id == (target ?: selected)
            val root = box.depth == 1
            if (!isEditing && (x + CARD * scale < 0f || y + HEIGHT * scale < 0f || x > w || y > h + 58f)) continue
            key(id) {
                val color = when {
                    root -> Color(0xFFFFD7AD)
                    chosen -> colors.primaryContainer
                    else -> colors.surface
                }
                val textColor = if (root) Color(0xFF593517) else colors.onSurface
                val style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (root || chosen) FontWeight.SemiBold else FontWeight.Normal,
                    color = textColor, fontSize = (15f * scale).sp, lineHeight = (20f * scale).sp
                )
                Surface(
                    modifier = Modifier.offset { IntOffset((x * density).roundToInt(), (y * density).roundToInt()) }
                        .size((CARD * scale).dp, (HEIGHT * scale).dp).testTag("mind-node-$id"),
                    shape = RoundedCornerShape((if (root) 20f else 14f).times(scale).dp),
                    color = color,
                    border = BorderStroke(if (chosen) 2.dp else 1.dp,
                        if (chosen) colors.primary else colors.outlineVariant)
                ) {
                    val inset = (10f * scale).dp
                    if (isEditing) {
                        MindField(
                            node.text, { onText(id, it) }, if (root) "根节点" else "分支节点", "mind-input-$id",
                            Modifier.fillMaxSize().padding(horizontal = inset, vertical = (6f * scale).dp),
                            style = style, hint = if (root) "中心主题" else "输入想法", maxLines = 3, focus = true
                        )
                    } else {
                        val drag = if (root) Modifier else Modifier.pointerInput(tree, scale) {
                            var yPosition = box.y
                            val peers = boxes.filter { it.block.parentId == node.parentId }
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    yPosition = box.y
                                    target = id
                                },
                                onDragCancel = { target = null },
                                onDragEnd = {
                                    val destination = target
                                    target = null
                                    if (destination != null && destination != id) latestReorder(id, destination)
                                }
                            ) { change, delta ->
                                change.consume()
                                yPosition += delta.y / (density * scale)
                                target = peers.minByOrNull { abs(it.y - yPosition) }?.block?.id
                            }
                        }
                        Row(
                            Modifier.fillMaxSize().then(drag).clickable { select(id) }.padding(horizontal = inset),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val fallback = if (root) "中心主题" else "点按编辑"
                            Text(node.text.ifEmpty { fallback }, Modifier.weight(1f), style = style, maxLines = 3,
                                overflow = TextOverflow.Ellipsis, color = textColor.copy(alpha = if (node.text.isEmpty()) .65f else 1f))
                            if (node.collapsed && tree.descendantCount(id) > 0) {
                                Text("+${tree.descendantCount(id)}", style = style, color = textColor)
                            }
                        }
                    }
                }
            }
        }
        Surface(
            Modifier.align(Alignment.BottomEnd).padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(24.dp), color = colors.surface, shadowElevation = 2.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ transform(center, Offset.Zero, .8f) },
                    Modifier.semantics { contentDescription = "缩小导图" }) { Text("−", fontSize = 21.sp) }
                TextButton({ locate(active, 1f) }, Modifier.semantics { contentDescription = "定位当前节点" }) {
                    Text("${(scale * 100).roundToInt()}%")
                }
                IconButton({ transform(center, Offset.Zero, 1.25f) },
                    Modifier.semantics { contentDescription = "放大导图" }) { Text("＋", fontSize = 20.sp) }
            }
        }
        val status = if (target == null) "${boxes.size} / ${tree.document.blocks.size} 节点" else "松手调整顺序"
        Text(status, Modifier.align(Alignment.BottomStart)
            .padding(horizontal = 16.dp, vertical = 20.dp), color = colors.onSurfaceVariant, fontSize = 12.sp)
    }
}
