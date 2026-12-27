package fish

import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.islan.notes.core.*
import dev.islan.notes.core.voice.*
import java.io.File
import javax.sound.sampled.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

fun seekMicros(duration:Long,fraction:Float)=(duration*1000L*fraction.coerceIn(0f,1f)).toLong()
fun clockText(time:Long)="%02d:%02d".format(time/60000,time/1000%60)

class Audio {
    var playing by mutableStateOf<String?>(null)
    private var clip:Clip?=null
    var recording by mutableStateOf(false)
    var info by mutableStateOf(VoiceInfo())
    @Volatile private var capture:TargetDataLine?=null
    private var worker:Thread?=null
    var file:File?=null
    fun stop() {
        playing=null
        clip?.stop()
        clip?.close()
        clip=null
        file=null
    }
    fun play(f:File,position:Long) {
        if(file==f && clip?.isRunning==true) {
            clip?.stop()
            playing=null
            return
        }
        stop()
        val c=AudioSystem.getClip()
        try {
            AudioSystem.getAudioInputStream(f).use { c.open(it) }
            c.microsecondPosition=if(position>=c.microsecondLength-1000)0 else position
            c.start()
            clip=c
            file=f
            playing=f.name
        } catch(e:Exception) { c.close(); throw e }
    }
    fun position()=clip?.microsecondPosition ?: 0L
    fun running()=clip?.isRunning==true
    fun seek(f:File,time:Long) { if(file==f)clip?.microsecondPosition=time }
    fun pause() {
        val line=capture
        capture=null
        line?.stop()
        line?.close()
        worker?.join(2500)
        check(worker?.isAlive!=true) { "录音还在写入，请稍后重试" }
        recording=false
    }
    fun record(draft:VoiceDraft,failed:(String)->Unit) {
        stop()
        pause()
        val format=AudioFormat(16000f,16,1,true,false)
        val line=AudioSystem.getTargetDataLine(format)
        try { line.open(format); line.start() } catch(e:Exception) { line.close(); throw e }
        capture=line
        recording=true
        worker=thread(name="voice-input") {
            try {
                draft.writer().use { writer ->
                    val bytes=ByteArray(3200)
                    val pcm=ShortArray(1600)
                    while(capture===line && !writer.info.full) {
                        val n=line.read(bytes,0,bytes.size)
                        if(n<=0)break
                        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm,0,n/2)
                        writer.append(pcm,n/2)
                        val current=writer.info
                        SwingUtilities.invokeLater { if(capture===line)info=current }
                    }
                }
            } catch(e:Exception) {
                if(capture===line) SwingUtilities.invokeLater { failed(e.message ?: "录音失败") }
            } finally {
                line.close()
                SwingUtilities.invokeLater { if(capture===line) { capture=null; recording=false; info=draft.inspect() } }
            }
        }
    }
}

@Composable fun Wave(audio:Audio,file:File,b:Block,onError:(String)->Unit) {
    var position by remember(file) { mutableStateOf(0L) }
    val playing=audio.playing==file.name
    val color=MaterialTheme.colors.primary
    LaunchedEffect(playing) {
        while(playing && audio.file==file) {
            position=audio.position()
            if(!audio.running()) { position=0; audio.stop(); break }
            delay(100)
        }
    }
    Row(Modifier.fillMaxWidth().height(54.dp),verticalAlignment=Alignment.CenterVertically) {
        TextButton(onClick={ runCatching { audio.play(file,position) }.onFailure { onError("无法播放，请检查音频设备") } },enabled=!audio.recording) {
            Text(if(playing)"暂停" else "播放")
        }
        Canvas(Modifier.weight(1f).height(38.dp).pointerInput(file) {
            detectTapGestures {
                position=seekMicros(b.durationMs,it.x/size.width)
                audio.seek(file,position)
            }
        }) {
            b.peaks.forEachIndexed { i,v ->
                val x=(i+.5f)*size.width/b.peaks.size
                val h=2f+v*size.height/220f
                drawLine(color.copy(alpha=if(x/size.width<=position/(1000f*b.durationMs))1f else .45f),
                    Offset(x,center.y-h),Offset(x,center.y+h),size.width/b.peaks.size*.6f)
            }
        }
        Text("  "+clockText(position/1000)+" / "+clockText(b.durationMs),style=MaterialTheme.typography.caption)
    }
}
