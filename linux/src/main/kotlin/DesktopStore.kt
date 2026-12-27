package fish

import dev.islan.notes.core.*
import dev.islan.notes.core.archive.Archive
import dev.islan.notes.core.ink.validateInk
import dev.islan.notes.core.voice.validateVoice
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import java.io.*
import java.nio.channels.FileChannel
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.sql.DriverManager
import dev.islan.notes.core.editor.isTextBoundary

fun dataHome(): File {
    val base = System.getenv("XDG_DATA_HOME")?.let(::File)?.takeIf { it.isAbsolute }
        ?: File(System.getProperty("user.home"),".local/share")
    return base.resolve("xiaoyu-notes")
}

private fun File.privateDir(): File = apply {
    require(!Files.isSymbolicLink(toPath()))
    Files.createDirectories(toPath(),PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
    Files.setPosixFilePermissions(toPath(),PosixFilePermissions.fromString("rwx------"))
}

private fun File.syncDir() = FileChannel.open(toPath()).use { it.force(true) }

fun atomicFile(file: File, write: (FileOutputStream)->Unit) {
    val temp = Files.createTempFile(file.absoluteFile.parentFile.toPath(),".writing-",".tmp").toFile()
    try {
        temp.outputStream().use { write(it); it.fd.sync() }
        Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        file.absoluteFile.parentFile.syncDir()
    } finally { temp.delete() }
}

fun ByteArray.digest() = java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(this))

data class Picture(val width: Int, val height: Int, val mime: String)
fun decodePicture(file: File): Picture {
    require(file.length() in 1..16777216)
    return Data.makeFromBytes(file.readBytes()).use { data ->
        Codec.makeFromData(data).use { codec ->
            val w = codec.width
            val h = codec.height
            val mime = "image/" + codec.encodedImageFormat.name.lowercase()
            require(mime in setOf("image/png","image/jpeg","image/webp")) { "仅支持 PNG、JPEG 和 WebP" }
            require(w in 1..16384 && h in 1..16384 && w.toLong()*h<=64000000) { "图片尺寸过大" }
            codec.readPixels().use { check(it.width==w) }
            Picture(w,h,mime)
        }
    }
}

class Preview internal constructor(val snapshot: Snapshot, internal val stage: File) : Closeable {
    override fun close() { stage.deleteRecursively() }
}

class AlreadyRunning:IllegalStateException("小鱼笔记已在运行")

class DesktopStore(val root: File = dataHome()) : Closeable {
    val blobs = root.privateDir().resolve("blobs").privateDir()
    private val work = root.resolve("staging").privateDir()
    private val journal = root.resolve("restore.pending")
    private val activation=root.resolve("activate.request")
    fun consumeActivation()=activation.delete()
    private val access = RandomAccessFile(root.resolve("instance.lock"),"rw")
    private val db = try {
        val lock=try { access.channel.tryLock() } catch(_:java.nio.channels.OverlappingFileLockException) { null }
        if(lock==null) {
            activation.createNewFile()
            throw AlreadyRunning()
        }
        DriverManager.getConnection("jdbc:sqlite:"+root.resolve("notes.db").absolutePath)
    } catch (e: Throwable) { access.close(); throw e }

    init {
        try {
            db.createStatement().use { s ->
                s.execute("PRAGMA synchronous=FULL")
                s.execute("PRAGMA journal_mode=WAL")
                s.executeQuery("PRAGMA user_version").use { check(it.next() && it.getInt(1) in 0..1) }
                s.execute("CREATE TABLE IF NOT EXISTS records(kind TEXT,id TEXT,data TEXT NOT NULL,PRIMARY KEY(kind,id))")
                s.execute("PRAGMA user_version=1")
            }
            recover()
            work.listFiles()?.forEach { it.deleteRecursively() }
        } catch (e: Throwable) { close(); throw e }
    }

    private var cache: Snapshot?=null

    private fun transaction(block: () -> Unit) {
        db.autoCommit=false
        try { block(); db.commit() }
        catch(e:Throwable) { db.rollback(); cache=null; throw e }
        finally { db.autoCommit=true }
    }

