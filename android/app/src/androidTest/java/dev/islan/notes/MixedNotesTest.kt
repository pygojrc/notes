package dev.islan.notes

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import dev.islan.notes.core.*
import dev.islan.notes.core.ink.decodeInk
import dev.islan.notes.core.voice.VoiceDraft
import dev.islan.notes.data.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MixedNotesTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(rule.activity)[Notebook::class.java]
    private val app get() = rule.activity.application as NotesApp
    private val db get() = app.store

    private fun await(block: () -> Boolean) = rule.waitUntil(10000) { rule.runOnUiThread { block() } }
    private fun tap(desc: String) = rule.onNodeWithContentDescription(desc).performClick()
    private fun waitFor(matcher: SemanticsMatcher) {
        rule.waitUntil(9000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun saveBlock() {
        waitFor(hasText("完成") and isEnabled())
        rule.onNodeWithText("完成").performClick()
        waitFor(hasContentDescription("笔记选项"))
        await { vm.editor?.pending == false }
    }
    private fun draw(y: Float) {
        waitFor(hasTestTag("ink-canvas"))
        rule.onNodeWithTag("ink-canvas").performTouchInput {
            swipe(Offset(width * .3f, height * y), Offset(width * .7f, height * y), 400)
        }
        saveBlock()
    }
    private fun purge(id: String) {
        runBlocking { if (db.get(id) != null) { db.batch(setOf(id), Change.Trash); db.purge(setOf(id)) } }
    }

    @Test fun phoneWidthShowsBothMediaAndBothHistoryButtons() {
        tap("新建笔记")
        waitFor(hasContentDescription("笔记选项"))
        listOf("涂鸦","录音").forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
        if (rule.activity.resources.configuration.screenWidthDp >= 400) {
            listOf("撤销","重做").forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
        } else {
            rule.onNodeWithContentDescription("重做").performScrollTo().assertIsDisplayed()
        }
        tap("返回")
    }

    @Test fun typedBodyCannotBeReplacedByMind() {
        tap("新建笔记")
        waitFor(hasContentDescription("笔记选项"))
        val id = rule.runOnIdle {
            rule.activity.window.decorView.findViewWithTag<android.widget.EditText>("editor-block-0").setText("保存输入的正文")
            vm.editor!!.draft.id
        }
        rule.onNodeWithText("创建思维笔记").assertDoesNotExist()
        tap("返回")
        await { vm.editor == null }
        assertEquals("保存输入的正文", runBlocking { db.get(id)!!.document.plainText() })
        purge(id)
    }

    @Test fun blankMindBackAndTitleSurviveSwitch() {
        tap("新建笔记")
        val id = rule.runOnIdle { vm.editor!!.draft.id }
        rule.onNodeWithText("创建思维笔记").performClick()
        tap("返回")
        await { vm.editor == null }
        assertNull(runBlocking { db.get(id) })
        tap("新建笔记")
        waitFor(hasContentDescription("笔记选项"))
        rule.runOnIdle { rule.activity.window.decorView.findViewWithTag<android.widget.EditText>("editor-title").setText("中文标题") }
        val before = rule.runOnIdle { vm.editor!!.draft }
        rule.onNodeWithText("创建思维笔记").performClick()
        rule.onNodeWithTag("mind-title", true).assertTextContains("中文标题")
        tap("返回")
        await { vm.editor == null }
        val saved = runBlocking { requireNotNull(db.get(before.id)) }
        assertTrue(saved.document.isMind)
        assertEquals(before.folderId, saved.folderId)
        assertEquals(before.tags, saved.tags)
        purge(saved.id)
    }

    @Test fun mindEntrySavesAndReopensBothViews() {
        rule.onNodeWithContentDescription("新建思维笔记").assertDoesNotExist()
        rule.onNodeWithText("写笔记").assertDoesNotExist()
        tap("新建笔记")
        rule.onNodeWithText("创建思维笔记").performClick()
        await { vm.editor != null }
        val note = requireNotNull(vm.editor).draft
        try {
            rule.onNodeWithTag("mind-title", true).performTextReplacement("潮汐" + note.id.take(6))
            rule.onNodeWithTag("mind-node-" + note.document.blocks.first().id, true).performClick()
            rule.onNodeWithTag("mind-input-" + note.document.blocks.first().id, true).performTextReplacement("小岛")
            rule.onNodeWithText("子级").performScrollTo().performClick()
            await { vm.editor!!.draft.document.blocks.size == 2 }
            val child = vm.editor!!.draft.document.blocks.last().id
            rule.onNodeWithText("大纲").performClick()
            rule.onNodeWithTag("mind-input-" + child, true).performTextReplacement("小船")
            tap("返回")
            await { vm.editor == null }
            val saved = runBlocking { requireNotNull(db.get(note.id)) }
            assertEquals("小岛\n小船", saved.document.plainText())
            rule.activityRule.scenario.recreate()
            waitFor(hasText(saved.title))
            rule.onNodeWithText(saved.title).performClick()
            waitFor(hasText("大纲"))
            rule.onNodeWithText("大纲").performClick()
            rule.onNodeWithTag("mind-input-" + child, true).assertTextContains("小船")
            tap("返回")
            await { vm.editor == null }
        } finally {
            purge(note.id)
        }
    }

    @Test fun inkAndTwoRecordingsSurviveEditHistoryArchiveAndTrash() {
        val bytes = ByteArrayOutputStream().apply {
            Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
        }.toByteArray()
        val hash = runBlocking { app.transfer.addImage(bytes.inputStream()) }
        val note = Note(title = "浪花" + newId().take(6), document = Document(blocks = listOf(
            Block(text = "海浪"), Block(kind = Kind.CHECK, text = "出发"), Block(kind = Kind.IMAGE, hash = hash)
        )))
        val draft = VoiceDraft(File(app.noBackupFilesDir, "voice-drafts"), note.id)
        val isolated = File(app.cacheDir, newId()).apply { mkdirs() }
        val name = "mix-" + newId() + ".db"
        runBlocking { db.save(note, false) }
        try {
            waitFor(hasText(note.title))
            rule.onNodeWithText(note.title).performClick()
            waitFor(hasContentDescription("笔记选项"))
            tap("涂鸦")
            draw(.4f)
            val first = runBlocking { db.get(note.id)!! }.document.blocks.single { it.kind == Kind.INK }
            tap("返回")
            await { vm.editor == null }
            rule.onNodeWithText(note.title).performClick()
            waitFor(hasContentDescription("编辑涂鸦"))
            tap("编辑涂鸦")
            draw(.7f)
            val second = runBlocking { db.get(note.id)!! }.document.blocks.single { it.kind == Kind.INK }
            assertEquals(first.id,second.id)
            assertNotEquals(first.hash,second.hash)
            assertEquals(2, decodeInk(app.transfer.image(second.sourceHash!!).readBytes()).strokes.size)
            for (n in 1..2) {
                draft.writer().use { it.append(ShortArray(16000 * n), 16000 * n) }
                tap("录音")
                waitFor(hasText("已暂停"))
                saveBlock()
            }
            tap("返回")
            await { vm.editor == null }
            runBlocking {
                val current = requireNotNull(db.get(note.id))
                val voices = current.document.blocks.filter { it.kind == Kind.VOICE }
                assertEquals(listOf(1000L,2000L),voices.map { it.durationMs }.sorted())
                assertTrue(current.document.blocks.map { it.kind }.containsAll(listOf(Kind.TEXT,Kind.CHECK,Kind.INK,Kind.IMAGE)))
                val zip = isolated.resolve("full.zip")
                app.transfer.export(zip)
                val md = isolated.resolve("export.zip")
                app.transfer.export(md,true)
                ZipFile(md).use { files ->
                    voices.forEach { assertNotNull(files.getEntry("audio/" + it.hash + ".wav")) }
                    assertNotNull(files.getEntry("images/" + second.hash + ".png"))
                }
                openStore(app,name).use { target ->
                    val output = Transfer(isolated,target)
                    zip.inputStream().use { output.prepare(it) }.use { output.restore(it) }
                    assertEquals(current,target.get(note.id))
                    target.batch(setOf(note.id),Change.Trash)
                    output.cleanUnused()
                    assertTrue(output.image(first.sourceHash!!).isFile)
                    assertTrue(voices.all { output.image(it.hash!!).isFile })
                    target.purge(setOf(note.id))
                    output.cleanUnused()
                    assertFalse(output.image(second.sourceHash!!).exists())
                    assertFalse(output.image(first.sourceHash!!).exists())
                }
            }
        } finally {
            draft.clear()
            purge(note.id)
            app.deleteDatabase(name)
            isolated.deleteRecursively()
        }
    }
}
