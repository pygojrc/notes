package dev.islan.notes.data

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.islan.notes.core.*
import kotlinx.coroutines.flow.map

fun openStore(context: Context, name: String = "islan.db"): Store {
    val migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE notes ADD COLUMN reminderAt INTEGER")
        }
    }
    val db = Room.databaseBuilder(context.applicationContext, NotesDatabase::class.java, name)
        .addMigrations(migration).build()
    return RoomStore(db)
}

private fun Note.row(): NoteRow {
    validateSize()
    val blocks = document.blocks
    return NoteRow(
        id, title, wire.encodeToString(document), document.plainText(), folderId, color,
        pinned, archived, createdAt, updatedAt, deletedAt,
        blocks.count { it.kind == Kind.IMAGE }, blocks.count { it.kind == Kind.CHECK },
        blocks.count { it.kind == Kind.CHECK && it.checked }, reminderAt
    )
}

private fun NoteRow.model() = Note(
    id, title, wire.decodeFromString<Document>(body).also { check(it.version == 1) },
    folderId, color, pinned, archived, createdAt, updatedAt, deletedAt, reminderAt
)

private fun FolderRow.model() = Folder(id, name)
private fun RevisionRow.model() = Revision(id, noteId, title, wire.decodeFromString(body), savedAt)

private class RoomStore(private val db: NotesDatabase) : Store {
    private val dao = db.dao()

    override fun watch(query: Query) = dao.watch(query.shelf.name, query.folderId, query.search, query.order.name)
    override fun folders() = dao.folders().map { rows -> rows.map { it.model() } }
    override suspend fun get(id: String) = dao.get(id)?.model()
    override suspend fun history(id: String) = dao.history(id).map { it.model() }
    override suspend fun pendingReminders() = dao.reminders().map { it.model() }

    override suspend fun save(note: Note, checkpoint: Boolean) = db.withTransaction {
        val row = note.row()
        for (hash in note.document.hashes()) require(dao.known(hash)) { "图片尚未保存" }
        val previous = if (checkpoint) dao.get(note.id) else null
        if (previous != null && (previous.title != note.title || previous.body != row.body)) {
            dao.insertRevisions(listOf(RevisionRow(
                newId(), note.id, previous.title, previous.body, System.currentTimeMillis()
            )))
        }
        dao.save(row)
    }

    override suspend fun batch(ids: Set<String>, change: Change) = db.withTransaction {
        val time = System.currentTimeMillis()
        ids.forEach { id -> dao.save(requireNotNull(get(id)).applyChange(change, time).row()) }
    }

    override suspend fun purge(ids: Set<String>) = db.withTransaction {
        ids.forEach { dao.purge(it) }
    }

    override suspend fun putFolder(folder: Folder) {
        val name = folder.name.trim()
        name.encodeToByteArray(throwOnInvalidSequence = true)
        require(!name.contains(0.toChar())) { "文件夹名称包含无效字符" }
        require(name.isNotEmpty() && name.length <= 100) { "文件夹名称应为 1 到 100 个字符" }
        dao.save(FolderRow(folder.id, name))
    }

    override suspend fun dropFolder(id: String) = dao.removeFolder(id)
    override suspend fun register(blob: Blob) = dao.save(BlobRow(blob.hash, blob.size, blob.mime))

    override suspend fun snapshot() = db.withTransaction {
        val notes = dao.notes().map { it.model() }
        val history = dao.revisions().map { it.model() }
        val hashes = buildSet {
            notes.forEach { addAll(it.document.hashes()) }
            history.forEach { addAll(it.document.hashes()) }
        }
        val blobs = dao.blobs().filter { it.hash in hashes }.map { Blob(it.hash, it.size, it.mime) }
        check(blobs.size == hashes.size) { "附件索引缺失，已停止备份" }
        Snapshot(notes, dao.allFolders().map { it.model() }, history, blobs)
    }

    override suspend fun replace(snapshot: Snapshot) = db.withTransaction {
        val available = snapshot.blobs.map { it.hash }.toSet()
        require(snapshot.notes.all { available.containsAll(it.document.hashes()) })
        require(snapshot.history.all { available.containsAll(it.document.hashes()) })
        dao.deleteNotes()
        dao.deleteFolders()
        dao.deleteBlobs()
        dao.insertFolders(snapshot.folders.map { FolderRow(it.id, it.name) })
        dao.insertBlobs(snapshot.blobs.map { BlobRow(it.hash, it.size, it.mime) })
        dao.insertNotes(snapshot.notes.map { it.row() })
        dao.insertRevisions(snapshot.history.map {
            RevisionRow(it.id, it.noteId, it.title, wire.encodeToString(it.document), it.savedAt)
        })
    }

    override fun close() = db.close()
}
