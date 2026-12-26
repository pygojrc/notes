package dev.islan.notes.voice

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import dev.islan.notes.MainActivity
import dev.islan.notes.core.Block
import dev.islan.notes.core.Kind
import dev.islan.notes.core.newId
import dev.islan.notes.core.voice.VoiceDraft
import dev.islan.notes.core.voice.validateVoice
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class VoiceInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val id = newId()
    private val focus = object : VoiceFocus {
        var lost = {}
        override fun request(lost: () -> Unit): Boolean {
            this.lost = lost
            return true
        }
        override fun release() = Unit
    }

    private class Synth : PcmInput {
        @Volatile var stopped = false
        override fun begin() = Unit
        override fun read(to: ShortArray): Int {
            Thread.sleep(30)
            to.fill(8192)
            return 800
        }
        override fun stop() { stopped = true }
        override fun close() = Unit
    }

    private fun mount(
        permission: Boolean,
        cancel: () -> Unit = {},
        input: () -> PcmInput = { error("must not open") },
        save: suspend (File, Long, List<Int>) -> Unit = { _, _, _ -> error("must not save") }
    ) {
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme { Studio(id, cancel, save, { it(permission) }, focus, input) }
            }
        }
        rule.waitForIdle()
    }

    private fun click(label: String) {
        rule.waitUntil(5000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(label).performScrollTo().performClick()
    }

    @Test fun narrowLargeFontRecordingActionsStayReachable() {
        rule.runOnUiThread {
            rule.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                    Column(Modifier.width(320.dp)) {
                        Studio(id, {}, { _,_,_ -> }, { it(false) }, focus) { error("no microphone") }
                    }
                }
            }
        }
        click("开始录音")
        rule.onNodeWithText("未授权麦克风", substring = true).assertIsDisplayed()
        rule.onNodeWithText("返回").assertIsDisplayed()
        rule.onNodeWithText("完成").assertIsDisplayed()
    }

    @Test fun denyingPermissionKeepsCancelAvailable() {
        var canceled = false
        mount(false, cancel = { canceled = true })
        click("开始录音")
        rule.onNodeWithText("未授权麦克风", substring = true).assertExists()
        click("返回")
        rule.runOnIdle { assertTrue(canceled) }
    }

    @Test fun synthesizedInputStopsOnFocusLossRetriesHandoffAndRecovers() {
        val first = Synth()
        val written = AtomicInteger()
        val root = File(rule.activity.noBackupFilesDir, "voice-drafts")
        val draft = VoiceDraft(root, id)
        try {
            mount(true, input = { first })
            click("开始录音")
            rule.waitUntil(5000) { draft.inspect().durationMs >= 150 }
            assertTrue(rule.onNodeWithTag("capture-bar").getUnclippedBoundsInRoot().let { it.bottom - it.top } <= 64.dp)
            rule.runOnIdle { focus.lost() }
            rule.waitUntil(5000) { first.stopped }
            val second = Synth()
            mount(true, input = { second }) { file, duration, peaks ->
                assertEquals(duration, validateVoice(file))
                assertTrue(peaks.isNotEmpty() && peaks.size <= 128)
                if (written.incrementAndGet() == 1) throw IOException("synthetic save failure")
            }
            click("继续录音")
            rule.waitUntil(5000) { draft.inspect().durationMs >= 300 }
            click("暂停")
            click("完成")
            rule.waitUntil(5000) { written.get() == 1 }
            assertTrue(draft.inspect().durationMs >= 300)
            click("重试保存")
            rule.waitUntil(5000) { written.get() == 2 && draft.inspect().durationMs == 0L }
        } finally {
            draft.clear()
        }
    }

    @Test fun synthesizedCaptureStopsInBackgroundAndRemainsPausedOnReturn() {
        val input = Synth()
        val draft = VoiceDraft(File(rule.activity.noBackupFilesDir, "voice-drafts"), id)
        val opened = AtomicInteger()
        try {
            mount(true, input = {
                opened.incrementAndGet()
                input
            })
            click("开始录音")
            rule.waitUntil(5000) { draft.inspect().durationMs >= 100 }
            rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue(input.stopped)
            rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            rule.waitUntil(5000) {
                rule.onAllNodesWithText("继续录音").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, opened.get())
            assertTrue(draft.inspect().durationMs >= 100)
            click("试听录音")
            rule.waitUntil(5000) {
                rule.onAllNodesWithContentDescription("播放录音").fetchSemanticsNodes().size == 1
            }
            click("丢弃草稿")
            rule.onNodeWithText("丢弃").performClick()
            rule.waitUntil(5000) { draft.inspect().durationMs == 0L }
        } finally {
            draft.clear()
        }
    }

    @Test fun silentClipsSeekAndPlayExclusively() {
        val draft = VoiceDraft(rule.activity.cacheDir, id)
        try {
            draft.writer().use { it.append(ShortArray(160000), 160000) }
            val generated = draft.export()
            val a = Block(kind = Kind.VOICE, durationMs = 10000, peaks = generated.info.peaks)
            val b = a.copy(id = newId())
            rule.runOnUiThread {
                rule.activity.setContent {
                    MaterialTheme {
                        Column {
                            VoiceCard(generated.file, a) {}
                            VoiceCard(generated.file, b) {}
                        }
                    }
                }
            }
            assertTrue(rule.onNodeWithTag("clip-" + a.id).getUnclippedBoundsInRoot().let { it.bottom - it.top } <= 64.dp)
            rule.onNodeWithTag("voice-seek-" + a.id).performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
            rule.onNodeWithText("00:05 / 00:10").assertExists()
            rule.onNodeWithTag("voice-toggle-" + a.id).performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("暂停播放").fetchSemanticsNodes().size == 1 }
            rule.onNodeWithTag("voice-toggle-" + b.id).performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("暂停播放").fetchSemanticsNodes().size == 1 }
            rule.onNodeWithTag("voice-toggle-" + a.id).assertContentDescriptionEquals("播放录音")
            rule.onNodeWithTag("voice-toggle-" + b.id).performClick()
            rule.onAllNodesWithContentDescription("暂停播放").assertCountEquals(0)
        } finally {
            draft.clear()
        }
    }
}
