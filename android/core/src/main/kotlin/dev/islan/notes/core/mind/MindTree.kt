package dev.islan.notes.core.mind

import dev.islan.notes.core.*

data class TreeEdit(val document: Document, val selected: String)
data class MindBox(val block: Block, val depth: Int, val top: Float, val height: Float)

class MindTree(val document: Document) {
    private val blocks = document.blocks
    private val index = blocks.indices.associateBy { blocks[it].id }
    private val children = blocks.groupBy(Block::parentId)
    private val levels = IntArray(blocks.size)
    private val ends = IntArray(blocks.size) { blocks.size }
    val visible: List<Block>

    init {
        document.validateTree()
        val path = ArrayDeque<Int>()
        val shown = mutableListOf<Block>()
        var hiddenUntilLevel = Int.MAX_VALUE
        for ((i, block) in blocks.withIndex()) {
            while (path.isNotEmpty() && blocks[path.last()].id != block.parentId) ends[path.removeLast()] = i
            path.addLast(i)
            levels[i] = path.size
            if (path.size <= hiddenUntilLevel) {
                shown.add(block)
                hiddenUntilLevel = if (block.collapsed) path.size else Int.MAX_VALUE
            }
        }
        visible = shown
    }

    private fun position(id: String) = requireNotNull(index[id]) { "节点已不存在" }
    private fun node(id: String) = blocks[position(id)]
    private fun parent(id: String) = requireNotNull(node(id).parentId) { "根节点不能执行此操作" }
    private fun end(id: String) = ends[position(id)]
    fun level(id: String) = levels[position(id)]
    fun descendantCount(id: String) = end(id) - position(id) - 1
    fun siblings(id: String) = children.getValue(node(id).parentId)
    private fun range(id: String) = position(id) until end(id)

    private inline fun change(selected: String, apply: MutableList<Block>.() -> Unit): TreeEdit {
        val result = document.copy(blocks = blocks.toMutableList().apply(apply))
        result.validateTree()
        return TreeEdit(result, selected)
    }

    fun edit(id: String, text: String): TreeEdit {
        require(text.length <= 4000) { "每个节点最多 4000 个字符，请拆分成子级" }
        try {
            text.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (e: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException("字符不完整，请重新输入", e)
        }
        return change(id) { this[position(id)] = node(id).copy(text = text) }
    }

    fun toggle(id: String): TreeEdit {
        require(descendantCount(id) > 0) { "此节点还没有子级" }
        return change(id) { this[position(id)] = node(id).copy(collapsed = !node(id).collapsed) }
    }

    fun addChild(id: String): TreeEdit {
        val child = Block(kind = Kind.MIND, parentId = id)
        return change(child.id) {
            this[position(id)] = node(id).copy(collapsed = false)
            add(end(id), child)
        }
    }

    fun addSibling(id: String): TreeEdit {
        val sibling = Block(kind = Kind.MIND, parentId = parent(id))
        return change(sibling.id) { add(end(id), sibling) }
    }

    fun remove(id: String): TreeEdit = change(parent(id)) {
        subList(position(id), end(id)).clear()
    }

    fun move(id: String, delta: Int): TreeEdit {
        val group = siblings(id)
        val next = group.indexOf(node(id)) + delta
        require(next in group.indices) { "已经位于同级边界" }
        return place(id, group[next].id)
    }

    fun place(id: String, target: String): TreeEdit {
        require(parent(id) == parent(target)) { "请在同一级内拖动排序" }
        if (id == target) return TreeEdit(document, id)
        val destination = if (position(id) < position(target)) end(target) else position(target)
        return relocate(id, destination, parent(id))
    }

    private fun relocate(id: String, destination: Int, newParent: String): TreeEdit = change(id) {
        val branch = blocks.slice(range(id)).toMutableList()
        branch[0] = branch.first().copy(parentId = newParent)
        subList(position(id), end(id)).clear()
        addAll(if (destination > position(id)) destination - branch.size else destination, branch)
    }

    fun indent(id: String): TreeEdit {
        val group = siblings(id)
        val previous = requireNotNull(group.getOrNull(group.indexOf(node(id)) - 1)) { "此节点前面没有同级节点" }
        return change(id) {
            this[position(previous.id)] = previous.copy(collapsed = false)
            this[position(id)] = node(id).copy(parentId = previous.id)
        }
    }

    fun outdent(id: String): TreeEdit {
        val from = parent(id)
        return relocate(id, end(from), parent(from))
    }

    fun layout(showAll: Boolean = false, gap: Float = 18f, height: (Block) -> Float): List<MindBox> {
        require(gap >= 0f)
        val heights = FloatArray(blocks.size)
        val spans = FloatArray(blocks.size)
        fun branches(node: Block) = if (!showAll && node.collapsed) emptyList() else children[node.id].orEmpty()
        fun measure(node: Block): Float {
            val i = position(node.id)
            val size = height(node)
            require(size.isFinite() && size > 0f)
            heights[i] = size
            var total = 0f
            for (child in branches(node)) total += measure(child) + gap
            spans[i] = maxOf(size, total - gap)
            return spans[i]
        }
        val result = ArrayList<MindBox>(blocks.size)
        fun arrange(node: Block, top: Float) {
            val i = position(node.id)
            val center = top + spans[i] / 2
            result.add(MindBox(node, levels[i], center - heights[i] / 2, heights[i]))
            val group = branches(node)
            val total = group.fold(0f) { acc, child -> acc + spans[position(child.id)] + gap } - gap
            var y = center - total / 2
            for (child in group) {
                arrange(child, y)
                y += spans[position(child.id)] + gap
            }
        }
        measure(blocks.first())
        arrange(blocks.first(), 0f)
        return result
    }
}
