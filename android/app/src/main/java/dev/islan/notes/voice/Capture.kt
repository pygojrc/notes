package dev.islan.notes.voice

import dev.islan.notes.core.voice.VoiceDraft
import dev.islan.notes.core.voice.VoiceInfo
import dev.islan.notes.core.voice.VOICE_RATE
import java.io.Closeable
import java.io.IOException

internal interface VoiceFocus {
    fun request(lost: () -> Unit): Boolean
    fun release()
}

internal interface PcmInput : Closeable {
    fun begin()
    fun read(to: ShortArray): Int
    fun stop()
}

internal class Capture(private val focus: VoiceFocus, private val source: () -> PcmInput) {
    @Volatile private var active = false
    private var input: PcmInput? = null

    @Synchronized
    fun reserve(granted: Boolean): Boolean {
        if (!granted || active) return false
        active = focus.request(::stop)
        return active
    }

    @Synchronized
    private fun begin(mic: PcmInput): Boolean {
        if (!active) return false
        input = mic
        mic.begin()
        return true
    }

    fun run(draft: VoiceDraft, update: (VoiceInfo) -> Unit) {
        if (!active) return
        try {
            draft.writer().use { writer ->
                if (!active || writer.info.full) return
                source().use { mic ->
                    try {
                        if (!begin(mic)) return
                        val samples = ShortArray(VOICE_RATE / 10)
                        while (active) {
                            val size = mic.read(samples)
                            if (!active) break
                            if (size < 0) throw IOException("音频读取中断")
                            if (size == 0) {
                                Thread.sleep(20)
                                continue
                            }
                            writer.append(samples, size)
                            val state = writer.info
                            update(state)
                            if (state.full) break
                        }
                    } finally {
                        stop()
                    }
                }
            }
        } finally {
            stop()
        }
    }

    @Synchronized
    fun stop() {
        if (!active) return
        active = false
        try {
            input?.stop()
        } finally {
            input = null
            focus.release()
        }
    }
}
