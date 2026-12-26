package app.katmobile

import org.junit.Assert.*
import org.junit.Test
import io.kat.pocket.RpcPipe
import io.kat.pocket.Wire
import java.io.File
import java.io.ByteArrayOutputStream

class FlipperFlowTest {
    @Test fun backReturnsToScreenOriginThenFlipper(){
        val nav=PanelNavigation(false)
        assertEquals(PanelPage.MANAGER,nav.page)
        nav.back()
        assertEquals(PanelPage.FLIPPER,nav.page)
        nav.showScreen()
        nav.back()
        assertEquals(PanelPage.FLIPPER,nav.page)
        nav.showManager()
        nav.showScreen()
        nav.back()
        assertEquals(PanelPage.MANAGER,nav.page)
        val returning=PanelNavigation(true)
        assertEquals(PanelPage.SCREEN,returning.page)
        returning.back()
        assertEquals(PanelPage.MANAGER,returning.page)
    }

    private val off=FlipperFlow(true,false,false,false,false,false,false,false,true,true)
    private val ready=off.copy(active=true,ready=true)
    private val rx=ready.copy(ready=false,live=true)
    @Test fun rememberedDeviceIsOffline(){
        for(state in listOf(off,off.copy(ready=true),off.copy(hasDevice=false))){
            assertTrue(state.canConnect)
            assertFalse(state.connected||state.canScreen||state.canReceive||state.canRecord)
        }
    }
    @Test fun linkingCanOnlyCancel(){
        val state=off.copy(active=true)
        assertTrue(state.canConnect)
        assertFalse(state.canScreen||state.canReceive||state.canRecord||state.canSwitch)
    }
    @Test fun readyBeforeRecording(){
        assertTrue(ready.canScreen&&ready.canReceive)
        assertFalse(ready.canRecord)
        assertTrue(rx.canRecord&&rx.canReceive&&rx.canScreen)
        assertFalse(rx.copy(single=false).canRecord)
    }
    @Test fun captureStaysOpenUntilStopped(){
        val recording=rx.copy(recording=true)
        assertFalse(recording.canScreen||recording.canReceive||recording.canConnect)
        assertTrue(recording.canRecord)
    }
    @Test fun busyDoesNotChangeTransport(){
        for(state in listOf(ready.copy(blocked=true),off.copy(otherRadio=true))){
            assertFalse(state.canSwitch||state.canConnect||state.canReceive||state.canScreen)
        }
    }
    @Test fun usbDoesNotRequireRemote(){
        val usb=off.copy(bluetooth=false,usbPresent=true)
        assertTrue(usb.canReceive)
        assertFalse(usb.canScreen||usb.canConnect)
        assertFalse(usb.copy(usbPresent=false).canReceive)
    }

    /** Who is asked, in this order; and who is found. */
    private fun asked(likely:Boolean,system:Boolean,remote:Boolean):Pair<FlipperPeer,String>{
        var order=""
        return flipperPeer(likely,{order+="S";system},{order+="R";remote}) to order
    }
    @Test fun theLikelyOneIsAskedFirst(){
        // A Remote command ends the session of the Flipper's own service: it never gets one when it answers.
        assertEquals(FlipperPeer.SYSTEM to "S",asked(false,system=true,remote=false))
        assertEquals(FlipperPeer.REMOTE to "SR",asked(false,system=false,remote=true))
        assertEquals(FlipperPeer.REMOTE to "R",asked(true,system=false,remote=true))
        assertEquals(FlipperPeer.SYSTEM to "RS",asked(true,system=true,remote=false))
        assertEquals(FlipperPeer.NONE to "SR",asked(false,system=false,remote=false))
        assertEquals(FlipperPeer.NONE to "RS",asked(true,system=false,remote=false))
    }
    @Test fun connectGoesOnToAnOpenRemote(){
        assertEquals(NextStep.OPEN,nextStep(FlipperPeer.SYSTEM,false,1,0))
        assertEquals(NextStep.TO_REMOTE,nextStep(FlipperPeer.REMOTE,false,1,3000))
        assertEquals(NextStep.AGAIN,nextStep(FlipperPeer.NONE,false,2,9000))
        assertEquals(NextStep.GIVE_UP,nextStep(FlipperPeer.NONE,false,3,20_000))
    }
    @Test fun screenWaitsUntilTheRemoteIsClosed(){
        // The way back from the Remote: it is still open until Back is pressed on the Flipper, however many tries that takes.
        assertEquals(NextStep.AGAIN,nextStep(FlipperPeer.REMOTE,true,40,RETURN_WAIT_MS-1))
        assertEquals(NextStep.AGAIN,nextStep(FlipperPeer.NONE,true,40,RETURN_WAIT_MS-1))
        assertEquals(NextStep.GIVE_UP,nextStep(FlipperPeer.REMOTE,true,41,RETURN_WAIT_MS))
        assertEquals(NextStep.OPEN,nextStep(FlipperPeer.SYSTEM,true,41,RETURN_WAIT_MS))
    }
    @Test fun aPingEndsWithoutAnAnswer(){
        lateinit var rpc:RpcPipe
        rpc=RpcPipe{data->
            val msg=Wire.fields(Wire.Frames().feed(data).single())
            assertTrue("the Flipper's own ping",msg.containsKey(5))
            rpc.feed(Wire.frame(Wire.number(msg,1).toInt(),6,byteArrayOf()))
        }
        assertTrue(rpc.ping(2000))
        val start=System.nanoTime()
        assertFalse(RpcPipe{}.ping(60))
        assertTrue((System.nanoTime()-start)/1_000_000 in 50..1500)
    }

