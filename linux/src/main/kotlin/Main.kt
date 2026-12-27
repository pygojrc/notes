package fish

import androidx.compose.runtime.*
import androidx.compose.material.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt

import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.text.SimpleDateFormat
import java.util.Date
import javax.swing.SwingUtilities
import androidx.compose.foundation.lazy.*

val sea=Color(0xff146e61)
val cut=RoundedCornerShape(10.dp)
fun stamp(ms:Long)=SimpleDateFormat("MM月dd日 HH:mm").format(Date(ms))

fun main(args:Array<String>) {
    if(args.firstOrNull()=="--verify") {
        require(args.size==3 && File(args[1]).isFile && !File(args[2]).exists())
        val temporary=java.nio.file.Files.createTempDirectory("xiaoyu-verify").toFile()
        try {
            DesktopStore(temporary).use { store ->
                store.prepare(File(args[1])).use { store.replace(it) }
                store.export(File(args[2]))
            }
        } finally { temporary.deleteRecursively() }
        return
    }
    val db=try { DesktopStore() } catch(_:AlreadyRunning) { return } catch(e:Exception) {
        javax.swing.JOptionPane.showMessageDialog(null,e.message,"小鱼笔记",javax.swing.JOptionPane.ERROR_MESSAGE)
        return
    }
    try {
        val w=Workspace(db)
        val screens=readScales()
        val gc=java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val awt=gc.defaultTransform.scaleX.toFloat()
        val factor=screens.target(gc.bounds,awt)/awt
        application {
            val search=remember { FocusRequester() }
            Window(
                title="小鱼笔记",
                state=rememberWindowState(width=minOf(1220f*factor,gc.bounds.width*.95f).dp,height=minOf(790f*factor,gc.bounds.height*.9f).dp),
                onCloseRequest={
                    if(w.dialog=="涂鸦")w.message="请先完成或取消涂鸦"
                    else if(w.guard { w.preferences(); w.dismiss(); w.leave() })exitApplication()
                },
                onPreviewKeyEvent={ e ->
                    if(!e.isCtrlPressed || e.type!=KeyEventType.KeyDown || w.dialog!="")false else {
                        when(e.key) {
                            Key.N -> w.guard { w.create() }
                            Key.F -> search.requestFocus()
                            Key.S -> w.guard { w.flush() }
                            Key.B -> w.guard { w.flush(); w.dialog="备份与恢复" }
                            else -> return@Window false
                        }
                        true
                    }
                }
            ) {
                val native=LocalDensity.current
                var layout by remember { mutableStateOf(screens) }
                var bounds by remember { mutableStateOf(gc.bounds) }
                val density=layout.target(bounds,native.density)
                LaunchedEffect(window) {
                    var active=window.isFocused
                    while(true) {
                        delay(400)
                        if(db.consumeActivation()) {
                            window.extendedState=window.extendedState and Frame.ICONIFIED.inv()
                            window.toFront()
                            window.requestFocus()
                        }
                        bounds=window.bounds
                        if(!active && window.isFocused)layout=withContext(Dispatchers.IO) { readScales() }
                        active=window.isFocused
                    }
                }
                LaunchedEffect(density,native,bounds,layout) {
                    val screen=window.graphicsConfiguration.bounds
                    val ratio=density/native.density
                    val minimum=java.awt.Dimension(minOf((960*ratio).roundToInt(),(screen.width*.95).toInt()),
                        minOf((600*ratio).roundToInt(),(screen.height*.9).toInt()))
                    if(window.minimumSize!=minimum)window.minimumSize=minimum
                    if(System.getenv("XIAOYU_DISPLAY_INFO")=="1")System.err.println("native="+native.density+" target="+density+" window="+bounds.size)
                }
                DisposableEffect(window) {
                    val bridge=System.getenv("XIAOYU_FCITX")?.let { runCatching { CaretBridge(window,it) }.getOrNull() }
                    val listener=object:WindowAdapter() {
                        override fun windowLostFocus(e:WindowEvent) {
                            w.guard {
                                if(w.audio.recording)w.record()
                                w.draft?.flush()
                            }
                        }
                    }
                    window.addWindowFocusListener(listener)
                    val receiver=object:DropTargetAdapter() {
                        override fun drop(e:DropTargetDropEvent) {
                            if(!e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)||w.dialog!="") { e.rejectDrop(); return }
                            e.acceptDrop(DnDConstants.ACTION_COPY)
                            val ok=w.guard {
                                val files=(e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
                                require(files.isNotEmpty())
                                files.forEach { w.picture(it) }
                            }
                            e.dropComplete(ok)
                        }
                    }
                    fun children(c:java.awt.Component):List<java.awt.Component> = listOf(c) +
                        if(c is java.awt.Container)c.components.flatMap { children(it) } else emptyList()
                    val targets=children(window).filter { it.dropTarget==null || it===window.contentPane }
                        .map { DropTarget(it,DnDConstants.ACTION_COPY,receiver,true) }
                    onDispose { bridge?.close(); window.removeWindowFocusListener(listener); targets.forEach { it.component=null } }
                }
                val sent=remember { mutableSetOf<Pair<String,Long>>() }
                LaunchedEffect(Unit) {
                    while(true) {
                        for(n in db.snapshot().notes) {
                            val t=n.reminderAt ?: continue
                            if(n.deletedAt==null && t<=System.currentTimeMillis() && sent.add(n.id to t)) {
                                w.message="提醒 · "+n.title
                                runCatching { ProcessBuilder("notify-send","--","小鱼笔记","有一条笔记提醒").start() }
                            }
                        }
                        delay(30000)
                    }
                }
                val d=w.draft
                LaunchedEffect(d,d?.note) {
                    delay(340)
                    if(d?.dirty==true && w.draft===d)w.guard { w.flush() }
                }
                CompositionLocalProvider(LocalDensity provides Density(density,native.fontScale)) {
                MaterialTheme(colors=if(w.dark)darkColors(primary=Color(0xff87d6c6),background=Color(0xff151e20),surface=Color(0xff202b2e))
                    else lightColors(primary=sea,background=Color(0xfff3f6f5),surface=Color.White)) {
                    Surface(color=MaterialTheme.colors.background) {
                        Column(Modifier.fillMaxSize()) {
                            if(w.message.isNotBlank())Row(Modifier.fillMaxWidth().background(MaterialTheme.colors.primary.copy(.14f)).padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text(w.message,Modifier.weight(1f),maxLines=3)
                                if(d?.dirty==true)TextButton({w.guard { w.flush(); w.message="" }}) { Text("重试保存") }
                                TextButton({w.message=""}) { Text("关闭") }
                            }
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val left=minOf(w.nav.dp,maxWidth*.25f)
                                val middle=minOf(w.list.dp,maxWidth*.32f)
                                Row {
                                    Sidebar(w,window,Modifier.width(left))
                                    Split { w.nav=(w.nav+it).coerceIn(158f,300f) }
                                    Notes(w,search,Modifier.width(middle))
                                    Split { w.list=(w.list+it).coerceIn(220f,420f) }
                                    Surface(Modifier.weight(1f).fillMaxHeight()) {
                                        if(d==null)Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                            Column(horizontalAlignment=Alignment.CenterHorizontally) {
                                                Text("把想法留在这里",fontSize=24.sp,fontWeight=FontWeight.Bold)
                                                Spacer(Modifier.height(12.dp))
                                                Text("Ctrl + N  新建笔记     ·     Ctrl + F  搜索",color=MaterialTheme.colors.primary)
                                            }
                                        } else key(d.note.id) { EditorPane(w,d,window) }
                                    }
                                }
                            }
                        }
        if(w.dialog=="备份与恢复")Overlay(w,"本地数据") {
            Nav("完整备份 ZIP（明文）") { w.guard { w.pick(window,"小鱼笔记备份.zip")?.let { w.db.export(it); w.dismiss(); w.message="备份已保存" } } }
            Nav("从 ZIP 恢复…") { w.guard { w.pick(window)?.let { w.prepare(it) } } }
            Nav("导出 Markdown 与附件") { w.guard { w.pick(window,"小鱼笔记Markdown.zip")?.let { w.db.export(it,true); w.dismiss() } } }
        }
                        Dialogs(w,window)
                    }
                    }
                }
            }
        }
    } finally { db.close() }
}

