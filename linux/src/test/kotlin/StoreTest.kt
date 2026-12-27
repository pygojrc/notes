package fish

import dev.islan.notes.core.*
import dev.islan.notes.core.ink.*
import dev.islan.notes.core.editor.replaceText
import dev.islan.notes.core.archive.Archive
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class StoreTest {
    private lateinit var root: File
    private val sample = File("../shared/fixtures/android-v2.zip")

    @BeforeTest fun prepare() { root = Files.createTempDirectory("xiaoyu-test").toFile() }
    @AfterTest fun cleanup() { root.deleteRecursively() }
    private fun read(file: File) = Archive.read(file, Files.createTempDirectory(root.toPath(),"read").toFile())
    private fun home() = root.resolve("home")
    private fun export() = root.resolve("out.zip")
    private fun note(text: String) = Note(title=text,document=Document(blocks=listOf(Block(text="100% 甲_乙 nOtE"))))

    @Test fun literalSearch() {
        DesktopStore(home()).use { db ->
            db.save(note("海岸小鱼"))
            for (term in listOf("岸","岸小","100%","甲_乙","NOTE","%","_"))
                assertEquals(1,db.find(Query(search=term)).size,term)
            for (term in listOf("100_","甲%乙","甲A乙","小岸"))
                assertTrue(db.find(Query(search=term)).isEmpty(),term)
        }
    }

    @Test fun surrogateOffsetsAndLegacyArchive() {
        val b=Block(text="甲🐟乙",marks=listOf(Mark(Style.BOLD,1,3))).replaceText(0,0,"前")
        assertEquals(listOf(Mark(Style.BOLD,2,4)),b.marks)
        val n=note("旧格式").copy(document=Document(blocks=listOf(b)))
        DesktopStore(home()).use { db -> db.save(n); db.export(export()) }
        assertEquals(1,read(export()).archiveVersion)
        assertEquals(n,read(export()).notes.single())
        DesktopStore(home()).use { db ->
            assertEquals(n,db.snapshot().notes.single())
            db.save(n.copy(title="修改"),true)
            assertEquals(n.title,db.snapshot().history.single().title)
        }
    }

    @Test fun preventConcurrentWriters() {
        DesktopStore(home()).use { assertFails { DesktopStore(home()).close() } }
        DesktopStore(home()).close()
    }

    @Test fun previewCancelAndDamage() {
        DesktopStore(home()).use { db ->
            db.save(note("保留"))
            val before=db.snapshot()
            db.prepare(sample).use { assertNotEquals(before,it.snapshot) }
            assertEquals(before,db.snapshot())
            val bad=root.resolve("broken.zip").apply { writeBytes(sample.readBytes().copyOf(250)) }
            assertFails { db.prepare(bad).close() }
            assertEquals(before,db.snapshot())
        }
    }

    @Test fun interruptedThenRetry() {
        val original=note("原库")
        DesktopStore(home()).use { db ->
            db.save(original)
            db.prepare(sample).use { p ->
                assertFailsWith<InterruptedException> { db.replace(p) { throw InterruptedException() } }
            }
        }
        DesktopStore(home()).use { db ->
            assertEquals(listOf(original),db.snapshot().notes)
            assertTrue(db.blobs.listFiles().orEmpty().isEmpty())
            db.prepare(sample).use { db.replace(it) }
            assertEquals(read(sample),db.snapshot())
        }
    }

    @Test fun androidToDesktopAndBack() {
        val original=read(sample)
        DesktopStore(home()).use { db ->
            db.prepare(sample).use { db.replace(it) }
            db.export(export())
            assertEquals(original,read(export()))
            val images=original.blobs.filter { it.mime.startsWith("image/") }
            assertEquals(2,images.count { it.mime=="image/webp" })
            images.forEach { assertTrue(decodePicture(db.blobs.resolve(it.hash)).width>0) }
            val changed=original.notes.single { it.title=="安卓合成" }.copy(title="桌面改题")
            db.save(changed,false)
            val target=File("build/linux-edited.zip")
            db.export(target)
            assertEquals(original.copy(notes=original.notes.map { if(it.id==changed.id)changed else it }),read(target))
            val w=Workspace(db)
            w.create()
            val strokes=Brush.entries.mapIndexed { i,b ->
                val points=if(b==Brush.ERASER)listOf(InkPoint(205,530,255),InkPoint(1430,530,255))
                    else (0..8).map { k -> InkPoint(285+327*i+100*(k%2),217+77*k,255) }
                InkStroke(b,0xff20372f.toInt(),64,points)
            }
            saveDrawing(w,w.draft!!,newId(),InkPage(true,strokes))
            val withInk=File("build/linux-ink.zip")
            db.export(withInk)
            assertEquals(db.snapshot(),read(withInk))
        }
    }
}
