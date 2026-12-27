package fish

import dev.islan.notes.core.*
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.*

object InterruptedRestore {
    @JvmStatic fun main(args:Array<String>) {
        DesktopStore(File(args[0])).use { db ->
            db.prepare(File(args[1])).use { preview ->
                db.replace(preview) {
                    require(preview.snapshot.blobs.all { db.blobs.resolve(it.hash).isFile })
                    Runtime.getRuntime().halt(73)
                }
            }
        }
    }
}

class CrashTest {
    @Test fun killDuringDatabaseTransaction() {
        val home=Files.createTempDirectory("crash").toFile()
        val fixture=File("../shared/fixtures/android-v2.zip")
        try {
            val n=Note(title="故障前")
            DesktopStore(home).use { it.save(n) }
            val run=ProcessBuilder(File(System.getProperty("java.home"),"bin/java").path,"-cp",System.getProperty("test.runtime"),
                "fish.InterruptedRestore",home.path,fixture.absolutePath).inheritIO().start()
            assertTrue(run.waitFor(60,TimeUnit.SECONDS))
            assertEquals(73,run.exitValue())
            assertTrue(home.resolve("restore.pending").exists())
            DesktopStore(home).use { db ->
                assertEquals(listOf(n),db.snapshot().notes)
                assertTrue(db.blobs.listFiles().orEmpty().isEmpty())
                db.prepare(fixture).use { db.replace(it); assertEquals(it.snapshot,db.snapshot()) }
            }
        } finally { home.deleteRecursively() }
    }
}
