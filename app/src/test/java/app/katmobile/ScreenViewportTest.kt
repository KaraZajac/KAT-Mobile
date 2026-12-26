package app.katmobile

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenViewportTest {
    @Test fun portraitAfterLandscape(){
        repeat(3){
            assertEquals(2109 to 996,ScreenViewport.available(2340,1080,231,84))
            assertEquals(1080 to 2108,ScreenViewport.available(1080,2340,0,232))
        }
    }
    @Test fun noNavigationBar(){
        assertEquals(1200 to 800,ScreenViewport.available(1200,800,0,0))
    }
    @Test fun transientEmptyBounds(){
        assertEquals(1 to 1,ScreenViewport.available(0,0,100,100))
    }
}
