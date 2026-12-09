package app.katmobile

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date

@Composable internal fun PocketAlertSettings(){
    val prefs=PocketMonitor.prefs(LocalContext.current)
    for((key,title) in listOf("alerts" to "Pocket RX · notify on new signals","vibrate" to "Pocket RX · vibrate","summary" to "Pocket RX · show unread count in app")){
        var checked by remember{mutableStateOf(prefs.getBoolean(key,key!="vibrate"))}
        Toggle(title,checked,true){checked=it;prefs.edit().putBoolean(key,it).apply()}
    }
}

@Composable internal fun PocketSummary(review:()->Unit){
    val c=LocalContext.current
    val rev by PocketMonitor.revision.collectAsStateWithLifecycle()
    var unread by remember{mutableIntStateOf(0)}
    LaunchedEffect(rev){
        val p=PocketMonitor.prefs(c)
        unread=if(p.getBoolean("summary",true)) PocketStore(c).use{it.unread(p.getString("device","").orEmpty())} else 0
    }
    if(unread>0) TextButton(onClick=review){Text("Pocket RX · $unread new · Review")}
}

@SuppressLint("MissingPermission")
@Composable internal fun PocketPanel(open:(Capture)->Unit){
    val c=LocalContext.current
    val p=PocketMonitor.prefs(c)
    val status by PocketMonitor.status.collectAsStateWithLifecycle()
    val attached by PocketMonitor.attached.collectAsStateWithLifecycle()
    val revision by PocketMonitor.revision.collectAsStateWithLifecycle()
    val ordinary by PocketBle.active.collectAsStateWithLifecycle()
    val radio by Hub.status.collectAsStateWithLifecycle()
    val s by Hub.settings.collectAsStateWithLifecycle()
    var address by remember{mutableStateOf(p.getString("device","").orEmpty())}
    var pick by remember{mutableStateOf(false)}
    var history by remember{mutableStateOf(false)}
    val reviewing by PocketMonitor.review.collectAsStateWithLifecycle()
    LaunchedEffect(reviewing){if(reviewing){history=true;PocketMonitor.review.value=false}}
    var clear by remember{mutableStateOf(false)}
    var limit by remember{mutableIntStateOf(50)}
    val busy by PocketMonitor.monitoring.collectAsStateWithLifecycle()
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){pick=it}
    Text(status)
    val unknown=if(busy)p.getBoolean("unknown",false) else s.flipperShowUnknown
    Text("SD journal · "+(if(unknown)"Known + Unknown" else "Known only"))
    Text(if(busy && !attached)"History sync resumes when the Flipper reconnects." else "Local recognition: Princeton. Change the recording filter in Settings → Flipper Zero → Show unknown protocols.")
    if(ordinary)Text("Disconnect regular Bluetooth RX to start Pocket RX.")
    Row{
        if(!busy) Button(enabled=!ordinary && !radio.running,onClick={
            if(Build.VERSION.SDK_INT>=31 && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)
                launcher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            else pick=true
        }){Text("Start Pocket RX")}
        if(busy)TextButton(onClick={PocketMonitor.request(c,"stop")}){Text("Stop RX")}
    }
    TextButton(onClick={history=true}){Text("SD history")}
    if(pick){
        val devices=c.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices.orEmpty()
        AlertDialog(onDismissRequest={pick=false},title={Text("Select paired Flipper")},text={Column{
            if(devices.isEmpty())Text("Pair the Flipper in Android Bluetooth settings first.")
            devices.sortedBy{it.name.orEmpty()}.forEach{device->TextButton(onClick={
                address=device.address;pick=false;PocketMonitor.start(c,address)
            }){Text(device.name ?: "Paired device")}}
        }},confirmButton={TextButton(onClick={pick=false}){Text("Cancel")}})
    }
    if(history){
        val rows=remember(address,revision,limit){PocketStore(c).use{it.history(address,limit)}}
        LaunchedEffect(address,revision){PocketStore(c).use{if(it.unread(address)>0){it.markRead(address);PocketMonitor.revision.value++}}}
        AlertDialog(onDismissRequest={history=false},title={Text("Pocket RX history")},text={LazyColumn{
            if(rows.isEmpty())item{Text("No synced receptions")}
            items(rows){e->ListItem(modifier=Modifier.clickable{history=false;open(e.capture())},headlineContent={Text(if(e.known)"Princeton" else "Unknown")},supportingContent={
                Text(DateFormat.getDateTimeInstance().format(Date(e.time))+" · "+frequency(e.hz.toLong())+if(e.wave!=null)" · Waveform" else " · Event")
            })}
            if(rows.size==limit)item{TextButton(onClick={limit+=50}){Text("Show more")}}
        }},confirmButton={TextButton(onClick={history=false}){Text("Done")}},dismissButton={
            TextButton(enabled=!busy && address.isNotBlank() && !ordinary,onClick={clear=true}){Text("Clear history")}
        })
    }
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("Clear Pocket RX history?")},text={Text("Deletes Pocket RX events on this Flipper SD card and this phone.")},confirmButton={
        TextButton(onClick={clear=false;history=false;PocketMonitor.request(c,"clear")}){Text("Clear")}
    },dismissButton={TextButton(onClick={clear=false}){Text("Cancel")}})
}
