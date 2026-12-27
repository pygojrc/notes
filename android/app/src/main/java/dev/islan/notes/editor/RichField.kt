package dev.islan.notes.editor

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import androidx.core.widget.doOnTextChanged
import dev.islan.notes.core.Kind
import dev.islan.notes.core.Mark
import dev.islan.notes.core.Style
import dev.islan.notes.core.editor.hasValidPairs
import dev.islan.notes.core.editor.isTextBoundary
import kotlinx.coroutines.launch

internal data class Cursor(val id: String, val start: Int, val end: Int)
internal class FocusRequest(val id: String, val offset: Int)

private class NativeField @JvmOverloads constructor(context: Context, title: Boolean = false) : EditText(context) {
    var select: ((Int, Int) -> Unit)? = null
    var focusGained: (() -> Unit)? = null
    var edit: ((Int, Int, String) -> Unit)? = null
    var enter: (() -> Unit)? = null
    var backspace: (() -> Unit)? = null
    var reveal: ((Rect) -> Unit)? = null
    private var binding = false
    private var boundText = ""
    private var renderedMarks: List<Mark> = emptyList()
    private var spansDirty = false
    private val overlays = mutableListOf<Any>()
    private val revealCursor = Runnable {
        val lines = layout
        if (isFocused && lines != null && selectionEnd in 0..text.length) {
            val line = lines.getLineForOffset(selectionEnd)
            val top = totalPaddingTop + lines.getLineTop(line)
            val bottom = totalPaddingTop + lines.getLineBottom(line)
            reveal?.invoke(Rect(0f, top.toFloat(), width.toFloat(), bottom.toFloat() + 12f))
        }
    }

    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= 30) {
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        setHorizontallyScrolling(false)
        textSize = if (title) 27f else 17f
        typeface = if (title) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
        setLineSpacing(0f, if (title) 1.08f else 1.28f)
        val padding = (resources.displayMetrics.density * 8).toInt()
        setPadding(0, padding, 0, padding)
        minHeight = padding * 6
        filters = arrayOf(InputFilter { source, start, end, dest, dstart, dend ->
            if (binding) return@InputFilter null
            val limit = if (title) 128 * 1024 else 1024 * 1024
            val tooLong = dest.length - (dend - dstart) + (end - start) > limit
            val invalid = !source.hasValidPairs(start, end) ||
                dstart in 0 until dest.length && dest[dstart].isLowSurrogate() ||
                dend in 0 until dest.length && dest[dend].isLowSurrogate()
            if (tooLong || invalid) {
                val message = if (tooLong) "输入过长，请分到另一篇笔记" else "输入含不完整字符，请重试"
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                dest.subSequence(dstart, dend)
            } else null
        })
        doOnTextChanged { source, start, before, count ->
            if (!binding && source != null) {
                spansDirty = true
                edit?.invoke(start, start + before, source.subSequence(start, start + count).toString())
            }
        }
        doAfterTextChanged {
            if (!binding && spansDirty && renderedMarks.isNotEmpty() && TextUtils.equals(it, boundText)) {
                renderMarks(renderedMarks)
            }
        }
        setOnFocusChangeListener { _, focused ->
            if (focused) {
                focusGained?.invoke()
                reportSelection()
            }
        }
        setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_NEXT && enter != null) {
                enter?.invoke()
                true
            } else false
        }
        setOnKeyListener { _, key, event ->
            val action = when {
                key == KeyEvent.KEYCODE_ENTER && !event.isShiftPressed -> enter
                key == KeyEvent.KEYCODE_DEL && text.isEmpty() -> backspace
                else -> null
            }
            if (event.action == KeyEvent.ACTION_DOWN) action?.invoke()
            action != null
        }
    }

    override fun onTextContextMenuItem(id: Int): Boolean =
        super.onTextContextMenuItem(if (id == android.R.id.paste) android.R.id.pasteAsPlainText else id)

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        if (!binding && isFocused && select != null) reportSelection()
    }

    private fun reportSelection() {
        val start = selectionStart
        val end = selectionEnd
        if (start < 0 || end < 0) return
        select?.invoke(minOf(start, end), maxOf(start, end))
        removeCallbacks(revealCursor)
        post(revealCursor)
    }

    fun focusAt(index: Int) {
        if (!requestFocus()) return
        val offset = index.coerceIn(0, text.length)
        setSelection(if (offset < text.length && text[offset].isLowSurrogate()) offset - 1 else offset)
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
        reportSelection()
    }

    private fun renderMarks(marks: List<Mark>) {
        overlays.forEach { text.removeSpan(it) }
        overlays.clear()
        for (mark in marks) {
            val span = when (mark.style) {
                Style.BOLD -> StyleSpan(Typeface.BOLD)
                Style.ITALIC -> StyleSpan(Typeface.ITALIC)
                Style.UNDERLINE -> UnderlineSpan()
            }
            text.setSpan(span, mark.start, mark.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            overlays += span
        }
        spansDirty = false
        renderedMarks = marks
    }

    fun render(value: String, marks: List<Mark>, checked: Boolean, nextAction: Boolean) {
        val changed = !TextUtils.equals(text, value)
        binding = true
        try {
            val action = if (nextAction) EditorInfo.IME_ACTION_NEXT else EditorInfo.IME_ACTION_NONE
            val options = action or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            if (imeOptions != options) imeOptions = options
            if (paint.isStrikeThruText != checked) {
                paint.isStrikeThruText = checked
                invalidate()
            }
            if (changed) {
                val position = selectionEnd.coerceIn(0, value.length)
                setText(value)
                setSelection(if (value.isTextBoundary(position)) position else position - 1)
            }
            boundText = value
            if (changed || spansDirty || marks != renderedMarks) renderMarks(marks)
        } finally {
            binding = false
        }
        if (changed && isFocused) reportSelection()
    }
}

@Composable
internal fun RichField(
    id: String,
    tag: String,
    hint: String,
    value: String,
    kind: Kind?,
    request: FocusRequest?,
    onFocused: () -> Unit,
    onSelection: (Cursor) -> Unit,
    onInput: (Int, Int, String) -> Unit,
    modifier: Modifier = Modifier,
    marks: List<Mark> = emptyList(),
    checked: Boolean = false,
    onEnter: (() -> Unit)? = null,
    onBackspace: (() -> Unit)? = null,
    onFocusGained: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val foreground = if (checked) colors.onSurfaceVariant.copy(alpha = .70f) else colors.onSurface
    val description = when (kind) {
        null -> "标题"
        Kind.CHECK -> "清单项"
        else -> "正文"
    }
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<NativeField?>(null) }
    AndroidView(
        factory = { NativeField(it, kind == null).also { field -> view = field } },
        modifier = modifier.bringIntoViewRequester(requester),
        update = { field ->
            field.tag = tag
            field.contentDescription = description
            if (field.hint != hint) field.hint = hint
            field.setTextColor(foreground.toArgb())
            field.setHintTextColor(colors.onSurfaceVariant.copy(alpha = .65f).toArgb())
            field.highlightColor = colors.primary.copy(alpha = .3f).toArgb()
            field.enter = onEnter
            field.backspace = onBackspace
            field.focusGained = onFocusGained
            field.edit = onInput
            field.select = { start, end -> onSelection(Cursor(id, start, end)) }
            field.reveal = { area -> scope.launch { requester.bringIntoView(area) } }
            field.render(value, marks, checked, onEnter != null)
        }
    )
    LaunchedEffect(request, view) {
        if (request?.id == id) view?.let {
            withFrameNanos { }
            it.focusAt(request.offset)
            onFocused()
        }
    }
}
