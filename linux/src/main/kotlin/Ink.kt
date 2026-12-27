package fish

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import dev.islan.notes.core.*
import dev.islan.notes.core.ink.*
import org.jetbrains.skia.*
import kotlin.math.*
import java.io.File
import javax.imageio.ImageIO

class InkView(val page:InkPage,w:Float,h:Float,zoom:Float=1f,dx:Float=0f,dy:Float=0f) {
    val scale=min(w/page.width,h/page.height).coerceAtLeast(.0001f)*zoom.coerceIn(1f,5f)
    val width=page.width*scale
    val height=page.height*scale
    val x=dx.coerceIn(-max(0f,width-w)/2,max(0f,width-w)/2)
    val y=dy.coerceIn(-max(0f,height-h)/2,max(0f,height-h)/2)
    val left=(w-width)/2+x
    val top=(h-height)/2+y
    fun screen(p:InkPoint)=Offset(left+p.x*scale,top+p.y*scale)
    fun contains(px:Float,py:Float)=px in left..left+width && py in top..top+height
    fun point(px:Float,py:Float,pressure:Int=255)=InkPoint(
        ((px-left)/scale).roundToInt().coerceIn(0,page.width),
        ((py-top)/scale).roundToInt().coerceIn(0,page.height),pressure.coerceIn(0,255))
}

class InkPad(val initial:InkPage) {
    private val history=InkHistory(initial)
    var page by mutableStateOf(initial)
        private set
    var brush by mutableStateOf(Brush.PEN)
    private val widths=mutableStateMapOf(Brush.PENCIL to 7,Brush.PEN to 13,Brush.HIGHLIGHTER to 58,Brush.SOFT to 45,Brush.ERASER to 72)
    var width:Int
        get()=widths.getValue(brush)
        set(value) { widths[brush]=value.coerceIn(1,128) }
    private var regular by mutableIntStateOf(0xff20372f.toInt())
    private var marker by mutableIntStateOf(0xffffcb24.toInt())
    var color:Int
        get()=if(brush==Brush.HIGHLIGHTER)marker else regular
        set(value) { if(brush==Brush.HIGHLIGHTER)marker=value else regular=value }
    private val points=mutableStateListOf<InkPoint>()
    private var tool:InkStroke?=null
    val pending get()=if(points.isEmpty())null else tool?.copy(points=points.toList())
    val canUndo get()=page.strokes.isNotEmpty()
    val canRedo get()=history.canRedo
    val dirty get()=page!=initial
    fun down(p:InkPoint) {
        points.clear()
        if(brush==Brush.ERASER && !canUndo)return
        tool=InkStroke(brush,color,width,emptyList())
        points.add(p)
    }
    fun move(p:InkPoint) {
        if(points.isEmpty() || points.last()==p)return
        if(points.size==MAX_STROKE_POINTS) {
            val reduced=points.filterIndexed { index,_ -> index%2==0 }
            points.clear()
            points.addAll(reduced)
        }
        points.add(p)
    }
    fun up(p:InkPoint?=null) {
        if(p!=null)move(p)
        val stroke=pending ?: return
        points.clear()
        try { history.add(stroke) } catch(_:IllegalArgumentException) {
            error("画布已达上限，这一笔未加入。请撤销部分笔迹或另建涂鸦。")
        }
        page=history.page
    }
    fun step(redo:Boolean) {
        if(points.isNotEmpty())return
        if(redo)history.redo() else history.undo()
        page=history.page
    }
}

internal fun Canvas.paper(page:InkPage) {
    Paint().use { p ->
        p.color=0xfffffefa.toInt()
        drawRect(Rect.makeWH(page.width.toFloat(),page.height.toFloat()),p)
        p.color=0xffd0d9d2.toInt()
        p.isAntiAlias=true
        for(x in 24 until page.width step 48)for(y in 24 until page.height step 48)drawCircle(x.toFloat(),y.toFloat(),2.3f,p)
    }
}

