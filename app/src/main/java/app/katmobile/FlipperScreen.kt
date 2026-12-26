package app.katmobile

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.kat.pocket.BleLink
import io.kat.pocket.ScreenImage
import io.kat.pocket.Wire
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

private class ScreenSession(val link:BleLink) {
    val lock=Mutex()
    var held=-1
    var streaming=false
    var closed=false
    suspend fun <T> serial(block:()->T):T=lock.withLock {
        withContext(Dispatchers.IO){ check(!closed);block() }
    }
    fun release(){
        if(held>=0){val key=held;held=-1;link.rpc.key(key,1)}
    }
    fun press(key:Int, action:Int){
        if(!streaming)return
        when(action){
            0->{release();held=key;link.rpc.key(key,0)}
            1->if(key==held)release()
            else->if(key==held)link.rpc.key(key,action)
        }
    }
    fun stream(on:Boolean){
        if(streaming==on)return
        if(!on)release()
        check(link.rpc.rpc(if(on)20 else 21,byteArrayOf())==0){"Screen unavailable"}
        streaming=on
    }
    suspend fun shutdown()=withContext(NonCancellable+Dispatchers.IO){
        lock.withLock{
            if(!closed){
                closed=true
                link.onLost=java.util.function.Consumer{}
                runCatching{stream(false)}
                link.close()
            }
        }
    }
}

internal enum class PanelPage { FLIPPER, MANAGER, SCREEN }

internal class PanelNavigation(returning:Boolean){
    var page by mutableStateOf(if(returning)PanelPage.SCREEN else PanelPage.MANAGER)
        private set
    private var origin=PanelPage.MANAGER
    fun showScreen(){origin=page;page=PanelPage.SCREEN}
    fun showManager(){page=PanelPage.MANAGER}
    fun back(){page=if(page==PanelPage.SCREEN)origin else PanelPage.FLIPPER}
}

/**
 * The Flipper over its own Bluetooth service: the installed Pocket Remote, and its screen. [autoCheck]: ask GitHub for a
 * newer Remote without a tap (Settings, FLIPPER ZERO). [remote]: Pocket Remote is open on the Flipper; connect to it.
 */
