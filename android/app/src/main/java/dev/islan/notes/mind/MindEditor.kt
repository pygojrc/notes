package dev.islan.notes.mind

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.islan.notes.core.Note
import dev.islan.notes.core.editor.EditHistory
import dev.islan.notes.core.mind.*
import kotlinx.coroutines.*

@Composable
fun MindEditor(
    note: Note,
    onChange: (Note) -> Unit,
    onExport: (mime: String, bytes: ByteArray) -> Unit,
    modifier: Modifier = Modifier
) {
    val tree = remember(note.document) { MindTree(note.document) }
    val first = note.document.blocks.first()
    var cursor by rememberSaveable(note.id) { mutableStateOf(first.id) }
    val selected = tree.visible.firstOrNull { it.id == cursor } ?: first
    val id = selected.id
    val focus = LocalFocusManager.current
    val history = remember(note.id) { EditHistory(note) }
    val scope = rememberCoroutineScope()
    var graph by rememberSaveable(note.id) { mutableStateOf(true) }
    var editing by remember(note.id) { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    fun push(next: Note) {
        if (history.push(next)) onChange(next)
        message = null
    }

    fun applyEdit(write: Boolean = false, change: () -> TreeEdit) {
        try {
            val result = change()
            push(note.copy(document = result.document))
            cursor = result.selected
            if (write) editing = result.selected
            else if (editing != result.selected) editing = null
        } catch (e: IllegalArgumentException) {
            message = e.message ?: "无法完成这次修改"
        }
    }

    fun edit(id: String, text: String) = applyEdit(write = true) { tree.edit(id, text) }
    fun select(id: String) {
        cursor = id
        editing = id
    }
    fun changeView(map: Boolean) {
        focus.clearFocus()
        editing = null
        graph = map
    }

    fun export(png: Boolean) {
        menu = false
        exporting = true
        scope.launch {
            try {
                val data = withContext(Dispatchers.Default) {
                    if (png) mindPng(note) else mindMarkdown(note).encodeToByteArray()
                }
                onExport(if (png) "image/png" else "text/markdown", data)
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                message = "可用内存不足，请先导出 Markdown。"
            } catch (e: Exception) {
                message = if (png) "导图过大或无法生成图片，请导出 Markdown。" else "导出失败，请稍后重试。"
            } finally {
                exporting = false
            }
        }
    }

    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MindField(
                note.title, { push(note.copy(title = it)) }, "思维笔记标题", "mind-title",
                Modifier.weight(1f).heightIn(min = 48.dp).padding(end = 8.dp),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                hint = "标题", maxLines = 2
            )
            Row(
                Modifier.background(colors.surfaceContainer, RoundedCornerShape(24.dp)).padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for ((name, map) in listOf("导图" to true, "大纲" to false)) {
                    val chosen = graph == map
                    Surface(
                        onClick = { changeView(map) }, shape = RoundedCornerShape(20.dp),
                        color = if (chosen) colors.surface else Color.Transparent,
                        contentColor = if (chosen) colors.primary else colors.onSurfaceVariant
                    ) {
                        Text(name, Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            fontSize = 14.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Box {
                TextButton({ menu = true }, enabled = !exporting) { Text(if (exporting) "生成中" else "导出") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("导出 PNG") }, { export(true) })
                    DropdownMenuItem({ Text("导出 Markdown") }, { export(false) })
                }
            }
        }
        if (exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { failure ->
            Row(
                Modifier.fillMaxWidth().background(colors.errorContainer).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(failure, Modifier.weight(1f), color = colors.onErrorContainer, fontSize = 14.sp)
                TextButton({ message = null }) { Text("知道了") }
            }
        }
        val panel = Modifier.fillMaxWidth().weight(1f)
        if (graph) {
            MindMap(
                tree, id, editing, ::select, ::edit,
                { key, target -> applyEdit { tree.place(key, target) } }, {
                    focus.clearFocus()
                    editing = null
                }, panel
            )
        } else {
            MindOutline(
                tree, id, editing, ::select, ::edit,
                { key -> applyEdit { tree.toggle(key) } },
                { key, target -> applyEdit { tree.place(key, target) } }, panel
            )
        }
        HorizontalDivider(color = colors.outlineVariant)
        val position = tree.siblings(id).indexOf(selected)
        Row(
            Modifier.fillMaxWidth().background(colors.surface).horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton({ applyEdit(true) { tree.addChild(id) } }, contentPadding = PaddingValues(horizontal = 16.dp)) {
                Text("子级")
            }
            TextButton({ applyEdit(true) { tree.addSibling(id) } }, enabled = id != first.id) { Text("同级") }
            TextButton({ applyEdit { tree.toggle(id) } }, enabled = tree.descendantCount(id) > 0) {
                Text(if (selected.collapsed) "展开" else "折叠")
            }
            TextButton({ applyEdit { tree.indent(id) } }, enabled = position > 0) { Text("缩进") }
            TextButton({ applyEdit { tree.outdent(id) } }, enabled = tree.level(id) > 2) { Text("减少缩进") }
            TextButton({ applyEdit { tree.move(id, -1) } }, enabled = position > 0) { Text("上移") }
            TextButton({ applyEdit { tree.move(id, 1) } }, enabled = position < tree.siblings(id).lastIndex) { Text("下移") }
            TextButton({
                editing = null
                onChange(history.undo(note))
            }, enabled = history.canUndo) { Text("撤销") }
            TextButton({
                editing = null
                onChange(history.redo(note))
            }, enabled = history.canRedo) { Text("重做") }
            TextButton({ deleting = id }, enabled = id != first.id,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text("删除") }
        }
    }
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除这个分支？") },
            text = {
                val count = tree.descendantCount(target)
                Text(if (count > 0) "同时删除其下的 $count 个子节点，包括折叠的内容。" else "将删除所选节点及其文字。")
            },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } },
            confirmButton = {
                TextButton({
                    deleting = null
                    focus.clearFocus()
                    applyEdit { tree.remove(target) }
                }) { Text("确认删除", color = colors.error) }
            }
        )
    }
}

@Composable
internal fun MindField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    hint: String = label,
    maxLines: Int = 6,
    focus: Boolean = false,
    onFocus: () -> Unit = {}
) {
    val requester = remember { FocusRequester() }
    val color = if (style.color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else style.color
    BasicTextField(
        value = value, onValueChange = onValue,
        modifier = modifier.testTag(tag).semantics { contentDescription = label }
            .focusRequester(requester).onFocusChanged { if (it.isFocused) onFocus() },
        textStyle = style.copy(color = color), cursorBrush = SolidColor(color), maxLines = maxLines,
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, color = color.copy(alpha = .58f), style = style, maxLines = 1)
                inner()
            }
        }
    )
    LaunchedEffect(focus) { if (focus) requester.requestFocus() }
}
