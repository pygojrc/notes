package dev.islan.notes.data

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import dev.islan.notes.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class InteropTest {
    @Test fun archiveRoundTrip() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val root = File(context.cacheDir, newId()).apply { mkdirs() }
        val db = "interop-${newId()}.db"
        try {
            runBlocking {
                openStore(context, db).use { store ->
                    val transfer = Transfer(root, store)
                    val args = InstrumentationRegistry.getArguments()
                    val variant = args.getString("interop", "android")
                    val source = when (variant) {
                        "seed" -> context.filesDir.resolve("seed.zip").inputStream()
                        "linux" -> context.filesDir.resolve("linux.zip").inputStream()
                        else -> instrumentation.context.assets.open("android-v2.zip")
                    }
                    val initial = source.use { transfer.prepare(it) }.use {
                        transfer.restore(it)
                        it.snapshot
                    }
                    assertEquals(initial, store.snapshot())
                    if (variant == "seed") {
                        check(Build.VERSION.SDK_INT >= 30)
                        val bitmap = Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
                        suspend fun picture(format: Bitmap.CompressFormat, index: Int): Block {
                            for (x in 0..63) for (y in 0..47) bitmap.setPixel(x,y,Color.rgb(x*4,y*5,index*40))
                            val bytes = ByteArrayOutputStream()
                            check(bitmap.compress(format,83,bytes))
                            return Block(kind=Kind.IMAGE,hash=transfer.addImage(bytes.toByteArray().inputStream()))
                        }
                        val old = picture(Bitmap.CompressFormat.PNG,1)
                        val parent = Folder(name="跨端验证")
                        val child = Folder(name="合成图片",parentId=parent.id)
                        store.putFolder(parent)
                        store.putFolder(child)
                        val note = Note(title="跨端原稿",folderId=child.id,tags=listOf("小鱼"),document=Document(blocks=listOf(old)))
                        store.save(note,false)
                        val blocks = listOf(Block(text="甲🐟乙",marks=listOf(Mark(Style.BOLD,1,3))),
                            picture(Bitmap.CompressFormat.JPEG,2),picture(Bitmap.CompressFormat.WEBP_LOSSLESS,3),
                            picture(Bitmap.CompressFormat.WEBP_LOSSY,4),Block(kind=Kind.CHECK,text="100% 甲_乙 Note",checked=true))
                        store.save(note.copy(title="安卓合成",document=Document(blocks=blocks)),true)
                    }
                    val snapshot = store.snapshot()
                    val target = snapshot.notes.single { it.title == if (variant=="linux") "桌面改题" else "安卓合成" }
                    assertEquals(listOf(Mark(Style.BOLD,1,3)),target.document.blocks.first().marks)
                    assertTrue(snapshot.notes.any { it.deletedAt!=null })
                    val live = snapshot.notes.flatMap { it.document.hashes() }.toSet()
                    assertTrue(snapshot.history.any { (it.document.hashes()-live).isNotEmpty() })
                    val output = context.filesDir.resolve("roundtrip.zip")
                    transfer.export(output)
                    output.inputStream().use { transfer.prepare(it) }.use { assertEquals(snapshot,it.snapshot) }
                }
            }
        } finally {
            context.deleteDatabase(db)
            root.deleteRecursively()
        }
    }
}
