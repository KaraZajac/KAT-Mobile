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

/** Who answers on a link that is open: the Flipper's own service, or KAT Pocket Remote in its place. */
internal enum class FlipperPeer { SYSTEM, REMOTE, NONE }

/** Ask the likely one first. A wrong guess costs the link: a Remote command ends the session of the Flipper's own service. */
internal fun flipperPeer(remoteLikely:Boolean, system:()->Boolean, remote:()->Boolean):FlipperPeer = when {
    remoteLikely && remote() -> FlipperPeer.REMOTE
    system() -> FlipperPeer.SYSTEM
    !remoteLikely && remote() -> FlipperPeer.REMOTE
    else -> FlipperPeer.NONE
}

internal enum class NextStep { OPEN, TO_REMOTE, AGAIN, GIVE_UP }

/** How long Screen waits for the Remote to be closed on the Flipper. */
internal const val RETURN_WAIT_MS=120_000L

/**
 * After a try to reach the Flipper's own service. With Pocket Remote open, Connect goes on to the Remote, as it always
 * did; on the way back from it to Screen ([returning]) it is the Remote that has to be closed first, so that waits.
 */
internal fun nextStep(peer:FlipperPeer, returning:Boolean, tries:Int, waitedMs:Long):NextStep = when {
    peer==FlipperPeer.SYSTEM -> NextStep.OPEN
    returning -> if(waitedMs<RETURN_WAIT_MS) NextStep.AGAIN else NextStep.GIVE_UP
    peer==FlipperPeer.REMOTE -> NextStep.TO_REMOTE
    tries<3 -> NextStep.AGAIN
    else -> NextStep.GIVE_UP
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
