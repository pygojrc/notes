package dev.islan.notes.data

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import dev.islan.notes.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TransferTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = "zip-${newId()}.db"

    @Test fun restrictProviders() {
        Transfer.requireLocal(Uri.parse("content://com.android.externalstorage.documents/document/primary%3ATest"))
        for (bad in listOf("file:///tmp/note", "content://cloud.example/document/x", "https://example.org")) {
            assertTrue(runCatching { Transfer.requireLocal(Uri.parse(bad)) }.isFailure)
        }
    }

    @Test fun firstLargeAttachmentSurvivesBothZipExports() {
        val root = File(context.cacheDir, newId()).apply { mkdirs() }
        try {
            runBlocking {
                openStore(context, db).use { store ->
                    val transfer = Transfer(root, store)
                    val png = context.resources.openRawResource(dev.islan.notes.R.drawable.xiaoyu_art).use { it.readBytes() }
                    assertTrue(png.size > 512)
                    val hash = transfer.addImage(png.inputStream())
                    val note = Note(title = "大图片", document = Document(blocks = listOf(Block(kind = Kind.IMAGE, hash = hash))))
                    store.save(note, false)
                    val original = store.snapshot()
                    for (markdown in listOf(false, true)) {
                        val zip = File(root, "readback-$markdown.zip")
                        transfer.export(zip, markdown)
                        ZipFile(zip).use { archive ->
                            val item = archive.entries().asSequence().single { it.name.contains(hash) }
                            assertArrayEquals(png, archive.getInputStream(item).use { it.readBytes() })
                        }
                        if (!markdown) {
                            zip.inputStream().use { transfer.prepare(it) }.use { assertEquals(original, it.snapshot) }
                        }
                    }
                }
            }
        } finally {
            context.deleteDatabase(db)
            root.deleteRecursively()
        }
    }

    @Test fun imageBackupDamageAndRollback() {
        val root = File(context.cacheDir, newId()).apply { mkdirs() }
        try {
            runBlocking {
                openStore(context, db).use { store ->
                    val transfer = Transfer(root, store)
                    val bytes = ByteArrayOutputStream().apply {
                        Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, this)
                    }.toByteArray()
                    assertTrue(runCatching { transfer.addImage("bad".byteInputStream()) }.isFailure)
                    val hash = transfer.addImage(bytes.inputStream())
                    assertEquals(hash, transfer.addImage(bytes.inputStream()))
                    val folder = Folder(name = "中文")
                    store.putFolder(folder)
                    val a = Note(title = "有图", folderId = folder.id, document = Document(blocks = listOf(
                        Block(kind = Kind.IMAGE, hash = hash), Block(kind = Kind.CHECK, text = "买菜", checked = true)
                    )))
                    store.save(a, false)
                    store.save(a.copy(title = "新标题"), true)
                    val before = store.snapshot()
                    val zip = File(root, "A.zip")
                    transfer.export(zip)
                    val markdown = File(root, "M.zip")
                    transfer.export(markdown, true)
                    ZipFile(markdown).use { archive ->
                        assertEquals(2, archive.size())
                        assertTrue(archive.getInputStream(archive.entries().asSequence().single { it.name.endsWith(".md") }).bufferedReader().readText().contains("买菜"))
                    }
                    store.batch(setOf(a.id), Change.Trash)
                    val after = store.snapshot()
                    val broken = zip.readBytes().copyOf(zip.length().toInt() - 9)
                    assertTrue(runCatching { transfer.prepare(broken.inputStream()) }.isFailure)
                    assertEquals(after, store.snapshot())
                    zip.inputStream().use { transfer.prepare(it) }.use { prepared ->
                        assertEquals(before, prepared.snapshot)
                        assertEquals(after, store.snapshot())
                        transfer.restore(prepared)
                    }
                    assertEquals(before, store.snapshot())
                    assertArrayEquals(bytes, transfer.image(hash).readBytes())
                    zip.inputStream().use { transfer.prepare(it) }.use { prepared ->
                        prepared.stage.resolve(hash).writeText("损坏")
                        assertTrue(runCatching { transfer.restore(prepared) }.isFailure)
                        assertEquals(before, store.snapshot())
                        assertArrayEquals(bytes, transfer.image(hash).readBytes())
                    }
                }
            }
        } finally {
            context.deleteDatabase(db)
            root.deleteRecursively()
        }
    }

    @Test fun cleanupSkipsInFlightFilesAndExportDetectsShortWrites() {
        val root = File(context.cacheDir, newId()).apply { mkdirs() }
        try {
            openStore(context, db).use { store ->
                val old = Transfer(root, store).temporary()
                val active = Transfer(root, store)
                val file = active.temporary().apply { writeText("完整") }
                runBlocking { active.clearStaging() }
                assertFalse(old.exists())
                assertTrue(file.exists())
                active.verifyExport(file, "完整".byteInputStream())
                assertTrue(runCatching { active.verifyExport(file, "完".byteInputStream()) }.isFailure)
                assertTrue(runCatching { active.verifyExport(file, "相同".byteInputStream()) }.isFailure)
            }
        } finally {
            context.deleteDatabase(db)
            root.deleteRecursively()
        }
    }
}
