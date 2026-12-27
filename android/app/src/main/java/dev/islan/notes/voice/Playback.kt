package dev.islan.notes.voice

import android.content.Context
import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay

internal fun voiceTime(milliseconds: Long): String =
    String.format(Locale.ROOT, "%02d:%02d", milliseconds / 60000, milliseconds / 1000 % 60)

private var playing: ClipPlayer? = null

internal fun stopPlayback() {
    playing?.pause()
}

private class ClipPlayer(context: Context, private val file: File, private val length: Long) {
    private val focus = SystemVoiceFocus(context, recording = false)
    private var media: MediaPlayer? = null
    private var prepared = false
    var position by mutableLongStateOf(0L)
        private set
    var active by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun toggle() {
        if (active) {
            pause()
            return
        }
        stopPlayback()
        error = null
        try {
            if (!focus.request(::pause)) {
                error = "无法取得音频焦点，请稍后再试。"
                return
            }
            if (position >= length) position = 0L
            val next = MediaPlayer()
            media = next
            playing = this
            active = true
            next.setAudioAttributes(speechAttributes())
            file.inputStream().use { next.setDataSource(it.fd) }
            next.setOnPreparedListener { player ->
                if (media === player) {
                    try {
                        prepared = true
                        if (position > 0) player.seekTo(position, MediaPlayer.SEEK_CLOSEST)
                        player.start()
                    } catch (_: IllegalStateException) {
                        fail()
                    }
                }
            }
            next.setOnCompletionListener { player ->
                if (media === player) {
                    pause()
                    position = 0
                }
            }
            next.setOnErrorListener { player, _, _ ->
                if (media === player) fail()
                true
            }
            next.prepareAsync()
        } catch (_: Exception) {
            fail()
        }
    }

    fun seek(fraction: Float) {
        if (!fraction.isFinite()) return
        position = (length * fraction.coerceIn(0f, 1f)).toLong()
        if (prepared) {
            try {
                media?.seekTo(position, MediaPlayer.SEEK_CLOSEST)
            } catch (_: IllegalStateException) {
                fail()
            }
        }
    }

    fun update() {
        val player = media ?: return
        if (prepared) {
            runCatching { player.currentPosition.toLong() }
                .onSuccess { position = it.coerceIn(0L, length) }
        }
    }

    fun pause() {
        update()
        active = false
        prepared = false
        if (playing === this) playing = null
        val previous = media
        media = null
        previous?.release()
        focus.release()
    }

    private fun fail() {
        pause()
        error = "无法播放这段录音，请检查附件。"
    }
}

@Composable
internal fun OnVoicePause(key: Any, pause: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, key) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            pause()
        }
    }
}

@Composable
internal fun WaveBars(
    peaks: List<Int>,
    modifier: Modifier,
    progress: Float? = null,
    seek: ((Float) -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.tertiary
    val pending = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    val input = if (seek == null) Modifier else Modifier
        .semantics {
            contentDescription = "录音进度"
            progressBarRangeInfo = ProgressBarRangeInfo(progress ?: 0f, 0f..1f)
            setProgress { seek(it); true }
        }
        .pointerInput(seek) {
            detectTapGestures { seek(it.x / size.width.coerceAtLeast(1)) }
        }
        .pointerInput(seek) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                seek(change.position.x / size.width.coerceAtLeast(1))
            }
        }
    Canvas(modifier.then(input)) {
        val columns = (size.width / 5.dp.toPx()).toInt().coerceIn(1, 128)
        val cell = size.width / columns
        val center = size.height / 2f
        for (i in 0 until columns) {
            val x = (i + 0.5f) * cell
            val start = i * peaks.size / columns
            val end = maxOf(start + 1, (i + 1) * peaks.size / columns)
            var peak = 0
            for (j in start until end) peak = maxOf(peak, peaks.getOrNull(j) ?: 0)
            val ratio = peak.coerceIn(0, 100) / 100f
            val amplitude = maxOf(1.dp.toPx(), center * 0.88f * ratio)
            val tone = if (progress != null && x > progress * size.width) pending
                else lerp(primary, accent, ratio)
            drawLine(tone, Offset(x, center - amplitude), Offset(x, center + amplitude),
                cell * 0.55f, StrokeCap.Round)
        }
        if (progress != null) {
            val marker = progress * size.width
            drawLine(accent, Offset(marker, 0f), Offset(marker, size.height), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun PlaybackPanel(
    file: File,
    id: String,
    duration: Long,
    peaks: List<Int>,
    onRemove: (() -> Unit)? = null
) {
    val context = LocalContext.current.applicationContext
    val clip = remember(file, id, duration) { ClipPlayer(context, file, duration.coerceAtLeast(1)) }
    OnVoicePause(clip, clip::pause)
    LaunchedEffect(clip, clip.active) {
        while (clip.active) {
            delay(100)
            clip.update()
        }
    }
    val elapsed = clip.position
    val fraction = elapsed.toFloat() / duration.coerceAtLeast(1)
    val seek = remember(clip) { { progress: Float -> clip.seek(progress) } }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("clip-$id")
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = if (clip.active) "暂停播放" else "播放录音"
                FilledIconButton(
                    onClick = clip::toggle,
                    modifier = Modifier.testTag("voice-toggle-$id").semantics { contentDescription = label }
                ) {
                    val ink = LocalContentColor.current
                    Canvas(Modifier.size(20.dp)) {
                        if (clip.active) {
                            for (x in listOf(0.32f, 0.68f)) {
                                drawLine(ink, Offset(x * size.width, 0.12f * size.height),
                                    Offset(x * size.width, 0.88f * size.height), 4.dp.toPx())
                            }
                        } else {
                            drawPath(Path().apply {
                                moveTo(size.width * 0.23f, size.height * 0.06f)
                                lineTo(size.width * 0.93f, size.height * 0.5f)
                                lineTo(size.width * 0.23f, size.height * 0.94f)
                                close()
                            }, ink)
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    WaveBars(peaks, Modifier.fillMaxWidth().height(30.dp).testTag("voice-seek-$id"), fraction, seek)
                    Text("${voiceTime(elapsed)} / ${voiceTime(duration)}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (onRemove != null) {
                    IconButton(onClick = { clip.pause(); onRemove() }) {
                        Icon(Icons.Default.Close, "移除录音")
                    }
                }
            }
            clip.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
