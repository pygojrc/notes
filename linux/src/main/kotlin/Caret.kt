package fish

import java.awt.*
import java.awt.event.*
import java.awt.font.TextHitInfo
import java.text.AttributedString
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.Timer
import kotlin.concurrent.thread
import kotlin.math.roundToInt

fun cursorPixels(rect:Rectangle,scale:Double)=Rectangle(
    (rect.x*scale).roundToInt(),(rect.y*scale).roundToInt(),
    (rect.width*scale).roundToInt().coerceAtLeast(1),(rect.height*scale).roundToInt().coerceAtLeast(1)
)

private fun symbol(e:KeyEvent):Int=when(e.keyCode) {
    KeyEvent.VK_SPACE -> 32
    KeyEvent.VK_ENTER -> 0xff0d
    KeyEvent.VK_BACK_SPACE -> 0xff08
    KeyEvent.VK_TAB -> 0xff09
    KeyEvent.VK_ESCAPE -> 0xff1b
    KeyEvent.VK_DELETE -> 0xffff
    KeyEvent.VK_SHIFT -> if(e.keyLocation==KeyEvent.KEY_LOCATION_RIGHT)0xffe2 else 0xffe1
    KeyEvent.VK_CONTROL -> 0xffe3
    KeyEvent.VK_LEFT -> 0xff51
    KeyEvent.VK_UP -> 0xff52
    KeyEvent.VK_RIGHT -> 0xff53
    KeyEvent.VK_DOWN -> 0xff54
    KeyEvent.VK_PAGE_UP -> 0xff55
    KeyEvent.VK_PAGE_DOWN -> 0xff56
    KeyEvent.VK_HOME -> 0xff50
    KeyEvent.VK_END -> 0xff57
    else -> e.keyChar.code.takeIf { it in 33..126 } ?: 0
}

class CaretBridge(private val window:Window,script:String):KeyEventDispatcher,AutoCloseable {
    private val process=ProcessBuilder("/usr/bin/python3","-I",script).start()
    private val output=process.outputStream.bufferedWriter()
    private val replies=LinkedBlockingQueue<String>()
    private val manager=KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private var current:Component?=null
    @Volatile private var field:java.awt.im.InputMethodRequests?=null
    private var last:Rectangle?=null
    private var suppress=false
    private val timer=Timer(60) { update() }

    init {
        thread(isDaemon=true) {
            process.inputStream.bufferedReader().useLines { lines ->
                for(line in lines) {
                    if(line.startsWith("C")) {
                        val text=String(Base64.getDecoder().decode(line.drop(1)),Charsets.UTF_8)
                        val session=field
                        EventQueue.invokeLater {
                            val target=current
                            if(target!=null && target.isShowing && text.isNotEmpty() && session!=null && target.inputMethodRequests===session) {
                                target.dispatchEvent(InputMethodEvent(target,InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                                    AttributedString(text).iterator,text.length,null,null))
                            }
                        }
                    } else replies.offer(line)
                }
            }
        }
        if(replies.poll(1200,TimeUnit.MILLISECONDS)=="ready") {
            manager.addKeyEventDispatcher(this)
            timer.start()
        } else process.destroy()
    }

    private fun send(line:String) {
        output.write(line)
        output.newLine()
        output.flush()
    }

    private fun update() {
        if(!process.isAlive) { close();return }
        runCatching {
            val owner=window.focusOwner
            val requests=owner?.inputMethodRequests
            val rect=requests?.getTextLocation(TextHitInfo.leading(0))
            val target=if(rect!=null && rect.height>0)owner else null
            if(current!==target || field!==requests) {
                field=requests
                if(current!=null) { send("Reset");send("FocusOut") }
                current=target
                last=null
                suppress=false
                if(target!=null)send("FocusIn")
            }
            if(target!=null && rect!=null) {
                val pixels=cursorPixels(rect,target.graphicsConfiguration.defaultTransform.scaleX)
                if(last!=pixels) {
                    if(System.getenv("XIAOYU_DISPLAY_INFO")=="1")System.err.println("caret="+pixels)
                    send("R ${pixels.x} ${pixels.y} ${pixels.width} ${pixels.height}")
                    last=pixels
                }
            }
        }.onFailure { close() }
    }

    override fun dispatchKeyEvent(e:KeyEvent):Boolean {
        if(!window.isFocused || e.component!==window.focusOwner)return false
        if(e.id==KeyEvent.KEY_TYPED)return suppress
        update()
        val up=e.id==KeyEvent.KEY_RELEASED
        if(!up)suppress=false
        val sym=symbol(e)
        if(current==null || sym==0 || e.isAltDown || e.isMetaDown)return false
        val state=(if(e.isShiftDown)1 else 0)+(if(e.isControlDown)4 else 0)
        return runCatching {
            send("K $sym $state ${if(up)1 else 0} ${e.`when` and 0xffffffffL}")
            val answer=replies.poll(450,TimeUnit.MILLISECONDS) ?: error("输入法无响应")
            val handled=answer.startsWith("1:")
            val text=String(Base64.getDecoder().decode(answer.substringAfter(':')),Charsets.UTF_8)
            if(text.isNotEmpty()) {
                e.component.dispatchEvent(InputMethodEvent(e.component,InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                    AttributedString(text).iterator,text.length,null,null))
            }
            if(!up)suppress=handled
            handled
        }.getOrElse { close();false }
    }

    override fun close() {
        timer.stop()
        manager.removeKeyEventDispatcher(this)
        runCatching { output.close() }
        process.destroy()
    }
}
