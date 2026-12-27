package fish

import dev.islan.notes.core.*
import dev.islan.notes.core.ink.*
import java.nio.file.Files
import kotlin.test.*

class EditorTest {
    @Test fun toolbarFocusLossKeepsRangeButNotAcrossEdits() {
        val b=Block(text="甲🐟乙")
        val pending=FormattingSelection()
        pending.observe(b,androidx.compose.ui.text.TextRange(3,1))
        pending.observe(b,androidx.compose.ui.text.TextRange(3))
        assertEquals(listOf(Mark(Style.BOLD,1,3)),pending.applyTo(b,Style.BOLD).marks)
        assertFails { pending.applyTo(b.copy(text="新正文"),Style.BOLD) }
        assertFails { pending.applyTo(b.copy(id=newId()),Style.BOLD) }
        pending.clear()
        assertFails { pending.applyTo(b,Style.BOLD) }
    }

    @Test fun inputAndSelection() {
        val source=Block(text="甲🐟乙",marks=listOf(Mark(Style.BOLD,1,3)))
        val result=source.edited("甲🐟乙🐟")
        assertEquals(source.marks,result.marks)
        assertEquals("甲🐬乙",source.edited("甲🐬乙").text)
        assertEquals(listOf(Mark(Style.BOLD,3,5)),source.edited("你好甲🐟乙").marks)
    }

    @Test fun editableInkAndMap() {
        val page=InkPage(strokes=listOf(InkStroke(Brush.PEN,0xff123456.toInt(),9,listOf(InkPoint(10,10,180),InkPoint(300,360,210)))))
        assertEquals(page,decodeInk(page.encode()))
        val image=drawInk(page)
        assertEquals(1200,image.width)
        assertNotEquals(image.getRGB(0,0),image.getRGB(10,10))
        val root=Block(kind=Kind.MIND,text="根")
        val tree=Document(blocks=listOf(root,Block(kind=Kind.MIND,text="鱼",parentId=root.id)))
        assertTrue(drawMap(tree).width>300)
    }

    @Test fun autosaveHistoryAndFailure() {
        val root=Files.createTempDirectory("editor").toFile()
        try {
            DesktopStore(root).use { store ->
                val base=Note(title="原稿")
                store.save(base)
                val session=Draft(store,base)
                session.edit(base.copy(title="新稿"))
                session.edit(session.note.copy(title="再改"))
                session.flush()
                assertEquals("再改",store.snapshot().notes.single().title)
                assertEquals(1,store.snapshot().history.size)
                session.edit(session.note.copy(folderId="missing"))
                assertFails { session.flush() }
                assertTrue(session.dirty)
                assertNull(store.snapshot().notes.single().folderId)
                session.edit(session.note.copy(folderId=null))
                session.flush()
                assertFalse(session.dirty)
            }
        } finally { root.deleteRecursively() }
    }
}
