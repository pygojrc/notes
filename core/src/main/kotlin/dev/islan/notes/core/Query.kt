package dev.islan.notes.core

enum class Shelf { ACTIVE, ARCHIVED, TRASH }
enum class Order { UPDATED, CREATED, TITLE }
data class Query(
    val shelf: Shelf = Shelf.ACTIVE,
    val folderId: String? = null,
    val search: String = "",
    val order: Order = Order.UPDATED
)
