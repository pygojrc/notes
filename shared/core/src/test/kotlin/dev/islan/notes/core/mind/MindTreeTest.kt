package dev.islan.notes.core.mind

import dev.islan.notes.core.*
import kotlin.test.*

class MindTreeTest {
    private val root = Block(kind = Kind.MIND, text = "旅程")
    private fun branch(text: String, parent: Block = root) =
        Block(kind = Kind.MIND, parentId = parent.id, text = text)
    private val a = branch("路线")
    private val a1 = branch("沿江", a)
    private val a11 = branch("码头", a1)
    private val a2 = branch("穿林", a)
    private val b = branch("行李")
    private val b1 = branch("帽子", b)
    private val c = branch("预算")
    private val original = listOf(root, a, a1, a11, a2, b, b1, c)
    private val doc = Document(blocks = original)
    private val tree get() = MindTree(doc)
    private val note = Note(title = "旅行准备", document = doc, favorite = true)

    @Test fun indexesSubtreesAndFoldingOnlyHidesDescendants() {
        val folded = tree.toggle(a.id)
        assertEquals(original.map { it.id }, folded.document.blocks.map { it.id })
        assertEquals(listOf(root.id, a.id, b.id, b1.id, c.id), MindTree(folded.document).visible.map { it.id })
        assertEquals(3, tree.level(a1.id))
        assertEquals(3, tree.descendantCount(a.id))
        assertEquals(listOf(a, b, c), tree.siblings(c.id))
        assertEquals(doc, MindTree(folded.document).toggle(a.id).document)
    }

    @Test fun insertionUsesPreorderAndRevealsNewChildren() {
        val parent = MindTree(tree.toggle(a.id).document)
        val result = parent.addChild(a.id)
        val added = result.document.blocks[5]
        assertEquals(result.selected, added.id)
        assertEquals(a.id, added.parentId)
        assertEquals(Kind.MIND, added.kind)
        assertFalse(result.document.blocks[1].collapsed)
        assertEquals(original, result.document.blocks.minus(added))
        val sibling = tree.addSibling(a1.id)
        assertEquals(sibling.selected, sibling.document.blocks[4].id)
        assertEquals(a.id, sibling.document.blocks[4].parentId)
    }

    @Test fun editUpdatesOnlyTargetAndMaintainsIndependentTitle() {
        val edit = tree.edit(root.id, "海岛🌴")
        assertEquals("海岛🌴", edit.document.blocks.first().text)
        assertEquals(original.drop(1), edit.document.blocks.drop(1))
        assertEquals("旅行准备", note.copy(document = edit.document).title)
        assertTrue(note.copy(document = edit.document).favorite)
        assertEquals(4000, tree.edit(a.id, "🌴".repeat(2000)).document.blocks[1].text.length)
        assertFailsWith<IllegalArgumentException> { tree.edit(a.id, "🌴".repeat(2000) + "x") }
        assertFailsWith<IllegalArgumentException> { tree.edit(a.id, "x\ud800") }
    }

    @Test fun removesWholeBranchAndSelectsExistingParent() {
        val removed = tree.remove(a1.id)
        assertEquals(a.id, removed.selected)
        assertEquals(listOf(root, a, a2, b, b1, c), removed.document.blocks)
        assertEquals(listOf(root, a, a1, a11, a2, c), tree.remove(b.id).document.blocks)
    }

    @Test fun dragAcrossSeveralSiblingsKeepsSubtreesTogether() {
        val moved = tree.place(a.id, c.id)
        assertEquals(listOf(root, b, b1, c, a, a1, a11, a2), moved.document.blocks)
        assertEquals(doc, MindTree(moved.document).place(a.id, b.id).document)
        assertEquals(listOf(root, a, a2, a1, a11, b, b1, c), tree.move(a2.id, -1).document.blocks)
        assertEquals(listOf(root, a, a1, a11, a2, c, b, b1), tree.move(b.id, 1).document.blocks)
        assertEquals(doc, tree.place(a.id, a.id).document)
    }

    @Test fun indentUnderPreviousAndOutdentAfterParentPreserveDescendants() {
        val folded = MindTree(tree.toggle(a.id).document)
        val nested = folded.indent(b.id)
        assertEquals(original.map { it.id }, nested.document.blocks.map { it.id })
        assertFalse(nested.document.blocks[1].collapsed)
        assertEquals(a.id, nested.document.blocks[5].parentId)
        assertEquals(doc, MindTree(nested.document).outdent(b.id).document)
        assertEquals(
            listOf(root, a, a2, a1.copy(parentId = root.id), a11, b, b1, c),
            tree.outdent(a1.id).document.blocks
        )
    }

