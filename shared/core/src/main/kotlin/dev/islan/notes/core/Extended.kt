package dev.islan.notes.core

const val INK_MIME = "application/vnd.islan.ink"
const val VOICE_MIME = "audio/wav"
val Kind.media get() = this == Kind.INK || this == Kind.VOICE || this == Kind.IMAGE
val Document.isMind get() = blocks.firstOrNull()?.kind == Kind.MIND
val Document.typeBits get() = blocks.fold(0) { mask,b -> mask or when(b.kind) {
    Kind.CHECK -> 1
    Kind.IMAGE -> 2
    Kind.INK -> 4
    Kind.VOICE -> 8
    Kind.MIND -> 16
    Kind.TEXT -> if (b.text.isNotBlank()) 32 else 0
} }.let { if (it == 0) 32 else it }

fun Document.validateTree() {
    require(blocks.size in 1..512 && blocks.first().parentId == null) { "思维笔记最多 512 个节点且需根节点" }
    val path = mutableListOf<String>()
    val ids = HashSet<String>()
    blocks.forEachIndexed { index, block ->
        require(block.kind == Kind.MIND && ids.add(block.id) && block.text.length <= 4000 && block.marks.isEmpty()) { "节点内容或标识无效" }
        if (index > 0) {
            require(block.parentId != null) { "只能有一个根节点" }
            while (path.isNotEmpty() && path.last() != block.parentId) path.removeAt(path.lastIndex)
            require(path.isNotEmpty()) { "父节点无效或节点排列错误" }
        }
        require(path.size < 16) { "思维笔记最多 16 层" }
        path.add(block.id)
    }
}

fun Document.validateExtensions() {
    if (isMind) validateTree()
    blocks.forEach { b ->
        require((b.kind == Kind.MIND) == isMind && (isMind || b.parentId == null && !b.collapsed)) { "节点类型不匹配" }
        require((b.hash != null) == b.kind.media && (b.sourceHash != null) == (b.kind == Kind.INK)) { "附件关联无效" }
        require(!b.kind.media || b.text.isEmpty() && b.marks.isEmpty()) { "附件块不可包含文字" }
        if (b.kind == Kind.VOICE) {
            require(b.durationMs in 1..524288 && b.peaks.size in 1..128 && b.peaks.all { it in 0..100 }) { "录音波形或时长无效" }
        } else require(b.durationMs == 0L && b.peaks.isEmpty()) { "录音字段无效" }
    }
}

fun validateTags(tags: List<String>) {
    require(tags.size <= 20 && tags.distinct().size == tags.size) { "标签重复或超过 20 个" }
    for (value in tags) {
        require(value.length in 1..32 && value == value.trim() && value.none { it.isISOControl() || it == '#' }) { "标签应为 1 到 32 个字符，不能含井号或控制字符" }
        value.encodeToByteArray(throwOnInvalidSequence = true)
    }
}

fun validateFolders(folders: List<Folder>) {
    val byId = folders.associateBy { it.id }
    require(byId.size == folders.size) { "文件夹重复" }
    for (folder in folders) {
        var current = folder
        var depth = 1
        while (current.parentId != null) {
            require(++depth <= 16) { "文件夹嵌套过深或循环" }
            current = requireNotNull(byId[current.parentId]) { "父文件夹不存在" }
        }
    }
}

val Snapshot.archiveVersion: Int get() {
    fun Document.extended() = blocks.any { it.kind == Kind.INK || it.kind == Kind.VOICE || it.kind == Kind.MIND }
    return if (folders.any { it.parentId != null } || history.any { it.document.extended() } ||
        notes.any { it.tags.isNotEmpty() || it.favorite || it.openedAt != 0L || it.document.extended() }) 2 else 1
}