@SuppressLint("MissingPermission")
@Composable internal fun FlipperScreen(activity:ComponentActivity,device:BluetoothDevice,
    returning:Boolean,nav:PanelNavigation,autoCheck:Boolean,close:()->Unit,files:()->Unit,launch:()->Unit,remote:()->Unit){
    val scope=rememberCoroutineScope()
    val owner=LocalLifecycleOwner.current
    var session by remember{mutableStateOf<ScreenSession?>(null)}
    var status by remember{mutableStateOf("")}
    var frame by remember{mutableStateOf<ScreenImage?>(null)}
    var retry by remember{mutableIntStateOf(0)}
    var failed by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    val screen=nav.page==PanelPage.SCREEN
    var full by remember{mutableStateOf(false)}
    var installed by remember{mutableStateOf<CompanionStorage.State?>(null)}
    var update by remember{mutableStateOf<Pair<ByteArray,CompanionManifest>?>(null)}
    var notice by remember{mutableStateOf("")}
    var inspecting by remember{mutableStateOf(true)}
    var checkId by remember{mutableIntStateOf(0)}
    /** A tap asked for a look on GitHub, until that look has ended. */
    var asked by remember{mutableStateOf(false)}
    fun look(){asked=true;checkId++}
    val prefs=remember{activity.getSharedPreferences("flipper_connections",0)}
    var color by remember{mutableIntStateOf(prefs.getInt("lcd",0).coerceIn(0,2))}
    val palette=listOf(0xffffb057.toInt(),0xff81ede4.toInt(),0xffeff3ef.toInt())
    val bitmap=remember(frame,color){ frame?.let{ f->
        val pixels=IntArray(8192){if(f.pixels[it]==0xffffb057.toInt())palette[color] else f.pixels[it]}
        Bitmap.createBitmap(pixels,128,64,Bitmap.Config.ARGB_8888)
    }}
    var snapshot by remember{mutableStateOf<Bitmap?>(null)}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")){uri->
        val shot=snapshot
        snapshot=null
        if(uri!=null&&shot!=null)scope.launch{
            status=runCatching{withContext(Dispatchers.IO){
                checkNotNull(activity.contentResolver.openOutputStream(uri)).use{check(shot.compress(Bitmap.CompressFormat.PNG,100,it))}
            };"Screenshot saved"}.getOrDefault("Could not save screenshot")
        }
    }
    val prompt=if(PocketBle.localExit)"Closing local Remote · restoring Screen…" else "Press Back on the Flipper to exit official Remote. Screen will reconnect automatically."
    LaunchedEffect(device,retry){
        failed=false
        status=if(returning)prompt else "Connecting to system Bluetooth…"
        PocketBle.active.first{!it}
        if(returning)delay(900)
        var error=""
        val began=android.os.SystemClock.elapsedRealtime()
        var tries=0
        while(true){
            ensureActive()
            val s=ScreenSession(BleLink(activity.applicationContext))
            var connected=false
            var peer=FlipperPeer.NONE
            val lost=CompletableDeferred<Unit>()
            s.link.onLost=java.util.function.Consumer{lost.complete(Unit)}
            try{
                peer=s.serial{
                    s.link.openSystem(device)
                    // Not the Remote on the way back from it: a command makes it show "Connected · OK: End" on the
                    // Flipper, where it is to be closed with Back.
                    flipperPeer(!returning && tries==0 && s.link.remoteLikely(),{s.link.rpc.ping(2500)},{!returning && s.link.remoteAnswers()})
                }
                check(peer==FlipperPeer.SYSTEM){if(peer==FlipperPeer.REMOTE)"Pocket Remote is open" else "The Flipper does not answer"}
                connected=true
                session=s
                status="Connected · System Bluetooth"
                s.link.rpc.screen=java.util.function.BiConsumer{data,angle->
                    if(session===s)frame=ScreenImage(data,angle)
                }
                lost.await()
                error="Bluetooth disconnected"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.cause?.message?:e.message?:"Connection failed"}
            finally{
                session=null;frame=null;installed=null;update=null
                s.shutdown()
            }
            if(nav.page==PanelPage.FLIPPER){close();return@LaunchedEffect}
            if(connected || busy)break
            val step=nextStep(peer,returning,++tries,android.os.SystemClock.elapsedRealtime()-began)
            if(step==NextStep.TO_REMOTE){remote();return@LaunchedEffect}
            if(step!=NextStep.AGAIN)break
            delay(if(returning)1700 else 950)
        }
        failed=true
        status=error+". Return to the Flipper's home screen, then reconnect."
    }
    var checked by remember(session){mutableIntStateOf(-1)}
    val current=session
    LaunchedEffect(current,owner,screen){
        if(!screen)return@LaunchedEffect
        val s=current?:return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            try {
                if(!AppLock.locked)s.serial{ s.stream(true) }
                awaitCancellation()
            } catch(e:CancellationException){throw e}
            catch(e:Exception){status=e.message?:"Screen unavailable";failed=true}
            finally{
                withContext(NonCancellable){runCatching{s.serial{s.stream(false)}}}
                frame=null
            }
        }
    }
    LaunchedEffect(current,checkId,screen){
        if(screen){inspecting=false;return@LaunchedEffect}
        val s=current?:return@LaunchedEffect
        if(checked==checkId && installed!=null)return@LaunchedEffect
        inspecting=true
        installed=null
        notice="Checking the installed companion…"
        update=null
        try{
            delay(100)
            val info=s.serial{CompanionStorage.inspect(s.link.rpc)}
            installed=info
            inspecting=false
            if(!autoCheck && !asked){
                // Nothing leaves the phone without the setting or a tap.
                checked=checkId
                notice=if(info.current==null)"" else "Tap Update to look for a newer one on GitHub."
                return@LaunchedEffect
            }
            notice="Checking official release on GitHub…"
            val pkg=CompanionPackage.fetch(UpdateFeed.fetch(),info.firmware)
            if(busy || installed!=info)return@LaunchedEffect
            val manifest=pkg.second
            checked=checkId
            asked=false
            notice=when(remoteOffer(info,manifest)){
                RemoteOffer.INCOMPATIBLE -> "Incompatible release · installation blocked"
                RemoteOffer.CURRENT -> "Up to date · "+info.firmware.directory
                RemoteOffer.INSTALL,RemoteOffer.UPDATE -> {
                    update=pkg
                    "Official "+manifest.versionLabel+" · SHA-256 verified"
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){inspecting=false;asked=false;notice="Check unavailable · "+(UpdateTrouble.words(e)?:e.message?:"Try again later")}
    }
    fun finish(next:()->Unit){
        if(busy)return
        busy=true
        scope.launch{
            current?.shutdown()
            next()
        }
    }
    fun startRemote(local:Boolean){
        val s=current?:return
        busy=true
        scope.launch{
            status="Opening Pocket Remote…"
            try{
                s.serial{
                    s.stream(false)
                    val reply=s.link.rpc.rpc(16,Wire.cat(Wire.str(1,if(local) CompanionStorage.screenPath else "/ext/apps/Sub-GHz/kat_pocket_remote.fap"),Wire.str(2,"")))
                    check(reply==0){"Launch declined ($reply). Return to Flipper Home."}
                }
                s.shutdown()
                delay(3000)
                if(!AppLock.locked)launch() else close()
            }catch(e:Exception){
                busy=false;status=e.message?:"Launch failed"
                if(screen)runCatching{s.serial{s.stream(true)}}
            }
        }
    }
    fun input(key:Int,action:Int){
        val s=session?:return
        if((busy||inspecting||AppLock.locked)&&action!=1)return
        scope.launch{
            runCatching{s.serial{
                if(action==5){s.press(key,0);try{s.press(key,2)}finally{s.release()}}
                else s.press(key,action)
            }}.onFailure{status="Input interrupted"}
        }
    }
    if(nav.page==PanelPage.FLIPPER)return
    fun back(){
        if(busy)return
        if(full)full=false else if(current==null)finish(close) else nav.back()
    }
    // Fullscreen rotates the LCD layer, never the host activity or BLE session.
    val configuration=androidx.compose.ui.platform.LocalConfiguration.current
    val density=androidx.compose.ui.platform.LocalDensity.current
    val viewport=rememberScreenViewport(activity,configuration.orientation)
    val contentBounds=with(density){
        Modifier.sizeIn(maxWidth=viewport.first.toDp(),maxHeight=viewport.second.toDp())
    }
    key(configuration.orientation){
    Dialog(onDismissRequest={back()},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnClickOutside=false,decorFitsSystemWindows=false)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            // A floating window may be measured at the full display size even
            // when Android positions its origin below the status bar.
            Box(Modifier.fillMaxSize()){
            Box(contentBounds.fillMaxSize()){
            if(full){
                FullLcd(bitmap,current,busy,exit={full=false}){input(it,5)}
            }else Column(Modifier.fillMaxSize().padding(horizontal=16.dp,vertical=6.dp)){
                Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    PanelButton("Back",Icons.Outlined.ChevronLeft,Cyan,!busy){back()}
                    Spacer(Modifier.weight(1f))
                    if(screen)PanelButton("Full",Icons.Outlined.Fullscreen,Green,bitmap!=null){full=true}
                    PanelButton(if(current!=null)"Disconnect" else "Close",Icons.Outlined.LinkOff,
                        MaterialTheme.colorScheme.error,!busy){finish(close)}
                }
                if(screen){
                    val controls:@Composable ColumnScope.()->Unit={
                ScreenPad(current!=null && !busy && !inspecting){key,action->input(key,action)}
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    OutlinedButton(modifier=Modifier.weight(1f),onClick={color=(color+1)%3;prefs.edit().putInt("lcd",color).apply()}){Text("LCD color")}
                    OutlinedButton(modifier=Modifier.weight(1f),enabled=bitmap!=null,onClick={snapshot=bitmap;save.launch("Flipper-"+System.currentTimeMillis()+".png")}){Text("Screenshot")}
                }
                FilledTonalButton(enabled=current!=null&&!busy,onClick={nav.showManager()},modifier=Modifier.fillMaxWidth()){Icon(Icons.Outlined.SettingsRemote,null);Spacer(Modifier.width(8.dp));Text("Pocket Remote")}

                    }
                    val preview:@Composable ColumnScope.()->Unit={
                        Text(status,color=MaterialTheme.colorScheme.primary,fontSize=13.sp)
                        if(failed)OutlinedButton(onClick={retry++}){Text("Reconnect")}
                        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                            LcdDisplay(Modifier.widthIn(max=480.dp).fillMaxWidth().aspectRatio(2f),bitmap,current,busy){input(it,5)}
                        }
                        Text("Swipe to navigate  ·  Tap for OK  ·  Hold for Back",style=MaterialTheme.typography.bodySmall)
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)){
                        if(maxWidth>maxHeight && maxWidth>=560.dp){
                            Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(16.dp)){
                                Column(Modifier.weight(1.15f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp),content=preview)
                                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp),content=controls)
                            }
                        }else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            preview()
                            controls()
                        }
                    }
                }else Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    DevicePanel(device.name?:"Flipper Zero",status,current!=null,installed,notice)
                    if(failed)OutlinedButton(onClick={retry++}){Text("Reconnect")}
                    if(current!=null){
                    if(inspecting)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(installed!=null && installed?.current==null){
                        Text("Install Pocket Remote to start RX. Screen works without it.",style=MaterialTheme.typography.bodyMedium)
                        if(update==null && !inspecting)FilledTonalButton(enabled=!busy && !asked,onClick={look()}){Text("Get Pocket Remote from GitHub")}
                    }
                    val bundle=update
                    val before=installed
                    if(bundle!=null&&before!=null)FilledTonalButton(enabled=!busy,onClick={
                        busy=true
                        scope.launch{
                            try{
                                notice="Installing verified companion…"
                                current!!.serial{CompanionStorage.install(current.link.rpc,before,bundle.first,bundle.second)}
                                installed=before.copy(current=bundle.second);update=null;notice="Installed and verified"
                            }catch(e:Exception){notice=e.message?:"Installation failed"}
                            finally{busy=false}
                        }
                    }){Text(if(before.current==null)"Install Pocket Remote "+bundle.second.versionLabel else "Update Pocket Remote to "+bundle.second.versionLabel)}
                    if(!inspecting && before?.current!=null && before.sdkApi!=null && before.sdkApi!=before.current.api){
                        Text("Installed Remote is incompatible with this firmware.",color=MaterialTheme.colorScheme.error)
                    }
                    if(!inspecting && before!=null && before.current!=null && (before.sdkApi==null || before.sdkApi==before.current.api)){
                        Text("OPEN POCKET REMOTE",fontSize=11.sp,letterSpacing=1.5.sp,color=Dim,modifier=Modifier.padding(top=10.dp))
                        if(before.firmware==CompanionFirmware.Doctor006 && before.current.version==14){
                            if(before.local){
                                ModeCard("Local Remote","Return to Screen automatically",Icons.Outlined.SettingsRemote,Green,!busy){startRemote(true)}
                            }else{
                                ModeCard("Install local Remote","Automatic return to Screen",Icons.Outlined.Download,Green,!busy){
                                    busy=true
                                    scope.launch{
                                        try{
                                            notice="Installing local copy · keep Bluetooth connected…"
                                            current.serial{
                                                val bytes=activity.assets.open(CompanionStorage.screenName).use{it.readBytes()}
                                                CompanionStorage.installScreen(current.link.rpc,before,bytes)
                                            }
                                            installed=before.copy(local=true)
                                            notice="Local copy verified · official Remote unchanged"
                                        }catch(e:Exception){notice=e.message?:"Local installation failed"}
                                        finally{busy=false}
                                    }
                                }
                            }
                        }
                        ModeCard("Official Remote","Press Back on Flipper to exit",Icons.Outlined.Verified,Cyan,!busy){startRemote(false)}
                    }
                    Text("TOOLS",fontSize=11.sp,letterSpacing=1.5.sp,color=Dim,modifier=Modifier.padding(top=10.dp))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        FlipperTool("Screen",Icons.Outlined.Smartphone,!busy&&!inspecting,Modifier.weight(1f)){nav.showScreen()}
                        FlipperTool("Update",Icons.Outlined.Refresh,!busy&&!inspecting&&!asked,Modifier.weight(1f)){look()}
                        FlipperTool("RAW files",Icons.Outlined.FolderOpen,!busy&&!inspecting,Modifier.weight(1f)){finish(files)}
                    }
                    }
                }
            }
            }
            }
        }
    }
    }
}

