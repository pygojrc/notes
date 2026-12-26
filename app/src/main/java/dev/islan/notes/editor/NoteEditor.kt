package dev.islan.notes.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.islan.notes.core.*
import dev.islan.notes.voice.VoiceCard
import dev.islan.notes.dateLabel
import dev.islan.notes.core.editor.*
import java.io.File

private const val TITLE = "title"

private class Session(
    initial: Note,
    val history: EditHistory,
    private val publish: (Note) -> Unit
) {
    var note by mutableStateOf(initial)
        private set
    private val doc get() = note.document
    private val first get() = doc.blocks.firstOrNull { !it.kind.media }
    private var cursor by mutableStateOf(Cursor(first?.id ?: TITLE, 0, 0))
    private var typing by mutableStateOf<Set<Style>?>(null)
    var request by mutableStateOf<FocusRequest?>(null)
    private val active get() = doc.blocks.firstOrNull { it.id == cursor.id && !it.kind.media }
    val anchor get() = active?.id ?: doc.blocks.lastOrNull()?.id
    val styles get() = active?.let { block ->
        if (block.text.isTextBoundary(cursor.start) && block.text.isTextBoundary(cursor.end)) {
            typing ?: block.activeStyles(cursor.start, cursor.end)
        } else null
    }

    private fun commit(next: Note) {
        if (history.push(next)) deliver(next)
    }

    fun synchronize(next: Note) {
        history.push(next)
        if (note.changedContent(next)) display(next)
    }

    private fun display(next: Note) {
        note = next
        typing = null
        if (cursor.id != TITLE && active == null) {
            request = null
            cursor = Cursor(first?.id ?: TITLE, 0, 0)
        }
    }

    private fun deliver(next: Note) {
        display(next)
        publish(next)
    }

    private fun change(next: Document) = commit(note.copy(document = next))

    fun select(next: Cursor) {
        if (next != cursor) typing = null
        cursor = next
    }

    private fun focus(id: String, position: Int = 0) {
        select(Cursor(id, position, position))
        request = FocusRequest(id, position)
    }

    fun input(id: String, start: Int, end: Int, inserted: String) {
        if (id == TITLE) {
            if (inserted == "\n") focusBody()
            else commit(note.copy(title = note.title.replaceRange(start, end, inserted)))
            return
        }
        val block = doc.blocks.firstOrNull { it.id == id } ?: return
        if (block.kind == Kind.CHECK && inserted == "\n") {
            split(id, start, end)
        } else {
            val style = if (cursor.id == id && start == end) typing else null
            change(doc.updateBlock(block.replaceText(start, end, inserted, style)))
        }
    }

    fun focusBody() {
        first?.let { focus(it.id) } ?: addParagraph()
    }

    fun focusEnd() {
        val last = doc.blocks.lastOrNull()
        if (last == null || last.kind.media) addParagraph(last?.id)
        else focus(last.id, last.text.length)
    }

    private fun split(id: String, start: Int, end: Int) {
        val block = doc.blocks.first { it.id == id }
        val cut = if (start == end) block else block.replaceText(start, end, "")
        val updated = doc.updateBlock(cut).splitCheck(id, start)
        change(updated)
        val index = updated.blocks.indexOfFirst { it.id == id }
        focus(if (cut.text.isEmpty()) id else updated.blocks[index + 1].id)
    }

    fun enter(id: String) {
        val block = doc.blocks.firstOrNull { it.id == id } ?: return
        if (cursor.id == id) split(id, cursor.start, cursor.end)
        else split(id, block.text.length, block.text.length)
    }

    fun check(id: String) {
        val block = doc.blocks.first { it.id == id }
        change(doc.updateBlock(block.copy(checked = !block.checked)))
    }

    fun remove(id: String) {
        val index = doc.blocks.indexOfFirst { it.id == id }
        if (index == -1) return
        val selected = cursor.id == id
        change(doc.removeBlock(id))
        if (selected) {
            val target = doc.blocks.take(index).lastOrNull { !it.kind.media } ?: first
            target?.let { focus(it.id, it.text.length) }
        }
    }

    private fun addParagraph(after: String? = anchor) {
        val block = Block()
        change(doc.insertAfter(after, block))
        focus(block.id)
    }

    private fun addCheck() {
        val id = anchor
        val updated = doc.addCheck(id)
        val selected = if (updated.blocks.size == doc.blocks.size) requireNotNull(id)
            else updated.blocks[doc.blocks.indexOfFirst { it.id == id } + 1].id
        change(updated)
        focus(selected)
    }

    private fun addImage(after: String?, hash: String) {
        val picture = Block(kind = Kind.IMAGE, hash = hash)
        val updated = doc.insertAfter(after, picture)
        val following = updated.blocks.getOrNull(updated.blocks.indexOf(picture) + 1)
        if (following == null || following.kind.media) {
            val paragraph = Block()
            change(updated.insertAfter(picture.id, paragraph))
            focus(paragraph.id)
        } else {
            change(updated)
            focus(following.id)
        }
    }

    private fun style(style: Style) {
        val block = active ?: return
        val selected = styles ?: return
        if (cursor.start == cursor.end) {
            typing = if (style in selected) selected - style else selected + style
            request = FocusRequest(block.id, cursor.start)
        } else {
            change(doc.updateBlock(block.toggleStyle(style, cursor.start, cursor.end)))
        }
    }

    fun apply(tool: Tool, pick: ((String) -> Unit) -> Unit) {
        when (tool) {
            Tool.UNDO -> deliver(history.undo(note))
            Tool.REDO -> deliver(history.redo(note))
            Tool.CHECK -> addCheck()
            Tool.PARAGRAPH -> addParagraph()
            Tool.PHOTO -> {
                val after = anchor
                pick { addImage(after, it) }
            }
            else -> style(requireNotNull(tool.style))
        }
    }
}

