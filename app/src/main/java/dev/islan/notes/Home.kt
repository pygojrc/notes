package dev.islan.notes

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.islan.notes.core.*
import dev.islan.notes.data.Summary

private val colors @Composable get() = MaterialTheme.colorScheme

@Composable
fun Home(vm: Notebook) {
    val query by vm.observeQuery().collectAsStateWithLifecycle()
    val notes by vm.rows.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val folderNames = remember(folders) { folders.associate { it.id to it.name } }
    val selected = vm.selection
    val select = selected.isNotEmpty()
    val trash = query.shelf == Shelf.TRASH
    val title = folderNames[query.folderId] ?: when (query.shelf) {
        Shelf.ACTIVE -> "全部笔记"
        Shelf.ARCHIVED -> "归档"
        Shelf.TRASH -> "回收站"
    }
    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (select) {
                    IconButton({ vm.selection = emptySet() }) { Icon(Icons.Default.Close, "取消选择") }
                    Text("已选 ${selected.size} 条", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    TextButton({ vm.selection = notes.mapTo(mutableSetOf()) { it.id } }) { Text("全选") }
                    if (trash) {
                        TextButton({ vm.change(Change.Restore) }) { Text("恢复") }
                    } else {
                        GlyphButton(Glyph.Folder, "移动") { vm.sheet = Sheet.MOVE }
                        IconButton({ vm.sheet = Sheet.ACTIONS }) { Icon(Icons.Default.MoreVert, "批量管理") }
                    }
                    IconButton({ vm.discard(trash) }) {
                        Icon(Icons.Default.Delete, if (trash) "永久删除" else "移入回收站", tint = colors.error)
                    }
                } else {
                    IconButton({ vm.sheet = Sheet.FOLDERS }) { Icon(Icons.Default.Menu, "文件夹与分类") }
                    Text(title, Modifier.weight(1f).clickable { vm.sheet = Sheet.FOLDERS }.padding(vertical = 8.dp),
                        fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    GlyphButton(if (vm.grid) Glyph.Rows else Glyph.Grid, if (vm.grid) "列表视图" else "卡片视图", vm::toggleGrid)
                    IconButton({ vm.sheet = Sheet.SETTINGS }) { Icon(Icons.Default.Settings, "设置") }
                }
            }
            if (!select) {
                SearchBar(query.search, { vm.filter(query.copy(search = it)) }, { vm.sheet = Sheet.FILTER }) { vm.sheet = Sheet.SORT }
                val filters = listOfNotNull(
                    "仅收藏".takeIf { query.favorite }, "未分类".takeIf { query.unfiled },
                    query.type.label.takeIf { query.type != ContentFilter.ALL }, query.tag?.let { "#$it" }
                )
                if (filters.isNotEmpty()) {
                    TextButton({ vm.filter(query.copy(tag = null, favorite = false, unfiled = false, type = ContentFilter.ALL)) },
                        Modifier.padding(horizontal = 12.dp)) {
                        Text(filters.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.Close, "清除筛选", Modifier.size(18.dp))
                    }
                }
            }
            if (query.shelf == Shelf.ACTIVE && folders.isNotEmpty() && !select) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(query.folderId == null && !query.unfiled, { vm.filter(query.copy(folderId = null, unfiled = false)) }, label = { Text("全部") })
                    folders.forEach { folder ->
                        FilterChip(query.folderId == folder.id, { vm.filter(query.copy(folderId = folder.id, unfiled = false)) },
                            label = { Text(folder.name, Modifier.widthIn(max = 140.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            if (vm.readFailure != null) {
                Column(Modifier.padding(24.dp)) {
                    Text(vm.readFailure.orEmpty(), color = colors.error)
                    Button(vm::retryRead) { Text("重新读取") }
                }
            } else if (notes.isEmpty()) {
                EmptyNotes(query)
            } else {
                LazyVerticalGrid(
                    columns = if (vm.grid) GridCells.Adaptive(156.dp) else GridCells.Fixed(1),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(notes, key = { it.id }) { note ->
                        fun toggle() {
                            vm.selection = if (note.id in selected) selected - note.id else selected + note.id
                        }
                        NoteCard(note, folderNames[note.folderId], vm.grid, note.id in selected, ::toggle) {
                            if (select || trash) toggle() else vm.navigate(Entry(note.id, false))
                        }
                    }
                }
            }
        }
        if (!select && query.shelf == Shelf.ACTIVE && vm.readFailure == null) {
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ExtendedFloatingActionButton(
                    onClick = { vm.navigate(Entry(null, true, mind = true)) },
                    modifier = Modifier.semantics { contentDescription = "新建思维笔记" },
                    containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer,
                    shape = RoundedCornerShape(22.dp),
                    icon = {
                        val tint = colors.onSecondaryContainer
                        Canvas(Modifier.size(24.dp)) {
                            val a = Offset(size.width * .12f, center.y)
                            val b = Offset(size.width * .86f, size.height * .22f)
                            val c = Offset(b.x, size.height - b.y)
                            val path = Path().apply {
                                moveTo(a.x, a.y)
                                lineTo(center.x, a.y)
                                moveTo(b.x, b.y)
                                lineTo(center.x, b.y)
                                lineTo(center.x, c.y)
                                lineTo(c.x, c.y)
                            }
                            drawPath(path, tint, style = Stroke(1.7.dp.toPx()))
                            listOf(a,b,c).forEach { drawCircle(tint, 2.8.dp.toPx(), it) }
                        }
                    }, text = { Text("导图", fontSize = 16.sp) }
                )
                ExtendedFloatingActionButton(
                    onClick = { vm.navigate(Entry(null, true)) },
                    modifier = Modifier.semantics { contentDescription = "新建笔记" },
                    containerColor = colors.primary, contentColor = colors.onPrimary,
                    shape = RoundedCornerShape(22.dp),
                    icon = { Icon(Icons.Default.Add, null) }, text = { Text("写笔记", fontSize = 16.sp) }
                )
            }
        }
    }
}

@Composable
private fun SearchBar(text: String, onChange: (String) -> Unit, filter: () -> Unit, sort: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()
        .clip(RoundedCornerShape(18.dp)).background(colors.surfaceContainer).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Search, null, tint = colors.onSurfaceVariant)
        BasicTextField(text, onChange, Modifier.weight(1f).padding(horizontal = 10.dp).testTag("search"),
            singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary), decorationBox = { input ->
                Box(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                    if (text.isEmpty()) Text("搜索标题或正文", color = colors.onSurfaceVariant)
                    input()
                }
            })
        if (text.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Default.Close, "清空搜索") }
        IconButton(filter) {
            val tint = colors.onSurfaceVariant
            Canvas(Modifier.size(22.dp).semantics { contentDescription = "筛选笔记" }) {
                val w = size.width
                val shape = Path().apply {
                    moveTo(.1f*w, .15f*w)
                    lineTo(.9f*w, .15f*w)
                    lineTo(.59f*w, .51f*w)
                    lineTo(.59f*w, .78f*w)
                    lineTo(.41f*w, .88f*w)
                    lineTo(.41f*w, .51f*w)
                    close()
                }
                drawPath(shape, tint, style = Stroke(1.8.dp.toPx(), join = StrokeJoin.Round))
            }
        }
        GlyphButton(Glyph.Sort, "排序", sort)
    }
}

