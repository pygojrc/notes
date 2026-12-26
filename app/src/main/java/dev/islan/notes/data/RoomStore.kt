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
    val organize = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE folders ADD COLUMN parentId TEXT")
            db.execSQL("ALTER TABLE notes ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE notes ADD COLUMN labels TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE notes ADD COLUMN openedAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE notes ADD COLUMN typeBits INTEGER NOT NULL DEFAULT 0")
            db.execSQL("""UPDATE notes SET typeBits =
                (CASE WHEN tasks>0 THEN 1 ELSE 0 END) |
                (CASE WHEN images>0 THEN 2 ELSE 0 END) |
                (CASE WHEN (images=0 AND tasks=0) OR instr(replace(body, '"kind":"TEXT","text":""', ''), '"kind":"TEXT"')>0 THEN 32 ELSE 0 END)""")
        }
    }
    val db = Room.databaseBuilder(context.applicationContext, NotesDatabase::class.java, name)
        .addMigrations(migration, organize).build()
    return RoomStore(db)
}

private fun Note.row(): NoteRow {
    validateTags(tags)
    val body = validateSize()
    val blocks = document.blocks
    return NoteRow(
        id, title, body, document.plainText(), folderId, color,
        pinned, archived, createdAt, updatedAt, deletedAt,
        blocks.count { it.kind == Kind.IMAGE }, blocks.count { it.kind == Kind.CHECK },
        blocks.count { it.kind == Kind.CHECK && it.checked }, reminderAt,
        favorite, tags.joinToString("\u001f"), openedAt, document.typeBits
    )
}

private fun NoteRow.model() = Note(
    id, title, wire.decodeFromString<Document>(body).also { check(it.version == 1) },
    folderId, color, pinned, archived, createdAt, updatedAt, deletedAt, reminderAt,
    favorite, labels.split("\u001f").filter { it.isNotEmpty() }, openedAt
)

private fun FolderRow.model() = Folder(id, name, parentId)
private fun RevisionRow.model() = Revision(id, noteId, title, wire.decodeFromString(body), savedAt)

private class RoomStore(private val db: NotesDatabase) : Store {
    private val dao = db.dao()

    override fun watch(query: Query) = dao.watch(query.shelf.name, query.folderId, query.search, query.order.name,
        query.unfiled, query.favorite, query.type.bit, query.tag)
    override fun labels() = dao.labels().map { rows -> rows.flatMap { it.split('\u001f') }.distinct().sorted() }
    override fun folders() = dao.folders().map { rows -> rows.map { it.model() } }
    override suspend fun markOpened(id: String, time: Long) = dao.markOpened(id,time)
    override suspend fun get(id: String) = dao.get(id)?.model()
    override suspend fun history(id: String) = dao.history(id).map { it.model() }
    override suspend fun pendingReminders() = dao.reminders()

    override suspend fun save(note: Note, checkpoint: Boolean) = db.withTransaction {
        val row = note.row()
        for (hash in note.document.hashes()) require(dao.known(hash)) { "附件尚未保存" }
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

    override suspend fun putFolder(folder: Folder) = db.withTransaction {
        val name = folder.name.trim()
        name.encodeToByteArray(throwOnInvalidSequence = true)
        require(!name.contains(0.toChar())) { "文件夹名称包含无效字符" }
        require(name.isNotEmpty() && name.length <= 100) { "文件夹名称应为 1 到 100 个字符" }
        validateFolders(dao.allFolders().filterNot { it.id == folder.id }.map { it.model() } + folder)
        dao.save(FolderRow(folder.id, name, folder.parentId))
    }

    override suspend fun dropFolder(id: String) = db.withTransaction {
        dao.promoteChildren(id)
        dao.removeFolder(id)
    }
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
        validateFolders(snapshot.folders)
        val available = snapshot.blobs.map { it.hash }.toSet()
        require(snapshot.notes.all { available.containsAll(it.document.hashes()) })
        require(snapshot.history.all { available.containsAll(it.document.hashes()) })
        dao.deleteNotes()
        dao.deleteFolders()
        dao.deleteBlobs()
        dao.insertFolders(snapshot.folders.map { FolderRow(it.id, it.name, it.parentId) })
        dao.insertBlobs(snapshot.blobs.map { BlobRow(it.hash, it.size, it.mime) })
        dao.insertNotes(snapshot.notes.map { it.row() })
        dao.insertRevisions(snapshot.history.map {
            RevisionRow(it.id, it.noteId, it.title, wire.encodeToString(it.document), it.savedAt)
        })
    }

    override fun close() = db.close()
}
