package dev.islan.notes

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import dev.islan.notes.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ManagementTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(rule.activity)[Notebook::class.java]
    private val store get() = (rule.activity.application as NotesApp).store

    private fun visible(text: String) {
        rule.waitUntil(6000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(name: String) {
        rule.onNodeWithContentDescription(name).performClick()
    }

    @Test fun relockHidesContentAndDefersDeepLinkUntilAuthentication() {
        val note = Note(title = "受保护的合成数据")
        runBlocking { store.save(note, false) }
        try {
            visible(note.title)
            rule.runOnIdle { vm.lockEnabled = true }
            rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            visible("小鱼笔记已锁定")
            rule.runOnIdle { vm.entry = Entry(note.id, false) }
            rule.onNodeWithText(note.title).assertDoesNotExist()
            rule.runOnIdle {
                assertNull(vm.editor)
                assertNotNull(vm.entry)
                vm.lockEnabled = false
                vm.locked = false
            }
            rule.waitUntil(5000) { rule.runOnUiThread { vm.editor?.draft?.id == note.id } }
        } finally {
            runBlocking { store.batch(setOf(note.id), Change.Trash); store.purge(setOf(note.id)) }
        }
    }

    @Test fun pinColorFolderArchiveAndRestoreInUi() {
        val title = "海岸" + newId().take(6)
        val note = Note(title = title)
        val folder = Folder(name = "步行" + newId().take(6))
        runBlocking {
            store.save(note, false)
            store.putFolder(folder)
        }
        try {
            visible(title)
            rule.onNodeWithText(title).performClick()
            rule.waitUntil(6000) { rule.onAllNodesWithContentDescription("笔记选项").fetchSemanticsNodes().size == 1 }
            tap("笔记选项")
            rule.onNodeWithText("置顶").performClick()
            tap("笔记选项")
            rule.onNodeWithText("纸张颜色").performClick()
            tap("杏桃")
            tap("笔记选项")
            rule.onNodeWithText("移动到文件夹").performClick()
            rule.onNodeWithText(folder.name).performClick()
            tap("笔记选项")
            rule.onNodeWithText("归档").performClick()
            rule.waitUntil(5000) { rule.runOnUiThread { vm.editor == null } }
            val result = runBlocking { requireNotNull(store.get(note.id)) }
            assertEquals(folder.id, result.folderId)
            assertEquals(1, result.color)
            assertTrue(result.pinned && result.archived)
            tap("文件夹与分类")
            rule.onNodeWithText("归档").performClick()
            visible(title)
            rule.onNodeWithText(title).performTouchInput { longClick() }
            tap("移入回收站")
            rule.onNodeWithText("确认移入").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
            tap("文件夹与分类")
            rule.onNodeWithText("回收站").performClick()
            visible(title)
            rule.onNodeWithText(title).performClick()
            rule.onNodeWithText("恢复").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty() }
            assertNull(runBlocking { requireNotNull(store.get(note.id)).deletedAt })
        } finally {
            runBlocking {
                store.batch(setOf(note.id), Change.Trash)
                store.purge(setOf(note.id))
                store.dropFolder(folder.id)
            }
        }
    }
}
