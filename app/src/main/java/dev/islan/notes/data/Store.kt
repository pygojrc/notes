package dev.islan.notes.data

import dev.islan.notes.core.*
import kotlinx.coroutines.flow.Flow

interface Store {
    fun watch(query: Query): Flow<List<Note>>
    fun folders(): Flow<List<Folder>>
    suspend fun save(note: Note, checkpoint: Boolean)
    suspend fun snapshot(): Snapshot
    suspend fun replace(snapshot: Snapshot)
    suspend fun pendingReminders(): List<Note>
}