internal fun Canvas.trace(s:InkStroke) {
    val pts=s.points
    val first=pts.first()
    val width=s.width.toFloat()
    Paint().use { pen ->
        pen.isAntiAlias=true
        pen.mode=PaintMode.STROKE
        pen.strokeCap=PaintStrokeCap.ROUND
        pen.strokeJoin=PaintStrokeJoin.ROUND
        pen.color=s.color
        Path().use { path ->
            path.moveTo(first.x.toFloat(),first.y.toFloat())
            for(i in 1 until pts.size) {
                val a=pts[i-1]
                val b=pts[i]
                path.quadTo(a.x.toFloat(),a.y.toFloat(),(a.x+b.x)/2f,(a.y+b.y)/2f)
            }
            path.lineTo(pts.last().x+.01f,pts.last().y.toFloat())
            fun layer(scale:Float,opacity:Int) {
                pen.strokeWidth=width*scale
                pen.alpha=opacity
                if(pts.size==1)drawPoint(first.x.toFloat(),first.y.toFloat(),pen) else drawPath(path,pen)
            }
            when(s.brush) {
                Brush.PENCIL -> {
                    layer(.94f,48)
                    layer(.53f,96)
                    if(pts.size==1)layer(.21f,88)
                    else {
                        val unit=max(1.4f,width*.065f)
                        repeat(9) { i ->
                            PathEffect.makeDash(floatArrayOf(unit*(2+i%3),unit*1.4f,unit*.8f,unit*2,unit*3,unit*(1+i%2)),unit*i*1.73f).use { grain ->
                                pen.pathEffect=grain
                                save()
                                val offset=width*(i-4)*.097f
                                translate(offset,offset*.78f)
                                layer(.098f,68+i%3*21)
                                restore()
                                pen.pathEffect=null
                            }
                        }
                    }
                }
                Brush.PEN -> {
                    if(pts.all { it.pressure==first.pressure })layer(.36f+.64f*first.pressure/255f,255)
                    else {
                        var x=first.x.toFloat()
                        var y=first.y.toFloat()
                        pts.forEachIndexed { i,a ->
                            val b=pts.getOrElse(i+1) { a }
                            path.rewind()
                            path.moveTo(x,y)
                            x=(a.x+b.x)/2f
                            y=(a.y+b.y)/2f
                            path.quadTo(a.x.toFloat(),a.y.toFloat(),x,y)
                            pen.strokeWidth=width*(.36f+.64f*a.pressure/255f)
                            drawPath(path,pen)
                        }
                    }
                }
                Brush.HIGHLIGHTER -> { pen.strokeCap=PaintStrokeCap.SQUARE;layer(1f,94) }
                Brush.SOFT -> for(i in 16 downTo 1)layer(i*.1f,5+(16-i)*2)
                Brush.ERASER -> { pen.blendMode=BlendMode.CLEAR;layer(1f,255) }
            }
        }
    }
}

class InkRaster(private val paper:InkPage):AutoCloseable {
    private val layer=Surface.makeRasterN32Premul(paper.width,paper.height)
    private var previous:InkPage?=null
    private var image:Image?=null
    fun render(page:InkPage):Image {
        val old=previous
        if(old===page)return requireNotNull(image)
        image?.close()
        val appended=old!=null && page.strokes.size==old.strokes.size+1 && old.strokes.indices.all { old.strokes[it]===page.strokes[it] }
        if(appended)layer.canvas.trace(page.strokes.last()) else {
            layer.canvas.clear(0)
            page.strokes.forEach { layer.canvas.trace(it) }
        }
        previous=page
        return layer.makeImageSnapshot().also { image=it }
    }
    override fun close() { image?.close();layer.close() }
}

fun inkPng(page:InkPage):ByteArray=Surface.makeRasterN32Premul(page.width,page.height).use { output ->
    output.canvas.paper(page)
    InkRaster(page).use { output.canvas.drawImage(it.render(page),0f,0f) }
    output.makeImageSnapshot().use { image ->
        requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
    }
}

fun drawInk(page:InkPage)=ImageIO.read(inkPng(page).inputStream())

fun saveDrawing(w:Workspace,d:Draft,id:String,page:InkPage) {
    val source=page.encode()
    val next=Block(id=id,kind=Kind.INK,sourceHash=w.db.attach(source,INK_MIME),hash=w.db.attach(inkPng(page)))
    if(d.note.document.blocks.any { it.id==id })d.replace(next) else d.add(next)
    w.flush()
}

fun Workspace.startInk(original:Block?) {
    guard {
        val source=original?.let { decodeInk(db.blobs.resolve(requireNotNull(it.sourceHash)).readBytes()) }
        ink=original
        inkOriginal=source ?: InkPage(landscape=true)
        message=""
        dialog="涂鸦"
    }
}

class InkRecovery(root:File) {
    private val file=root.resolve("unfinished.ink")
    val exists get()=file.isFile
    fun read():InkPage {
        require(file.length() in 1L..MAX_INK_BYTES.toLong())
        return decodeInk(file.readBytes())
    }
    fun save(page:InkPage) {
        if(page.strokes.isEmpty())clear() else atomicFile(file) { it.write(page.encode()) }
    }
    fun clear() { java.nio.file.Files.deleteIfExists(file.toPath()) }
}

fun exportPaper(page:InkPage,file:File) {
    atomicFile(file) { it.write(inkPng(page)) }
}
