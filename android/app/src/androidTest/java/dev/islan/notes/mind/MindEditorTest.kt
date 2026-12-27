package dev.islan.notes.mind

import android.graphics.BitmapFactory
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.islan.notes.Appearance
import dev.islan.notes.XiaoyuTheme
import dev.islan.notes.MainActivity
import dev.islan.notes.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MindEditorTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val root = Block(kind = Kind.MIND, text = "计划")
    private val child = Block(kind = Kind.MIND, text = "书单", parentId = root.id)
    private val note = mutableStateOf(Note(document = Document(blocks = listOf(root, child))))
    @Volatile private var exported: Pair<String, ByteArray>? = null

    private fun mount() {
        rule.runOnUiThread {
            rule.activity.setContent {
                XiaoyuTheme(Appearance.LIGHT) {
                    MindEditor(note.value, { note.value = it }, { mime, data -> exported = mime to data },
                        Modifier.fillMaxSize().safeDrawingPadding())
                }
            }
        }
        rule.waitForIdle()
    }

    private fun tag(key: String) = rule.onNodeWithTag(key, useUnmergedTree = true)
    private fun tap(label: String) { rule.onNodeWithText(label).performClick() }
    private fun action(label: String) { rule.onNodeWithText(label).performScrollTo().performClick() }
    private fun input(id: String, text: String) {
        tag("mind-input-$id").performTextReplacement(text)
        rule.waitForIdle()
    }

    @Test fun graphAndOutlineEditSameDocumentAndDeleteOnlyAfterConfirmation() {
        mount()
        tag("mind-title").performTextReplacement("周末")
        tag("mind-node-${root.id}").performClick()
        input(root.id, "旅行")
        action("子级")
        val added = rule.runOnIdle { note.value.document.blocks.last() }
        assertEquals(root.id, added.parentId)
        input(added.id, "去海边")
        tap("大纲")
        input(added.id, "看日落")
        action("缩进")
        rule.runOnIdle { assertEquals(child.id, note.value.document.blocks.last().parentId) }
        action("减少缩进")
        action("上移")
        rule.runOnIdle {
            assertEquals("周末", note.value.title)
            assertEquals(listOf("旅行", "看日落", "书单"), note.value.document.blocks.map { it.text })
        }
        action("删除")
        tap("取消")
        rule.runOnIdle { assertEquals(3, note.value.document.blocks.size) }
        action("删除")
        tap("确认删除")
        rule.runOnIdle { assertEquals(listOf(root.id, child.id), note.value.document.blocks.map { it.id }) }
    }

    @Test fun collapseAndZoomPreserveAllExportedContent() {
        mount()
        rule.onNodeWithContentDescription("放大导图").performClick()
        rule.onNodeWithContentDescription("缩小导图").performClick()
        action("折叠")
        rule.runOnIdle { assertTrue(note.value.document.blocks.first().collapsed) }
        tap("大纲")
        tag("mind-input-${child.id}").assertDoesNotExist()
        tap("导出")
        tap("导出 Markdown")
        rule.waitUntil(10000) { exported?.first == "text/markdown" }
        assertTrue(exported!!.second.decodeToString().contains("  - 书单"))
        tap("导出")
        tap("导出 PNG")
        rule.waitUntil(10000) { exported?.first == "image/png" }
        val bytes = exported!!.second
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertTrue(bitmap.width > 300 && bitmap.height > 100)
        bitmap.recycle()
    }

    @Test fun dragHandleMovesSiblingWithItsSubtree() {
        val detail = Block(kind = Kind.MIND, parentId = child.id, text = "小说")
        val second = Block(kind = Kind.MIND, parentId = root.id, text = "运动")
        note.value = note.value.copy(document = Document(blocks = listOf(root, child, detail, second)))
        mount()
        tap("大纲")
        val handle = tag("mind-drag-${second.id}")
        val start = handle.fetchSemanticsNode().boundsInRoot.center
        val end = tag("mind-drag-${child.id}").fetchSemanticsNode().boundsInRoot.center
        handle.performTouchInput { swipe(center, center + (end - start), 550) }
        rule.runOnIdle {
            assertEquals(listOf(root.id, second.id, child.id, detail.id), note.value.document.blocks.map { it.id })
        }
    }

    @Test fun longPressMapBranchToReorderThenPanAndUndo() {
        val detail = Block(kind = Kind.MIND, parentId = child.id, text = "麦田")
        val second = Block(kind = Kind.MIND, parentId = root.id, text = "运动")
        val before = listOf(root, child, detail, second)
        note.value = note.value.copy(document = Document(blocks = before))
        mount()
        val source = tag("mind-node-${second.id}")
        val start = source.fetchSemanticsNode().boundsInRoot.center
        val end = tag("mind-node-${child.id}").fetchSemanticsNode().boundsInRoot.center
        source.performTouchInput {
            down(center)
            advanceEventTime(780)
            for (step in 1..12) moveTo(center + (end - start) * (step / 12f), 24L)
            up()
        }
        rule.runOnIdle { assertEquals(listOf(root, second, child, detail), note.value.document.blocks) }
        action("撤销")
        rule.runOnIdle { assertEquals(before, note.value.document.blocks) }
        val initialX = tag("mind-node-${root.id}").fetchSemanticsNode().boundsInRoot.center.x
        tag("mind-map").performTouchInput {
            swipe(Offset(width * .2f, height * .1f), Offset(width * .45f, height * .1f), 320)
        }
        rule.waitForIdle()
        val movedX = tag("mind-node-${root.id}").fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(movedX > initialX + 20f)
    }
}
