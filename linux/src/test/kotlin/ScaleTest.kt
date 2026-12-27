package fish
import kotlin.test.*
import java.awt.Rectangle

class ScaleTest {
    private val kde="""{"outputs":[{"name":"eDP-1","enabled":true,"scale":1.5,"size":{"width":2560,"height":1600}},{"name":"DP-1","enabled":true,"scale":1,"size":{"width":1920,"height":1080}}]}"""
    private val monitors=""" 0: +*eDP-1 2560/344x1600/215+0+0  eDP-1
 1: +DP-1 1920/300x1080/200+2560+0  DP-1"""
    @Test fun nativeAndExternal() {
        val s=screenScales(kde,monitors,144f)
        assertEquals(1.5f,s.target(Rectangle(50,50,1200,800),1f))
        assertEquals(1f,s.target(Rectangle(2400,0,1200,800),1f))
    }
    @Test fun compositorScaled() {
        val s=screenScales(kde,monitors.replace("2560/344x1600","1707/344x1067"),144f)
        assertEquals(1f,s.target(Rectangle(0,0,1200,800),1f))
    }
    @Test fun noDoubleScaling() {
        assertEquals(2f,screenScales("","",192f).target(Rectangle(),2f))
        assertEquals(1.5f,screenScales("","",144f).target(Rectangle(),1f))
        assertEquals(1f,screenScales("","",96f).target(Rectangle(),1f))
        assertEquals(1f,screenScales("bad","",Float.NaN).target(Rectangle(),1f))
    }
}
