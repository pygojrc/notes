package dev.islan.notes.ink

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import dev.islan.notes.core.ink.Brush
import dev.islan.notes.core.ink.InkPage
import dev.islan.notes.core.ink.InkStroke
import java.io.ByteArrayOutputStream

internal fun InkPage.raster(): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    for (stroke in strokes) canvas.drawStroke(stroke)
    return bitmap
}

internal fun Canvas.drawPaper(page: InkPage) {
    drawColor(Color.rgb(255, 254, 250))
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(208, 217, 210) }
    for (x in 24 until page.width step 48) {
        for (y in 24 until page.height step 48) drawCircle(x.toFloat(), y.toFloat(), 2.3f, ink)
    }
}

internal fun Canvas.drawStroke(stroke: InkStroke) {
    val points = stroke.points
    if (points.isEmpty()) return
    val tip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = stroke.color
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    val width = stroke.width.toFloat()
    val first = points.first()
    val path = Path().apply {
        moveTo(first.x.toFloat(), first.y.toFloat())
        var before = first
        for (index in 1..points.lastIndex) {
            val next = points[index]
            quadTo(before.x.toFloat(), before.y.toFloat(), (before.x + next.x) / 2f, (before.y + next.y) / 2f)
            before = next
        }
        lineTo(before.x.toFloat() + .01f, before.y.toFloat())
    }

    fun layer(scale: Float, opacity: Int) {
        tip.strokeWidth = width * scale
        tip.alpha = opacity
        if (points.size == 1) drawPoint(first.x.toFloat(), first.y.toFloat(), tip)
        else drawPath(path, tip)
    }

    when (stroke.brush) {
        Brush.PENCIL -> {
            layer(.96f, 62)
            layer(.58f, 146)
            save()
            translate(width * .33f, 0f)
            layer(.12f, 94)
            restore()
        }
        Brush.PEN -> {
            if (points.all { it.pressure == first.pressure }) {
                layer(.36f + .64f * first.pressure / 255f, 255)
            } else {
                val segment = Path()
                var x = first.x.toFloat()
                var y = first.y.toFloat()
                points.forEachIndexed { i, point ->
                    val next = points.getOrElse(i + 1) { point }
                    val endX = (point.x + next.x) / 2f
                    val endY = (point.y + next.y) / 2f
                    tip.strokeWidth = width * (.36f + .64f * point.pressure / 255f)
                    segment.rewind()
                    segment.moveTo(x, y)
                    segment.quadTo(point.x.toFloat(), point.y.toFloat(), endX, endY)
                    drawPath(segment, tip)
                    x = endX
                    y = endY
                }
            }
        }
        Brush.HIGHLIGHTER -> {
            tip.strokeCap = Paint.Cap.SQUARE
            layer(1f, 94)
        }
        Brush.SOFT -> {
            for (i in 8 downTo 1) layer(i * .2f, 12 + (8 - i) * 6)
        }
        Brush.ERASER -> {
            tip.blendMode = BlendMode.CLEAR
            layer(1f, 255)
        }
    }
}

internal fun InkPage.preview(layer: Bitmap): ByteArray {
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        Canvas(output).apply {
            drawPaper(this@preview)
            drawBitmap(layer, 0f, 0f, null)
        }
        return ByteArrayOutputStream().use { bytes ->
            check(output.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            bytes.toByteArray()
        }
    } finally {
        output.recycle()
    }
}
