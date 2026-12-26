package dev.islan.notes.data

import androidx.compose.runtime.*
import dev.islan.notes.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SaveSession(
    private val initial: Note,
    private val scope: CoroutineScope,
    private val write: suspend (Note, Boolean) -> Unit
) {
    var draft by mutableStateOf(initial)
        private set
    internal var fresh = false
    val canStartMind: Boolean get() = fresh && draft.document.blocks.singleOrNull()?.let {
        it.kind == Kind.TEXT && it.text.isEmpty() && it.marks.isEmpty()
    } == true

    fun startMind() {
        if (!canStartMind) return
        val next = draft.copy(document = Document(blocks = listOf(Block(kind = Kind.MIND))))
        if (generation == 0L && !next.hasContent()) draft = next else change(next)
    }

    var returnToBlock: String? = null
    val history by lazy { dev.islan.notes.core.editor.EditHistory(draft) }
    var error by mutableStateOf<String?>(null)
        private set
    var pending by mutableStateOf(false)
        private set
    private var checkpoint = initial.hasContent()
    private var generation = 0L
    private var writer: Job? = null

    fun change(next: Note) {
        require(next.id == initial.id)
        if (next == draft) return
        draft = next.copy(updatedAt = maxOf(initial.createdAt, System.currentTimeMillis()))
        generation++
        pending = true
        retry()
    }

    fun retry() {
        if (!pending || writer?.isActive == true) return
        error = null
        writer = scope.launch {
            while (pending) {
                val target = generation
                val note = draft
                val record = checkpoint && note.changedContent(initial)
                try {
                    write(note, record)
                    if (record) checkpoint = false
                    if (target == generation) pending = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (target == generation) {
                        error = e.message?.take(140) ?: "存储不可用"
                        return@launch
                    }
                }
            }
        }
    }

    suspend fun flush(): Boolean {
        do {
            val current = writer
            current?.join()
        } while (current !== writer)
        return !pending && error == null
    }
}