    private fun update(sql:String,vararg values:String) {
        db.prepareStatement(sql).use { s ->
            values.forEachIndexed { i,v -> s.setString(i+1,v) }
            s.executeUpdate()
            cache=null
        }
    }

    private inline fun <reified T> put(kind:String,id:String,item:T) =
        update("INSERT OR REPLACE INTO records VALUES(?,?,?)",kind,id,wire.encodeToString(item))

    private inline fun <reified T> rows(kind:String,id:String?=null):List<T> {
        val sql="SELECT data FROM records WHERE kind=?"+(if(id==null) "" else " AND id=?")+" ORDER BY id"
        return db.prepareStatement(sql).use { s ->
            s.setString(1,kind)
            if(id!=null) s.setString(2,id)
            s.executeQuery().use { r -> buildList { while(r.next()) add(wire.decodeFromString<T>(r.getString(1))) } }
        }
    }

    @Synchronized fun note(id:String):Note? = rows<Note>("n",id).singleOrNull()
    @Synchronized fun snapshot(): Snapshot {
        cache?.let { return it }
        val notes=rows<Note>("n")
        val history=rows<Revision>("h")
        val live=(notes.map { it.document }+history.map { it.document }).flatMap { it.hashes() }.toSet()
        val files=rows<Blob>("b").filter { it.hash in live }
        check(files.size==live.size) { "缺少附件索引" }
        return Snapshot(notes,rows("f"),history,files).also { cache=it }
    }

    @Synchronized fun find(q:Query): List<Note> = snapshot().notes.filter { n ->
        val shelf=when { n.deletedAt!=null -> Shelf.TRASH; n.archived -> Shelf.ARCHIVED; else -> Shelf.ACTIVE }
        shelf==q.shelf && (!q.favorite || n.favorite) && (!q.unfiled || n.folderId==null) &&
            (q.folderId==null || n.folderId==q.folderId) && (q.tag==null || q.tag in n.tags) &&
            (q.type==ContentFilter.ALL || n.document.typeBits and q.type.bit!=0) &&
            (q.search.isBlank() || n.title.contains(q.search,true) || n.document.plainText().contains(q.search,true))
    }.sortedWith(compareByDescending<Note>{ it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.id })

    @Synchronized fun save(n:Note,checkpoint:Boolean=false) = transaction {
        n.validateSize()
        n.document.blocks.forEach { b ->
            require(b.kind==Kind.CHECK || !b.checked)
            b.marks.forEach { m ->
                require(m.start<m.end && b.text.isTextBoundary(m.start) && b.text.isTextBoundary(m.end))
            }
        }
        validateTags(n.tags)
        require(n.folderId==null || rows<Folder>("f",n.folderId).isNotEmpty())
        n.document.hashes().forEach { require(rows<Blob>("b",it).isNotEmpty() && blobs.resolve(it).isFile) }
        val old=rows<Note>("n",n.id).singleOrNull()
        if(checkpoint && old!=null && old.changedContent(n)) {
            val h=Revision(noteId=n.id,title=old.title,document=old.document,savedAt=System.currentTimeMillis())
            put("h",h.id,h)
        }
        put("n",n.id,n)
    }

    @Synchronized fun folder(f:Folder) {
        val others=rows<Folder>("f").filter { it.id!=f.id }
        require(f.name.isNotBlank() && f.name==f.name.trim() && f.name.length<=100 && others.none { it.name==f.name })
        validateFolders(others+f)
        put("f",f.id,f)
    }

    @Synchronized fun removeFolder(id:String) = transaction {
        val folder=rows<Folder>("f",id).single()
        rows<Folder>("f").filter { it.parentId==id }.forEach { put("f",it.id,it.copy(parentId=folder.parentId)) }
        rows<Note>("n").filter { it.folderId==id }.forEach { put("n",it.id,it.copy(folderId=null)) }
        update("DELETE FROM records WHERE kind='f' AND id=?",id)
    }