@Composable
private fun NoteCard(
    note: Summary, folder: String?, grid: Boolean, selected: Boolean,
    onHold: () -> Unit, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(paperColor(note.color))
        .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.55f), shape)
        .combinedClickable(onClick = onClick, onLongClick = onHold, onLongClickLabel = "选择笔记")
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val label = note.title.ifBlank { note.preview.lineSequence().firstOrNull { it.isNotBlank() } ?: when {
                note.typeBits and 8 != 0 -> "录音笔记"
                note.typeBits and 4 != 0 -> "涂鸦笔记"
                note.images > 0 -> "图片笔记"
                else -> "无标题"
            } }
            Text(label, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                lineHeight = 25.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note.favorite) Icon(Icons.Default.Star, "已收藏", Modifier.size(18.dp), colors.tertiary)
            if (selected) Icon(Icons.Default.Check, "已选", tint = colors.primary, modifier = Modifier.size(18.dp))
            else if (note.pinned) Symbol(Glyph.Pin, Modifier.size(18.dp), "已置顶", colors.primary)
        }
        val preview = if (note.title.isBlank()) note.preview.trim().substringAfter('\n', "") else note.preview.trim()
        if (preview.isNotEmpty()) Text(preview, fontSize = 14.sp, lineHeight = 22.sp,
            maxLines = if (grid) 5 else 3, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
        if (folder != null || note.tasks > 0 || note.images > 0 || note.reminderAt != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (note.tasks > 0) {
                    Symbol(Glyph.Tasks, Modifier.size(16.dp), "清单", colors.primary)
                    Text("${note.completed}/${note.tasks}", fontSize = 12.sp, color = colors.primary)
                }
                if (note.images > 0) Symbol(Glyph.Picture, Modifier.size(16.dp), "含图片", colors.primary)
                if (note.reminderAt != null) Symbol(Glyph.Clock, Modifier.size(16.dp), "有提醒", colors.primary)
                if (folder != null) Text(folder, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
        val details = buildList {
            if (note.typeBits and 4 != 0) add("涂鸦")
            if (note.typeBits and 8 != 0) add("录音")
            if (note.typeBits and 16 != 0) add("思维笔记")
            if (note.labels.isNotEmpty()) addAll(note.labels.split('\u001f').map { "#$it" })
        }
        if (details.isNotEmpty()) Text(details.joinToString("  "), color = colors.primary, fontSize = 12.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(dateLabel(note.updatedAt), fontSize = 12.sp, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun EmptyNotes(query: Query) {
    val search = query.search.isNotEmpty() || query.tag != null || query.type != ContentFilter.ALL || query.favorite || query.unfiled
    val title = when {
        search -> "没有找到相关笔记"
        query.shelf == Shelf.TRASH -> "回收站是空的"
        query.shelf == Shelf.ARCHIVED -> "还没有归档的笔记"
        query.folderId != null -> "这个文件夹还是空的"
        else -> "记下此刻的想法"
    }
    val pen = colors.primary
    val page = colors.surface
    val accent = colors.tertiary
    val fill = colors.primaryContainer
    Column(Modifier.fillMaxSize().padding(bottom = 68.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Canvas(Modifier.size(176.dp, 136.dp)) {
            scale(size.width / 176f, pivot = Offset.Zero) {
                drawCircle(fill, 56f, Offset(86f,68f))
                drawCircle(accent, 15f, Offset(134f,36f))
                rotate(-9f, Offset(84f,68f)) {
                    drawRoundRect(page, Offset(54f,24f), Size(65f,86f), CornerRadius(10f))
                    drawRoundRect(pen, Offset(54f,24f), Size(65f,86f), CornerRadius(10f), style = Stroke(2.8f))
                    for (i in 0..2) drawLine(pen, Offset(68f,45f+12*i), Offset(104f-8*i,45f+12*i), 3f, StrokeCap.Round)
                }
                for (i in 0..1) {
                    val y = 96f + 10*i
                    val wave = Path().apply {
                        moveTo(24f, y)
                        for (x in 24..120 step 32) cubicTo(x+10f,y-9,x+22f,y+9,x+32f,y)
                    }
                    drawPath(wave, pen, style = Stroke(3f, cap = StrokeCap.Round))
                }
            }
        }
        Text(title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(when {
            search -> "试试更短的关键词或清除筛选"
            query.shelf == Shelf.TRASH -> "移入后会保留，直至你永久删除"
            query.shelf == Shelf.ARCHIVED -> "长按笔记，选择归档"
            else -> "写笔记或画导图，内容保存在本机"
        }, color = colors.onSurfaceVariant, fontSize = 14.sp)
    }
}
