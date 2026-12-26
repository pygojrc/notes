package dev.islan.notes.data

import dev.islan.notes.core.*
import java.io.Closeable
import kotlinx.coroutines.flow.Flow

data class ReminderRow(
    override val id: String,
    override val reminderAt: Long?,
    override val deletedAt: Long?
) : Reminder

data class Summary(
    val id: String,
    val title: String,
    val preview: String,
    val pinned: Boolean,
    val color: Int,
    val folderId: String?,
    val updatedAt: Long,
    val reminderAt: Long?,
    val images: Int,
    val tasks: Int,
    val completed: Int,
    val favorite: Boolean,
    val labels: String,
    val openedAt: Long,
    val typeBits: Int
)

interface Store : Closeable {
    fun watch(query: Query): Flow<List<Summary>>
    fun labels(): Flow<List<String>>
    fun folders(): Flow<List<Folder>>
    suspend fun markOpened(id: String, time: Long)
    suspend fun get(id: String): Note?
    suspend fun save(note: Note, checkpoint: Boolean)
    suspend fun batch(ids: Set<String>, change: Change)
    suspend fun purge(ids: Set<String>)
    suspend fun putFolder(folder: Folder)
    suspend fun dropFolder(id: String)
    suspend fun register(blob: Blob)
    suspend fun history(id: String): List<Revision>
    suspend fun snapshot(): Snapshot
    suspend fun replace(snapshot: Snapshot)
    suspend fun pendingReminders(): List<Reminder>
}
