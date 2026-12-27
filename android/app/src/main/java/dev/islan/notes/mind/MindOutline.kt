package dev.islan.notes.mind

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.islan.notes.core.mind.MindTree
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
internal fun MindOutline(
    tree: MindTree,
    selected: String,
    editing: String?,
    select: (String) -> Unit,
    onText: (String, String) -> Unit,
    fold: (String) -> Unit,
    reorder: (String, String) -> Unit,
    modifier: Modifier
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val latestReorder by rememberUpdatedState(reorder)
    val index = tree.visible.indexOfFirst { it.id == selected }
    LaunchedEffect(selected, index) {
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    LazyColumn(modifier, list, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        items(tree.visible, key = { it.id }) { node ->
            val id = node.id
            val root = node.parentId == null
            val count = tree.descendantCount(id)
            val level = tree.level(id)
            val background = when {
                target == id -> colors.primaryContainer
                selected == id -> colors.surfaceContainer
                else -> Color.Transparent
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    .background(background, RoundedCornerShape(14.dp))
                    .padding(start = ((level - 1) * 12).coerceAtMost(112).dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (count > 0) {
                    IconButton({ fold(id) }, Modifier.semantics {
                        contentDescription = if (node.collapsed) "展开下级" else "折叠下级"
                    }) {
                        Text(if (node.collapsed) "›" else "⌄", color = colors.primary, fontSize = 24.sp)
                    }
                } else {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Text("•", color = colors.primary, fontSize = 20.sp)
                    }
                }
                MindField(
                    node.text, { onText(id, it) }, if (root) "根节点" else "第 ${level} 层节点",
                    "mind-input-$id", Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 8.dp),
                    style = if (root) MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    else MaterialTheme.typography.bodyLarge,
                    hint = if (root) "中心主题" else "输入想法", focus = editing == id, onFocus = { select(id) }
                )
                if (node.collapsed && count > 0) Text("+$count", color = colors.primary, fontSize = 12.sp)
                if (!root) {
                    Box(
                        Modifier.size(48.dp).testTag("mind-drag-$id")
                            .semantics { contentDescription = "拖动调整同级顺序" }
                            .pointerInput(id, tree) {
                                val peers = tree.siblings(id).mapTo(hashSetOf()) { it.id }
                                var y = 0f
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        val source = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }
                                        y = if (source != null) source.offset + source.size / 2f else 0f
                                        target = id
                                    },
                                    onDragCancel = { target = null },
                                    onDragEnd = {
                                        val key = target
                                        target = null
                                        if (key != null && key != id) latestReorder(id, key)
                                    }
                                ) { change, dy ->
                                    change.consume()
                                    y += dy
                                    val layout = list.layoutInfo
                                    val edge = 32.dp.toPx()
                                    val move = when {
                                        y < layout.viewportStartOffset + edge -> -edge * .45f
                                        y > layout.viewportEndOffset - edge -> edge * .45f
                                        else -> 0f
                                    }
                                    if (move != 0f) scope.launch { list.scrollBy(move) }
                                    target = layout.visibleItemsInfo.filter { it.key in peers }
                                        .minByOrNull { abs(it.offset + it.size / 2 - y) }?.key as? String
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("≡", fontSize = 22.sp, color = colors.onSurfaceVariant) }
                }
            }
        }
    }
}
