package fish

import androidx.compose.runtime.*
import dev.islan.notes.core.*
import dev.islan.notes.core.voice.VoiceDraft
import java.io.File
import java.awt.FileDialog
import java.awt.Frame
import java.util.Properties

class Workspace(val db: DesktopStore) {
    val audio=Audio()
    val voice=VoiceDraft(db.root.resolve("voice"),"draft")
    var draft by mutableStateOf<Draft?>(null)
    var query by mutableStateOf(Query())
    var notes by mutableStateOf<List<Note>>(emptyList())
    var folders by mutableStateOf<List<Folder>>(emptyList())
    var tags by mutableStateOf<List<String>>(emptyList())
    var message by mutableStateOf("")
    var dialog by mutableStateOf("")
    var preview by mutableStateOf<Preview?>(null)
    var inkOriginal=dev.islan.notes.core.ink.InkPage(true)
    var ink by mutableStateOf<Block?>(null)
    var map by mutableStateOf(false)
    private val config=db.root.resolve("preferences")
    private val prefs=Properties().apply { if(config.exists())config.inputStream().use { load(it) } }
    var dark by mutableStateOf(prefs.getProperty("dark").toBoolean())
    var nav by mutableStateOf(prefs.getProperty("nav")?.toFloatOrNull()?.coerceIn(158f,300f) ?: 182f)
    var list by mutableStateOf(prefs.getProperty("list")?.toFloatOrNull()?.coerceIn(220f,420f) ?: 274f)

    init { reload(); audio.info=voice.inspect() }

    fun preferences() {
        prefs.setProperty("dark",dark.toString())
        prefs.setProperty("nav",nav.toString())
        prefs.setProperty("list",list.toString())
        atomicFile(config) { prefs.store(it,null) }
    }
    fun guard(f:()->Unit):Boolean = try {
        f()
        true
    } catch(e:Exception) {
        message=e.message ?: "操作失败，请检查磁盘空间和权限"
        false
    }
    fun reload() {
        val snapshot=db.snapshot()
        folders=snapshot.folders.sortedBy { it.name }
        tags=snapshot.notes.flatMap { it.tags }.distinct().sorted()
        notes=db.find(query)
    }
    fun flush() { draft?.flush(); reload() }
    fun leave() {
        audio.pause()
        audio.stop()
        flush()
        draft=null
        dialog=""
        map=false
    }
    fun create(mind:Boolean=false) {
        leave()
        val doc=if(mind)Document(blocks=listOf(Block(kind=Kind.MIND))) else Document()
        query=query.copy(shelf=Shelf.ACTIVE,search="")
        draft=Draft(db,Note(folderId=query.folderId,tags=listOfNotNull(query.tag),favorite=query.favorite,document=doc))
        reload()
    }
    fun filter(q:Query) {
        leave()
        query=q
        reload()
    }
    fun open(n:Note) {
        leave()
        draft=Draft(db,requireNotNull(db.note(n.id)))
    }
    fun change(c:Change) {
        val d=draft ?: return
        d.edit(d.note.applyChange(c,System.currentTimeMillis()))
        flush()
        if(c==Change.Trash || c==Change.Restore || c is Change.Archive)leave()
    }
    fun picture(f:File) {
        if(draft==null)create()
        val d=requireNotNull(draft)
        require(!d.note.document.isMind && d.note.deletedAt==null)
        require(f.isFile && f.length() in 1..16777216)
        d.add(Block(kind=Kind.IMAGE,hash=db.attach(f.readBytes())))
        flush()
    }
    fun record() {
        if(audio.recording) {
            audio.pause()
            audio.info=voice.inspect()
        } else audio.record(voice) { message=it }
    }
    fun insertRecording() {
        val d=requireNotNull(draft)
        audio.pause()
        val wav=voice.export()
        val hash=db.attach(wav.file.readBytes(),VOICE_MIME)
        if(d.note.document.blocks.none { it.hash==hash }) {
            d.add(Block(kind=Kind.VOICE,hash=hash,durationMs=wav.info.durationMs,peaks=wav.info.peaks))
        }
        flush()
        voice.clear()
        audio.info=voice.inspect()
    }
    fun pick(window:Frame,name:String?=null):File? {
        val dlg=FileDialog(window,if(name==null)"打开本地文件" else "另存为",if(name==null)FileDialog.LOAD else FileDialog.SAVE)
        return try {
            if(name!=null)dlg.file=name
            dlg.isVisible=true
            dlg.file?.let { File(dlg.directory,it) }
        } finally { dlg.dispose() }
    }
    fun prepare(file:File) {
        leave()
        preview?.close()
        preview=db.prepare(file)
        dialog="恢复"
    }
    fun dismiss() {
        preview?.close()
        preview=null
        dialog=""
    }
}