    @Test fun refusesRootEditsThatWouldDestroyTreeOrInvalidTargets() {
        assertFailsWith<IllegalArgumentException> { tree.remove(root.id) }
        assertFailsWith<IllegalArgumentException> { tree.addSibling(root.id) }
        assertFailsWith<IllegalArgumentException> { tree.outdent(a.id) }
        assertFailsWith<IllegalArgumentException> { tree.indent(a.id) }
        assertFailsWith<IllegalArgumentException> { tree.move(c.id, 1) }
        assertFailsWith<IllegalArgumentException> { tree.place(b.id, a1.id) }
        assertFailsWith<IllegalArgumentException> { tree.edit("missing", "未找到") }
        assertFailsWith<IllegalArgumentException> { MindTree(Document()) }
        assertEquals(original, doc.blocks)
    }

    @Test fun rejectsNodeAndDepthOverflowWithoutMutatingOriginal() {
        val blocks = mutableListOf(root)
        repeat(15) { blocks.add(branch("第${it + 2}层", blocks.last())) }
        val deep = MindTree(Document(blocks = blocks))
        assertFailsWith<IllegalArgumentException> { deep.addChild(blocks.last().id) }
        val prev = branch("之前")
        val expanded = MindTree(Document(blocks = listOf(root, prev) + blocks.drop(1)))
        assertFailsWith<IllegalArgumentException> { expanded.indent(blocks[1].id) }
        val many = MindTree(Document(blocks = listOf(root) + List(511) { branch(it.toString()) }))
        assertFailsWith<IllegalArgumentException> { many.addChild(root.id) }
        assertEquals(512, many.visible.size)
    }

    @Test fun layoutRunsToRightAndKeepsVariableHeightBoxesDisjoint() {
        val boxes = tree.layout { if (it == a1) 160f else 52f }
        assertEquals(original.size, boxes.size)
        val indexed = boxes.associateBy { it.block.id }
        for (node in boxes) {
            val parent = node.block.parentId?.let { indexed.getValue(it) } ?: continue
            assertTrue(node.depth > parent.depth)
            assertTrue(node.top >= 0f)
        }
        boxes.groupBy { it.depth }.values.forEach { level ->
            level.zipWithNext { left, right -> assertTrue(left.top + left.height < right.top) }
        }
        val folded = MindTree(tree.toggle(a.id).document)
        assertEquals(5, folded.layout { 52f }.size)
        assertEquals(8, folded.layout(showAll = true) { 52f }.size)
    }

    @Test fun markdownContainsTitleAndFoldedChildrenWithSafeLiteralText() {
        val folded = note.copy(document = tree.toggle(root.id).document)
        val md = mindMarkdown(folded)
        assertContains(md, "# 旅行准备")
        assertContains(md, "- 旅程\n  - 路线\n    - 沿江\n      - 码头")
        assertContains(md, "  - 行李\n    - 帽子\n  - 预算")
        val escaped = mindMarkdown(note.copy(document = tree.edit(a.id, "<a>\n![pic](http://invalid)").document))
        assertFalse("<a>" in escaped)
        assertFalse("![pic](" in escaped)
    }

    @Test fun fullTreeReorderingAndLayoutKeepAll512Identities() {
        val blocks = mutableListOf(root)
        repeat(73) { i ->
            val parent = branch("分支 $i")
            blocks.add(parent)
            repeat(6) { j -> blocks.add(branch("节点 $i / $j", parent)) }
        }
        val full = Document(blocks = blocks)
        val tree = MindTree(full)
        val layout = tree.layout { 64f }
        assertEquals(512, layout.size)
        val moved = tree.place(blocks[1].id, blocks[505].id)
        assertEquals(blocks.subList(1, 8), moved.document.blocks.takeLast(7))
        val restored = MindTree(moved.document).place(blocks[1].id, blocks[8].id)
        assertEquals(full, restored.document)
        val folded = MindTree(tree.toggle(root.id).document)
        assertEquals(1, folded.layout { 64f }.size)
        val expanded = folded.layout(showAll = true) { 64f }
        assertTrue(expanded.first().block.collapsed)
        assertEquals(layout.first(), expanded.first().copy(block = root))
        assertEquals(layout.drop(1), expanded.drop(1))
    }
}
