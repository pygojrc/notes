package fish

import dev.islan.notes.core.*
import java.nio.file.Files
import kotlin.test.*

class WindowTest {
    @Test fun activationIsConsumedOnce() {
        val dir=Files.createTempDirectory("activation").toFile()
        try {
            DesktopStore(dir).use { db ->
                assertFalse(db.consumeActivation())
                assertFailsWith<AlreadyRunning> { DesktopStore(dir) }
                assertTrue(db.consumeActivation())
                assertFalse(db.consumeActivation())
            }
        } finally { dir.deleteRecursively() }
    }
    @Test fun leaveSavesAndDeletedNotesStaySeparate() {
        val root=Files.createTempDirectory("window").toFile()
        try {
            DesktopStore(root).use { db ->
                val pane=Workspace(db)
                pane.create()
                val a=pane.draft!!
                a.edit(a.note.copy(title="雨中小鱼"))
                pane.create()
                pane.leave()
                assertEquals(1,pane.notes.size)
                pane.open(pane.notes.single())
                pane.change(Change.Trash)
                assertTrue(pane.notes.isEmpty())
                pane.filter(Query(shelf=Shelf.TRASH))
                pane.open(pane.notes.single())
                pane.change(Change.Restore)
                pane.filter(Query())
                assertEquals("雨中小鱼",pane.notes.single().title)
            }
        } finally { root.deleteRecursively() }
    }
}
