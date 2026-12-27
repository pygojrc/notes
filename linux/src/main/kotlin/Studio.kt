@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package fish

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import dev.islan.notes.core.newId
import dev.islan.notes.core.ink.*
import java.awt.Cursor
import kotlin.math.roundToInt
import kotlin.math.pow

private val labels = mapOf(
    Brush.PENCIL to "铅笔", Brush.PEN to "钢笔", Brush.HIGHLIGHTER to "荧光笔",
    Brush.SOFT to "柔边画笔", Brush.ERASER to "橡皮擦"
)

private val shapes = mapOf(
    Brush.PENCIL to "M4 20L5 14L16 3L21 8L10 19Z M13 6L18 11 M5 14L10 19 M4 20H7",
    Brush.PEN to "M3 21L6 10L14 6L18 10L14 18Z M14 6L17 3L21 7L18 10 M4 20L10 14 M10 14L11 13",
    Brush.HIGHLIGHTER to "M8 12L17 3L22 8L13 17Z M9 13L5 17L8 20L12 16 M3 21H20",
    Brush.SOFT to "M8 14Q9 10 19 3Q22 2 21 5Q16 15 12 16 M8 14Q5 14 5 17Q5 20 2 20Q10 23 12 16Z",
    Brush.ERASER to "M3 14L14 3L22 11L13 20H9Z M8 9L16 17 M13 20H22"
)

