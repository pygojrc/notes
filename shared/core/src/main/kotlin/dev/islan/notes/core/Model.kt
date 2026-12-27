@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package dev.islan.notes.core

import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

fun newId(): String = UUID.randomUUID().toString()

val wire = Json {
    encodeDefaults = true
    ignoreUnknownKeys = false
}

@Serializable
enum class Kind { TEXT, CHECK, IMAGE, INK, VOICE, MIND }

@Serializable
enum class Style { BOLD, ITALIC, UNDERLINE }

@Serializable
data class Mark(val style: Style, val start: Int, val end: Int)

@Serializable
data class Block(
    val id: String = newId(),
    val kind: Kind = Kind.TEXT,
    val text: String = "",
    val marks: List<Mark> = emptyList(),
    val checked: Boolean = false,
    val hash: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sourceHash: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val durationMs: Long = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val peaks: List<Int> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val parentId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val collapsed: Boolean = false
)

@Serializable
data class Document(val version: Int = 1, val blocks: List<Block> = listOf(Block()))

interface Reminder {
    val id: String
    val deletedAt: Long?
    val reminderAt: Long?
}

@Serializable
data class Note(
    override val id: String = newId(),
    val title: String = "",
    val document: Document = Document(),
    val folderId: String? = null,
    val color: Int = 0,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    override val deletedAt: Long? = null,
    override val reminderAt: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val favorite: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val tags: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val openedAt: Long = 0
) : Reminder

@Serializable
data class Folder(val id: String = newId(), val name: String, @EncodeDefault(EncodeDefault.Mode.NEVER) val parentId: String? = null)

@Serializable
data class Revision(
    val id: String = newId(),
    val noteId: String,
    val title: String,
    val document: Document,
    val savedAt: Long
)

@Serializable
data class Blob(val hash: String, val size: Long, val mime: String)

@Serializable
data class Snapshot(
    val notes: List<Note>,
    val folders: List<Folder>,
    val history: List<Revision>,
    val blobs: List<Blob>
)

fun Document.hashes(): Set<String> = blocks.flatMapTo(linkedSetOf()) { listOfNotNull(it.hash, it.sourceHash) }
fun Document.plainText(): String = blocks.joinToString("\n") { it.text }
