package dev.islan.notes.ink

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.islan.notes.MainActivity
import dev.islan.notes.core.ink.*
import dev.islan.notes.core.newId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException

class InkStudioTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val note = newId()
    private val visible = mutableStateOf(true)
    private val current = mutableStateOf(note)
    @Volatile private var result: Pair<ByteArray, ByteArray>? = null

    @After fun cleanup() {
        runBlocking {
            clearInkDrafts(rule.activity.applicationContext, note)
            if (current.value != note) clearInkDrafts(rule.activity.applicationContext, current.value)
        }
    }

    private fun mount(original: File? = null, failFirst: Boolean = false) {
        var reject = failFirst
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme {
                    Box(Modifier.safeDrawingPadding()) {
                        if (visible.value) {
                            InkStudio(current.value, original, { visible.value = false }) { source, png ->
                                if (reject) {
                                    reject = false
                                    throw IOException()
                                }
                                result = source to png
                                visible.value = false
                            }
                        }
                    }
                }
            }
        }
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        rule.waitUntil(8000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun brush(name: String) {
        waitFor(hasContentDescription(name) and isEnabled())
        rule.onNodeWithContentDescription(name).performClick()
    }

    private fun draw(y: Float = .5f) {
        waitFor(hasTestTag("ink-canvas"))
        rule.onNodeWithTag("ink-canvas").performTouchInput {
            swipe(Offset(width * .15f, height * y), Offset(width * .85f, height * y), 340)
        }
    }

    private fun finish(): Pair<InkPage, ByteArray> {
        waitFor(hasText("完成") and isEnabled())
        rule.onNodeWithText("完成").performClick()
        rule.waitUntil(10000) { result != null }
        val (bytes, png) = requireNotNull(result)
        return decodeInk(bytes) to png
    }

    @Test fun touchUndoRedoSaveFailureAndRetry() {
        mount(failFirst = true)
        draw()
        brush("荧光笔")
        draw(.25f)
        brush("撤销笔画")
        brush("重做笔画")
        rule.onNodeWithText("完成").performClick()
        waitFor(hasText("保存失败", substring = true))
        val (page, png) = finish()
        assertEquals(listOf(Brush.PEN, Brush.HIGHLIGHTER), page.strokes.map { it.brush })
        assertTrue(page.strokes.all { it.points.size > 2 })
        assertArrayEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10), png.copyOfRange(0, 8))
        val image = BitmapFactory.decodeByteArray(png, 0, png.size)
        assertEquals(page.width, image.width)
        assertEquals(page.height, image.height)
        assertTrue(Color.red(image.getPixel(image.width / 2, image.height / 2)) < 170)
        image.recycle()
    }

    @Test fun reopenedSketchAcceptsEraserWithoutMutatingOriginal() {
        val original = File.createTempFile("ink", ".bin", rule.activity.cacheDir)
        val source = InkPage(false, listOf(InkStroke(Brush.PEN, Color.BLACK, 24,
            listOf(InkPoint(600, 200, 255), InkPoint(600, 1400, 255))))).encode()
        try {
            original.writeBytes(source)
            mount(original)
            waitFor(hasTestTag("ink-canvas"))
            brush("橡皮擦")
            draw()
            val (page, png) = finish()
            assertArrayEquals(source, original.readBytes())
            assertEquals(listOf(Brush.PEN, Brush.ERASER), page.strokes.map { it.brush })
            val image = BitmapFactory.decodeByteArray(png, 0, png.size)
            assertTrue(Color.red(image.getPixel(600, 800)) > 180)
            assertTrue(Color.red(image.getPixel(600, 500)) < 100)
            image.recycle()
        } finally {
            original.delete()
        }
    }

    @Test fun interruptedDrawingRestoresFromPrivateDraft() {
        mount()
        draw()
        waitFor(hasText("草稿已存"))
        rule.runOnIdle { visible.value = false }
        rule.runOnIdle { visible.value = true }
        waitFor(hasText("已恢复草稿"))
        brush("柔边画笔")
        draw(.7f)
        val (page, _) = finish()
        assertEquals(listOf(Brush.PEN, Brush.SOFT), page.strokes.map { it.brush })
    }

    @Test fun invalidOriginalRemainsUntouched() {
        val broken = File.createTempFile("corrupt", ".bin", rule.activity.cacheDir)
        try {
            broken.writeText("ISLNINK1")
            mount(broken)
            waitFor(hasText("原稿损坏或无法读取", substring = true))
            rule.onNodeWithTag("ink-canvas").assertDoesNotExist()
            assertNull(result)
            assertEquals("ISLNINK1", broken.readText())
        } finally {
            broken.delete()
        }
    }

    @Test fun newNoteOffersRecoveryAndPreservesBrushColorAndWidth() {
        mount()
        waitFor(hasTestTag("ink-canvas"))
        brush("铅笔")
        brush("蔚蓝")
        rule.onNodeWithContentDescription("笔画粗细")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
        rule.onNodeWithTag("ink-canvas").performTouchInput { click(center) }
        waitFor(hasText("草稿已存"))
        rule.runOnIdle { visible.value = false }
        rule.runOnIdle {
            current.value = newId()
            visible.value = true
        }
        waitFor(hasText("找回上次草稿"))
        rule.onNodeWithText("完成").assertIsNotEnabled()
        rule.onNodeWithText("找回上次草稿").performClick()
        waitFor(hasText("草稿已存"))
        val dot = finish().first.strokes.single()
        assertEquals(Brush.PENCIL, dot.brush)
        assertEquals(0xff2e73c0.toInt(), dot.color)
        assertEquals(64, dot.width)
        assertEquals(1, dot.points.size)
    }
}
