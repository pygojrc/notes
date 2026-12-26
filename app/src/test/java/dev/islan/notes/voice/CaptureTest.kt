package dev.islan.notes.voice

import dev.islan.notes.core.voice.VoiceDraft
import dev.islan.notes.core.voice.validateVoice
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class CaptureTest {
    @get:Rule val folder = TemporaryFolder()
    private val draft get() = VoiceDraft(folder.root, "capture-test")
    private val focus = object : VoiceFocus {
        var lost = {}
        var grant = true
        var released = 0
        override fun request(lost: () -> Unit): Boolean {
            this.lost = lost
            return grant
        }
        override fun release() { released++ }
    }

    private class Signal(private val fail: Boolean = false) : PcmInput {
        var stopped = false
        var closed = false
        var reads = 0
        override fun begin() = Unit
        override fun read(to: ShortArray): Int {
            check(!stopped && !closed && ++reads < 12)
            if (fail && reads == 3) throw IOException("interrupted")
            to.fill(16384)
            return 800
        }
        override fun stop() { stopped = true }
        override fun close() { closed = true }
    }

    @Test
    fun deniedPermissionAndLostFocusNeverOpenAnInput() {
        val capture = Capture(focus) { error("forbidden") }
        assertFalse(capture.reserve(false))
        focus.grant = false
        assertFalse(capture.reserve(true))
        focus.grant = true
        assertTrue(capture.reserve(true))
        focus.lost()
        capture.run(draft) {}
        assertEquals(1, focus.released)
        assertEquals(0L, draft.inspect().durationMs)
    }

    @Test
    fun focusLossAndResumeUseSeparateInputsWithoutLostPcm() {
        repeat(2) { pass ->
            val signal = Signal()
            val capture = Capture(focus) { signal }
            assertTrue(capture.reserve(true))
            capture.run(draft) { if (signal.reads >= 3) focus.lost() }
            capture.stop()
            assertTrue(signal.stopped && signal.closed)
            assertEquals((pass + 1) * 150L, validateVoice(draft.export().file))
            assertEquals(pass + 1, focus.released)
        }
    }

    @Test
    fun inputFailureReleasesFocusAndPreservesCompleteFrames() {
        val signal = Signal(true)
        val capture = Capture(focus) { signal }
        assertTrue(capture.reserve(true))
        assertThrows(IOException::class.java) { capture.run(draft) {} }
        assertTrue(signal.stopped && signal.closed)
        assertEquals(1, focus.released)
        assertEquals(100L, draft.inspect().durationMs)
    }
}
