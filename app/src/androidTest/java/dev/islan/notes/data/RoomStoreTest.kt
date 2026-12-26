package dev.islan.notes.data

import androidx.test.platform.app.InstrumentationRegistry
import android.os.Bundle
import android.os.SystemClock
import dev.islan.notes.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RoomStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = "contract-${newId()}.db"

    private fun isolated(block: suspend Store.() -> Unit) {
        try {
            runBlocking { openStore(context, db).use { it.block() } }
        } finally {
            context.deleteDatabase(db)
        }
    }

    @Test fun largeLibraryKeepsCombinedFiltersAndRecentOrdering() = isolated {
        val rows = (1..6000).map { index ->
            val mind = index % 20 == 0
            Note(title = "日记 $index", tags = if (index % 3 == 0) listOf("旅行") else emptyList(),
                favorite = index % 4 == 0, openedAt = index.toLong(),
                document = Document(blocks = listOf(Block(kind = if (mind) Kind.MIND else Kind.TEXT, text = "清晨的海风吹过灯塔"))))
        }
        val start = SystemClock.elapsedRealtime()
        replace(Snapshot(rows,emptyList(),emptyList(),emptyList()))
        val load = SystemClock.elapsedRealtime()
        assertEquals(6000,watch(Query()).first().size)
        val all = SystemClock.elapsedRealtime()
        val result = watch(Query(order = Order.RECENT, search = "海风吹", type = ContentFilter.MIND,
            tag = "旅行", favorite = true, unfiled = true)).first()
        val end = SystemClock.elapsedRealtime()
        assertEquals((6000 downTo 60 step 60).map(Int::toLong), result.map { it.openedAt })
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString("stream", "6000 rows load=${load-start}ms list=${all-load}ms query=${end-all}ms 100 hits ")
        })
    }

    @Test fun folderHierarchyAndCycle() = isolated {
        val parent = Folder(name = "旅行")
        val nested = Folder(name = "海边", parentId = parent.id)
        putFolder(parent)
        putFolder(nested)
        assertTrue(runCatching { putFolder(parent.copy(parentId = nested.id)) }.isFailure)
        assertEquals(nested, folders().first().single { it.id == nested.id })
        dropFolder(parent.id)
        assertNull(folders().first().single().parentId)
    }

    @Test fun tagsFavoritesRecentAndContentFilter() = isolated {
        val folder = Folder(name = "测试")
        putFolder(folder)
        val first = Note(title = "收藏", favorite = true, tags = listOf("旅行","摄影"), openedAt = 22, updatedAt = 2,
            document = Document(blocks = listOf(Block(kind = Kind.MIND, text = "南岸山路"))))
        val second = Note(title = "同名", folderId = folder.id, tags = listOf("旅行家"), openedAt = 12, updatedAt = 5)
        save(first,false)
        save(second,false)
        assertEquals(first,get(first.id))
        assertEquals(listOf(first.id,second.id),watch(Query(order=Order.RECENT)).first().map { it.id })
        for (query in listOf(Query(favorite=true),Query(tag="旅行"),Query(unfiled=true),Query(type=ContentFilter.MIND),Query(search="岸山",tag="摄影"))) {
            assertEquals(first.id,watch(query).first().single().id)
        }
        assertEquals(second.id,watch(Query(type=ContentFilter.TEXT)).first().single().id)
        val before = snapshot()
        replace(before)
        assertEquals(before,snapshot())
    }

    @Test fun literalSearchAndOrder() = isolated {
        val alpha = Note(title = "Alpha", createdAt = 2, updatedAt = 7)
        val beta = Note(title = "Beta", createdAt = 4, updatedAt = 6, document = Document(
            blocks = listOf(Block(kind = Kind.CHECK, text = "到南桥散步_%", checked = true))
        ))
        save(beta, false)
        save(alpha, false)
        assertEquals(listOf(alpha.id, beta.id), watch(Query()).first().map { it.id })
        assertEquals(beta.id, watch(Query(order = Order.CREATED)).first().first().id)
        assertEquals(alpha.id, watch(Query(order = Order.TITLE)).first().first().id)
        for (q in listOf("南桥", "_", "%")) assertEquals(beta.id, watch(Query(search = q)).first().single().id)
        assertEquals(alpha.id, watch(Query(search = "LPH")).first().single().id)
        batch(setOf(beta.id), Change.Pin(true))
        assertEquals(1, watch(Query()).first().first().completed)
    }

    @Test fun folderTrashAndPurge() = isolated {
        val f = Folder(name = "灵感")
        putFolder(f)
        val a = Note(title = "一", reminderAt = 88)
        val b = Note(title = "二")
        save(a, false)
        save(b, false)
        val both = setOf(a.id, b.id)
        batch(both, Change.Move(f.id))
        assertEquals(2, watch(Query(folderId = f.id)).first().size)
        dropFolder(f.id)
        assertNull(get(a.id)!!.folderId)
        assertEquals(1, pendingReminders().size)
        batch(both, Change.Archive(true))
        assertTrue(watch(Query()).first().isEmpty())
        assertEquals(2, watch(Query(Shelf.ARCHIVED)).first().size)
        batch(both, Change.Trash)
        assertTrue(pendingReminders().isEmpty())
        assertEquals(2, watch(Query(Shelf.TRASH)).first().size)
        batch(setOf(b.id), Change.Restore)
        purge(both)
        assertNull(get(a.id))
        assertNotNull(get(b.id))
    }

    @Test fun checkpointReopenAndRollback() = isolated {
        val a = Note(title = "初稿")
        save(a, true)
        save(a.copy(title = "修改"), true)
        save(a.copy(title = "定稿"), false)
        val before = snapshot()
        assertEquals("初稿", history(a.id).single().title)
        openStore(context, db).use { second -> assertEquals(before, second.snapshot()) }
        val invalid = before.copy(notes = listOf(a, a.copy(title = "冲突")))
        val error = runCatching { replace(invalid) }.exceptionOrNull()
        assertNotNull(error)
        assertEquals(before, snapshot())
        assertTrue(runCatching { batch(setOf(a.id), Change.Move(newId())) }.isFailure)
        assertEquals(before, snapshot())
        replace(Snapshot(emptyList(), emptyList(), emptyList(), emptyList()))
        assertNull(get(a.id))
        replace(before)
        assertEquals(before, snapshot())
    }

    @Test fun historicalAttachmentRemainsAvailable() = isolated {
        val b = Blob("a".repeat(64), 25, "image/png")
        val a = Note(document = Document(blocks = listOf(Block(kind = Kind.IMAGE, hash = b.hash))))
        assertTrue(runCatching { save(a, true) }.isFailure)
        register(b)
        save(a, false)
        save(a.copy(document = Document()), true)
        assertEquals(listOf(b), snapshot().blobs)
        batch(setOf(a.id), Change.Trash)
        purge(setOf(a.id))
        assertTrue(snapshot().blobs.isEmpty())
        assertTrue(history(a.id).isEmpty())
    }
}