@Composable fun Split(move:(Float)->Unit) {
    val density=androidx.compose.ui.platform.LocalDensity.current.density
    Box(Modifier.width(6.dp).fillMaxHeight().pointerHoverIcon(PointerIcon(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.E_RESIZE_CURSOR)))
        .draggable(rememberDraggableState { move(it/density) },Orientation.Horizontal),contentAlignment=Alignment.Center) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(LocalContentColor.current.copy(.09f)))
    }
}

@Composable fun Nav(label:String,active:Boolean=false,action:()->Unit) {
    Text(label,Modifier.fillMaxWidth().clip(cut).background(if(active)MaterialTheme.colors.primary.copy(.14f) else Color.Transparent)
        .clickable { action() }.padding(11.dp),maxLines=1,overflow=TextOverflow.Ellipsis,
        fontWeight=if(active)FontWeight.Bold else FontWeight.Normal,color=if(active)MaterialTheme.colors.primary else LocalContentColor.current,fontSize=14.sp)
}

@Composable fun Sidebar(w:Workspace,window:Frame,modifier:Modifier) {
    Column(modifier.fillMaxHeight().padding(12.dp)) {
        Text("小鱼笔记",fontWeight=FontWeight.Bold,fontSize=21.sp,modifier=Modifier.padding(10.dp))
        Button({w.guard { w.create() }},Modifier.padding(vertical=12.dp).fillMaxWidth(),shape=cut) { Text("＋   新建笔记") }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            fun select(q:Query) { w.guard { w.filter(q) } }
            val q=w.query.copy(search="")
            Nav("全部笔记",q==Query()) { select(Query()) }
            Nav("☆   收藏",q.favorite) { select(Query(favorite=true)) }
            Nav("归档",q.shelf==Shelf.ARCHIVED) { select(Query(shelf=Shelf.ARCHIVED)) }
            Nav("回收站",q.shelf==Shelf.TRASH) { select(Query(shelf=Shelf.TRASH)) }
            Divider(Modifier.padding(vertical=12.dp))
            Nav("文件夹     ＋") { w.dialog="新建文件夹" }
            if(q.folderId!=null)Nav("移除当前文件夹…") { w.dialog="移除文件夹" }
            Nav("未分类",q.unfiled) { select(Query(unfiled=true)) }
            val tree=w.folders.groupBy { it.parentId }
            val paths=buildList<Pair<Folder,Int>> {
                fun addLevel(parent:String?,i:Int) { tree[parent].orEmpty().forEach { add(it to i); addLevel(it.id,i+1) } }
                addLevel(null,0)
            }
            paths.forEach { (f,i)->Nav("  ".repeat(i)+"›  "+f.name,q.folderId==f.id) { select(Query(folderId=f.id)) } }
            Divider(Modifier.padding(vertical=12.dp))
            w.tags.forEach { t -> Nav("#  "+t,q.tag==t) { select(Query(tag=t)) } }
        }
        Divider()
        Nav("备份与恢复") { w.guard { w.flush(); w.dialog="备份与恢复" } }
        Nav(if(w.dark)"切换浅色" else "切换深色") { w.dark=!w.dark }

    }
}

