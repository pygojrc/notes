package dev.islan.notes.core

enum class Shelf { ACTIVE, ARCHIVED, TRASH }
enum class Order { UPDATED, CREATED, TITLE, RECENT }
enum class ContentFilter(val label: String, val bit: Int) {
    ALL("全部类型", 0), TEXT("文字", 32), TASK("清单", 1), IMAGE("图片", 2), INK("涂鸦", 4), VOICE("录音", 8), MIND("思维笔记",16)
}
data class Query(
    val shelf: Shelf = Shelf.ACTIVE,
    val folderId: String? = null,
    val search: String = "",
    val order: Order = Order.UPDATED,
    val tag: String? = null,
    val favorite: Boolean = false,
    val unfiled: Boolean = false,
    val type: ContentFilter = ContentFilter.ALL
)
