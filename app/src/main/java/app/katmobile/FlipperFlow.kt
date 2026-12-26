package app.katmobile

/** A remembered device is never evidence of a live Bluetooth session. */
internal data class FlipperFlow(
    val bluetooth:Boolean, val active:Boolean, val ready:Boolean, val live:Boolean,
    val usbPresent:Boolean, val otherRadio:Boolean, val recording:Boolean,
    val blocked:Boolean, val single:Boolean, val hasDevice:Boolean
) {
    val connected=if(bluetooth) active && (ready || live) else usbPresent || live
    val idle=!active && !live && !otherRadio && !blocked && !recording
    val canSwitch=idle
    val canConnect=bluetooth && (idle || active && !recording && !blocked)
    val canReceive=if(live) !blocked && !recording else connected && !otherRadio && !blocked && !recording
    val canRecord=recording || (live && single && !blocked)
    val canScreen=bluetooth && connected && hasDevice && !blocked && !recording && !otherRadio
}

internal enum class RemoteOffer { INSTALL, UPDATE, CURRENT, INCOMPATIBLE }

internal fun remoteOffer(state:CompanionStorage.State, candidate:CompanionManifest):RemoteOffer {
    val current=state.current
    return when {
        state.sdkApi!=null && state.sdkApi!=candidate.api ||
            current!=null && current.api!=candidate.api -> RemoteOffer.INCOMPATIBLE
        current==null -> RemoteOffer.INSTALL
        Integer.compareUnsigned(current.version,candidate.version)<0 -> RemoteOffer.UPDATE
        else -> RemoteOffer.CURRENT
    }
}
