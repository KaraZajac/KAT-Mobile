package app.katmobile

import org.junit.Assert.*
import org.junit.Test

class ScreenCapabilityTest {
    @Test fun onlyLocalHelloAllowsExit(){
        val hello=ByteArray(110)
        "KP1H".toByteArray().copyInto(hello)
        "KATS".toByteArray().copyInto(hello,10)
        assertFalse(ScreenCapability.supportsExit(hello))
        "SCR1".toByteArray().copyInto(hello,17)
        assertTrue(ScreenCapability.supportsExit(hello))
        assertFalse(ScreenCapability.supportsExit(hello.copyOf(17)))
        hello[4]=1
        assertFalse(ScreenCapability.supportsExit(hello))
    }
}
