package fish
import java.awt.Rectangle
import kotlin.test.*

class CaretTest {
    @Test fun absoluteCursorIsConvertedOnlyOnce() {
        assertEquals(Rectangle(304,177,2,26),cursorPixels(Rectangle(304,177,2,26),1.0))
        assertEquals(Rectangle(608,354,4,52),cursorPixels(Rectangle(304,177,2,26),2.0))
        assertEquals(Rectangle(-40,54,1,21),cursorPixels(Rectangle(-40,54,0,21),1.0))
    }
}
