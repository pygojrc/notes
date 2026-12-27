package dev.islan.notes

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import dev.islan.notes.core.*
import dev.islan.notes.data.SaveSession
import dev.islan.notes.device.Device
import dev.islan.notes.editor.NoteEditor
import dev.islan.notes.ink.InkStudio
import dev.islan.notes.voice.VoiceStudio
import dev.islan.notes.mind.MindEditor
import java.util.Calendar

class MainActivity : FragmentActivity() {
    private val vm by viewModels<Notebook>()

    private var nativePicker: Dialog? = null

    fun showPicker(dialog: Dialog) {
        nativePicker = dialog
        dialog.setOnDismissListener { if (nativePicker === dialog) nativePicker = null }
        dialog.show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (vm.lockEnabled || Build.VERSION.SDK_INT < 33) protect(true)
        if (savedInstanceState == null) vm.accept(intent)
        setContent { XiaoyuTheme(vm.theme) { MainScreen(this, vm) } }
    }

    fun protect(enabled: Boolean) {
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        if (enabled || Build.VERSION.SDK_INT < 33) window.addFlags(secure) else window.clearFlags(secure)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.accept(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.refreshReminders()
    }

    override fun onStop() {
        nativePicker?.dismiss()
        if (vm.lockEnabled && !isChangingConfigurations) vm.locked = true
        super.onStop()
    }
}

private fun documentIntent(action: FileAction): Intent {
    val output = action != FileAction.IMAGE && action != FileAction.RESTORE
    return Intent(if (output) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        type = when (action) {
            FileAction.IMAGE -> "image/*"
            FileAction.MAP_PNG -> "image/png"
            FileAction.MAP_MD -> "text/markdown"
            else -> "application/zip"
        }
        if (output) {
            val (name, extension) = when (action) {
                FileAction.MAP_PNG -> "小鱼笔记导图" to "png"
                FileAction.MAP_MD -> "小鱼笔记大纲" to "md"
                FileAction.BACKUP -> "小鱼笔记备份" to "zip"
                else -> "小鱼笔记Markdown" to "zip"
            }
            putExtra(Intent.EXTRA_TITLE, "$name-${System.currentTimeMillis()}.$extension")
        }
    }
}

@Composable
private fun MainScreen(activity: MainActivity, vm: Notebook) {
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5
    val view = LocalView.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val query by vm.observeQuery().collectAsStateWithLifecycle()
    LaunchedEffect(vm.editor, vm.sheet, vm.locked, vm.media) {
        if (vm.editor == null || vm.sheet != null || vm.locked || vm.media != null) {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    SideEffect {
        WindowCompat.getInsetsController(activity.window, view).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) vm.pendingFile = uri
        else {
            vm.mapExport = null
            vm.fileAction = null
            vm.insertImage = null
        }
    }
    fun launch(action: FileAction) {
        vm.sheet = null
        vm.fileAction = action
        try {
            picker.launch(documentIntent(action))
        } catch (_: android.content.ActivityNotFoundException) {
            vm.mapExport = null
            vm.fileAction = null
            vm.insertImage = null
            vm.problem = "当前设备没有可用的本地文件选择器。"
        }
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && Device.canNotify(activity)) vm.sheet = Sheet.REMINDER
        else vm.problem = "通知权限未开启，无法发送提醒。请在系统设置中为小鱼笔记开启通知。"
    }
    fun reminder() {
        when {
            vm.editor?.draft?.reminderAt != null || Device.canNotify(activity) -> vm.sheet = Sheet.REMINDER
            Build.VERSION.SDK_INT >= 33 -> notify.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> vm.problem = "请先在系统设置中为小鱼笔记开启通知。"
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message, vm.locked) {
        if (!vm.locked) vm.message?.let {
            snackbar.showSnackbar(it, duration = SnackbarDuration.Short)
            vm.message = null
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            if (vm.locked) {
                Gate(activity, vm)
            } else {
                LaunchedEffect(vm.entry, vm.pendingFile, vm.busy, vm.prepared, vm.confirm, vm.media) {
                    if (!vm.busy && vm.prepared == null && vm.confirm == null && vm.media == null) {
                        val uri = vm.pendingFile
                        if (uri != null) {
                            vm.pendingFile = null
                            vm.processFile(uri)
                        } else vm.entry?.let {
                            vm.entry = null
                            vm.navigate(it)
                        }
                    }
                }
                val session = vm.editor
                BackHandler(vm.busy || session != null || vm.selection.isNotEmpty() ||
                    query != Query(order = query.order)) {
                    when {
                        vm.busy || vm.media != null -> Unit
                        session != null -> vm.closeEditor()
                        vm.selection.isNotEmpty() -> vm.selection = emptySet()
                        query.search.isNotEmpty() -> vm.filter(query.copy(search = ""))
                        else -> vm.filter(Query(order = query.order))
                    }
                }
                if (session == null) Home(vm)
                else key(session) {
                    val edit = vm.media
                    if (edit?.kind == Kind.INK) {
                        InkStudio(session.draft.id, edit.original?.sourceHash?.let(vm.transfer::image), { vm.media = null }) { source, png ->
                            vm.saveInk(edit, source, png)
                        }
                    } else EditorPage(vm, session, ::reminder, ::launch) { callback ->
                        vm.insertImage = { hash ->
                            if (vm.editor === session) callback(hash)
                            else vm.problem = "笔记已切换，请重新插入图片。"
                        }
                        launch(FileAction.IMAGE)
                    }
                    if (edit?.kind == Kind.VOICE) {
                        androidx.compose.ui.window.Dialog(
                            onDismissRequest = {},
                            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
                        ) {
                            Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.BottomCenter) {
                                VoiceStudio(session.draft.id, { vm.media = null }) { file, duration, peaks ->
                                    vm.saveVoice(edit, file, duration, peaks)
                                }
                            }
                        }
                    }
                }
                Panels(activity, vm, ::launch) { pickReminder(activity, vm) }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                if (vm.busy) {
                    Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) {})
                    LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Gate(activity: MainActivity, vm: Notebook) {
    var error by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.Lock, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(20.dp))
        Text("小鱼笔记已锁定", style = MaterialTheme.typography.headlineSmall)
        error?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(20.dp))
        Button({
            running = true
            Device.authenticate(activity) { ok, reason ->
                running = false
                if (ok) vm.locked = false else error = reason
            }
        }, enabled = !running) { Text("验证身份并打开") }
    }
}

@Composable
private fun EditorPage(
    vm: Notebook, session: SaveSession, reminder: () -> Unit, launch: (FileAction) -> Unit, pick: ((String) -> Unit) -> Unit
) {
    val note = session.draft
    Column(Modifier.fillMaxSize().background(paperColor(note.color))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(vm::closeEditor) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            val state = when {
                session.error != null -> "未保存"
                session.pending -> "正在保存…"
                !note.hasContent() -> "新笔记"
                else -> "已保存"
            }
            Text(state, Modifier.weight(1f), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            GlyphButton(Glyph.History, "历史版本", vm::showHistory)
            IconButton(reminder) {
                Icon(Icons.Default.Notifications, "提醒", tint = if (note.reminderAt != null) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            }
            IconButton({ vm.sheet = Sheet.ACTIONS }) { Icon(Icons.Default.MoreVert, "笔记选项") }
        }
        session.error?.let {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("保存失败，内容仍在编辑器中。$it", Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton(session::retry) { Text("重试") }
            }
        }
        note.reminderAt?.let {
            TextButton(reminder, Modifier.padding(start = 12.dp)) {
                Symbol(Glyph.Clock, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(dateLabel(it, true))
            }
        }
        if (note.document.isMind) {
            MindEditor(note, session::change, { mime, bytes ->
                if (vm.editor === session && !vm.locked) {
                    vm.mapExport = bytes
                    launch(if (mime == "image/png") FileAction.MAP_PNG else FileAction.MAP_MD)
                }
            }, Modifier.weight(1f))
        } else {
            val target = remember(session) { session.returnToBlock.also { session.returnToBlock = null } }
            NoteEditor(note, session::change, vm.transfer::image, pick, Modifier.weight(1f),
                currentNote = { session.draft }, undoHistory = session.history, returnTo = target,
                startMind = if (session.canStartMind) session::startMind else null,
                onMedia = { kind, after, original -> vm.media = MediaEdit(kind, after, original) })
        }
    }
}

private fun pickReminder(activity: MainActivity, vm: Notebook) {
    vm.sheet = null
    val session = vm.editor ?: return
    if (!Device.canNotify(activity)) {
        vm.problem = "请先在系统设置中开启小鱼笔记通知。"
        return
    }
    val time = Calendar.getInstance().apply {
        timeInMillis = session.draft.reminderAt ?: System.currentTimeMillis() + 3600_000
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    activity.showPicker(DatePickerDialog(activity, { _, y, m, d ->
        time.set(y, m, d)
        activity.showPicker(TimePickerDialog(activity, { _, h, min ->
            time.set(Calendar.HOUR_OF_DAY, h)
            time.set(Calendar.MINUTE, min)
            if (time.timeInMillis <= System.currentTimeMillis()) vm.problem = "请选择将来的时间。"
            else if (vm.editor === session && !vm.locked) session.change(session.draft.copy(reminderAt = time.timeInMillis))
        }, time.get(Calendar.HOUR_OF_DAY), time.get(Calendar.MINUTE), DateFormat.is24HourFormat(activity)))
    }, time.get(Calendar.YEAR), time.get(Calendar.MONTH), time.get(Calendar.DAY_OF_MONTH)).apply {
        datePicker.minDate = System.currentTimeMillis()
    })
}
