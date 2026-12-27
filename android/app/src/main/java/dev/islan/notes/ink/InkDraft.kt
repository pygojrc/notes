package dev.islan.notes.ink

import android.content.Context
import android.util.AtomicFile
import dev.islan.notes.core.ink.InkPage
import dev.islan.notes.core.ink.MAX_INK_BYTES
import dev.islan.notes.core.ink.decodeInk
import kotlinx.coroutines.*
import java.io.File
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
private val inkQueue = Dispatchers.IO.limitedParallelism(1)
private val draftScope = CoroutineScope(SupervisorJob() + inkQueue)
private fun Context.drafts() = noBackupFilesDir.resolve("ink-drafts")
private fun String.digest() = MessageDigest.getInstance("SHA-256")
    .digest(encodeToByteArray()).joinToString("") { "%02x".format(it) }

suspend fun clearInkDrafts(context: Context, noteId: String? = null) = withContext(inkQueue) {
    val prefix = noteId?.let { it.digest() + "-" }
    context.drafts().listFiles()?.forEach { file ->
        if (file.isFile && (prefix == null || file.name.startsWith(prefix))) {
            check(file.delete() || !file.exists())
        }
    }
    Unit
}

private fun File.readPage(): InkPage {
    require(length() in 1..MAX_INK_BYTES.toLong())
    return decodeInk(readBytes())
}

private fun File.readDraft(): InkPage {
    val atomic = AtomicFile(this)
    return atomic.openRead().use { input ->
        require(length() in 1..MAX_INK_BYTES.toLong())
        decodeInk(input.readBytes())
    }
}

internal data class LoadedInk(
    val original: InkPage,
    val draft: InkPage?,
    val previous: File?,
    val warning: String?
)

internal class InkDraft(context: Context, noteId: String, private val source: File?) {
    private val root = context.drafts()
    private val name = noteId.digest() + "-" + (source?.name?.digest() ?: "new") + ".ink"
    private val file = root.resolve(name)
    private val atomic = AtomicFile(file)
    private var adopted: File? = null
    private var scheduled: Deferred<Unit>? = null

    suspend fun load(landscape: Boolean): LoadedInk = withContext(inkQueue) {
        val initial = source?.readPage() ?: InkPage(landscape)
        if (file.exists() || File(file.path + ".bak").exists()) {
            try {
                LoadedInk(initial, file.readDraft(), null, null)
            } catch (_: Exception) {
                LoadedInk(initial, null, null, "草稿损坏，已保留原稿。")
            }
        } else {
            val previous = if (source != null) null else root.listFiles()
                ?.filter { it.isFile && it.name.endsWith("-new.ink") && it != file }
                ?.maxByOrNull { it.lastModified() }
            LoadedInk(initial, null, previous, null)
        }
    }

    suspend fun adopt(candidate: File): InkPage = withContext(inkQueue) {
        require(candidate.parentFile == root && candidate.name.endsWith("-new.ink"))
        candidate.readDraft().also { adopted = candidate }
    }

    fun update(page: InkPage?): Deferred<Unit> {
        scheduled?.cancel()
        return draftScope.async {
            if (page == null || page.strokes.isEmpty()) {
                atomic.delete()
            } else {
                val encoded = page.encode()
                ensureActive()
                check(root.isDirectory || root.mkdirs())
                val output = atomic.startWrite()
                try {
                    output.write(encoded)
                    atomic.finishWrite(output)
                } catch (error: Exception) {
                    atomic.failWrite(output)
                    throw error
                }
                check(file.length() == encoded.size.toLong() && file.readBytes().contentEquals(encoded))
                adopted?.let { previous ->
                    AtomicFile(previous).delete()
                    adopted = null
                }
            }
            Unit
        }.also { scheduled = it }
    }

    suspend fun discard() = withContext(inkQueue + NonCancellable) {
        atomic.delete()
        adopted?.let { AtomicFile(it).delete() }
    }
}
