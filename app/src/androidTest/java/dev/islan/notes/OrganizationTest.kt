package dev.islan.notes

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import dev.islan.notes.core.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class OrganizationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(rule.activity)[Notebook::class.java]
    private val store get() = (rule.activity.application as NotesApp).store

    private fun tap(label: String) = rule.onNodeWithContentDescription(label).performClick()
    private fun press(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()
    private fun await(condition: () -> Boolean) = rule.waitUntil(6500) { rule.runOnUiThread { condition() } }

    @Test fun smartFiltersFavoriteTagAndRecent() {
        val note = Note(title = "清风" + newId().take(4))
        runBlocking { store.save(note,false) }
        try {
            await { vm.rows.value.any { it.id == note.id } }
            rule.onNodeWithText(note.title).performClick()
            tap("笔记选项")
            press("收藏")
            tap("笔记选项")
            press("编辑标签")
            rule.onNodeWithTag("label-input").performTextInput("小岛，旅行")
            press("保存标签")
            tap("返回")
            await { vm.editor == null }
            val loaded = runBlocking { requireNotNull(store.get(note.id)) }
            assertTrue(loaded.favorite && loaded.openedAt > 0)
            assertEquals(listOf("小岛","旅行"),loaded.tags)
            tap("筛选笔记")
            press("仅收藏")
            await { vm.query.favorite }
            tap("筛选笔记")
            press("未分类")
            await { vm.query.unfiled && vm.query.favorite }
            tap("筛选笔记")
            press("#小岛")
            await { vm.query.tag == "小岛" }
            tap("排序")
            press("最近使用")
            await { vm.query.order == Order.RECENT }
            rule.onNodeWithText(note.title).assertExists()
        } finally {
            rule.runOnUiThread { vm.filter(Query()) }
            runBlocking { store.batch(setOf(note.id),Change.Trash); store.purge(setOf(note.id)) }
        }
    }

    @Test fun addSubfolderAndMoveMultipleNotes() {
        val parent = Folder(name = "行程" + newId().take(4))
        val nested = "周末" + newId().take(4)
        val notes = listOf(Note(title = newId().take(7)), Note(title = newId().take(7)))
        val ids = notes.mapTo(hashSetOf()) { it.id }
        runBlocking { store.putFolder(parent); notes.forEach { store.save(it,false) } }
        try {
            await { vm.folders.value.contains(parent) }
            tap("文件夹与分类")
            tap("新建子文件夹" + parent.name)
            rule.onNodeWithTag("folder-name").performTextInput(nested)
            rule.onNodeWithText("保存").performClick()
            await { vm.folders.value.any { it.name == nested } }
            val child = vm.folders.value.single { it.name == nested }
            assertEquals(parent.id,child.parentId)
            rule.runOnIdle { vm.sheet = null }
            rule.onNodeWithText(notes[0].title).performTouchInput { longClick() }
            rule.onNodeWithText(notes[1].title).performClick()
            tap("移动")
            press(nested)
            await { vm.selection.isEmpty() && !vm.busy }
            runBlocking { ids.forEach { assertEquals(child.id,store.get(it)?.folderId) } }
        } finally {
            val children = vm.folders.value.filter { it.parentId == parent.id }
            runBlocking {
                store.batch(ids,Change.Trash)
                store.purge(ids)
                children.forEach { store.dropFolder(it.id) }
                store.dropFolder(parent.id)
            }
        }
    }
}
