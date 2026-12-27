package fish

import androidx.compose.runtime.*
import androidx.compose.material.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import dev.islan.notes.core.*
import dev.islan.notes.core.editor.*
import dev.islan.notes.core.mind.*
import java.awt.Frame
import java.io.File
import kotlinx.coroutines.delay

import dev.islan.notes.core.ink.*
import dev.islan.notes.core.ink.Brush
import javax.imageio.ImageIO
import java.io.ByteArrayOutputStream

@Composable fun Act(label:String,fn:()->Unit) {
    Text(label,Modifier.clip(cut).clickable { fn() }.padding(horizontal=9.dp,vertical=10.dp),fontSize=14.sp,color=MaterialTheme.colors.primary)
}

class FormattingSelection {
    private var pending: Pair<Block,TextRange>?=null
    fun clear() { pending=null }
    fun observe(b:Block,r:TextRange) {
        if(!r.collapsed)pending=b to r
    }
    fun applyTo(b:Block,style:Style):Block {
        val r=requireNotNull(pending?.takeIf { it.first.id==b.id && it.first.text==b.text }?.second) { "请先选中正文" }
        return b.toggleStyle(style,r.min,r.max)
    }
}

@Composable fun EditorPane(w:Workspace,d:Draft,window:Frame) {
    val n=d.note
    val doc=n.document
    val mind=doc.isMind
    val trashed=n.deletedAt!=null
    val selection=remember { FormattingSelection() }
    val color=MaterialTheme.colors.onSurface
    val primary=MaterialTheme.colors.primary
    fun selected()=doc.blocks.firstOrNull { it.id==d.anchor } ?: doc.blocks.first()
    fun action(f:()->Unit) { w.guard(f) }
    Column(Modifier.fillMaxSize().padding(horizontal=20.dp,vertical=14.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(if(d.dirty)"未保存" else if(!n.hasContent())"新笔记" else "已保存",Modifier.weight(1f),fontSize=12.sp,color=primary)
            if(trashed) {
                Act("恢复") { action { w.change(Change.Restore) } }
                Act("永久删除") { w.dialog="永久删除" }
            } else {
                Act(if(n.favorite)"★ 已收藏" else "☆ 收藏") { action { w.change(Change.Favorite(!n.favorite)) } }
                Act("历史") { action { w.flush(); w.dialog="历史" } }
                Act("整理") { w.dialog="整理" }
                Act("更多") { w.dialog="更多" }
            }
        }
        BasicTextField(n.title,{ d.edit(n.copy(title=it)) },Modifier.fillMaxWidth().onFocusChanged { if(it.isFocused)selection.clear() }.padding(vertical=12.dp),readOnly=trashed,
            textStyle=TextStyle(color=color,fontSize=26.sp,fontWeight=FontWeight.Bold),cursorBrush=SolidColor(primary),
            decorationBox={ if(n.title.isEmpty())Text("标题",color=color.copy(.38f),fontSize=26.sp); it() })
        Text(stamp(n.updatedAt)+"   "+w.folders.firstOrNull { it.id==n.folderId }?.name.orEmpty()+"   "+n.tags.joinToString(" ") { "#$it" },
            color=color.copy(.64f),fontSize=12.sp)
        if(!trashed) {
            Row(Modifier.padding(vertical=8.dp).horizontalScroll(rememberScrollState())) {
                if(mind) {
                    val tree=MindTree(doc)
                    val id=selected().id
                    fun apply(result:TreeEdit) { d.document(result.document); d.anchor=result.selected }
                    Act(if(w.map)"大纲" else "导图") { w.map=!w.map }
                    Act("＋子级") { action { apply(tree.addChild(id)) } }
                    Act("＋同级") { action { apply(tree.addSibling(id)) } }
                    Act("缩进") { action { apply(tree.indent(id)) } }
                    Act("提升") { action { apply(tree.outdent(id)) } }
                    Act("↑") { action { apply(tree.move(id,-1)) } }
                    Act("↓") { action { apply(tree.move(id,1)) } }
                    Act("折叠") { action { apply(tree.toggle(id)) } }
                    Act("移除") { action { apply(tree.remove(id)) } }
                    Act("PNG") { action { w.pick(window,"思维导图.png")?.let { f -> atomicFile(f) { check(ImageIO.write(drawMap(doc,true),"png",it)) } } } }
                } else {
                    listOf("粗体" to Style.BOLD,"斜体" to Style.ITALIC,"下划线" to Style.UNDERLINE).forEach { (name,style) ->
                        Act(name) { action {
                            val b=selected()
                            d.replace(selection.applyTo(b,style))
                            w.message=""
                        } }
                    }
                    Act("清单") { d.document(doc.addCheck(d.anchor)) }
                    Act("段落") { d.add(Block()) }
                    Act("图片") { action { w.pick(window)?.let(w::picture) } }
                    Act("涂鸦") { w.ink=null; w.dialog="涂鸦" }
                    Act("录音") { w.dialog="录音" }
                }
                Act("撤销") { d.undo() }
                Act("重做") { d.redo() }
            }
        }
        Divider()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical=12.dp)) {
            if(!trashed && !mind && doc.blocks.singleOrNull()?.let { it.kind==Kind.TEXT && it.text.isEmpty() }==true) {
                Act("创建思维笔记") { d.document(Document(blocks=listOf(Block(kind=Kind.MIND)))) }
            }
            if(mind && w.map) {
                val image=remember(doc) { drawMap(doc).toComposeImageBitmap() }
                var scale by remember { mutableStateOf(1f) }
                Slider(scale,{scale=it},valueRange=.4f..2f)
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    Image(image,"思维导图",Modifier.size((image.width*scale).dp,(image.height*scale).dp)
                        .pointerInput(doc,scale) { detectTapGestures { p ->
                            val x=p.x/size.width*image.width
                            val y=p.y/size.height*image.height
                            mapBoxes(doc).firstOrNull { (it.depth-1)*224+24<=x && x<=(it.depth-1)*224+212 && y in it.top+24..it.top+70 }?.let { d.anchor=it.block.id }
                        } })
                }
            }
            val tree=if(mind)MindTree(doc) else null
            val visible=if(mind && w.map)listOf(selected()) else tree?.visible ?: doc.blocks
            visible.forEach { b -> key(b.id) {
                val indent=if(tree==null||w.map)0 else tree.level(b.id)-1
                Row(Modifier.fillMaxWidth().padding(start=(indent*14).dp,top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(b.kind==Kind.CHECK)Checkbox(b.checked,{d.replace(b.copy(checked=it))},enabled=!trashed)
                    if(mind)Act(if(b.collapsed)"▸" else if(b.id==d.anchor)"●" else "○") { d.anchor=b.id }
                    Box(Modifier.weight(1f)) {
                        when(b.kind) {
                            Kind.IMAGE,Kind.INK -> {
                                val img=remember(b.hash) { org.jetbrains.skia.Image.makeFromEncoded(w.db.blobs.resolve(b.hash!!).readBytes()).toComposeImageBitmap() }
                                Image(img,"笔记图片",Modifier.fillMaxWidth().heightIn(max=380.dp).clickable(enabled=b.kind==Kind.INK && !trashed) { w.ink=b; w.dialog="涂鸦" })
                            }
                            Kind.VOICE -> Wave(w.audio,w.db.blobs.resolve(b.hash!!),b) {w.message=it}
                            else -> {
                                var v by remember { mutableStateOf(TextFieldValue(b.text)) }
                                val reveal=remember { BringIntoViewRequester() }
                                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                                var editing by remember { mutableStateOf(false) }
                                LaunchedEffect(layout,v.selection,editing) {
                                    val text=layout ?: return@LaunchedEffect
                                    if(editing && text.layoutInput.text.text==v.text) {
                                        withFrameNanos { }
                                        val caret=text.getCursorRect(v.selection.end.coerceIn(0,v.text.length))
                                        reveal.bringIntoView(caret.copy(bottom=caret.bottom+caret.height))
                                    }
                                }
                                val styled=buildAnnotatedString {
                                    append(b.text)
                                    b.marks.forEach { m -> addStyle(when(m.style) {
                                        Style.BOLD -> SpanStyle(fontWeight=FontWeight.Bold)
                                        Style.ITALIC -> SpanStyle(fontStyle=FontStyle.Italic)
                                        Style.UNDERLINE -> SpanStyle(textDecoration=TextDecoration.Underline)
                                    },m.start,m.end) }
                                }
                                BasicTextField(v.copy(annotatedString=styled),{ next ->
                                    w.guard {
                                        d.anchor=b.id
                                        if(b.text!=next.text)selection.clear() else selection.observe(b,next.selection)
                                        if(mind)require(next.text.length<=4000) { "节点最多 4000 字符" }
                                        if(b.text!=next.text)d.replace(if(mind)b.copy(text=next.text) else b.edited(next.text))
                                        v=next
                                    }
                                },Modifier.fillMaxWidth().onFocusChanged { editing=it.isFocused; if(it.isFocused){ d.anchor=b.id; selection.observe(b,v.selection) } }
                                    .onPreviewKeyEvent { if(it.type==KeyEventType.KeyDown && !it.isCtrlPressed)selection.clear(); false }
                                    .pointerInput(b.id) { awaitEachGesture { awaitFirstDown(false,PointerEventPass.Initial); selection.clear() } }
                                    .padding(vertical=8.dp).bringIntoViewRequester(reveal),
                                    onTextLayout={ layout=it },readOnly=trashed,cursorBrush=SolidColor(primary),
                                    textStyle=TextStyle(color=color,fontSize=17.sp,lineHeight=27.sp,textDecoration=if(b.checked)TextDecoration.LineThrough else null),
                                    decorationBox={ if(b.text.isEmpty())Text(if(mind)"输入主题" else "开始书写",color=color.copy(.34f)); it() })
                            }
                        }
                    }
                    if(!trashed && !mind && (doc.blocks.size>1 || b.kind!=Kind.TEXT))Act("×") { d.document(doc.removeBlock(b.id)) }
                }
            } }
            Spacer(Modifier.height(80.dp))
        }
        if(w.audio.info.durationMs>0 || w.audio.recording) Row(verticalAlignment=Alignment.CenterVertically) {
            Act(if(w.audio.recording)"暂停录音" else "录音草稿") { action { if(w.audio.recording)w.record(); w.dialog="录音" } }
            Text(clockText(w.audio.info.durationMs))
        }
    }
}

