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
                    TextButton({ change { pad.step(false) } },enabled=pad.canUndo) { Text("撤销") }
                    TextButton({ change { pad.step(true) } },enabled=pad.canRedo) { Text("重做") }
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
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Brush.entries.forEachIndexed { i,b ->
                        val active=pad.brush==b && !pan
                        val label=listOf("铅笔","钢笔","荧光笔","柔边笔","橡皮")[i]
                        Text(label,Modifier.clip(cut).background(if(active)MaterialTheme.colors.primary else Color.Transparent)
                            .clickable { pad.brush=b;pan=false }.padding(horizontal=11.dp,vertical=9.dp),
                            color=if(active)MaterialTheme.colors.onPrimary else MaterialTheme.colors.onSurface,fontSize=14.sp)
                    }
                    Spacer(Modifier.width(16.dp))
                    listOf(0xff145f59,0xff26323e,0xffc45738,0xff3872ce,0xffffc532).forEachIndexed { i,c ->
                        val selected=pad.color==c.toInt() && pad.brush!=Brush.ERASER
                        Box(Modifier.size(36.dp).semantics { contentDescription=listOf("青色","墨色","红色","蓝色","黄色")[i] }
                            .clickable { if(pad.brush==Brush.ERASER)pad.brush=Brush.PEN;pad.color=c.toInt();pan=false }
                            .padding(3.dp).border(2.dp,if(selected)MaterialTheme.colors.onSurface else Color.Transparent,CircleShape)
                            .padding(4.dp).background(Color(c),CircleShape))
                    }
                    Spacer(Modifier.width(14.dp))
                    Slider(pad.width.toFloat(),{pad.width=it.roundToInt()},Modifier.width(168.dp),valueRange=1f..128f)
                    Text("粗细 ${pad.width}",Modifier.width(82.dp),fontSize=13.sp)
                }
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
