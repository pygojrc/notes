package fish

import dev.islan.notes.core.*
import java.nio.file.Files
import kotlin.test.*

class SafetyTest {
    @Test fun folderAndHistoryChecks() {
        val root=Files.createTempDirectory("folders").toFile()
        try {
            DesktopStore(root).use { db ->
                val a=Folder(name="根")
                val b=Folder(name="下级",parentId=a.id)
                db.folder(a)
                db.folder(b)
                assertFails { db.folder(a.copy(parentId=b.id)) }
                val n=Note(title="日记",tags=listOf("归类"),folderId=b.id)
                db.save(n)
                assertEquals(n,db.find(Query(tag="归类",folderId=b.id)).single())
                db.removeFolder(a.id)
                assertNull(db.snapshot().folders.single().parentId)
                db.removeFolder(b.id)
                assertNull(db.note(n.id)?.folderId)
                assertFails { db.save(n.copy(folderId=null,document=Document(blocks=listOf(Block(text="🐟",marks=listOf(Mark(Style.BOLD,0,1))))))) }
                assertEquals("日记",db.note(n.id)?.title)
                assertFails { db.export(root.resolve("notes.db")) }
            }
        } finally { root.deleteRecursively() }
    }
}
