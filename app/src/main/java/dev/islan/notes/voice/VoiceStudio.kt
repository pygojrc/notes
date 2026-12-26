package dev.islan.notes.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.islan.notes.core.Block
import dev.islan.notes.core.voice.VoiceDraft
import dev.islan.notes.core.voice.VoiceExport
import dev.islan.notes.core.voice.VoiceInfo
import dev.islan.notes.dateLabel
import java.io.File
import kotlinx.coroutines.*

private fun draftRoot(context: Context) = File(context.noBackupFilesDir, "voice-drafts")

fun clearVoiceDrafts(context: Context, noteId: String? = null) {
    val directory = draftRoot(context)
    if (noteId == null) VoiceDraft.clearAll(directory) else VoiceDraft(directory, noteId).clear()
}

@Composable
fun VoiceCard(file: File, block: Block, onRemove: () -> Unit) {
    PlaybackPanel(file, block.id, block.durationMs, block.peaks, onRemove)
}

@Composable
fun VoiceStudio(
    noteId: String,
    onCancel: () -> Unit,
    onSave: suspend (File, Long, List<Int>) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val focus = remember(context) { SystemVoiceFocus(context, recording = true) }
    var pending by remember(noteId) { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val callback = pending
        pending = null
        callback?.invoke(granted)
    }
    Studio(noteId, onCancel, onSave, { result ->
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            result(true)
        } else if (pending == null) {
            pending = result
            try {
                permission.launch(Manifest.permission.RECORD_AUDIO)
            } catch (_: IllegalStateException) {
                pending = null
                result(false)
            }
        }
    }, focus) { microphone(context) }
}

