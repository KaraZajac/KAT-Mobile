package app.katmobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.BluetoothManager
import android.content.*
import android.content.pm.PackageManager
import android.database.sqlite.*
import android.os.*
import io.kat.pocket.BleLink
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class PocketEvent(val time:Long,val hz:Int,val known:Boolean,val wave:ByteArray?=null,val ledger:Int=0,val seq:Int=0){
    fun capture():Capture {
        val values=wave?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }
        val pulses=if(values==null)emptyList() else List(values.remaining()/2){i->Pulse(i%2==0,values.short.toInt() and 65535)}
        return Capture(id="pocket-rx-$ledger:$seq",time=time,frequency=hz.toLong(),protocol=if(known)"Princeton" else "Unknown",
            source="Pocket RX",pulses=pulses,recognition=if(pulses.isEmpty())"Event metadata only. No measured waveform in this record." else "Measured LED frames: ${pulses.size/50} · HIGH and LOW durations")
    }
}
internal class PocketStore(context:Context):SQLiteOpenHelper(context,"pocket_events.db",null,2){
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE events(device TEXT, ledger INTEGER, seq INTEGER, time INTEGER, hz INTEGER, known INTEGER, wave BLOB, seen INTEGER DEFAULT 0, PRIMARY KEY(device,ledger,seq))")
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){if(old<2)db.execSQL("ALTER TABLE events ADD COLUMN wave BLOB")}
    private fun scalar(query:String,args:Array<String>)=readableDatabase.rawQuery(query,args).use{it.moveToFirst();it.getInt(0)}
    fun cursor(device:String,ledger:Int)=scalar("SELECT COALESCE(MAX(seq),0) FROM events WHERE device=? AND ledger=?",arrayOf(device,ledger.toString()))
    fun unread(device:String)=scalar("SELECT COUNT(*) FROM events WHERE device=? AND seen=0",arrayOf(device))
    fun add(device:String,ledger:Int,seq:Int,item:PocketEvent):Boolean {
        val values=ContentValues().apply{put("device",device);put("ledger",ledger);put("seq",seq);put("time",item.time);put("hz",item.hz);put("known",item.known);put("wave",item.wave)}
        return writableDatabase.insertWithOnConflict("events",null,values,SQLiteDatabase.CONFLICT_IGNORE)!=-1L
    }
    fun history(device:String,limit:Int)=readableDatabase.rawQuery("SELECT time,hz,known,wave,ledger,seq FROM events WHERE device=? ORDER BY time DESC,rowid DESC LIMIT ?",arrayOf(device,limit.toString())).use{
        buildList{while(it.moveToNext())add(PocketEvent(it.getLong(0),it.getInt(1),it.getInt(2)!=0,it.getBlob(3),it.getInt(4),it.getInt(5)))}
    }
    fun find(device:String,ledger:Int,seq:Int):PocketEvent?=readableDatabase.rawQuery(
        "SELECT time,hz,known,wave FROM events WHERE device=? AND ledger=? AND seq=?",
        arrayOf(device,ledger.toString(),seq.toString())).use{if(it.moveToFirst())PocketEvent(it.getLong(0),it.getInt(1),it.getInt(2)!=0,it.getBlob(3),ledger,seq) else null}
    fun markRead(device:String){writableDatabase.execSQL("UPDATE events SET seen=1 WHERE device=? AND seen=0",arrayOf(device))}
    fun clear(device:String){writableDatabase.delete("events","device=?",arrayOf(device))}
}

