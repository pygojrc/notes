package dev.islan.notes

import android.widget.EditText
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.islan.notes.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class JourneyTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val title = "漫游" + newId().take(8)
    private val store get() = (rule.activity.application as NotesApp).store

    private fun input(tag: String, value: String) {
        rule.waitUntil(5000) {
            rule.runOnUiThread { rule.activity.window.decorView.findViewWithTag<EditText>(tag) != null }
        }
        rule.runOnIdle {
            rule.activity.window.decorView.findViewWithTag<EditText>(tag).setText(value)
        }
    }

    private fun waitText(value: String) {
        rule.waitUntil(6000) { rule.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun createSearchReopenAndRecover() {
        rule.onNodeWithContentDescription("新建笔记").performClick()
        input("editor-title", title)
        input("editor-block-0", "一路海风向南，沿途看见白鹭。")
        waitText("已保存")
        rule.onNodeWithContentDescription("返回").performClick()
        waitText(title)
        rule.onNodeWithTag("search").performTextInput("风向南")
        waitText(title)
        rule.onNodeWithText(title).performClick()
        input("editor-block-0", "一路海风向南，已抵达。")
        waitText("已保存")
        rule.onNodeWithContentDescription("历史版本").performClick()
        waitText("恢复此版本")
        rule.onNodeWithText("恢复此版本").performClick()
        waitText("确认恢复")
        rule.onNodeWithText("确认恢复").performClick()
        waitText("已保存")
        rule.onNodeWithContentDescription("返回").performClick()
        waitText(title)
        rule.activityRule.scenario.recreate()
        waitText(title)
        rule.onNodeWithText(title).performTouchInput { longClick() }
        rule.onNodeWithContentDescription("移入回收站").performClick()
        waitText("确认移入")
        rule.onNodeWithText("确认移入").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
        val snapshot = runBlocking { store.snapshot() }
        val note = snapshot.notes.single { it.title == title }
        assertNotNull(note.deletedAt)
        assertEquals("一路海风向南，沿途看见白鹭。", note.document.plainText())
        assertEquals(2, snapshot.history.count { it.noteId == note.id })
        runBlocking { store.purge(setOf(note.id)) }
    }

    @Test fun settingsOfferOfflineControls() {
        rule.onNodeWithContentDescription("设置").performClick()
        waitText("完整备份")
        for (name in listOf("完整备份", "恢复备份", "导出 Markdown", "应用锁", "外观")) {
            rule.onNodeWithText(name).assertExists()
        }
    }
}
