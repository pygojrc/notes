package fish

import dev.islan.notes.core.*
import dev.islan.notes.core.ink.*
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class InkTest {
    private fun point(x:Int,y:Int,p:Int=255)=InkPoint(x,y,p)
    private fun stroke(b:Brush,x:Int=120,y:Int=120,w:Int=60,p:Int=255)=InkStroke(b,0xff005599.toInt(),w,listOf(point(x,y,p)))
    @Test fun tapShortAndFastRemainDistinct() {
        val pad=InkPad(InkPage(true))
        pad.down(point(4,5)); pad.up(point(4,5))
        pad.down(point(40,50)); pad.up(point(41,51))
        pad.down(point(100,0)); pad.up(point(100,1200))
        assertEquals(listOf(1,2,2),pad.page.strokes.map { it.points.size })
        assertEquals(point(100,0),pad.page.strokes.last().points.first())
        assertEquals(point(100,1200),pad.page.strokes.last().points.last())
        assertEquals(pad.page,decodeInk(pad.page.encode()))
    }
    @Test fun fitAndZoomUseSameCoordinates() {
        for(page in listOf(InkPage(),InkPage(true)))for(dpi in listOf(1f,1.5f))for(z in listOf(1f,1.5f,3f)) {
            val area=InkView(page,900*dpi,540*dpi,z,90f,-80f)
            for(p in listOf(point(0,0),point(page.width,page.height),point(482,616))) {
                val pos=area.screen(p)
                assertEquals(p,area.point(pos.x,pos.y))
            }
            assertFalse(area.contains(area.left-1,area.top))
            assertEquals(point(0,0),area.point(area.left-1,area.top-1))
        }
    }
    @Test fun eraserRevealsPaperAndPressureChangesWidth() {
        val blank=InkPage(true)
        val paper=drawInk(blank)
        assertNotEquals(paper.getRGB(0,0),paper.getRGB(120,120))
        val erased=drawInk(blank.copy(strokes=listOf(stroke(Brush.PEN),stroke(Brush.ERASER,w=100))))
        assertEquals(paper.getRGB(120,120),erased.getRGB(120,120))
        val image=drawInk(blank.copy(strokes=listOf(stroke(Brush.PEN,p=0),stroke(Brush.PEN,x=320))))
        assertEquals(paper.getRGB(140,120),image.getRGB(140,120))
        assertNotEquals(paper.getRGB(340,120),image.getRGB(340,120))
    }
    @Test fun independentToolsAndUndoBranch() {
        val pad=InkPad(InkPage())
        pad.brush=Brush.ERASER
        pad.down(point(7,7));pad.up(point(7,7))
        assertTrue(pad.page.strokes.isEmpty())
        pad.brush=Brush.PEN;pad.width=33
        pad.brush=Brush.HIGHLIGHTER;pad.width=70
        pad.down(point(10,10));pad.up(point(20,10))
        val a=pad.page
        pad.step(false);assertTrue(pad.canRedo)
        pad.step(true);assertEquals(a,pad.page)
        pad.step(false);pad.brush=Brush.PEN
        assertEquals(33,pad.width)
        pad.down(point(17,17));pad.up(point(21,21));assertFalse(pad.canRedo)
    }
    @Test fun pngAndArchiveReopenWithSource() {
        val root=Files.createTempDirectory("inktest").toFile()
        try {
            val p=InkPage(false,Brush.entries.mapIndexed { i,b->stroke(b,120+120*i) })
            val zip=root.resolve("out.zip")
            DesktopStore(root.resolve("first")).use { store ->
                val w=Workspace(store);w.create()
                val draft=w.draft!!
                val id=newId()
                saveDrawing(w,draft,id,p)
                saveDrawing(w,draft,id,p.copy(strokes=p.strokes+stroke(Brush.PEN,999)))
                assertEquals(1,draft.note.document.blocks.count { it.kind==Kind.INK })
                store.export(zip)
            }
            DesktopStore(root.resolve("second")).use { store ->
                store.prepare(zip).use { store.replace(it) }
                val b=store.snapshot().notes.single().document.blocks.single { it.kind==Kind.INK }
                val page=decodeInk(store.blobs.resolve(b.sourceHash!!).readBytes())
                assertEquals(p.strokes+stroke(Brush.PEN,999),page.strokes)
                val png=ImageIO.read(store.blobs.resolve(b.hash!!))
                val ref=drawInk(page)
                val colors=mutableSetOf<Int>()
                for(x in listOf(120,240,360,480,600)) {
                    assertEquals(ref.getRGB(x,120),png.getRGB(x,120))
                    colors.add(png.getRGB(x,120))
                }
                assertEquals(5,colors.size)
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun restartDraftAndExportForPrinting() {
        val dir=Files.createTempDirectory("printInk").toFile()
        try {
            val page=InkPage(true,listOf(stroke(Brush.PEN)))
            InkRecovery(dir).save(page)
            val draft=InkRecovery(dir)
            assertEquals(page,draft.read())
            val file=dir.resolve("paper.png")
            exportPaper(page,file)
            assertContentEquals(inkPng(page),file.readBytes())
            draft.clear()
            assertFalse(draft.exists)
            assertTrue(file.exists())
        } finally { dir.deleteRecursively() }
    }
    @Test fun identicalInkHasDistinctMaterial() {
        val page=InkPage(true,Brush.entries.take(4).mapIndexed { i,b ->
            InkStroke(b,0xff20372f.toInt(),64,listOf(point(300,200+i*200),point(800,200+i*200)))
        })
        val image=drawInk(page)
        fun red(x:Int,y:Int)=image.getRGB(x,y) ushr 16 and 255
        assertTrue((320..780).map { red(it,200) }.distinct().size>=4,"铅笔要能看到石墨纹理")
        assertEquals(32,red(500,400))
        assertTrue(red(500,600) in 160..190)
        assertTrue(red(271,629)<200 && red(271,429)>245)
        assertTrue((0..53).map { red(500,800+it) }.distinct().size>=12)
        assertTrue(red(500,800)<red(500,832) && red(500,832)<red(500,848))
        assertContentEquals(inkPng(page),inkPng(decodeInk(page.encode())))
    }
}
