package app.katmobile

internal object ScreenCapability {
    fun supportsExit(reply:ByteArray):Boolean =
        reply.size==110 && reply[4].toInt()==0 &&
        reply.copyOfRange(0,4).contentEquals("KP1H".toByteArray()) &&
        reply.copyOfRange(10,14).contentEquals("KATS".toByteArray()) &&
        reply.copyOfRange(17,21).contentEquals("SCR1".toByteArray())
}