@Composable fun Overlay(w:Workspace,title:String,content:@Composable ColumnScope.()->Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.34f)).clickable { },contentAlignment=Alignment.Center) {
        Surface(shape=cut,elevation=8.dp) {
            Column(Modifier.width(if(title=="涂鸦")720.dp else 400.dp).heightIn(max=630.dp).verticalScroll(rememberScrollState()).padding(20.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
                    Act("关闭") { w.guard { if(w.audio.recording)w.record(); w.dismiss() } }
                }
                if(w.message.isNotEmpty())Text(w.message,color=MaterialTheme.colors.error,maxLines=3)
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

@Composable fun Dialogs(w:Workspace) {
    val d=w.draft
    val n=d?.note
    val kind=w.dialog
    if(kind=="" || kind=="备份与恢复")return
    Overlay(w,kind) {
        fun perform(fn:()->Unit) { w.guard { fn(); w.dismiss() } }
        when(kind) {
            "恢复" -> w.preview?.let { p ->
                val s=p.snapshot
                Text("将用 ${s.notes.size} 条笔记、${s.folders.size} 个文件夹、${s.history.size} 条历史和 ${s.blobs.size} 个附件替换本机全部笔记。无法撤销，建议先备份。")
                Button({ perform { w.db.replace(p); w.filter(Query()) } }) { Text("确认全部替换") }
            }
            "移除文件夹" -> {
                Text("笔记保留并转到未分类，下级目录将上移一级。")
                Act("确认移除") { perform { w.leave(); w.db.removeFolder(requireNotNull(w.query.folderId)); w.filter(Query()) } }
            }
            "新建文件夹" -> {
                var text by remember { mutableStateOf("") }
                Text(if(w.query.folderId==null)"顶层目录" else "在当前目录内创建")
                OutlinedTextField(text,{text=it},singleLine=true)
                Act("创建") { perform { w.db.folder(Folder(name=text.trim(),parentId=w.query.folderId)); w.reload() } }
            }
            else -> if(n!=null)when(kind) {
                "永久删除" -> {
                    Text("笔记和相关历史将永久删除，无法撤销。")
                    Act("确认删除") { perform { w.leave(); w.db.purge(n.id); w.reload() } }
                }
                "整理" -> {
                    var text by remember { mutableStateOf(n.tags.joinToString(" ")) }
                    OutlinedTextField(text,{text=it},label={Text("标签以空格分隔")})
                    Act("应用标签") { perform { w.change(Change.Labels(text.split(" ").filter {it.isNotBlank()}.distinct())) } }
                    Divider()
                    Nav("未分类",n.folderId==null) { perform { w.change(Change.Move(null)) } }
                    w.folders.forEach { f -> Nav(f.name,n.folderId==f.id) { perform { w.change(Change.Move(f.id)) } } }
                }
                "更多" -> {
                    Nav(if(n.pinned)"取消置顶" else "置顶") { perform { w.change(Change.Pin(!n.pinned)) } }
                    Nav(if(n.archived)"取消归档" else "归档") { perform { w.change(Change.Archive(!n.archived)) } }
                    Nav("提醒 · 10 分钟后（需保持应用运行）") { perform { d.edit(n.copy(reminderAt=System.currentTimeMillis()+600000)); w.flush() } }
                    if(n.reminderAt!=null)Nav("取消提醒 · "+stamp(n.reminderAt!!)) { perform { d.edit(n.copy(reminderAt=null)); w.flush() } }
                    Nav("移入回收站") { perform { w.change(Change.Trash) } }
                }
                "历史" -> {
                    val versions=w.db.snapshot().history.filter { it.noteId==n.id }.sortedByDescending { it.savedAt }
                    if(versions.isEmpty())Text("暂无历史版本")
                    versions.forEach { r ->
                        Nav(stamp(r.savedAt)+"  "+r.title+" · 恢复") { perform {
                            val next=n.withRevision(r,System.currentTimeMillis())
                            w.db.save(next,true)
                            w.open(next)
                        } }
                    }
                }
                "录音" -> {
                    Text("仅在窗口位于前台时采集声音。")
                    Text(clockText(w.audio.info.durationMs),fontSize=22.sp)
                    Row {
                        Act(if(w.audio.recording)"暂停" else if(w.audio.info.durationMs>0)"继续" else "开始录音") { w.guard { w.record() } }
                        if(w.audio.info.durationMs>0 && !n.document.isMind && n.deletedAt==null)Act("插入录音") { perform { w.insertRecording() } }
                        if(!w.audio.recording && w.audio.info.durationMs>0)Act("丢弃草稿") { perform { w.voice.clear(); w.audio.info=w.voice.inspect() } }
                    }
                }
                "涂鸦" -> InkPanel(w,d)
            }
        }
    }
}

@Composable fun ColumnScope.InkPanel(w:Workspace,d:Draft) {
    val original=w.ink
    val history=remember { InkHistory(original?.let { decodeInk(w.db.blobs.resolve(it.sourceHash!!).readBytes()) } ?: InkPage(landscape=true)) }
    var page by remember { mutableStateOf(history.page) }
    var brush by remember { mutableStateOf(Brush.PEN) }
    var color by remember { mutableStateOf(0xff145f59.toInt()) }
    var width by remember { mutableStateOf(9f) }
    val points=remember { mutableStateListOf<InkPoint>() }
    Row {
        Brush.entries.forEachIndexed { i,b -> Act((if(brush==b)"✓" else "")+listOf("铅笔","钢笔","荧光笔","柔边","橡皮")[i]) { brush=b } }
        Act("撤销") { history.undo(); page=history.page }
        Act("重做") { history.redo(); page=history.page }
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        listOf(0xff145f59,0xff26323e,0xffc45738,0xff3872ce,0xffffc532).forEach { c ->
            Box(Modifier.padding(5.dp).size(if(color==c.toInt())26.dp else 20.dp).clip(RoundedCornerShape(50)).background(Color(c)).clickable {color=c.toInt()})
        }
        Slider(width,{width=it},Modifier.weight(1f),valueRange=2f..76f)
        Button({ w.guard {
            val bytes=ByteArrayOutputStream().also { ImageIO.write(drawInk(page),"png",it) }.toByteArray()
            val next=Block(id=original?.id ?: newId(),kind=Kind.INK,sourceHash=w.db.attach(page.encode(),INK_MIME),hash=w.db.attach(bytes))
            if(original!=null)d.replace(next) else d.add(next)
            w.flush()
            w.dismiss()
        } },enabled=page.strokes.isNotEmpty()) { Text("完成") }
    }
    val background=remember(page) { drawInk(page).toComposeImageBitmap() }
    Box(Modifier.height(400.dp).aspectRatio(page.width.toFloat()/page.height)) {
        Image(background,"画布",Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().pointerInput(brush,width,color,page) {
            fun point(v:androidx.compose.ui.geometry.Offset)=InkPoint((v.x*page.width/size.width).toInt().coerceIn(0,page.width),(v.y*page.height/size.height).toInt().coerceIn(0,page.height),180)
            detectDragGestures(onDragStart={ points.clear(); points.add(point(it)) },
                onDragCancel={points.clear()},onDragEnd={
                    w.guard { history.add(InkStroke(brush,color,width.toInt(),points.toList())); page=history.page }
                    points.clear()
                }) { e,_ -> e.consume(); points.add(point(e.position)) }
        }) {
            for(i in 1 until points.size) {
                fun map(p:InkPoint)=androidx.compose.ui.geometry.Offset(p.x*size.width/page.width,p.y*size.height/page.height)
                drawLine(if(brush==Brush.ERASER)Color.White else Color(color),map(points[i-1]),map(points[i]),width*size.width/page.width,StrokeCap.Round)
            }
        }
    }
}
