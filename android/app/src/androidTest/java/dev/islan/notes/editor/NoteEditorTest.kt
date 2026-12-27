package dev.islan.notes.editor

import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.style.StyleSpan
import android.widget.EditText
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.islan.notes.MainActivity
import dev.islan.notes.core.Block
import dev.islan.notes.core.Document
import dev.islan.notes.core.Kind
import dev.islan.notes.core.Mark
import dev.islan.notes.core.Note
import dev.islan.notes.core.Style
import dev.islan.notes.core.editor.EditHistory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class NoteEditorTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val note = mutableStateOf(Note())
    private val hash = "b".repeat(64)

    private fun mount(image: File? = null) {
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme {
                    NoteEditor(note.value, { note.value = it }, { requireNotNull(image) }, { it(hash) })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun input(tag: String, edit: EditText.() -> Unit) {
        rule.runOnIdle {
            val field = rule.activity.window.decorView.findViewWithTag<EditText>(tag)
            assertNotNull(tag, field)
            field.requestFocus()
            field.edit()
        }
        rule.waitForIdle()
    }

    private fun click(name: String) {
        val button = rule.onNodeWithContentDescription(name).performScrollTo()
        var bounds = button.fetchSemanticsNode().boundsInWindow
        var since = android.os.SystemClock.uptimeMillis()
        rule.waitUntil(5000) {
            val current = button.fetchSemanticsNode().boundsInWindow
            if (current != bounds) {
                bounds = current
                since = android.os.SystemClock.uptimeMillis()
            }
            !current.isEmpty && android.os.SystemClock.uptimeMillis() - since >= 250
        }
        button.performClick()
        rule.waitForIdle()
    }

    @Test fun typeFormatChecklistUndoAndRedo() {
        mount()
        input("editor-title") { setText("清晨") }
        input("editor-block-0") {
            setText("东边的海")
            setSelection(1, 3)
        }
        click("加粗")
        assertEquals("清晨", note.value.title)
        assertEquals(listOf(Mark(Style.BOLD, 1, 3)), note.value.document.blocks.first().marks)
        input("editor-block-0") {
            assertTrue(text.getSpans(1, 3, StyleSpan::class.java).any { it.style == Typeface.BOLD })
        }
        click("清单")
        input("editor-block-1") { setText("带水") }
        click("勾选清单项")
        assertTrue(note.value.document.blocks[1].checked)
        rule.runOnIdle { note.value = note.value.copy(color = 4) }
        click("撤销")
        assertFalse(note.value.document.blocks[1].checked)
        assertEquals(4, note.value.color)
        click("重做")
        assertTrue(note.value.document.blocks[1].checked)
        assertEquals("带水", note.value.document.blocks[1].text)
    }

    @Test fun insertImageThenUndoAndRedoWithPrivateFile() {
        val image = File.createTempFile("sample", ".png", rule.activity.cacheDir)
        try {
            image.outputStream().use {
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            mount(image)
            input("editor-block-0") { setText("图前") }
            click("图片")
            val blocks = note.value.document.blocks
            assertEquals("图前", blocks.first().text)
            assertEquals(hash, blocks.single { it.kind == Kind.IMAGE }.hash)
            click("撤销")
            assertEquals(1, note.value.document.blocks.size)
            click("重做")
            assertEquals(blocks, note.value.document.blocks)
        } finally {
            image.delete()
        }
    }

    @Test fun delayedImageAfterUnlockReachesRecreatedEditor() {
        val showing = mutableStateOf(true)
        val undo = EditHistory(note.value)
        var completed: ((String) -> Unit)? = null
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme {
                    if (showing.value) {
                        NoteEditor(note.value, { note.value = it },
                            { File(rule.activity.cacheDir, "not-yet-rendered.png") }, { completed = it },
                            currentNote = { note.value }, undoHistory = undo)
                    }
                }
            }
        }
        input("editor-block-0") { setText("锁定前") }
        click("图片")
        rule.runOnIdle { showing.value = false }
        rule.runOnIdle {
            note.value = note.value.copy(color = 3)
            showing.value = true
        }
        rule.runOnIdle { requireNotNull(completed).invoke(hash) }
        rule.waitForIdle()
        assertEquals(hash, note.value.document.blocks.firstOrNull { it.kind == Kind.IMAGE }?.hash)
        input("editor-block-2") { setText("解锁后") }
        assertEquals("锁定前", note.value.document.blocks.first().text)
        assertEquals("解锁后", note.value.document.blocks.last().text)
        assertEquals(hash, note.value.document.blocks[1].hash)
        assertEquals(3, note.value.color)
        click("撤销")
        click("撤销")
        assertEquals("锁定前", note.value.document.blocks.single().text)
        click("撤销")
        assertEquals("", note.value.document.blocks.single().text)
        assertEquals(3, note.value.color)
    }

    @Test fun replacingStyledRunAndSplittingChecklistPreserveFormat() {
        mount()
        input("editor-block-0") { setText("海岸"); setSelection(0, 2) }
        click("加粗")
        input("editor-block-0") { setText("湖岸") }
        input("editor-block-0") {
            assertTrue(text.getSpans(0, 2, StyleSpan::class.java).any { it.style == Typeface.BOLD })
        }
        click("清单")
        input("editor-block-1") { setText("去骑车"); setSelection(1) }
        input("editor-block-1") { onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT) }
        assertEquals(listOf("湖岸", "去", "骑车"), note.value.document.blocks.map { it.text })
    }

    @Test fun longMultilinePasteKeepsTheFinalLineEditable() {
        mount()
        val text = "一行内容🌊\n".repeat(6000) + "末尾"
        input("editor-block-0") {
            setText(text)
            setSelection(text.length)
        }
        input("editor-block-0") { append("。") }
        assertEquals(text + "。", note.value.document.blocks.first().text)
    }

    @Test fun tallImageKeepsFollowingParagraphVisibleAndFocused() = portrait(false)

    @Test fun reopeningAndTappingAfterPortraitKeepsKeyboardTarget() = portrait(true)

    private fun portrait(reopen: Boolean) {
        val image = File.createTempFile("portrait", ".png", rule.activity.cacheDir)
        try {
            image.outputStream().use {
                Bitmap.createBitmap(460, 1100, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (reopen) {
                note.value = Note(document = Document(blocks = listOf(Block(), Block(kind = Kind.IMAGE, hash = hash), Block())))
            }
            rule.runOnUiThread {
                rule.activity.setContent {
                    MaterialTheme {
                        NoteEditor(note.value, { note.value = it }, { image }, { it(hash) }, Modifier.padding(top = 108.dp))
                    }
                }
            }
            if (reopen) {
                rule.waitForIdle()
                input("editor-block-2") {
                    context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(this, 0)
                }
            } else click("图片")
            android.os.SystemClock.sleep(1400)
            rule.waitForIdle()
            rule.runOnIdle {
                val next = rule.activity.window.decorView.findViewWithTag<EditText>("editor-block-2")
                assertNotNull("图片加载后应保留光标所在段落", next)
                assertTrue(next.isFocused)
                assertTrue(next.getGlobalVisibleRect(android.graphics.Rect()))
                next.append("图后继续")
            }
            assertEquals("图后继续", note.value.document.blocks.last().text)
        } finally {
            image.delete()
        }
    }
}
