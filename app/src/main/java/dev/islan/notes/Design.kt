package dev.islan.notes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.*

private val light = lightColorScheme(
    primary = Color(0xFF146354), onPrimary = Color.White,
    secondary = Color(0xFF94603A), tertiary = Color(0xFFB65B2F),
    primaryContainer = Color(0xFFCDECE0), onPrimaryContainer = Color(0xFF104F42),
    secondaryContainer = Color(0xFFCDECE0), onSecondaryContainer = Color(0xFF104F42),
    surfaceContainerHigh = Color(0xFFFFFEFA),
    background = Color(0xFFF5F6F1), surface = Color(0xFFFFFEFA),
    surfaceContainerLow = Color(0xFFF2F4EE), surfaceContainer = Color(0xFFE9EDE6),
    onBackground = Color(0xFF1C302A), onSurface = Color(0xFF1C302A),
    onSurfaceVariant = Color(0xFF52655E), outlineVariant = Color(0xFFDCE2D9)
)
private val dark = darkColorScheme(
    primary = Color(0xFF9EDCC6), onPrimary = Color(0xFF083D33),
    secondary = Color(0xFFFFC292), tertiary = Color(0xFFFFB078),
    primaryContainer = Color(0xFF214F44), onPrimaryContainer = Color(0xFFCDECE0),
    secondaryContainer = Color(0xFF214F44), onSecondaryContainer = Color(0xFFCDECE0),
    surfaceContainerHigh = Color(0xFF263731),
    background = Color(0xFF101815), surface = Color(0xFF1C2723),
    surfaceContainerLow = Color(0xFF1B2722), surfaceContainer = Color(0xFF263731),
    onBackground = Color(0xFFEBF1EB), onSurface = Color(0xFFEBF1EB),
    onSurfaceVariant = Color(0xFFB7C7BF), outlineVariant = Color(0xFF384D44)
)

@Composable
fun XiaoyuTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val night = appearance == Appearance.DARK || appearance == Appearance.SYSTEM && isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (night) dark else light, content = content)
}

private val paper = listOf(0xFFFFFEFA, 0xFFFFE7D5, 0xFFFFEFBF, 0xFFDCF0E4, 0xFFDDEBF9, 0xFFECE3F7)
private val ink = listOf(0xFF1C2723, 0xFF472F27, 0xFF403920, 0xFF1B3A30, 0xFF213445, 0xFF382F47)
val colorNames = listOf("素纸", "杏桃", "麦芽", "薄荷", "晴空", "藤萝")

@Composable
fun paperColor(index: Int): Color {
    val palette = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) ink else paper
    return Color(palette.getOrElse(index) { palette.first() })
}

fun dateLabel(time: Long, full: Boolean = false): String {
    val now = Calendar.getInstance()
    val date = Calendar.getInstance().apply { timeInMillis = time }
    val pattern = when {
        full -> "yyyy年M月d日 HH:mm"
        date.get(Calendar.YEAR) != now.get(Calendar.YEAR) -> "yyyy/M/d"
        date.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) -> "HH:mm"
        else -> "M月d日"
    }
    return SimpleDateFormat(pattern, Locale.CHINA).format(Date(time))
}

enum class Glyph(val lines: String) {
    Grid("M4 4H10V10H4Z M14 4H20V10H14Z M4 14H10V20H4Z M14 14H20V20H14Z"),
    Rows("M4 5H20V10H4Z M4 14H20V19H4Z"),
    Sort("M4 6H20 M4 12H15 M4 18H10"),
    Folder("M3 6Q3 4 5 4H10L12 7H19Q21 7 21 9V18Q21 20 19 20H5Q3 20 3 18Z M3 10H21"),
    History("M3 11C4 2 15 0 20 8C24 17 14 25 6 19 M3 5V11H9 M12 7V13L16 15"),
    Pin("M9 3H18 M10 3L9 10L5 14H20L16 10L15 3 M12.5 14V21"),
    Archive("M3 4H21V9H3Z M5 9V20H19V9 M10 13H14"),
    Colors("M12 3C1 3 0 18 10 21Q14 22 14 18Q13 15 17 15C24 15 22 3 12 3Z M7.5 10V10.5 M11 7V7.5 M16 8V8.5 M7.5 15V15.5"),
    Clock("M12 3A9 9 0 1 1 11.99 3 M12 7V12L16 14"),
    Picture("M3 4H21V20H3Z M3 17L8 12L12 16L16 11L21 16 M8 8V8.5"),
    Tasks("M3 6L5 8L9 4 M12 6H21 M3 16L5 18L9 14 M12 16H21"),
    Save("M12 3V15 M7 10L12 15L17 10 M4 15V20H20V15"),
    Upload("M12 15V3 M7 8L12 3L17 8 M4 15V20H20V15"),
    Page("M5 3H14L19 8V21H5Z M14 3V8H19 M9 12H15 M9 16H14")
}

@Composable
fun Symbol(glyph: Glyph, modifier: Modifier = Modifier, label: String? = null, tint: Color = LocalContentColor.current) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.lines).toPath() }
    Canvas(modifier.size(23.dp).semantics { if (label != null) contentDescription = label }) {
        scale(size.minDimension / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun GlyphButton(glyph: Glyph, label: String, onClick: () -> Unit) {
    IconButton(onClick) { Symbol(glyph, label = label) }
}
