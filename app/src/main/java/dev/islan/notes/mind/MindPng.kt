package dev.islan.notes.mind

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.islan.notes.core.Note
import dev.islan.notes.core.mind.MindTree
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.sqrt

private const val NODE_WIDTH = 248
private const val STEP = 320
private const val PAD = 20

private fun label(text: String, width: Int, size: Float, bold: Boolean): StaticLayout {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        color = if (bold) 0xFF533318.toInt() else 0xFF1C302A.toInt()
    }
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(true)
        .setLineSpacing(3f, 1f).build()
}

internal fun mindPng(note: Note): ByteArray {
    val tree = MindTree(note.document)
    val labels = note.document.blocks.associate { node ->
        val main = node.parentId == null
        node.id to label(node.text, NODE_WIDTH - 2 * PAD, if (main) 24f else 21f, main)
    }
    val boxes = tree.layout(showAll = true, gap = 26f) { node ->
        maxOf(80f, labels.getValue(node.id).height + PAD * 2f)
    }
    val byId = boxes.associateBy { it.block.id }
    val width = (boxes.maxOf { it.depth } - 1) * STEP + NODE_WIDTH + PAD * 4
    val title = note.title.takeIf { it.isNotBlank() }?.let { label(it, width - PAD * 4, 30f, true) }
    val header = (title?.height?.plus(PAD) ?: 0) + PAD * 2
    val height = boxes.maxOf { it.top + it.height } + header + PAD * 2
    val pixelBudget = minOf(8_000_000L, Runtime.getRuntime().maxMemory() / 36)
    val scale = minOf(1.6f, 16000f / maxOf(width.toFloat(), height), sqrt(pixelBudget / (width * height)))
    require(scale >= .32f) { "导图尺寸过大，请导出 Markdown" }
    val bitmap = Bitmap.createBitmap(ceil(width * scale).toInt(), ceil(height * scale).toInt(), Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFFF5F6F1.toInt())
        canvas.scale(scale, scale)
        canvas.translate(PAD * 2f, PAD * 2f)
        title?.draw(canvas)
        canvas.translate(0f, header - PAD * 2f)
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF75A593.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        for (box in boxes) {
            val parent = box.block.parentId?.let { byId.getValue(it) } ?: continue
            val right = (box.depth - 1) * STEP.toFloat()
            val left = right - STEP + NODE_WIDTH
            val mid = (left + right) / 2
            val y1 = parent.top + parent.height / 2
            val y2 = box.top + box.height / 2
            val path = Path().apply {
                moveTo(left, y1)
                cubicTo(mid, y1, mid, y2, right, y2)
            }
            canvas.drawPath(path, brush)
        }
        for (box in boxes) {
            val x = (box.depth - 1) * STEP.toFloat()
            val rect = RectF(x, box.top, x + NODE_WIDTH, box.top + box.height)
            brush.style = Paint.Style.FILL
            brush.color = if (box.depth == 1) 0xFFFFD7AD.toInt() else 0xFFFFFEFA.toInt()
            canvas.drawRoundRect(rect, 22f, 22f, brush)
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = 1.5f
            brush.color = if (box.depth == 1) 0xFFF1AF77.toInt() else 0xFFBED7CD.toInt()
            canvas.drawRoundRect(rect, 22f, 22f, brush)
            val text = labels.getValue(box.block.id)
            canvas.save()
            canvas.translate(x + PAD, box.top + (box.height - text.height) / 2)
            text.draw(canvas)
            canvas.restore()
        }
        return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}