@Composable
fun NoteEditor(
    note: Note,
    onChange: (Note) -> Unit,
    imageFile: (String) -> File,
    pickImage: ((String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    currentNote: (() -> Note)? = null,
    undoHistory: EditHistory? = null,
    returnTo: String? = null,
    startMind: (() -> Unit)? = null,
    onMedia: (Kind, String?, Block?) -> Unit = { _, _, _ -> }
) {
    val external by rememberUpdatedState(note)
    val latest by rememberUpdatedState(currentNote)
    val change by rememberUpdatedState(onChange)
    val editor = remember(note.id, undoHistory) {
        Session(note, undoHistory ?: EditHistory(note)) { updated ->
            val base = latest?.invoke() ?: external
            change(base.copy(title = updated.title, document = updated.document))
        }
    }
    LaunchedEffect(note.title, note.document) {
        editor.synchronize(latest?.invoke() ?: external)
    }
    val list = rememberLazyListState()
    val blocks = editor.note.document.blocks
    LaunchedEffect(returnTo) {
        if (returnTo != null) {
            val at = blocks.indexOfFirst { it.id == returnTo }
            if (at >= 0) {
                blocks.getOrNull(at + 1)?.takeUnless { it.kind.media }?.let { editor.select(Cursor(it.id,0,0)) }
                list.scrollToItem(at + 1, -list.layoutInfo.viewportSize.height / 6)
            }
        }
    }
    val request = editor.request
    LaunchedEffect(request) {
        if (request != null) {
            val index = blocks.indexOfFirst { it.id == request.id } + 1
            if (blocks.getOrNull(index - 2)?.kind?.media == true) {
                val offset = list.layoutInfo.viewportSize.height / 5
                list.scrollToItem(index, -offset)
            } else if (list.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                list.scrollToItem(index)
            }
        }
    }

    Column(modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
        ) {
            item(key = TITLE) {
                RichField(
                    TITLE, "editor-title", "标题", editor.note.title, null, request,
                    { editor.request = null }, editor::select,
                    { start, end, text -> editor.input(TITLE, start, end, text) },
                    modifier = Modifier.fillMaxWidth(),
                    onEnter = editor::focusBody
                )
                Text(dateLabel(note.updatedAt, true), modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            itemsIndexed(blocks, key = { _, block -> block.id }) { index, block ->
                val id = block.id
                if (block.kind == Kind.VOICE) {
                    VoiceCard(imageFile(requireNotNull(block.hash)), block) { editor.remove(id) }
                } else if (block.kind.media) {
                    val edit: (() -> Unit)? = if (block.kind == Kind.INK) ({ onMedia(Kind.INK, null, block) }) else null
                    Picture(requireNotNull(block.hash), imageFile, edit) { editor.remove(id) }
                } else {
                    val check = block.kind == Kind.CHECK
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        if (check) {
                            Checkbox(
                                block.checked,
                                { editor.check(id) },
                                Modifier.semantics { contentDescription = "勾选清单项" }
                            )
                        }
                        RichField(
                            id, "editor-block-$index",
                            if (check) "清单项" else if (startMind != null) "开始书写或" else if (index == 0) "写下此刻的想法…" else "正文",
                            block.text, block.kind, request,
                            { editor.request = null }, editor::select,
                            { start, end, text -> editor.input(id, start, end, text) },
                            modifier = Modifier.weight(1f),
                            marks = block.marks,
                            checked = block.checked,
                            onEnter = if (check) ({ editor.enter(id) }) else null,
                            onBackspace = if (check || blocks.size > 1) ({ editor.remove(id) }) else null,
                            onFocusGained = {
                                val layout = list.layoutInfo
                                val item = layout.visibleItemsInfo.firstOrNull { it.key == id }
                                if (item != null && item.offset > layout.viewportSize.height / 2) {
                                    list.requestScrollToItem(item.index, -layout.viewportSize.height / 4)
                                }
                            }
                        )
                        if (startMind != null && blocks.size == 1 && block.text.isEmpty() && !check) {
                            FilledTonalButton(startMind, contentPadding = PaddingValues(horizontal = 12.dp)) {
                                Text("创建思维笔记", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        if (check) {
                            IconButton(onClick = { editor.remove(id) }) {
                                Icon(Icons.Default.Close, "删除清单项", Modifier.size(17.dp), tint = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
            item(key = "tail") {
                Spacer(Modifier.fillMaxWidth().fillParentMaxHeight(.85f).clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = "继续书写",
                    onClick = editor::focusEnd
                ))
            }
        }
        EditorTools(editor.styles, editor.history.canUndo, editor.history.canRedo) { tool ->
            if (tool == Tool.INK || tool == Tool.VOICE) {
                onMedia(if (tool == Tool.INK) Kind.INK else Kind.VOICE, editor.anchor, null)
            } else editor.apply(tool) { add ->
                pickImage { hash ->
                    editor.synchronize(latest?.invoke() ?: external)
                    add(hash)
                }
            }
        }
    }
}
