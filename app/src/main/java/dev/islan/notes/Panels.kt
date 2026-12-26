package dev.islan.notes

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.islan.notes.core.*
import dev.islan.notes.device.Device

@Composable
private fun Option(
    name: String,
    icon: Glyph? = null,
    info: String? = null,
    active: Boolean = false,
    action: () -> Unit
) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 52.dp)
        .padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        icon?.let { Symbol(it, tint = tint) }
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 16.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2, overflow = TextOverflow.Ellipsis, color = tint)
            info?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp) }
        }
        if (active) Icon(Icons.Default.Check, "当前选择", tint = tint)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Panels(activity: MainActivity, vm: Notebook, launch: (FileAction) -> Unit, pickTime: () -> Unit) {
    val sheet = vm.sheet
    if (sheet != null) {
        val title = when (sheet) {
            Sheet.FILTER -> "筛选笔记"
            Sheet.LABELS -> if (vm.editor == null) "批量添加标签" else "编辑标签"
            Sheet.SETTINGS -> "设置"
            Sheet.SORT -> "排序方式"
            Sheet.FOLDERS -> "我的笔记"
            Sheet.MOVE -> "移至文件夹"
            Sheet.COLOR -> "纸张颜色"
            Sheet.ACTIONS -> if (vm.editor != null) "笔记选项" else "批量管理"
            Sheet.HISTORY -> "历史版本"
            Sheet.REMINDER -> "本地提醒"
        }
        ModalBottomSheet(onDismissRequest = { vm.sheet = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface) {
            Text(title, Modifier.padding(start = 22.dp, bottom = 12.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (sheet == Sheet.HISTORY) {
                Versions(vm)
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 22.dp)) {
                    when (sheet) {
                        Sheet.FILTER -> Filters(vm)
                        Sheet.LABELS -> LabelEditor(vm)
                        Sheet.SETTINGS -> Settings(activity, vm, launch)
                        Sheet.FOLDERS, Sheet.MOVE -> Folders(vm, sheet == Sheet.MOVE)
                        Sheet.ACTIONS -> Actions(vm)
                        Sheet.SORT -> {
                            val labels = mapOf(Order.UPDATED to "最近修改", Order.CREATED to "最近创建", Order.TITLE to "标题顺序", Order.RECENT to "最近使用")
                            labels.forEach { (key, name) ->
                                Option(name, active = key == vm.query.order) { vm.filter(vm.query.copy(order = key)) }
                            }
                        }
                        Sheet.REMINDER -> {
                            val session = vm.editor
                            val current = session?.draft?.reminderAt
                            Option(if (current == null) "选择日期和时间" else "修改时间", Glyph.Clock,
                                "系统会在指定时间附近提醒，省电模式下可能延迟。", action = pickTime)
                            if (current != null) Option("取消提醒", info = dateLabel(current, true)) {
                                session.change(session.draft.copy(reminderAt = null))
                                vm.sheet = null
                            }
                        }
                        Sheet.COLOR -> {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly) {
                                colorNames.forEachIndexed { index, name ->
                                    Box(Modifier.size(46.dp).clip(CircleShape).background(paperColor(index))
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                        .clickable { vm.change(Change.Paint(index)) }.semantics { contentDescription = name },
                                        contentAlignment = Alignment.Center) {
                                        if (vm.editor?.draft?.color == index) Icon(Icons.Default.Check, null)
                                    }
                                }
                            }
                        }
                        Sheet.HISTORY -> Unit
                    }
                }
            }
        }
    }
    vm.confirm?.let { question ->
        AlertDialog(onDismissRequest = { vm.confirm = null }, title = { Text(question.title) }, text = { Text(question.message) },
            confirmButton = { TextButton({ vm.confirm = null; question.perform() }) { Text(question.action) } },
            dismissButton = { TextButton({ vm.confirm = null }) { Text("取消") } })
    }
    vm.prepared?.let { prepared ->
        val data = prepared.snapshot
        AlertDialog(onDismissRequest = { vm.finishRestore(false) }, title = { Text("确认替换全部本机数据") },
            text = { Text("校验通过，共 ${data.notes.size} 条笔记（含回收站）、${data.folders.size} 个文件夹、${data.history.size} 个历史版本和 ${data.blobs.size} 个附件。恢复后将覆盖现有内容，建议先导出当前备份。") },
            confirmButton = { TextButton({ vm.finishRestore(true) }) { Text("替换并恢复", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ vm.finishRestore(false) }) { Text("保留现有数据") } })
    }
    vm.problem?.let { error ->
        AlertDialog(onDismissRequest = { vm.problem = null }, title = { Text("操作未完成") }, text = { Text(error) },
            confirmButton = { TextButton({ vm.problem = null }) { Text("知道了") } })
    }
}

