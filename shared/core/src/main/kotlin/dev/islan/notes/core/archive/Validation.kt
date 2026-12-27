package dev.islan.notes.core.archive

import dev.islan.notes.core.*
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.encodeToStream

internal const val MAX_JSON = 8 * 1024 * 1024
internal const val MAX_PICTURES = 4096
internal const val MAX_PICTURE_BYTES = 16L * 1024 * 1024
private const val MAX_TOTAL_PICTURES = 500L * 1024 * 1024
private const val MAX_OBJECTS = 60_000
private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
internal val digestPattern = Regex("[0-9a-f]{64}")
internal val extensions = mapOf("image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp", INK_MIME to "ink", VOICE_MIME to "wav")

internal fun ByteArray.hexDigest(): String = MessageDigest.getInstance("SHA-256").digest(this).toHex()

internal fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@toHex) {
            append(digits[(byte.toInt() and 255) ushr 4])
            append(digits[byte.toInt() and 15])
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal fun Snapshot.checkedJson(): ByteArray {
    validate()
    val sink = ByteArrayOutputStream()
    wire.encodeToStream(this, object : OutputStream() {
        override fun write(b: Int) {
            require(sink.size() < MAX_JSON) { "备份数据超过 8 MiB" }
            sink.write(b)
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            require(len <= MAX_JSON - sink.size()) { "备份数据超过 8 MiB" }
            sink.write(b, off, len)
        }
    })
    return sink.toByteArray()
}

private fun <T> List<T>.uniqueIds(id: (T) -> String): Set<String> = buildSet {
    for (row in this@uniqueIds) {
        val key = id(row)
        require(uuid.matches(key) && add(key)) { "标识重复或格式不正确" }
    }
}

internal fun Snapshot.validate() {
    require(blobs.size <= MAX_PICTURES) { "备份最多支持 4096 个不同附件" }
    var objects = 1L + notes.size + folders.size + history.size + blobs.size
    require(objects <= MAX_OBJECTS) { "笔记结构超过备份容量" }
    val ids = notes.uniqueIds(Note::id)
    val foldersById = folders.uniqueIds(Folder::id)
    history.uniqueIds(Revision::id)
    validateFolders(folders)
    val byHash = blobs.associateBy { it.hash }
    val folderNames = mutableSetOf<String>()
    folders.forEach {
        require(it.name.isNotBlank() && it.name.length <= 100) { "文件夹名称无效" }
        require(it.name == it.name.trim() && '\u0000' !in it.name && folderNames.add(it.name)) { "文件夹名称重复或格式不正确" }
        it.name.encodeToByteArray(throwOnInvalidSequence = true)
    }
    val hashes = mutableSetOf<String>()
    for (blob in blobs) {
        require(digestPattern.matches(blob.hash) && hashes.add(blob.hash)) { "附件摘要无效或重复" }
        require(blob.mime in extensions && blob.size in 1..MAX_PICTURE_BYTES) { "附件类型或大小不支持" }
    }
    require(blobs.sumOf(Blob::size) <= MAX_TOTAL_PICTURES) { "附件总大小超过 500 MiB" }
    val referenced = mutableSetOf<String>()
    fun checkContent(title: String, document: Document) {
        objects += 1L + document.blocks.size + document.blocks.sumOf { it.marks.size.toLong() }
        require(objects <= MAX_OBJECTS) { "笔记结构超过备份容量" }
        validateContentSize(title, document)
        require(document.version == 1 && document.blocks.isNotEmpty()) { "文档为空或版本不支持" }
        document.validateExtensions()
        document.blocks.uniqueIds(Block::id)
        for (block in document.blocks) {
            block.sourceHash?.let {
                require(byHash[it]?.mime == INK_MIME) { "笔迹引用无效" }
                referenced.add(it)
            }
            block.hash?.let {
                val mime = byHash[it]?.mime
                require(when (block.kind) {
                    Kind.INK -> mime == "image/png"
                    Kind.IMAGE -> mime?.startsWith("image/") == true
                    Kind.VOICE -> mime == VOICE_MIME
                    else -> false
                }) { "附件类型与内容不符" }
            }
            require(block.kind == Kind.CHECK || !block.checked) { "仅清单可以勾选" }
            val text = block.text
            block.hash?.let {
                require(text.isEmpty() && block.marks.isEmpty()) { "附件块包含无效文字" }
                referenced.add(it)
            }
            val boundary = { i: Int -> i == text.length || !text[i].isLowSurrogate() }
            for (mark in block.marks) {
                require(mark.start >= 0 && mark.end > mark.start && mark.end <= text.length &&
                    boundary(mark.start) && boundary(mark.end)) { "富文本范围无效" }
            }
        }
    }
    for (note in notes) {
        require(note.folderId == null || note.folderId in foldersById) { "文件夹缺失" }
        validateTags(note.tags)
        require(note.openedAt >= 0) { "使用时间无效" }
        require(note.color in 0..5) { "颜色无效" }
        require(note.createdAt >= 0 && note.updatedAt >= 0 &&
            (note.deletedAt ?: 0) >= 0 && (note.reminderAt ?: 0) >= 0) { "笔记时间无效" }
        checkContent(note.title, note.document)
    }
    for (revision in history) {
        require(revision.noteId in ids && revision.savedAt >= 0) { "历史版本关联无效" }
        checkContent(revision.title, revision.document)
    }
    require(hashes == referenced) { "附件索引与文档引用不一致" }
}

internal fun ByteArray.validateStructure() {
    var inText = false
    var escaped = false
    var depth = 0
    var count = 0
    for (byte in this) {
        val char = byte.toInt().toChar()
        if (escaped) {
            escaped = false
        } else if (char == '"') {
            inText = !inText
        } else if (inText) {
            escaped = char == '\\'
        } else {
            if (char == '{') require(++count <= MAX_OBJECTS) { "备份结构过大" }
            if (char == '{' || char == '[') require(++depth <= 16) { "备份嵌套过深" }
            if (char == '}' || char == ']') require(--depth >= 0) { "备份结构损坏" }
        }
    }
    require(!inText && depth == 0) { "备份数据截断" }
}
