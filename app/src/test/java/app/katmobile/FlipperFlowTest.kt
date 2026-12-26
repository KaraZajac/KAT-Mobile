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