@Composable fun Notes(w:Workspace,search:FocusRequester,modifier:Modifier) {
    Column(modifier.fillMaxHeight().padding(12.dp)) {
        OutlinedTextField(w.query.search,{ s -> w.query=w.query.copy(search=s); w.notes=w.db.find(w.query) },
            Modifier.fillMaxWidth().focusRequester(search),placeholder={Text("搜索标题或正文")},singleLine=true,shape=cut)
        Text("${w.notes.size} 条笔记",Modifier.padding(vertical=16.dp),fontSize=13.sp,color=MaterialTheme.colors.primary)
        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items(w.notes,key={it.id}) { n->
                val selected=n.id==w.draft?.note?.id
                Column(Modifier.fillMaxWidth().clip(cut).background(if(selected)MaterialTheme.colors.primary.copy(.13f) else MaterialTheme.colors.surface)
                    .clickable { w.guard { w.open(n) } }.padding(14.dp)) {
                    Text((if(n.pinned)"↑ " else "")+(if(n.favorite)"★ " else "")+n.title.ifBlank { n.document.plainText().trim().ifBlank { "无标题" } },
                        maxLines=1,fontWeight=FontWeight.Bold,fontSize=16.sp,overflow=TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Text(n.document.plainText().trim().ifEmpty { if(n.document.blocks.any { it.kind.media }) "附件" else "暂无正文" },maxLines=2,fontSize=14.sp,overflow=TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    Text(stamp(n.updatedAt)+"  "+n.tags.joinToString(" ") { "#$it" },fontSize=11.sp,color=MaterialTheme.colors.primary,maxLines=1)
                }
            }
        }
    }
}