    @Synchronized fun purge(id:String) {
        check(rows<Note>("n",id).single().deletedAt!=null)
        transaction {
            update("DELETE FROM records WHERE kind='n' AND id=?",id)
            rows<Revision>("h").filter { it.noteId==id }.forEach { update("DELETE FROM records WHERE kind='h' AND id=?",it.id) }
        }
        collect()
    }

    private fun collect() {
        val keep=snapshot().blobs.map { it.hash }.toSet()
        rows<Blob>("b").filterNot { it.hash in keep }.forEach {
            update("DELETE FROM records WHERE kind='b' AND id=?",it.hash)
            blobs.resolve(it.hash).delete()
        }
    }

    @Synchronized fun attach(bytes:ByteArray,kind:String?=null):String {
        require(bytes.size in 1..16777216)
        val hash=bytes.digest()
        val file=work.resolve(hash)
        try {
            atomicFile(file) { it.write(bytes) }
            val mime=when(kind) {
                VOICE_MIME -> { validateVoice(file); VOICE_MIME }
                INK_MIME -> { validateInk(bytes); INK_MIME }
                else -> decodePicture(file).mime
            }
            val b=Blob(hash,file.length(),mime)
            publish(file,b)
            put("b",hash,b)
            return hash
        } finally { file.delete() }
    }

    @Synchronized fun export(file:File,markdown:Boolean=false) {
        require(!file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
        val content=snapshot()
        atomicFile(file) { if(markdown) Archive.markdown(content,blobs,it) else Archive.write(content,blobs,it) }
    }

    @Synchronized fun prepare(file:File):Preview {
        val stage=Files.createTempDirectory(work.toPath(),"restore").toFile()
        try {
            val s=Archive.read(file,stage)
            val times=mutableMapOf<String,Long>()
            s.blobs.forEach {
                val f=stage.resolve(it.hash)
                when(it.mime) {
                    INK_MIME -> validateInk(f.readBytes())
                    VOICE_MIME -> times[it.hash]=validateVoice(f)
                    else -> require(decodePicture(f).mime==it.mime)
                }
            }
            (s.notes.map { it.document }+s.history.map { it.document }).forEach { doc ->
                doc.blocks.filter { it.kind==Kind.VOICE }.forEach { require(times[it.hash]==it.durationMs) }
            }
            return Preview(s,stage)
        } catch(e:Throwable) { stage.deleteRecursively(); throw e }
    }

    private fun publish(source:File,b:Blob) {
        check(source.length()==b.size && source.readBytes().digest()==b.hash)
        val target=blobs.resolve(b.hash)
        if(target.length()==b.size && target.readBytes().digest()==b.hash)return
        val data=source.readBytes()
        check(data.digest()==b.hash)
        atomicFile(target) { it.write(data) }
    }

    private fun recover() {
        if(!journal.exists())return
        val keep=snapshot().blobs.map { it.hash }.toSet()
        journal.readLines().forEach { hash ->
            require(hash.matches(Regex("[0-9a-f]{64}")))
            if(hash !in keep) Files.deleteIfExists(blobs.resolve(hash).toPath())
        }
        blobs.syncDir()
        Files.delete(journal.toPath())
        root.syncDir()
    }

    @Synchronized fun replace(p:Preview,beforeCommit:()->Unit={}) {
        require(p.stage.parentFile==work && p.stage.isDirectory)
        recover()
        val s=p.snapshot
        val new=s.blobs.filterNot { blobs.resolve(it.hash).exists() }.map { it.hash }
        val old=snapshot().blobs.map { it.hash }
        atomicFile(journal) { it.write((new+old).distinct().joinToString("\n").toByteArray()) }
        try {
            s.blobs.forEach { publish(p.stage.resolve(it.hash),it) }
            transaction {
                update("DELETE FROM records")
                s.folders.forEach { put("f",it.id,it) }
                s.notes.forEach { put("n",it.id,it) }
                s.history.forEach { put("h",it.id,it) }
                s.blobs.forEach { put("b",it.hash,it) }
                beforeCommit()
            }
        } finally { recover() }
    }

    override fun close() { try { db.close() } finally { access.close() } }
}