    @Test fun firmwareByTheNameItGivesItself(){
        // As the released firmwares answer over RPC (firmware_version, firmware_branch).
        assertEquals(CompanionFirmware.Doctor006,CompanionFirmware.of("doctor-006","doctor-006"))
        assertEquals(CompanionFirmware.Unleashed095,CompanionFirmware.of("unlshd-095","release-cfw"))
        assertEquals(CompanionFirmware.Unleashed095,CompanionFirmware.of("unlshd-095e","release-cfw"))
        assertEquals(CompanionFirmware.Doctor006,CompanionFirmware.of("local","doctor-006"))
        for(other in listOf("unlshd-094","unlshd-0951","1.4.3","mntm-012",null))assertNull(other,CompanionFirmware.of(other,"release"))
    }

    private val api=(90 shl 16) or 13
    private val pkg=CompanionManifest(14,api,7)
    private val missing=CompanionStorage.State(CompanionFirmware.Doctor006,null,api)
    @Test fun verifyOffers(){
        assertEquals(RemoteOffer.INSTALL,remoteOffer(missing,pkg))
        assertEquals(RemoteOffer.UPDATE,remoteOffer(missing.copy(current=pkg.copy(version=13)),pkg))
        assertEquals(RemoteOffer.CURRENT,remoteOffer(missing.copy(current=pkg),pkg))
        assertEquals(RemoteOffer.CURRENT,remoteOffer(missing.copy(current=pkg.copy(version=15)),pkg))
        assertEquals(RemoteOffer.INCOMPATIBLE,remoteOffer(missing.copy(sdkApi=87),pkg))
    }
    @Test fun installFromEmptySdAndRecheck(){
        val root=generateSequence(File(requireNotNull(System.getProperty("user.dir"))).absoluteFile){it.parentFile}.first{File(it,"companion/SHA256SUMS").isFile}
        val fw=CompanionFirmware.Doctor006
        val bytes=File(root,"companion/"+fw.assetPath).readBytes()
        val digest=CompanionPackage.expectedDigest(File(root,"companion/SHA256SUMS").readText(),fw)
        val manifest=CompanionPackage.verify(bytes,digest)
        val sd=mutableMapOf<String,ByteArray>()
        val temp=ByteArrayOutputStream()
        lateinit var rpc:RpcPipe
        rpc=RpcPipe{data->
            val msg=Wire.fields(Wire.Frames().feed(data).single())
            val id=Wire.number(msg,1).toInt()
            fun answer(tag:Int=4,payload:ByteArray=byteArrayOf(),more:Boolean=false)=rpc.feed(Wire.frame(id,tag,payload,more))
            fun path(tag:Int,index:Int=1)=Wire.data(Wire.fields(Wire.data(msg,tag)),index).decodeToString()
            when{
                msg.containsKey(32)->{
                    answer(33,Wire.cat(Wire.str(1,"firmware_version"),Wire.str(2,"doctor-006")),true)
                    answer(33,Wire.cat(Wire.str(1,"firmware_sdk_major"),Wire.str(2,"90")),true)
                    answer(33,Wire.cat(Wire.str(1,"firmware_sdk_minor"),Wire.str(2,"13")))
                }
                msg.containsKey(7)->answer(8,Wire.cat(*sd.keys.map{Wire.bytes(1,Wire.str(2,it.substringAfterLast("/")))}.toTypedArray()))
                msg.containsKey(13)->answer()
                msg.containsKey(11)->{
                    val file=Wire.data(Wire.fields(Wire.data(msg,11)),2)
                    temp.write(Wire.data(Wire.fields(file),4))
                    if(Wire.number(msg,3)==0L){sd[path(11)]=temp.toByteArray();answer()}
                }
                msg.containsKey(9)->{
                    val chunks=sd.getValue(path(9)).asList().chunked(512)
                    chunks.forEachIndexed{i,chunk->answer(10,Wire.bytes(1,Wire.bytes(4,chunk.toByteArray())),i<chunks.lastIndex)}
                }
                msg.containsKey(30)->{sd[path(30,2)]=checkNotNull(sd.remove(path(30)));answer()}
                else->error("Unexpected RPC")
            }
        }
        val before=CompanionStorage.inspect(rpc)
        assertNull(before.current)
        assertEquals(RemoteOffer.INSTALL,remoteOffer(before,manifest))
        CompanionStorage.install(rpc,before,bytes,manifest)
        assertArrayEquals(bytes,sd["/ext/apps/Sub-GHz/kat_pocket_remote.fap"])
        assertEquals(RemoteOffer.CURRENT,remoteOffer(CompanionStorage.inspect(rpc),manifest))
    }
}