@Composable private fun FullLcd(bitmap:Bitmap?,session:ScreenSession?,busy:Boolean,exit:()->Unit,tap:(Int)->Unit){
    BoxWithConstraints(Modifier.fillMaxSize()){
        val portrait=maxHeight>maxWidth
        // The measured footprint stays within the visible window. Transform input
        // with the LCD so swipe directions match what is shown after rotation.
        val turn=if(!portrait)Modifier else Modifier.layout { measurable, bounds->
            val w=bounds.maxWidth
            val h=bounds.maxHeight
            val child=measurable.measure(Constraints.fixed(h,w))
            layout(w,h){
                child.placeWithLayer((w-h)/2,(h-w)/2){rotationZ=90f}
            }
        }
        Row(Modifier.fillMaxSize().then(turn).padding(6.dp),verticalAlignment=Alignment.CenterVertically){
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(),contentAlignment=Alignment.Center){
                val width=minOf(maxWidth,maxHeight*2)
                LcdDisplay(Modifier.size(width,width/2),bitmap,session,busy,tap)
            }
            FilledTonalButton(onClick=exit,modifier=Modifier.padding(start=6.dp).width(72.dp).height(52.dp),
                contentPadding=PaddingValues(4.dp)){Text("Exit")}
        }
    }
}