@Composable
internal fun Studio(
    noteId: String,
    onCancel: () -> Unit,
    onSave: suspend (File, Long, List<Int>) -> Unit,
    permission: ((Boolean) -> Unit) -> Unit,
    focus: VoiceFocus,
    input: () -> PcmInput
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val directory = draftRoot(LocalContext.current)
    val scope = rememberCoroutineScope()
    var key by rememberSaveable(noteId) { mutableStateOf(noteId) }
    val draft = remember(directory, key) { VoiceDraft(directory, key) }
    var capture by remember(draft) { mutableStateOf<Capture?>(null) }
    var recorder by remember(draft) { mutableStateOf<Job?>(null) }
    var info by remember(draft) { mutableStateOf(VoiceInfo()) }
    var preview by remember(draft) { mutableStateOf<VoiceExport?>(null) }
    var busy by remember(draft) { mutableStateOf(true) }
    var failed by remember(draft) { mutableStateOf(false) }
    var loaded by remember(draft) { mutableStateOf(false) }
    var message by remember(draft) { mutableStateOf<String?>(null) }
    var discard by remember(draft) { mutableStateOf(false) }
    var others by remember(draft) { mutableStateOf(emptyList<Pair<String, Long>>()) }
    var recover by remember(draft) { mutableStateOf(false) }

    LaunchedEffect(draft) {
        stopPlayback()
        try {
            info = withContext(Dispatchers.IO) { draft.inspect() }
            loaded = true
            if (info.durationMs > 0) message = "已找回录音草稿，可以继续录制或保存。"
            else others = withContext(Dispatchers.IO) {
                VoiceDraft.available(directory).filter { it != key }.map {
                    it to File(directory, "$it.pcm").lastModified()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            message = "草稿无法读取，原文件已保留。"
        } finally {
            busy = false
        }
    }

    OnVoicePause(draft) { capture?.stop() }

    fun start(granted: Boolean) {
        if (!granted) {
            message = "未授权麦克风。仍可返回编辑笔记，也可在系统设置中授权。"
            return
        }
        if (!scope.isActive || busy || capture != null || !loaded || info.full) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            message = "请返回前台后再次点击录音。"
            return
        }
        stopPlayback()
        val next = Capture(focus, input)
        if (!runCatching { next.reserve(true) }.getOrDefault(false)) {
            message = "暂时无法取得音频焦点，请稍后重试。"
            return
        }
        message = null
        failed = false
        preview = null
        capture = next
        recorder = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO) {
                    next.run(draft) { update ->
                        scope.launch { if (capture === next) info = update }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "录音中断，请检查麦克风和可用空间。已写入的声音仍在草稿中。"
            } finally {
                next.stop()
                capture = null
            }
        }
    }

    fun afterPause(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        capture?.stop()
        stopPlayback()
        scope.launch {
            try {
                recorder?.join()
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = "操作未完成，请检查剩余空间或稍后重试。"
            } finally {
                busy = false
            }
        }
    }

    fun finish() = afterPause {
        val result = try {
            val result = withContext(Dispatchers.IO) { draft.export() }
            onSave(result.file, result.info.durationMs, result.info.peaks)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
            message = "保存未完成，录音草稿已保留。"
            false
        }
        if (result) withContext(NonCancellable + Dispatchers.IO) { draft.clear() }
    }

    fun back() = afterPause { onCancel() }

    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(::back, enabled = !busy) { Text("返回") }
                Spacer(Modifier.weight(1f))
                Text("录音", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                TextButton(::finish, enabled = !busy && info.durationMs > 0) {
                    Text(if (failed) "重试保存" else "完成")
                }
            }
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val status = when {
                        info.full -> "已达到录音上限"
                        capture != null -> "正在录音"
                        info.durationMs > 0 -> "已暂停"
                        else -> "等待开始"
                    }
                    Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(voiceTime(info.durationMs), style = MaterialTheme.typography.displayMedium)
                        Text(".${info.durationMs / 100 % 10}", Modifier.padding(bottom = 6.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleLarge)
                    }
                    WaveBars(info.peaks, Modifier.fillMaxWidth().height(118.dp).padding(vertical = 12.dp))
                    Text("仅保存在本机 · 最长约 8 分 44 秒",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (loaded && !info.full) {
                val recording = capture != null
                val label = if (recording) "暂停" else if (info.durationMs > 0) "继续录音" else "开始录音"
                Button(
                    onClick = { if (recording) capture?.stop() else permission(::start) },
                    modifier = Modifier.heightIn(min = 56.dp),
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (recording) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                    )
                ) {
                    val tint = LocalContentColor.current
                    Canvas(Modifier.size(16.dp)) {
                        if (recording) {
                            val rect = androidx.compose.ui.geometry.Size(size.width * 0.27f, size.height)
                            drawRect(tint, size = rect)
                            drawRect(tint, androidx.compose.ui.geometry.Offset(size.width * 0.7f, 0f), rect)
                        } else drawCircle(tint)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = MaterialTheme.typography.titleMedium)
                }
            }
            message?.let { Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
            if (capture == null && (info.durationMs > 0 || !busy && !loaded)) {
                val clip = preview
                if (clip != null) {
                    PlaybackPanel(clip.file, key, info.durationMs, info.peaks)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (loaded && clip == null) {
                        OutlinedButton(onClick = {
                            afterPause { preview = withContext(Dispatchers.IO) { draft.export() } }
                        }, enabled = !busy) { Text("试听录音") }
                    }
                    TextButton({ discard = true }, enabled = !busy) { Text("丢弃草稿", color = MaterialTheme.colorScheme.error) }
                }
            }
            if (info.durationMs > 0) {
                Text("返回时保留草稿，完成后插入笔记。", style = MaterialTheme.typography.bodySmall)
            } else if (others.isNotEmpty() && capture == null) {
                TextButton({ recover = true }, enabled = !busy) { Text("找回其他未保存的录音") }
            }
        }
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("丢弃这段录音？") },
        text = { Text("当前录音草稿会被永久删除。") },
        confirmButton = {
            TextButton({
                discard = false
                afterPause {
                    withContext(Dispatchers.IO) { draft.clear() }
                    onCancel()
                }
            }) { Text("丢弃") }
        },
        dismissButton = { TextButton({ discard = false }) { Text("取消") } }
    )
    if (recover) AlertDialog(
        onDismissRequest = { recover = false },
        title = { Text("找回录音草稿") },
        text = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                Text("选择一段未完成的录音。保存后会插入当前笔记。")
                others.forEach { (id, modified) ->
                    TextButton({ key = id; recover = false }) { Text(dateLabel(modified, full = true)) }
                }
            }
        },
        confirmButton = { TextButton({ recover = false }) { Text("取消") } }
    )
}
