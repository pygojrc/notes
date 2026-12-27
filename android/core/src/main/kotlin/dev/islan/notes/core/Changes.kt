package dev.islan.notes.core

sealed interface Change {
    data class Favorite(val value: Boolean) : Change
    data class Labels(val value: List<String>, val add: Boolean = false) : Change
    data class Pin(val value: Boolean) : Change
    data class Paint(val value: Int) : Change
    data class Move(val folder: String?) : Change
    data class Archive(val value: Boolean) : Change
    data object Trash : Change
    data object Restore : Change
}

fun Note.applyChange(change: Change, now: Long): Note = when (change) {
    is Change.Favorite -> copy(favorite = change.value)
    is Change.Labels -> copy(tags = (if (change.add) (tags + change.value).distinct() else change.value).also(::validateTags))
    is Change.Pin -> copy(pinned = change.value)
    is Change.Archive -> copy(archived = change.value)
    is Change.Paint -> {
        require(change.value in 0..5)
        copy(color = change.value)
    }
    is Change.Move -> copy(folderId = change.folder)
    Change.Trash -> copy(deletedAt = now, reminderAt = null)
    Change.Restore -> copy(deletedAt = null)
}.copy(updatedAt = maxOf(createdAt, now))

fun Note.withRevision(revision: Revision, now: Long): Note {
    require(revision.noteId == id)
    return copy(title = revision.title, document = revision.document, updatedAt = maxOf(createdAt, now))
}

fun Note.validateSize() = validateContentSize(title, document)

fun validateContentSize(title: String, document: Document): String {
    require(title.encodeToByteArray(throwOnInvalidSequence = true).size <= 128 * 1024) { "标题超过 128 KiB，请缩短后重试" }
    document.validateExtensions()
    val body = wire.encodeToString(document)
    require(body.encodeToByteArray(throwOnInvalidSequence = true).size <= 1024 * 1024) { "正文超过 1 MiB，请拆分后重试" }
    return body
}

fun Note.changedContent(other: Note): Boolean = title != other.title || document != other.document
fun Note.hasContent(): Boolean = title.isNotEmpty() || if (document.isMind) {
    document.blocks.size > 1 || document.blocks.first().text.isNotEmpty()
} else document.blocks.any { it.kind != Kind.TEXT || it.text.isNotEmpty() }