@Composable
private fun LineIcon(data: String) {
    val path = remember(data) { PathParser().parsePathString(data).toPath() }
    val color = LocalContentColor.current
    Canvas(Modifier.size(25.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val inkColors = listOf(
    "墨黑" to 0xff20372f.toInt(), "松绿" to 0xff158366.toInt(),
    "蔚蓝" to 0xff2e73c0.toInt(), "藤紫" to 0xff8257b7.toInt(),
    "莓红" to 0xffcf3e56.toInt(), "柿橙" to 0xfff17a32.toInt(),
    "日光" to 0xffffcb24.toInt()
)

@Composable
private fun DrawingTools(pad:InkPad,pan:Boolean,draw:()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=14.dp,vertical=6.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Brush.entries.forEach { tool ->
            val active=!pan && pad.brush==tool
            val tint=if(active)MaterialTheme.colors.primary else MaterialTheme.colors.onSurface.copy(alpha=.78f)
            Column(Modifier.width(74.dp).clip(RoundedCornerShape(13.dp))
                .background(if(active)tint.copy(alpha=.16f) else Color.Transparent)
                .selectable(active,role=Role.RadioButton) { pad.brush=tool;draw() }
                .padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                CompositionLocalProvider(LocalContentColor provides tint) {
                    LineIcon(shapes.getValue(tool))
                    Text(labels.getValue(tool),fontSize=13.sp)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Divider(Modifier.width(1.dp).height(36.dp))
        Spacer(Modifier.width(12.dp))
        inkColors.forEach { (name,c) ->
            val chosen=pad.color==c && pad.brush!=Brush.ERASER
            Box(Modifier.size(36.dp).semantics { contentDescription=name }
                .selectable(chosen,role=Role.RadioButton) { if(pad.brush==Brush.ERASER)pad.brush=Brush.PEN;pad.color=c;draw() }
                .padding(2.dp).border(2.dp,if(chosen)MaterialTheme.colors.onSurface else Color.Transparent,CircleShape)
                .padding(4.dp).background(Color(c),CircleShape))
        }
        Spacer(Modifier.width(16.dp))
        val swatch=remember(pad.brush,pad.width,pad.color) {
            InkStroke(pad.brush,pad.color,pad.width,listOf(InkPoint(72,92,255),InkPoint(144,12,255),InkPoint(228,91,255),InkPoint(300,30,255)))
        }
        Canvas(Modifier.size(96.dp,46.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xfffffefa))) {
            drawIntoCanvas { canvas ->
                val g=canvas.nativeCanvas
                g.save()
                g.scale(size.width/372f,size.width/372f)
                g.translate(0f,32f)
                if(swatch.brush==Brush.ERASER) {
                    g.saveLayer(0f,-32f,372f,150f,null)
                    g.clear(0xff859894.toInt())
                }
                g.trace(swatch)
                if(swatch.brush==Brush.ERASER)g.restore()
                g.restore()
            }
        }
        Spacer(Modifier.width(6.dp))
        Slider(pad.width.toFloat(),{pad.width=it.roundToInt()},Modifier.width(144.dp).semantics { contentDescription="笔画粗细" },valueRange=1f..128f)
        Text("粗细 ${pad.width}",Modifier.width(72.dp),fontSize=13.sp)
    }
}

@Composable
fun InkPanel(w:Workspace,d:Draft,window:java.awt.Frame) {
    val recovery=remember { InkRecovery(w.db.root) }
    var recover by remember { mutableStateOf(recovery.exists) }
    var pad by remember { mutableStateOf(InkPad(w.inkOriginal)) }
    var target by remember { mutableStateOf(w.ink?.id ?: newId()) }
    var recovered by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    var pan by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val focus=remember { FocusRequester() }
    val page=pad.page
    val view=InkView(page,size.width.toFloat(),size.height.toFloat(),zoom,shift.x,shift.y)
    val raster=remember(page.landscape) { InkRaster(page) }
    DisposableEffect(raster) { onDispose { raster.close() } }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun change(action:()->Unit) {
        val before=pad.page
        w.guard {
            action()
            if(before!==pad.page) {
                if(pad.dirty || recovered)recovery.save(pad.page) else recovery.clear()
            }
        }
    }
    fun exit() {
        if(recover || (!pad.dirty && !recovered))w.dismiss() else cancel=true
    }
    fun resize(next:Float,anchor:Offset=Offset(size.width/2f,size.height/2f)) {
        val value=next.coerceIn(1f,5f)
        val ratio=value/zoom
        val offset=anchor-Offset(size.width/2f,size.height/2f)
        shift=if(value==1f)Offset.Zero else offset+(Offset(view.x,view.y)-offset)*ratio
        zoom=value
        if(zoom==1f)pan=false
    }
    fun finish() {
        if(pad.page.strokes.isEmpty() || pad.pending!=null)return
        w.guard {
            if(pad.dirty || recovered || w.ink==null)saveDrawing(w,d,target,pad.page)
            recovery.clear()
            w.dismiss()
        }
    }
    Surface(Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { e ->
        when {
            e.type!=KeyEventType.KeyDown -> false
            e.key==Key.Escape -> { if(cancel)cancel=false else exit();true }
            recover || cancel -> false
            e.isCtrlPressed && e.key==Key.Z -> { change { pad.step(e.isShiftPressed) };true }
            e.isCtrlPressed && e.key==Key.Y -> { change { pad.step(true) };true }
            e.isCtrlPressed && e.key==Key.S -> { finish();true }
            else -> false
        }
    }.focusable()) {
        Column(Modifier.fillMaxSize()) {
            if(recover) {
                Text("发现未完成的本机涂鸦。恢复会在当前笔记中新建一幅，保留已有原稿。",Modifier.padding(20.dp))
                Row(Modifier.padding(horizontal=16.dp)) {
                    Button({ w.guard {
                        val loaded=recovery.read()
                        pad=InkPad(loaded)
                        target=newId()
                        recovered=true
                        recover=false
                    } }) { Text("恢复草稿") }
                    Act("放弃草稿") { w.guard { recovery.clear();recover=false } }
                    Act("返回") { w.dismiss() }
                }
            } else if(cancel) {
                Text("如何处理未完成的涂鸦？原笔记不会更改。",Modifier.padding(20.dp))
                Row(Modifier.padding(horizontal=16.dp)) {
                    Button({ cancel=false }) { Text("继续绘制") }
                    if(page.strokes.isNotEmpty())Act("保留草稿并退出") { w.guard { recovery.save(page);w.dismiss() } }
                    Act("放弃修改") { w.guard { recovery.clear();w.dismiss() } }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    TextButton({ exit() }) { Text("取消") }
                    TextButton({ change { pad.step(false) } },enabled=pad.canUndo) { LineIcon("M9 5L3 11L9 17 M4 11H14Q21 11 21 19");Text("撤销") }
                    TextButton({ change { pad.step(true) } },enabled=pad.canRedo) { LineIcon("M15 5L21 11L15 17 M20 11H10Q3 11 3 19");Text("重做") }
                    Spacer(Modifier.weight(1f))
                    Act("－") { resize(zoom/1.25f) }
                    Act("${(zoom*100).roundToInt()}% · 适应") { resize(1f) }
                    Act("＋") { resize(zoom*1.25f) }
                    TextButton({ pan=!pan },enabled=zoom>1f) { Text(if(pan)"✓ 移动" else "移动") }
                    Spacer(Modifier.weight(1f))
                    Act("导出 PNG") { w.guard { w.pick(window,"涂鸦.png")?.let { exportPaper(page,it) } } }
                    Button({ finish() },enabled=page.strokes.isNotEmpty()) { Text("完成") }
                }
                Divider()
                DrawingTools(pad,pan) { pan=false }
            }
            if(w.message.isNotEmpty())Row(verticalAlignment=Alignment.CenterVertically) {
                Text(w.message,Modifier.weight(1f),color=MaterialTheme.colors.error)
                Act("关闭") { w.message="" }
            }
            if(!recover && !cancel) {
                val current by rememberUpdatedState(view)
                Canvas(Modifier.weight(1f).fillMaxWidth().background(if(w.dark)Color(0xff101615) else Color(0xffdee6e4))
                    .onSizeChanged { size=it }.clipToBounds()
                    .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(if(pan)Cursor.MOVE_CURSOR else Cursor.CROSSHAIR_CURSOR)))
                    .onPointerEvent(PointerEventType.Scroll) { e ->
                        val a=e.changes.firstOrNull() ?: return@onPointerEvent
                        if(pad.pending==null)resize(zoom*1.15f.pow(-a.scrollDelta.y.coerceIn(-4f,4f)),a.position)
                        a.consume()
                    }
                    .pointerInput(pad,pan,size) {
                        awaitEachGesture {
                            val down=awaitFirstDown(requireUnconsumed=false)
                            val area=current
                            down.consume()
                            if(!area.contains(down.position.x,down.position.y) && !pan)return@awaitEachGesture
                            fun sample(c:PointerInputChange):InkPoint {
                                val pressure=if(c.type==PointerType.Stylus && c.pressed && c.pressure.isFinite())
                                    (255*c.pressure).roundToInt() else if(c.type==PointerType.Stylus)pad.pending?.points?.lastOrNull()?.pressure ?: 255 else 255
                                return area.point(c.position.x,c.position.y,pressure)
                            }
                            if(!pan)pad.down(sample(down))
                            try {
                                while(true) {
                                    val c=awaitPointerEvent().changes.firstOrNull { it.id==down.id } ?: break
                                    c.consume()
                                    if(pan)shift=Offset(area.x,area.y)+(c.position-down.position)
                                    else pad.move(sample(c))
                                    if(!c.pressed)break
                                }
                            } finally {
                                if(!pan)change { pad.up() }
                            }
                        }
                    }) {
                    drawIntoCanvas { canvas ->
                        val g=canvas.nativeCanvas
                        g.save()
                        try {
                            g.translate(view.left,view.top)
                            g.scale(view.scale,view.scale)
                            g.clipRect(org.jetbrains.skia.Rect.makeWH(page.width.toFloat(),page.height.toFloat()))
                            g.paper(page)
                            val pending=pad.pending
                            val erase=pending?.brush==Brush.ERASER
                            if(erase)g.saveLayer(0f,0f,page.width.toFloat(),page.height.toFloat(),null)
                            g.drawImage(raster.render(page),0f,0f)
                            if(pending!=null)g.trace(pending)
                            if(erase)g.restore()
                        } finally { g.restore() }
                    }
                }
            }
        }
    }
}