@SuppressLint("MissingPermission")
class PocketMonitor:Service(){
    companion object {
        val status=MutableStateFlow("Pocket RX stopped")
        val monitoring=MutableStateFlow(false)
        val review=MutableStateFlow(false)
        val revision=MutableStateFlow(0L)
        val attached=MutableStateFlow(false)
        fun prefs(c:Context)=c.getSharedPreferences("pocket_monitor",Context.MODE_PRIVATE)
        fun ownsRadio(c:Context)=prefs(c).getBoolean("monitor",false)
        fun resume(c:Context){
            monitoring.value=ownsRadio(c)
            if(monitoring.value)c.startForegroundService(Intent(c,PocketMonitor::class.java))
        }
        fun start(c:Context,address:String){
            status.value="Connecting to Flipper"
            val settings=Hub.settings.value
            prefs(c).edit().putString("device",address).putBoolean("monitor",true).putString("task","start")
                .putInt("hz",settings.frequency.toInt()).putInt("threshold",settings.flipperPeakDbm)
                .putBoolean("unknown",settings.flipperShowUnknown).commit()
            resume(c)
        }
        fun request(c:Context,action:String){
            prefs(c).edit().putString("task",action).putBoolean("monitor",true).commit()
            resume(c)
        }
    }
    private val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
    private var job:Job?=null
    private var lastVibration=0L
    @Volatile private var link:BleLink?=null
    private val nm by lazy{getSystemService(NotificationManager::class.java)}
    private val settings by lazy{prefs(this)}
    private fun notification(channel:String,title:String,body:String):Notification{
        val intent=PendingIntent.getActivity(this,73,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this,channel).setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(title)
            .setContentText(body).setContentIntent(intent).setOnlyAlertOnce(true).setOngoing(channel=="pocket_service").build()
    }
    override fun onCreate(){
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel("pocket_service","Pocket RX connection",NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("pocket_events","Pocket RX signals",NotificationManager.IMPORTANCE_DEFAULT).apply{setSound(null,null);enableVibration(false)})
    }
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int{
        startForeground(4701,notification("pocket_service","Pocket RX",status.value))
        if(job?.isActive!=true)job=scope.launch{monitor()}
        return START_STICKY
    }
    private fun report(message:String){
        if(status.value==message)return
        status.value=message
        nm.notify(4701,notification("pocket_service","Pocket RX",message))
    }
    private fun announce(count:Int){
        if(settings.getBoolean("alerts",true) && (Build.VERSION.SDK_INT<33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED))
            nm.notify(4702,notification("pocket_events","Pocket RX · new signals","$count unread · tap to open KAT Mobile"))
        if(settings.getBoolean("vibrate",false) && SystemClock.elapsedRealtime()-lastVibration>=1000){
            lastVibration=SystemClock.elapsedRealtime()
            @Suppress("DEPRECATION")
            (getSystemService(VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(100,VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
    private suspend fun monitor(){
        val store=PocketStore(this)
        try{
            while(currentCoroutineContext().isActive && ownsRadio(this)){
                val addr=settings.getString("device",null) ?: break
                val adapter=getSystemService(BluetoothManager::class.java).adapter
                if(adapter==null || !adapter.isEnabled){report("Phone Bluetooth off · waiting to reconnect");delay(2000);continue}
                try{
                    check(!PocketBle.active.value){"Disconnect regular Bluetooth RX first"}
                    val connection=BleLink(this)
                    link=connection
                    connection.open(adapter.getRemoteDevice(addr))
                    connection.remoteCommand('H')
                    fun exchange(op:Char,arg:Int=0,hz:Int=0)=ByteBuffer.wrap(connection.pocketJournal(op,arg,hz,settings.getInt("threshold",-65),settings.getBoolean("unknown",true))).order(ByteOrder.LITTLE_ENDIAN)
                    var remaining=true
                    while(remaining && currentCoroutineContext().isActive){
                        val task=settings.getString("task","")
                        val state=when(task){
                            "start"->exchange('A',(System.currentTimeMillis()/1000).toInt(),settings.getInt("hz",433920000))
                            "stop"->exchange('S')
                            "clear"->exchange('C')
                            else->exchange('?')
                        }
                        check(state.get(5).toInt()==1){"Pocket RX 0.14 required"}
                        val running=state.get(6).toInt()!=0
                        attached.value=true
                        check(state.get(7).toInt()==0){"Flipper SD write failed"}
                        if(task=="clear")store.clear(addr)
                        if(task=="start")settings.edit().putString("task","").commit()
                        val generation=state.getInt(8)
                        val count=state.getInt(12)
                        var added=0
                        for(seq in store.cursor(addr,generation)+1..count){
                            currentCoroutineContext().ensureActive()
                            val record=exchange('R',seq,generation)
                            check(record.getInt(8)==generation){"SD journal changed"}
                            val kind=record.getInt(28)
                            val wave=if(kind>=2){
                                require(kind<=65536){"Invalid LED frame count"}
                                val bytes=ByteArray((kind-1)*100)
                                for(frame in 0 until kind-1){
                                    currentCoroutineContext().ensureActive()
                                    val reply=connection.pocketJournal('W',seq,generation,0,false,frame)
                                    reply.copyInto(bytes,frame*100,10,110)
                                }
                                bytes
                            } else null
                            if(wave!=null)check((0 until wave.size/2).all{wave[it*2].toInt()!=0 || wave[it*2+1].toInt()!=0}){"Incomplete pulse frame"}
                            if(store.add(addr,generation,seq,PocketEvent(Integer.toUnsignedLong(record.getInt(20))*1000,record.getInt(24),kind!=0,wave)))added++
                        }
                        if(added>0 || task=="clear"){
                            revision.value++
                            if(added>0)announce(store.unread(addr))
                        }
                        if(!running || task=="stop" || task=="clear"){
                            settings.edit().putBoolean("monitor",false).remove("task").commit()
                            monitoring.value=false
                            report(if(task=="clear")"Pocket history cleared" else "Pocket RX stopped · history synced")
                            remaining=false
                        }else{
                            val radio=if(state.get(16).toInt()==0)"INT" else "EXT"
                            report("RX active · $radio · SD OK · $count events")
                            delay(900)
                        }
                    }
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    report("Reconnecting · "+(e.message ?: "Bluetooth unavailable"))
                    delay(2500)
                }finally{attached.value=false;link?.close();link=null}
            }
        }finally{store.close();stopSelf()}
    }
    override fun onDestroy(){scope.cancel();link?.close();super.onDestroy()}
    override fun onBind(i:Intent?)=null
}