@Composable private fun ScreenPad(enabled:Boolean,input:(Int,Int)->Unit){
    val latest by rememberUpdatedState(input)
    val keys=listOf(-1,0,-1,3,4,2,5,1,-1)
    for(row in keys.chunked(3)){
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            for(key in row){
                if(key<0){Spacer(Modifier.weight(1f));continue}
                var down by remember{mutableStateOf(false)}
                val label=listOf("▲","▼","▶","◀","OK","Back")[key]
                val colors=MaterialTheme.colorScheme
                Box(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(16.dp))
                    .background(if(down)colors.primary else if(key==4)colors.primaryContainer else colors.surfaceVariant)
                    .pointerInput(enabled,key){
                        if(enabled)detectTapGestures(onPress={
                            down=true;latest(key,0)
                            try{
                                val short=withTimeoutOrNull(480){tryAwaitRelease()}
                                if(short==true)latest(key,2)
                                if(short==null){
                                    latest(key,3)
                                    while(withTimeoutOrNull(170){tryAwaitRelease()}==null)latest(key,4)
                                }
                            }finally{down=false;latest(key,1)}
                        })
                    },contentAlignment=Alignment.Center){
                    Text(label,color=if(down)colors.onPrimary else if(key==4)colors.onPrimaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable private fun LcdDisplay(modifier:Modifier,bitmap:Bitmap?,current:ScreenSession?,busy:Boolean,onTap:(Int)->Unit){
    val tap by rememberUpdatedState(onTap)
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        .pointerInput(current,busy){detectTapGestures(onTap={tap(4)},onLongPress={tap(5)})}
        .pointerInput(current,busy){
            var d=Offset.Zero
            detectDragGestures(onDragStart={d=Offset.Zero},onDragEnd={
                if(d.getDistance()>14.dp.toPx())tap(if(abs(d.x)>abs(d.y))if(d.x>0)2 else 3 else if(d.y>0)1 else 0)
            }){event,change->event.consume();d+=change}
        },contentAlignment=Alignment.Center){
        if(bitmap!=null)Image(bitmap.asImageBitmap(),"Flipper display",Modifier.fillMaxSize(),filterQuality=FilterQuality.None)
        else Text("Screen preview")
    }
}

// Configuration can arrive before the decor view gets its new system insets.
// Re-read on layout, even when the Flipper is showing a static frame.
@Composable private fun rememberScreenViewport(activity:ComponentActivity,orientation:Int):Pair<Int,Int>{
    val view=activity.window.decorView
    fun measure():Pair<Int,Int>{
        if(android.os.Build.VERSION.SDK_INT>=30){
            val metrics=activity.windowManager.currentWindowMetrics
            val inset=metrics.windowInsets.getInsets(android.view.WindowInsets.Type.systemBars() or
                android.view.WindowInsets.Type.displayCutout())
            return ScreenViewport.available(metrics.bounds.width(),metrics.bounds.height(),
                inset.left+inset.right,inset.top+inset.bottom)
        }
        val rect=android.graphics.Rect()
        view.getWindowVisibleDisplayFrame(rect)
        return ScreenViewport.available(rect.width(),rect.height(),0,0)
    }
    var size by remember(view,orientation){mutableStateOf(measure())}
    DisposableEffect(view,orientation){
        val update=Runnable { size=measure() }
        val listener=android.view.ViewTreeObserver.OnGlobalLayoutListener{
            view.removeCallbacks(update)
            view.postOnAnimation(update)
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        view.postOnAnimation(update)
        onDispose{
            view.removeCallbacks(update)
            if(view.viewTreeObserver.isAlive)view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
    }
    return size
}

@Composable private fun PanelButton(label:String,icon:androidx.compose.ui.graphics.vector.ImageVector,
    ink:Color,enabled:Boolean,click:()->Unit){
    OutlinedButton(onClick=click,enabled=enabled,shape=RoundedCornerShape(12.dp),
        border=BorderStroke(1.dp,ink.copy(alpha=.34f)),contentPadding=PaddingValues(horizontal=10.dp),
        colors=ButtonDefaults.outlinedButtonColors(contentColor=ink,containerColor=ink.copy(alpha=.06f))){
        Icon(icon,null,Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(label,fontSize=13.sp,maxLines=1)
    }
}

@Composable private fun PanelIcon(icon:androidx.compose.ui.graphics.vector.ImageVector,ink:Color){
    Box(Modifier.size(44.dp).background(ink.copy(alpha=.14f),RoundedCornerShape(14.dp)),contentAlignment=Alignment.Center){
        Icon(icon,null,Modifier.size(24.dp),tint=ink)
    }
}

@Composable private fun DevicePanel(name:String,status:String,online:Boolean,info:CompanionStorage.State?,notice:String){
    val ink=if(online)Green else Cyan
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=ink.copy(alpha=.065f),
        border=BorderStroke(1.dp,ink.copy(alpha=.23f))){
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                PanelIcon(if(online)Icons.Outlined.BluetoothConnected else Icons.Outlined.Bluetooth,ink)
                Column(Modifier.weight(1f)){
                    Text(name,style=MaterialTheme.typography.titleLarge)
                    Text(status,color=ink,fontSize=13.sp)
                }
            }
            if(online){
                HorizontalDivider(color=ink.copy(alpha=.18f))
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Pocket Remote",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    Text(info?.let{it.current?.let{v->"v"+v.versionLabel}?:"Not installed"}?:"Checking…",
                        color=ink,fontSize=13.sp,modifier=Modifier.background(ink.copy(alpha=.12f),RoundedCornerShape(8.dp))
                            .padding(horizontal=9.dp,vertical=4.dp))
                }
                if(notice.isNotBlank())Text(notice,color=Dim,fontSize=13.sp)
            }
        }
    }
}

@Composable private fun ModeCard(title:String,detail:String,icon:androidx.compose.ui.graphics.vector.ImageVector,
    ink:Color,enabled:Boolean,open:()->Unit){
    Surface(onClick=open,enabled=enabled,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),
        border=BorderStroke(1.dp,ink.copy(alpha=.32f)),color=ink.copy(alpha=.055f)){
        Row(Modifier.padding(14.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
            PanelIcon(icon,ink)
            Column(Modifier.weight(1f)){
                Text(title,style=MaterialTheme.typography.titleMedium,color=ink)
                Text(detail,fontSize=13.sp,color=Dim)
            }
            Icon(Icons.Outlined.ChevronRight,null,tint=ink)
        }
    }
}
