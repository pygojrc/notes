package fish

import androidx.compose.runtime.*
import dev.islan.notes.core.*
import dev.islan.notes.core.editor.*
import dev.islan.notes.core.ink.*
import dev.islan.notes.core.mind.*
import java.awt.*
import java.awt.image.BufferedImage

fun Block.edited(next:String):Block {
    if(next==text)return this
    val prefix=text.commonPrefixWith(next).length
    val suffix=text.substring(prefix).commonSuffixWith(next.substring(prefix)).length
    return replaceText(prefix,text.length-suffix,next.substring(prefix,next.length-suffix))
}

class Draft(private val store:DesktopStore,initial:Note) {
    var note by mutableStateOf(initial)
        private set
    var dirty by mutableStateOf(false)
        private set
    private var checkpoint=true
    private val history=EditHistory(initial)
    var anchor by mutableStateOf(initial.document.blocks.firstOrNull()?.id)
    fun edit(n:Note,remember:Boolean=true) {
        if(n==note)return
        require(n.id==note.id)
        if(remember)history.push(n)
        note=n.copy(updatedAt=System.currentTimeMillis())
        dirty=true
    }
    fun document(doc:Document)=edit(note.copy(document=doc))
    fun replace(b:Block)=document(note.document.updateBlock(b))
    fun add(b:Block) {
        require(!note.document.isMind)
        val old=note.document
        val next=old.insertAfter(anchor,b)
        document(if(b.kind.media && next.blocks.last().id==b.id)next.insertAfter(b.id,Block()) else next)
        anchor=b.id
    }
    fun undo()=edit(history.undo(note),false)
    fun redo()=edit(history.redo(note),false)
    fun flush() {
        if(!dirty)return
        val was=store.note(note.id)
        if(was!=null || note.hasContent()) {
            store.save(note,checkpoint)
            if(was==null || was.changedContent(note))checkpoint=false
        }
        dirty=false
    }
}


fun mapBoxes(doc:Document,all:Boolean=false)=MindTree(doc).layout(showAll=all,gap=12f) { 46f }
fun drawMap(doc:Document,all:Boolean=false):BufferedImage {
    val boxes=mapBoxes(doc,all)
    val w=boxes.maxOf { it.depth }*224+48
    val h=boxes.maxOf { it.top+it.height }.toInt()+52
    val factor=minOf(1.0,kotlin.math.sqrt(24000000.0/(w.toDouble()*h)))
    val result=BufferedImage((w*factor).toInt(),(h*factor).toInt(),BufferedImage.TYPE_INT_RGB)
    val g=result.createGraphics()
    try {
        g.scale(factor,factor)
        g.color=Color(0xf4f7f6)
        g.fillRect(0,0,w,h)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON)
        g.font=Font(Font.SANS_SERIF,Font.PLAIN,16)
        val byId=boxes.associateBy { it.block.id }
        for(b in boxes) {
            val x=24+(b.depth-1)*224
            val y=b.top.toInt()+24
            byId[b.block.parentId]?.let { parent ->
                g.color=Color(0x729e94)
                g.stroke=BasicStroke(2f)
                val py=parent.top.toInt()+47
                g.draw(java.awt.geom.CubicCurve2D.Float((x-36).toFloat(),py.toFloat(),(x-12).toFloat(),py.toFloat(),(x-24).toFloat(),(y+23).toFloat(),x.toFloat(),(y+23).toFloat()))
            }
            g.color=if(b.depth==1)Color(0x17685b) else Color(0xd9ebe6)
            g.fillRoundRect(x,y,188,46,22,22)
            g.color=if(b.depth==1)Color.WHITE else Color(0x193d35)
            var label=b.block.text.ifBlank { "新主题" }.replace('\n',' ')
            if(g.fontMetrics.stringWidth(label)>156) {
                label=label.take(30)
                while(g.fontMetrics.stringWidth(label)>140)label=label.dropLast(1)
                label=label.trimEnd { it.isHighSurrogate() }+"…"
            }
            g.drawString(label,x+14,y+29)
        }
    } finally { g.dispose() }
    return result
}
