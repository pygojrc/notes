package fish

import dev.islan.notes.core.voice.*
import java.nio.file.Files
import kotlin.test.*

class AudioTest {
    @Test fun audioPositionAndPeaks() {
        val root=Files.createTempDirectory("fish-audio").toFile()
        try {
            val draft=VoiceDraft(root,"fixture")
            repeat(2) { draft.writer().use { w -> repeat(20) { w.append(ShortArray(800) { (12000*kotlin.math.sin(it*0.1)).toInt().toShort() },800) } } }
            val wav=draft.export()
            assertEquals(2000L,validateVoice(wav.file))
            if(System.getenv("FISH_AUDIO_NULL")=="1") {
                require(java.io.File(System.getenv("ALSA_CONFIG_PATH")).readText().trim()=="pcm.!default { type null }")
                val player=Audio()
                try {
                    player.play(wav.file,0)
                    player.seek(wav.file,750000)
                    assertEquals(wav.file,player.file)
                    player.play(wav.file,750000)
                } finally { player.stop() }
                val capture=VoiceDraft(root,"synthetic")
                try {
                    player.record(capture) { error(it) }
                    Thread.sleep(100)
                } finally { player.pause() }
                assertTrue(validateVoice(capture.export().file)>0)
                capture.clear()
            }
            assertTrue(wav.info.peaks.max()>0)
            assertEquals(1500000L,seekMicros(wav.info.durationMs,0.75f))
            assertEquals(2000000L,seekMicros(wav.info.durationMs,2f))
            assertEquals(0L,seekMicros(wav.info.durationMs,-2f))
        } finally { root.deleteRecursively() }
    }
}
