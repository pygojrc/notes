package dev.islan.notes.device

import java.io.File
import java.io.DataInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class IdentityTest {
    private val main = File("src/main")
    private val res = main.resolve("res")
    private val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(main.resolve("AndroidManifest.xml"))
    private val app = manifest.getElementsByTagName("application").item(0) as Element

    @Test fun standalonePackageAndSharedName() {
        assertEquals("@string/app_name", app.getAttribute("android:label"))
        assertTrue(res.resolve("values/device_strings.xml").readText().contains("""<string name="app_name">小鱼笔记</string>"""))
        val config = File("build.gradle.kts").readText()
        assertTrue(config.contains("""applicationId = "dev.xiaoyu.notes""""))
        assertTrue(config.contains("""namespace = "dev.islan.notes""""))
    }

    private fun verifyPng(file: File, edge: Int, round: Boolean = false) {
        DataInputStream(file.inputStream()).use { png ->
            assertEquals(0x89504e470d0a1a0auL.toLong(),png.readLong())
            assertEquals(13,png.readInt())
            assertEquals(0x49484452,png.readInt())
            assertEquals(edge,png.readInt())
            assertEquals(edge,png.readInt())
            assertEquals(8,png.readUnsignedByte())
            if (round) assertEquals(6,png.readUnsignedByte())
        }
    }

    @Test fun adaptiveRoundAndLegacySizesAndStartingWindow() {
        assertEquals("@mipmap/ic_launcher", app.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_round", app.getAttribute("android:roundIcon"))
        assertEquals("@style/Theme.Xiaoyu", app.getAttribute("android:theme"))
        for ((qualifier, width) in mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)) {
            for (icon in listOf("ic_launcher","ic_launcher_round")) {
                verifyPng(res.resolve("mipmap-$qualifier/$icon.png"),width,icon == "ic_launcher_round")
                val xml = res.resolve("mipmap-anydpi-v26/$icon.xml").readText()
                assertTrue(xml.contains("adaptive-icon") && xml.contains("@drawable/xiaoyu_foreground"))
            }
            verifyPng(res.resolve("drawable-$qualifier/xiaoyu_art.png"),width * 3 / 2)
        }
        assertTrue(res.resolve("values-v31/themes.xml").readText().contains("android:windowSplashScreenAnimatedIcon"))
        assertTrue(res.resolve("values/themes.xml").readText().contains("android:windowBackground"))
    }
}
