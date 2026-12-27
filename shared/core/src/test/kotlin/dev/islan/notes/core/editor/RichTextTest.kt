package dev.islan.notes.core.editor

import dev.islan.notes.core.Block
import dev.islan.notes.core.Mark
import dev.islan.notes.core.Style.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RichTextTest {
    private val text = Block(text = "我想去海边")
    private val bold = Mark(BOLD, 1, 4)

    @Test fun toggleFillsGapsAndRemovesOnlyCoveredPart() {
        val first = text.toggleStyle(BOLD, 1, 4).toggleStyle(ITALIC, 0, 5)
        assertEquals(listOf(bold, Mark(ITALIC, 0, 5)), first.marks)
        val cut = first.toggleStyle(BOLD, 2, 3)
        assertEquals(listOf(Mark(BOLD, 1, 2), Mark(BOLD, 3, 4), Mark(ITALIC, 0, 5)), cut.marks)
        assertEquals(first, cut.toggleStyle(BOLD, 1, 4))
        assertEquals(text, first.toggleStyle(BOLD, 1, 4).toggleStyle(ITALIC, 0, 5))
    }

    @Test fun caretAndSelectionReportAllActiveStyles() {
        val styled = text.copy(marks = listOf(bold, Mark(ITALIC, 0, 3)))
        assertEquals(setOf(BOLD, ITALIC), styled.activeStyles(2, 2))
        assertEquals(setOf(BOLD), styled.activeStyles(1, 4))
        assertEquals(setOf(ITALIC), styled.activeStyles(0, 1))
        assertEquals(emptySet(), styled.activeStyles(0, 5))
    }

    @Test fun insertionAtCaretKeepsFormattingOrOverridesStyle() {
        val source = text.copy(marks = listOf(bold))
        val extended = source.replaceText(4, 4, "上")
        assertEquals(source.copy(text = "我想去海上边", marks = listOf(Mark(BOLD, 1, 5))), extended)
        val custom = source.replaceText(2, 2, "🌊", setOf(UNDERLINE))
        assertEquals("我想🌊去海边", custom.text)
        assertEquals(listOf(Mark(BOLD, 1, 2), Mark(BOLD, 4, 6), Mark(UNDERLINE, 2, 4)), custom.marks)
        assertEquals(source, custom.replaceText(2, 4, ""))
    }

    @Test fun replacementAndDeleteMaintainBothSides() {
        val styled = text.copy(marks = listOf(bold, Mark(UNDERLINE, 3, 5)))
        assertEquals(listOf(Mark(BOLD, 1, 3), Mark(UNDERLINE, 3, 4)),
            styled.replaceText(2, 4, "看").marks)
        assertEquals(listOf(Mark(BOLD, 0, 2), Mark(UNDERLINE, 1, 3)),
            styled.replaceText(0, 2, "").marks)
        assertEquals(emptyList(), styled.replaceText(0, 5, "").marks)
    }

    @Test fun rejectsSurrogateSplitsAndInvalidRanges() {
        val source = Block(text = "🌊岸")
        assertFailsWith<IllegalArgumentException> { source.toggleStyle(ITALIC, 1, 3) }
        assertFailsWith<IllegalArgumentException> { source.replaceText(1, 2, "") }
        assertFailsWith<IllegalArgumentException> { source.replaceText(0, 0, "\uD83C") }
        assertFailsWith<IllegalArgumentException> { source.toggleStyle(BOLD, 3, 4) }
        assertEquals(source, source.toggleStyle(BOLD, 2, 2))
    }

    @Test fun repeatedMixedInputNeverCutsAnEmojiOrLosesText() {
        val random = kotlin.random.Random(7219)
        var block = Block(text = "旅行🌊好")
        repeat(1000) {
            val boundaries = (0..block.text.length).filter { block.text.isTextBoundary(it) }
            val start = boundaries.random(random)
            val end = boundaries.filter { it >= start }.random(random)
            val inserted = listOf("晚", "🍂", "鸟🌊", "", "ab").random(random)
            val expected = block.text.replaceRange(start, end, inserted)
            val styled = block.toggleStyle(dev.islan.notes.core.Style.entries.random(random), start, end)
            block = styled.replaceText(start, end, inserted)
            assertEquals(expected, block.text)
            for (mark in block.marks) {
                kotlin.test.assertTrue(mark.start < mark.end)
                kotlin.test.assertTrue(block.text.isTextBoundary(mark.start))
                kotlin.test.assertTrue(block.text.isTextBoundary(mark.end))
            }
        }
    }
}