@Composable
private fun Versions(vm: Notebook) {
    if (vm.history.isEmpty()) {
        Text("再次打开并修改内容后，会自动保留上次的版本。", Modifier.padding(22.dp))
    } else {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(vm.history, key = { it.id }) { revision ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp)) {
                    Text(dateLabel(revision.savedAt, true), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                    Text(revision.title.ifBlank { "无标题" }, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    Text(remember(revision) { revision.document.plainText().take(300) }, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    TextButton({ vm.recover(revision) }) { Text("恢复此版本") }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun Settings(activity: MainActivity, vm: Notebook, launch: (FileAction) -> Unit) {
    Text("外观", Modifier.padding(horizontal = 22.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Appearance.entries.forEach { theme ->
            FilterChip(vm.theme == theme, { vm.appearance(theme) }, label = { Text(theme.label) })
        }
    }
    Option("应用锁", info = if (vm.lockEnabled) "已开启 · 返回应用时验证身份" else "使用生物识别或设备凭据", active = vm.lockEnabled) {
        val next = !vm.lockEnabled
        vm.sheet = null
        Device.authenticate(activity) { ok, reason ->
            if (ok) {
                runCatching { Device.setLock(activity, next) }.onSuccess {
                    vm.lockEnabled = next
                    vm.locked = false
                    activity.protect(next)
                    vm.message = if (next) "已开启应用锁" else "已关闭应用锁"
                }.onFailure { vm.problem = "无法更改应用锁设置，请重试。" }
            } else vm.problem = reason ?: "未能验证身份"
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 22.dp, vertical = 10.dp))
    Option("完整备份", Glyph.Save, "明文 ZIP，包含回收站、版本和全部附件") { launch(FileAction.BACKUP) }
    Option("恢复备份", Glyph.Upload, "先校验，再确认是否替换本机内容") { launch(FileAction.RESTORE) }
    Option("导出 Markdown", Glyph.Page, "打包当前笔记与归档，附带媒体文件") { launch(FileAction.MARKDOWN) }
    Text("小鱼笔记仅使用本机存储。请妥善保管导出文件。", Modifier.padding(22.dp),
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Folders(vm: Notebook, move: Boolean) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    var edit by remember { mutableStateOf<Folder?>(null) }
    val query = vm.query
    if (move) Option("移出文件夹", Glyph.Folder) { vm.change(Change.Move(null)) }
    else {
        Option("全部笔记", Glyph.Page, active = query.shelf == Shelf.ACTIVE && query.folderId == null) {
            vm.filter(Query(order = query.order))
        }
        Option("归档", Glyph.Archive, active = query.shelf == Shelf.ARCHIVED) {
            vm.filter(Query(Shelf.ARCHIVED, order = query.order))
        }
        Option("回收站", Glyph.History, active = query.shelf == Shelf.TRASH) {
            vm.filter(Query(Shelf.TRASH, order = query.order))
        }
        HorizontalDivider(Modifier.padding(horizontal = 20.dp))
    }
    Option("新建文件夹", Glyph.Folder) { edit = Folder(name = "") }
    val tree = remember(folders) {
        val children = folders.groupBy { it.parentId }
        buildList<Pair<Folder,Int>> {
            fun visit(id: String?, level: Int) {
                children[id].orEmpty().forEach { item ->
                    add(item to level)
                    visit(item.id, level + 1)
                }
            }
            visit(null, 0)
        }
    }
    tree.forEach { (folder, level) ->
        Row(Modifier.fillMaxWidth().padding(start = (12 + minOf(level,5)*12).dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (level > 0) Text(if (level > 5) "↳ $level" else "↳", color = MaterialTheme.colorScheme.primary)
            Text(folder.name, Modifier.weight(1f).clickable {
                if (move) vm.change(Change.Move(folder.id)) else vm.filter(Query(folderId = folder.id, order = query.order))
            }.padding(horizontal = 10.dp, vertical = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!move) {
                if (level < 15) IconButton({ edit = Folder(name = "", parentId = folder.id) }) {
                    Icon(Icons.Default.Add, "新建子文件夹${folder.name}")
                }
                IconButton({ edit = folder }) { Icon(Icons.Default.Edit, "重命名${folder.name}") }
                IconButton({ vm.deleteFolder(folder) }) { Icon(Icons.Default.Delete, "删除${folder.name}") }
            }
        }
    }
    edit?.let { folder ->
        var name by remember(folder.id) { mutableStateOf(folder.name) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(if (folder.name.isEmpty()) "新建文件夹" else "重命名") },
            text = { OutlinedTextField(name, { if (it.length <= 100) name = it }, Modifier.testTag("folder-name"), label = { Text("文件夹名称") }, singleLine = true) },
            confirmButton = { TextButton({ vm.putFolder(folder.copy(name = name)); edit = null }, enabled = name.isNotBlank()) { Text("保存") } },
            dismissButton = { TextButton({ edit = null }) { Text("取消") } })
    }
}

@Composable
private fun Actions(vm: Notebook) {
    val notes by vm.rows.collectAsStateWithLifecycle()
    val open = vm.editor?.draft
    val pinned = open?.pinned ?: notes.filter { it.id in vm.selection }.all { it.pinned }
    val archived = open?.archived ?: (vm.query.shelf == Shelf.ARCHIVED)
    Option(if (pinned) "取消置顶" else "置顶", Glyph.Pin) { vm.change(Change.Pin(!pinned)) }
    Option("移动到文件夹", Glyph.Folder) { vm.sheet = Sheet.MOVE }
    Option("纸张颜色", Glyph.Colors) { vm.sheet = Sheet.COLOR }
    Option(if (archived) "移出归档" else "归档", Glyph.Archive) { vm.change(Change.Archive(!archived)) }
    val favorite = open?.favorite ?: notes.filter { it.id in vm.selection }.all { it.favorite }
    Option(if (favorite) "取消收藏" else "收藏") { vm.change(Change.Favorite(!favorite)) }
    Option(if (open == null) "添加标签" else "编辑标签", info = open?.tags?.joinToString("  ") { "#$it" }?.ifEmpty { null }) {
        vm.sheet = Sheet.LABELS
    }
    Option("移入回收站", Glyph.History) { vm.discard() }
}

@Composable
private fun LabelEditor(vm: Notebook) {
    val open = vm.editor?.draft
    var value by remember { mutableStateOf(open?.tags.orEmpty().joinToString("，")) }
    val tags = value.split('，', ',', '、').map { it.trim().removePrefix("#").trim() }.filter { it.isNotBlank() }.distinct()
    val error = runCatching { validateTags(tags) }.exceptionOrNull()?.message
    Column(Modifier.padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OutlinedTextField(value, { if (it.length <= 700) value = it }, Modifier.fillMaxWidth().testTag("label-input"),
            label = { Text("用逗号分隔多个标签") }, isError = error != null, maxLines = 4,
            supportingText = { Text(error ?: "最多 20 个，每个不超过 32 个字符") })
        Button({ vm.change(Change.Labels(tags, add = open == null)) }, enabled = error == null && (open != null || tags.isNotEmpty())) {
            Text("保存标签")
        }
    }
}

@Composable
private fun Filters(vm: Notebook) {
    val labels by vm.labels.collectAsStateWithLifecycle()
    val q = vm.query
    Option("清除筛选") { vm.filter(q.copy(tag = null, favorite = false, unfiled = false, type = ContentFilter.ALL)) }
    Option("仅收藏", active = q.favorite) { vm.filter(q.copy(favorite = !q.favorite)) }
    Option("未分类", active = q.unfiled) { vm.filter(q.copy(folderId = null, unfiled = !q.unfiled)) }
    HorizontalDivider()
    ContentFilter.entries.forEach { type ->
        Option(type.label, active = q.type == type) { vm.filter(q.copy(type = type)) }
    }
    if (labels.isNotEmpty()) HorizontalDivider()
    labels.forEach { value ->
        Option("#$value", active = q.tag == value) { vm.filter(q.copy(tag = value.takeIf { q.tag != value })) }
    }
}
