package dev.islan.notes.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.islan.notes.core.Style

internal enum class Tool(val description: String, val style: Style? = null) {
    CHECK("清单"), PHOTO("图片"), INK("涂鸦"), VOICE("录音"), PARAGRAPH("段落"),
    BOLD("加粗", Style.BOLD), ITALIC("斜体", Style.ITALIC), UNDERLINE("下划线", Style.UNDERLINE),
    UNDO("撤销"), REDO("重做")
}

@Composable
internal fun EditorTools(
    styles: Set<Style>?,
    canUndo: Boolean,
    canRedo: Boolean,
    onTool: (Tool) -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 1.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val keyWidth = ((maxWidth - 4.dp) / Tool.entries.size).coerceIn(39.dp, 48.dp)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Tool.entries.forEach { tool ->
                    if (tool == Tool.BOLD || tool == Tool.UNDO) {
                        VerticalDivider(Modifier.height(20.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    val enabled = when (tool) {
                        Tool.UNDO -> canUndo
                        Tool.REDO -> canRedo
                        else -> tool.style == null || styles != null
                    }
                    val active = tool.style != null && styles?.contains(tool.style) == true
                    IconButton(
                        onClick = { onTool(tool) },
                        enabled = enabled,
                        modifier = Modifier.size(width = keyWidth, height = 48.dp).semantics { contentDescription = tool.description },
                        shape = RoundedCornerShape(14.dp),
                        colors = if (active) IconButtonDefaults.filledIconButtonColors()
                        else IconButtonDefaults.iconButtonColors()
                    ) {
                        when (tool) {
                            Tool.BOLD -> Text("B", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                            Tool.ITALIC -> Text("I", fontStyle = FontStyle.Italic, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                            Tool.UNDERLINE -> Text("U", textDecoration = TextDecoration.Underline, fontSize = 18.sp)
                            Tool.PARAGRAPH -> Text("¶", fontSize = 21.sp)
                            else -> ToolGlyph(tool)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolGlyph(tool: Tool) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24f
        fun point(x: Int, y: Int) = Offset(x * unit, y * unit)
        fun line(x: Int, y: Int, x2: Int, y2: Int) =
            drawLine(color, point(x, y), point(x2, y2), 1.9f * unit, StrokeCap.Round)

        if (tool == Tool.VOICE) {
            for ((x, h) in listOf(4 to 2, 8 to 6, 12 to 9, 16 to 4, 20 to 2)) line(x,12-h,x,12+h)
        } else if (tool == Tool.INK) {
            line(4,16,16,4)
            line(16,4,20,8)
            line(20,8,8,20)
            line(8,20,3,21)
            line(3,21,4,16)
            line(13,7,17,11)
            line(13,20,21,20)
        } else if (tool == Tool.CHECK || tool == Tool.PHOTO) {
            drawRoundRect(color, point(3, 3), Size(18 * unit, 18 * unit), CornerRadius(4 * unit),
                style = Stroke(1.8f * unit))
            if (tool == Tool.CHECK) {
                line(7, 12, 10, 15)
                line(10, 15, 17, 8)
            } else {
                drawCircle(color, 1.8f * unit, point(9, 9))
                line(5, 19, 10, 14)
                line(10, 14, 12, 16)
                line(12, 16, 17, 11)
                line(17, 11, 21, 15)
            }
        } else {
            withTransform({ if (tool == Tool.REDO) scale(-1f, 1f, center) }) {
                line(4, 10, 9, 5)
                line(4, 10, 9, 15)
                line(4, 10, 13, 10)
                drawArc(color, -90f, 90f, false, point(5, 10), Size(16 * unit, 16 * unit),
                    style = Stroke(1.9f * unit, cap = StrokeCap.Round))
            }
        }
    }
}
