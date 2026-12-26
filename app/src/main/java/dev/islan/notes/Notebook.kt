package dev.islan.notes

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.islan.notes.core.*
import dev.islan.notes.core.editor.insertAfter
import dev.islan.notes.core.editor.updateBlock
import dev.islan.notes.ink.clearInkDrafts
import dev.islan.notes.voice.clearVoiceDrafts
import java.io.File
import dev.islan.notes.data.*
import dev.islan.notes.device.Device
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.SerializationException

enum class Sheet { SETTINGS, FOLDERS, MOVE, COLOR, ACTIONS, HISTORY, REMINDER, SORT, FILTER, LABELS }
enum class FileAction { IMAGE, BACKUP, MARKDOWN, RESTORE, MAP_PNG, MAP_MD }
enum class Appearance(val label: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }
data class Confirm(val title: String, val message: String, val action: String, val perform: () -> Unit)
data class MediaEdit(val kind: Kind, val after: String?, val original: Block?, val id: String = original?.id ?: newId())
data class Entry(val id: String?, val create: Boolean, val mind: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class Notebook(application: Application) : AndroidViewModel(application) {
    val app = application as NotesApp
    private val db = app.store
    val transfer = app.transfer
    private val preferences = app.getSharedPreferences("appearance", 0)
    var grid by mutableStateOf(preferences.getBoolean("grid", true))
        private set
    var theme by mutableStateOf(Appearance.valueOf(preferences.getString("theme", "SYSTEM")!!))
        private set
    var locked by mutableStateOf(Device.locked(app))
    var lockEnabled by mutableStateOf(locked)
    var editor by mutableStateOf<SaveSession?>(null)
        private set
    var selection by mutableStateOf(emptySet<String>())
    var sheet by mutableStateOf<Sheet?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    var problem by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var history by mutableStateOf(emptyList<Revision>())
    var entry by mutableStateOf<Entry?>(null)
    var busy by mutableStateOf(false)
        private set
    var readFailure by mutableStateOf<String?>(null)
        private set
    var fileAction: FileAction? = null
    var mapExport: ByteArray? = null
    var media by mutableStateOf<MediaEdit?>(null)
    var insertImage: ((String) -> Unit)? = null
    var pendingFile by mutableStateOf<Uri?>(null)
    var prepared by mutableStateOf<Prepared?>(null)
    private val retryCount = MutableStateFlow(0)
    private val queryState = MutableStateFlow(Query(order = Order.valueOf(preferences.getString("order", "UPDATED")!!)))
    val query get() = queryState.value

    private fun readError() {
        readFailure = "无法打开本机笔记。原始数据已保留，请检查可用空间后重试。"
    }

    val rows = retryCount.flatMapLatest {
        queryState.flatMapLatest { query ->
            flow {
                if (query.search.isNotEmpty()) delay(100)
                emitAll(db.watch(query))
            }.catch { readError() }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val labels = retryCount.flatMapLatest { db.labels().catch { readError() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders = retryCount.flatMapLatest { db.folders().catch { readError() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun retryRead() {
        readFailure = null
        retryCount.value++
    }

    fun filter(next: Query) {
        if (next.order != query.order) preferences.edit { putString("order", next.order.name) }
        queryState.value = next
        selection = emptySet()
        sheet = null
    }

    fun observeQuery(): StateFlow<Query> = queryState

    fun toggleGrid() {
        grid = !grid
        preferences.edit { putBoolean("grid", grid) }
    }

    fun appearance(next: Appearance) {
        theme = next
        preferences.edit { putString("theme", next.name) }
    }

    private fun task(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = when (e) {
                    is android.database.sqlite.SQLiteConstraintException -> "名称重复或关联已失效，请检查后重试。"
                    is SerializationException -> "文件内容无法解析，原始数据已保留。"
                    is IllegalArgumentException -> e.message?.take(130) ?: "文件或输入不符合要求。"
                    is SecurityException -> "没有访问权限，请重新选择本机文件。"
                    else -> "操作未完成，请检查文件是否完整、空间是否充足，再重试。"
                }
            } finally {
                busy = false
            }
        }
    }

    fun refreshReminders() {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { Device.refresh(app) } }
                .onFailure { message = "本地提醒暂未同步，请稍后重试" }
        }
    }

    private fun session(note: Note): SaveSession {
        var reminder = note.reminderAt
        return SaveSession(note, app.writers) { draft, record ->
            withContext(Dispatchers.IO) { db.save(draft, record) }
            if (reminder != draft.reminderAt) {
                reminder = draft.reminderAt
                refreshReminders()
            }
        }
    }

    fun navigate(request: Entry) = task {
        if (editor?.flush() == false) return@task
        val time = System.currentTimeMillis()
        val next = when {
            request.create -> Note(
                folderId = query.folderId.takeIf { query.shelf == Shelf.ACTIVE }, openedAt = time,
                tags = listOfNotNull(query.tag), favorite = query.favorite,
                document = if (request.mind) Document(blocks = listOf(Block(kind = Kind.MIND))) else Document()
            )
            request.id != null -> withContext(Dispatchers.IO) {
                db.get(request.id)?.takeIf { it.deletedAt == null }?.also { db.markOpened(it.id, time) }?.copy(openedAt = time)
            } ?: run {
                    message = "这条笔记已被移除"
                    return@task
                }
            else -> null
        }
        sheet = null
        selection = emptySet()
        editor = next?.let(::session)
    }

    suspend fun saveInk(edit: MediaEdit, source: ByteArray, png: ByteArray) {
        val block = withContext(Dispatchers.IO) {
            Block(id = edit.id, kind = Kind.INK, hash = transfer.addImage(png.inputStream()), sourceHash = transfer.addInk(source))
        }
        commitMedia(edit, block)
    }

    suspend fun saveVoice(edit: MediaEdit, file: File, durationMs: Long, peaks: List<Int>) {
        val hash = withContext(Dispatchers.IO) { transfer.addVoice(file, durationMs) }
        commitMedia(edit, Block(id = edit.id, kind = Kind.VOICE, hash = hash, durationMs = durationMs, peaks = peaks))
    }

    private suspend fun commitMedia(edit: MediaEdit, block: Block) = withContext(NonCancellable + Dispatchers.Main.immediate) {
        check(media === edit)
        val session = requireNotNull(editor)
        val base = session.draft
        val doc = base.document
        check(!doc.isMind && block.kind == edit.kind)
        val exists = doc.blocks.any { it.id == block.id }
        check(exists || edit.original == null)
        var updated = if (exists) doc.updateBlock(block) else doc.insertAfter(edit.after, block)
        val next = updated.blocks.getOrNull(updated.blocks.indexOfFirst { it.id == block.id } + 1)
        if (!exists && (next == null || next.kind.media)) updated = updated.insertAfter(block.id, Block())
        val note = base.copy(document = updated)
        withContext(Dispatchers.Default) { note.validateSize() }
        session.history.push(note)
        session.change(note)
        session.retry()
        check(session.flush())
        session.returnToBlock = block.id
        media = null
    }

    fun closeEditor() = navigate(Entry(null, false))

    fun showHistory() = task {
        val current = editor ?: return@task
        if (!current.flush()) return@task
        history = withContext(Dispatchers.IO) { db.history(current.draft.id) }
        sheet = Sheet.HISTORY
    }

    fun recover(revision: Revision) {
        sheet = null
        confirm = Confirm("恢复历史版本", "当前内容会保存在历史版本中。", "确认恢复") {
            val current = editor ?: return@Confirm
            val next = session(current.draft)
            editor = next
            next.change(current.draft.withRevision(revision, System.currentTimeMillis()))
            history = emptyList()
        }
    }

    fun putFolder(folder: Folder) = task {
        db.putFolder(folder)
        message = "文件夹已保存"
    }

    fun deleteFolder(folder: Folder) {
        sheet = null
        confirm = Confirm("删除文件夹", "“${folder.name}”中的笔记将移出文件夹，直接子目录将转到顶层。", "确认删除") {
            task {
                db.dropFolder(folder.id)
                if (query.folderId == folder.id) filter(query.copy(folderId = null))
            }
        }
    }

    fun change(action: Change) {
        sheet = null
        val open = editor
        if (open != null && action != Change.Trash && action !is Change.Archive) {
            open.change(open.draft.applyChange(action, System.currentTimeMillis()))
            return
        }
        val ids = open?.let { setOf(it.draft.id) } ?: selection
        task {
            if (open?.flush() == false) return@task
            if (open != null && !open.draft.hasContent() && db.get(open.draft.id) == null) {
                editor = null
                return@task
            }
            withContext(Dispatchers.IO) { db.batch(ids, action) }
            editor = null
            selection = emptySet()
            refreshReminders()
        }
    }

    fun discard(permanent: Boolean = false) {
        sheet = null
        val ids = selection
        confirm = if (permanent) Confirm("永久删除 ${ids.size} 条笔记", "正文、历史与未被其他笔记使用的附件都将移除，无法撤销。", "永久删除") {
            task {
                db.purge(ids)
                selection = emptySet()
                withContext(Dispatchers.IO) {
                    ids.forEach { clearInkDrafts(app, it); clearVoiceDrafts(app, it) }
                    transfer.cleanUnused()
                }
            }
        } else Confirm("移入回收站", "可从回收站恢复内容，已设提醒会取消。", "确认移入") {
            change(Change.Trash)
        }
    }

    fun accept(intent: Intent) {
        val id = intent.getStringExtra(Device.EXTRA_NOTE_ID)?.takeIf {
            it.length == 36 && runCatching { java.util.UUID.fromString(it).toString() == it }.getOrDefault(false)
        }
        val create = intent.getBooleanExtra(Device.EXTRA_NEW_NOTE, false)
        if (id != null || create || intent.identifier == "open") entry = Entry(id, create)
        intent.removeExtra(Device.EXTRA_NOTE_ID)
        intent.removeExtra(Device.EXTRA_NEW_NOTE)
    }

    fun processFile(uri: Uri) {
        val action = fileAction
        val insert = insertImage
        val content = mapExport
        mapExport = null
        fileAction = null
        insertImage = null
        task {
            if (action == null) {
                problem = "文件选择已过期，请重新选择。"
                return@task
            }
            Transfer.requireLocal(uri)
            val resolver = app.contentResolver
            when (action) {
                FileAction.IMAGE -> {
                    val hash = withContext(Dispatchers.IO) {
                        requireNotNull(resolver.openInputStream(uri)).use { transfer.addImage(it) }
                    }
                    insert?.invoke(hash)
                }
                FileAction.RESTORE -> {
                    prepared = withContext(Dispatchers.IO) {
                        requireNotNull(resolver.openInputStream(uri)).use { transfer.prepare(it) }
                    }
                }
                FileAction.BACKUP, FileAction.MARKDOWN, FileAction.MAP_PNG, FileAction.MAP_MD -> {
                    withContext(Dispatchers.IO) {
                        val file = transfer.temporary()
                        try {
                            if (action == FileAction.MAP_PNG || action == FileAction.MAP_MD) {
                                file.writeBytes(requireNotNull(content) { "导出内容已过期，请重新导出。" })
                            } else transfer.export(file, action == FileAction.MARKDOWN)
                            requireNotNull(resolver.openOutputStream(uri, "wt")).use { target ->
                                file.inputStream().use { source -> source.copyTo(target) }
                            }
                            requireNotNull(resolver.openInputStream(uri)) { "文件已写入，未能回读验证。" }
                                .use { transfer.verifyExport(file, it) }
                        } finally {
                            file.delete()
                        }
                    }
                    message = when (action) {
                        FileAction.BACKUP -> "备份已导出"
                        FileAction.MAP_PNG -> "PNG 已导出"
                        else -> "Markdown 已导出"
                    }
                }
            }
        }
    }

    fun finishRestore(accept: Boolean) {
        val input = prepared ?: return
        prepared = null
        task {
            withContext(Dispatchers.IO) {
                input.use { if (accept) transfer.restore(it) }
            }
            if (accept) {
                filter(Query(order = query.order))
                history = emptyList()
                refreshReminders()
                message = "已恢复 ${input.snapshot.notes.size} 条笔记"
                withContext(Dispatchers.IO) {
                    runCatching { clearInkDrafts(app); clearVoiceDrafts(app); transfer.cleanUnused() }
                        .onFailure { message = "恢复已完成，部分旧草稿或附件未能清理" }
                }
            }
        }
    }

    override fun onCleared() {
        prepared?.let { app.writers.launch(Dispatchers.IO) { it.close() } }
        insertImage = null
        super.onCleared()
    }
}
