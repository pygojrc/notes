package fish

import java.awt.Rectangle
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import kotlin.math.*

data class ScreenScales(val monitors:List<Pair<Rectangle,Float>>,val fallback:Float) {
    fun target(bounds:Rectangle,native:Float):Float {
        val pixels=Rectangle((bounds.x*native).roundToInt(),(bounds.y*native).roundToInt(),
            (bounds.width*native).roundToInt(),(bounds.height*native).roundToInt())
        val match=monitors.filter { it.first.intersects(pixels) }.maxByOrNull {
            val r=it.first.intersection(pixels)
            r.width.toLong()*r.height
        }
        return max(native,match?.second ?: fallback)
    }
}

fun screenScales(kde:String,xrandr:String,dpi:Float):ScreenScales {
    val fallback=(dpi/96f).takeIf { it in .75f..4f } ?: 1f
    val outputs=runCatching { Json.parseToJsonElement(kde).jsonObject["outputs"]!!.jsonArray }.getOrNull()
    val pattern=Regex("""(\d+)(?:/\d+)?x(\d+)(?:/\d+)?([+-]\d+)([+-]\d+)\s+(\S+)""")
    val monitors=pattern.findAll(xrandr).mapNotNull { m ->
        runCatching {
            val (w,h,x,y,name)=m.destructured
            val rect=Rectangle(x.toInt(),y.toInt(),w.toInt(),h.toInt())
            val o=outputs?.map { it.jsonObject }?.first { it["name"]?.jsonPrimitive?.content==name && it["enabled"]?.jsonPrimitive?.boolean==true } ?: return@mapNotNull null
            val size=o.getValue("size").jsonObject
            val longest=max(size.getValue("width").jsonPrimitive.int,size.getValue("height").jsonPrimitive.int)
            val ratio=o.getValue("scale").jsonPrimitive.float*max(rect.width,rect.height)/longest
            require(ratio in .7f..4f)
            rect to (ratio*100).roundToInt()/100f
        }.getOrNull()
    }.toList()
    return ScreenScales(monitors,fallback)
}

private fun query(vararg cmd:String):String=runCatching {
    val p=ProcessBuilder(*cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    try {
        val reader=java.util.concurrent.CompletableFuture.supplyAsync { p.inputStream.bufferedReader().use { it.readText() } }
        reader.get(1200,TimeUnit.MILLISECONDS)
    } finally { if(p.isAlive)p.destroyForcibly() }
}.getOrDefault("")

fun readScales():ScreenScales {
    val dpi=query("xrdb","-query").lineSequence().firstOrNull { it.startsWith("Xft.dpi:") }
        ?.substringAfter(':')?.trim()?.toFloatOrNull() ?: 96f
    if(System.getenv("XDG_SESSION_TYPE")!="wayland" || System.getenv("WAYLAND_DISPLAY").isNullOrEmpty() ||
        System.getenv("XDG_CURRENT_DESKTOP")?.contains("KDE",true)!=true)return screenScales("","",dpi)
    return screenScales(query("kscreen-doctor","-j"),query("xrandr","--listactivemonitors"),dpi)
}
