package dev.islan.notes.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "folders", indices = [Index("name", unique = true)])
data class FolderRow(@PrimaryKey val id: String, val name: String)

@Entity(
    tableName = "notes",
    foreignKeys = [ForeignKey(
        entity = FolderRow::class, parentColumns = ["id"], childColumns = ["folderId"],
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("folderId"), Index("archived", "deletedAt", "pinned", "updatedAt")]
)
data class NoteRow(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val search: String,
    val folderId: String?,
    val color: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
    val images: Int,
    val tasks: Int,
    val completed: Int,
    val reminderAt: Long?
)

@Entity(
    tableName = "history",
    foreignKeys = [ForeignKey(
        entity = NoteRow::class, parentColumns = ["id"], childColumns = ["noteId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("noteId", "savedAt")]
)
data class RevisionRow(
    @PrimaryKey val id: String,
    val noteId: String,
    val title: String,
    val body: String,
    val savedAt: Long
)

@Entity(tableName = "blobs")
data class BlobRow(@PrimaryKey val hash: String, val size: Long, val mime: String)

@Dao
interface NotesDao {
    @Query("""
        SELECT id, title, substr(search,1,180) AS preview, pinned, color, folderId, updatedAt,
               reminderAt, images, tasks, completed
        FROM notes
        WHERE ((:shelf = 'TRASH' AND deletedAt IS NOT NULL)
             OR (deletedAt IS NULL AND archived = (:shelf = 'ARCHIVED') AND :shelf != 'TRASH'))
          AND (:folder IS NULL OR folderId=:folder)
          AND (:term='' OR instr(lower(title),lower(:term))>0 OR instr(lower(search),lower(:term))>0)
        ORDER BY pinned DESC,
            CASE WHEN :sort='TITLE' THEN title END COLLATE NOCASE,
            CASE WHEN :sort='CREATED' THEN createdAt ELSE updatedAt END DESC,
            id
    """)
    fun watch(shelf: String, folder: String?, term: String, sort: String): Flow<List<Summary>>

    @Query("SELECT id,title,body,'' AS search,folderId,color,pinned,archived,createdAt,updatedAt,deletedAt,images,tasks,completed,reminderAt FROM notes WHERE reminderAt IS NOT NULL AND deletedAt IS NULL")
    suspend fun reminders(): List<NoteRow>

    @Query("SELECT id,title,body,'' AS search,folderId,color,pinned,archived,createdAt,updatedAt,deletedAt,images,tasks,completed,reminderAt FROM notes WHERE id=:id")
    suspend fun get(id: String): NoteRow?

    @Query("SELECT id,title,body,'' AS search,folderId,color,pinned,archived,createdAt,updatedAt,deletedAt,images,tasks,completed,reminderAt FROM notes ORDER BY id")
    suspend fun notes(): List<NoteRow>

    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE, id")
    fun folders(): Flow<List<FolderRow>>

    @Query("SELECT * FROM folders ORDER BY id")
    suspend fun allFolders(): List<FolderRow>

    @Query("SELECT * FROM history WHERE noteId=:id ORDER BY savedAt DESC, id")
    suspend fun history(id: String): List<RevisionRow>

    @Query("SELECT * FROM history ORDER BY id")
    suspend fun revisions(): List<RevisionRow>

    @Query("SELECT * FROM blobs ORDER BY hash")
    suspend fun blobs(): List<BlobRow>

    @Query("SELECT EXISTS(SELECT 1 FROM blobs WHERE hash=:hash)")
    suspend fun known(hash: String): Boolean

    @Upsert suspend fun save(note: NoteRow)
    @Upsert suspend fun save(folder: FolderRow)
    @Upsert suspend fun save(blob: BlobRow)
    @Insert suspend fun insertNotes(rows: List<NoteRow>)
    @Insert suspend fun insertRevisions(rows: List<RevisionRow>)
    @Insert suspend fun insertBlobs(rows: List<BlobRow>)
    @Insert suspend fun insertFolders(rows: List<FolderRow>)

    @Query("DELETE FROM notes WHERE id=:id AND deletedAt IS NOT NULL")
    suspend fun purge(id: String)

    @Query("DELETE FROM folders WHERE id=:id")
    suspend fun removeFolder(id: String)

    @Query("DELETE FROM notes") suspend fun deleteNotes()
    @Query("DELETE FROM blobs") suspend fun deleteBlobs()
    @Query("DELETE FROM folders") suspend fun deleteFolders()
}

@Database(entities = [NoteRow::class, FolderRow::class, RevisionRow::class, BlobRow::class], version = 2)
abstract class NotesDatabase : RoomDatabase() {
    abstract fun dao(): NotesDao
}
