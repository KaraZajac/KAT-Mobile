package io.kat.pocket;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.ByteBuffer;

@SuppressLint("MissingPermission")
public final class BleLink implements RpcPipe.Transport {
    private static final UUID SERVICE=UUID.fromString("8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000");
    private static final UUID TX=UUID.fromString("19ed82ae-ed21-4c9d-4145-228e61fe0000");
    private static final UUID RX=UUID.fromString("19ed82ae-ed21-4c9d-4145-228e62fe0000");
    private static final UUID FLOW=UUID.fromString("19ed82ae-ed21-4c9d-4145-228e63fe0000");
    private static final UUID CCC=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Context context;private final BluetoothAdapter adapter;
    private volatile BluetoothGatt gatt;private BluetoothGattCharacteristic rx,tx,flow;
    private enum Step { CONNECT, DISCOVER, MTU, SUBSCRIBE, READ, WRITE }
    private volatile CompletableFuture<Integer> operation;
    private Step expected;
    private synchronized void done(Step step,int status) {
        if(expected==step && operation!=null) operation.complete(status);
    }
    private synchronized void disconnected(int status) {
        if(operation!=null) operation.complete(status==0?133:status);
    }
    private volatile boolean closed;private volatile int mtu=23;
    private int credit;
    private final Object creditLock=new Object();
    public final RpcPipe rpc=new RpcPipe(this);
    public java.util.function.IntConsumer onSignalStrength=value->{};
    private long nextStrength;
    private volatile CompletableFuture<Integer> strength;
    private void sampleStrength() throws InterruptedException {
        if(SystemClock.elapsedRealtime()<nextStrength)return;
        nextStrength=SystemClock.elapsedRealtime()+5000;
        CompletableFuture<Integer> result=new CompletableFuture<>();
        strength=result;
        try {
            if(gatt.readRemoteRssi()) onSignalStrength.accept(result.get(700,TimeUnit.MILLISECONDS));
            else onSignalStrength.accept(127);
        } catch(ExecutionException | TimeoutException unavailable){onSignalStrength.accept(127);}
        finally{strength=null;}
    }
    public java.util.function.Consumer<String> onLost=s->{};
    public java.util.function.Consumer<String> onProgress=s->{};
    public BleLink(Context c){context=c;adapter=c.getSystemService(BluetoothManager.class).getAdapter();}
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
            if(state==BluetoothProfile.STATE_CONNECTED && status==0)done(Step.CONNECT,0);
            else if(state==BluetoothProfile.STATE_DISCONNECTED && g==gatt){closed=true;rpc.fail(new IllegalStateException("Bluetooth disconnected"));disconnected(status);synchronized(creditLock){creditLock.notifyAll();}onLost.accept("Bluetooth disconnected");}
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){done(Step.DISCOVER,status);}
        @Override public void onReadRemoteRssi(BluetoothGatt g,int rssi,int status){
            CompletableFuture<Integer> pending=strength;
            if(g==gatt && pending!=null)pending.complete(status==0?rssi:127);
        }
        @Override public void onMtuChanged(BluetoothGatt g,int value,int status){if(status==0)mtu=value;done(Step.MTU,status);}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){done(Step.SUBSCRIBE,status);}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){done(Step.WRITE,status);}
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){if(status==0&&c.getUuid().equals(FLOW))flow(c.getValue());done(Step.READ,status);}
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] b,int status){if(status==0&&c.getUuid().equals(FLOW))flow(b);done(Step.READ,status);}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){changed(c,c.getValue());}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] b){changed(c,b);}
        private void changed(BluetoothGattCharacteristic c,byte[] b){
            if(c.getUuid().equals(FLOW))flow(b);
            else if(c.getUuid().equals(TX) && b!=null && (b.length==110 || (b.length==111 && b[3]=='M') || (b.length==115 && b[3]=='U')) && b[0]==75 && b[1]==80 && b[2]==49)remoteReplies.offer(b);
            else if(c.getUuid().equals(TX))try{rpc.feed(b);}catch(Exception e){rpc.fail(e);onLost.accept("Invalid Bluetooth frame");}
        }
    };
    private final BlockingQueue<byte[]> remoteReplies=new ArrayBlockingQueue<>(2);
    private final Object commandLock=new Object();
    public byte[] remoteCommand(char op)throws Exception {
        synchronized(commandLock) { return exchangeRemoteCommand(op,new byte[0]); }
    }
    public void configurePreview(int threshold, boolean pairedLed)throws Exception {
        synchronized(commandLock) { exchangeRemoteCommand(pairedLed?'A':'V',new byte[]{(byte)threshold}); }
    }
    public byte[] remoteTune(long hz)throws Exception {
        synchronized(commandLock) { return exchangeRemoteCommand('F',Wire.le(hz)); }
    }
    public void remoteLed(byte[] frame)throws Exception {
        if(frame.length!=100 || mtu<107) throw new IllegalStateException("LED frame needs a larger Bluetooth packet. Reconnect and retry.");
        synchronized(commandLock) { exchangeRemoteCommand('L',frame); }
    }
    public String cloudCommand(char action,String value)throws Exception {
        byte[] data=new byte[100];
        byte[] text=value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(text.length>98) throw new IllegalArgumentException("Setting is too long");
        data[0]=(byte)action;
        System.arraycopy(text,0,data,1,text.length);
        synchronized(commandLock) {
            // Only one setup request is outstanding. Reading the current credit avoids
            // relying on a FLOW notification Android may have missed while idle.
            begin(Step.READ);
            if(!gatt.readCharacteristic(flow)) throw new IllegalStateException("Bluetooth link expired. Reconnect to the Flipper.");
            await(8);
            byte[] reply=exchangeRemoteCommand('q',data);
            int end=6;
            while(end<reply.length && reply[end]!=0) end++;
            return new String(reply,6,end-6,java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    private byte[] exchangeRemoteCommand(char op,byte[] payload)throws Exception {
        if("HUMPJ".indexOf(op)>=0)sampleStrength();
        remoteReplies.clear();
        // Read-only polls already receive an application-level acknowledgement.
        write(Wire.cat(new byte[]{'K','P','1',(byte)op},payload), "HUMPWB".indexOf(op)>=0);
        byte[] reply=remoteReplies.poll(op=='q' ? 90000 : op=='J' ? 1500 : 3000,TimeUnit.MILLISECONDS);
        if(op=='J' && reply==null) {
            // This read is idempotent for radio state. Retry before the Remote idle watchdog.
            write(new byte[]{'K','P','1','J'},false);
            reply=remoteReplies.poll(1500,TimeUnit.MILLISECONDS);
        }
        if(reply==null || reply.length!=(op=='U' ? 115 : op=='M' ? 111 : 110) || reply[3]!=op)
            throw new IllegalStateException("No response from KAT Pocket Remote. Open it on the Flipper.");
        if(reply[4]==3) throw new IllegalArgumentException("Frequency outside the radio receive range.");
        if(reply[4]!=0) throw new IllegalStateException(reply[4]==4 ? "External CC1101 unavailable." : "Remote command "+op+" declined ("+reply[4]+").");
        return reply;
    }
    private void flow(byte[] b){if(b==null||b.length<4)return;int value=ByteBuffer.wrap(b).getInt();synchronized(creditLock){credit=Math.max(0,Math.min(16384,value));creditLock.notifyAll();}}
    private synchronized void begin(Step step){expected=step;operation=new CompletableFuture<>();}
    private static final class InvalidHandle extends Exception {}
    private void await(int seconds)throws Exception {int s=operation.get(seconds,TimeUnit.SECONDS);if(s==1 && (expected==Step.SUBSCRIBE || expected==Step.READ)) throw new InvalidHandle();if(s!=0)throw new IllegalStateException(s==147?"Cannot reach Flipper. Enable its Bluetooth and keep it nearby.":"Bluetooth operation failed ("+s+")");operation=null;}
    private void subscribe(BluetoothGattCharacteristic c,boolean indicate)throws Exception {
        if(c==null)throw new IllegalStateException("Flipper service is incomplete");
        gatt.setCharacteristicNotification(c,true);BluetoothGattDescriptor d=c.getDescriptor(CCC);
        if(d==null)throw new IllegalStateException("Missing Bluetooth subscription");
        d.setValue(indicate?BluetoothGattDescriptor.ENABLE_INDICATION_VALUE:BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        begin(Step.SUBSCRIBE);if(!gatt.writeDescriptor(d))throw new IllegalStateException("Subscription failed");await(10);
    }
    public void open(BluetoothDevice device)throws Exception {
        try { openProfile(device); }
        catch(InvalidHandle stale) {
            // The stock SD service and the Remote service reuse UUIDs with different handles.
            // Some Android stacks keep the previous attribute table after the profile switches.
            BluetoothGatt previous=gatt;
            try { previous.getClass().getMethod("refresh").invoke(previous); }
            catch(ReflectiveOperationException | SecurityException ignored) {}
            close();
            Thread.sleep(650);
            try { openProfile(device); }
            catch(InvalidHandle again) { throw new IllegalStateException("Bluetooth services changed. Toggle Bluetooth on the phone and reconnect.",again); }
        }
    }
    private void openProfile(BluetoothDevice device)throws Exception {
        credit=0;mtu=23;closed=false;onProgress.accept("Connecting to "+device.getName());
        begin(Step.CONNECT);gatt=device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE);await(20);
        if(device.getBondState()!=BluetoothDevice.BOND_BONDED) {
            onProgress.accept("Pairing: confirm the code on your phone and Flipper");
            if(device.getBondState()!=BluetoothDevice.BOND_BONDING && !device.createBond())throw new IllegalStateException("Pairing could not start");
            long until=SystemClock.elapsedRealtime()+60000;
            while(device.getBondState()!=BluetoothDevice.BOND_BONDED && !closed && SystemClock.elapsedRealtime()<until)Thread.sleep(200);
            if(device.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IllegalStateException("Pairing was not completed");
        }
        onProgress.accept("Opening secure KAT link");
        begin(Step.DISCOVER);if(!gatt.discoverServices())throw new IllegalStateException("Service discovery failed");await(15);
        BluetoothGattService s=gatt.getService(SERVICE);
        if(s==null)throw new IllegalStateException("Flipper serial service missing. Use the normal Bluetooth profile.");
        rx=s.getCharacteristic(RX);tx=s.getCharacteristic(TX);flow=s.getCharacteristic(FLOW);
        if(rx==null)throw new IllegalStateException("Flipper receive service missing");
        begin(Step.MTU);if(gatt.requestMtu(247))await(8);else operation=null;
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        subscribe(tx,true);subscribe(flow,false);
        begin(Step.READ);if(!gatt.readCharacteristic(flow))throw new IllegalStateException("Flow control unavailable");await(8);
    }
    @Override public void send(byte[] data)throws Exception {
        write(data,false);
    }
    private void write(byte[] data,boolean poll)throws Exception {
        int mode=poll && (rx.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0
                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        for(int pos=0;pos<data.length;) {
            int n;
            synchronized(creditLock) {
                long until=SystemClock.elapsedRealtime()+8000;
                while(credit==0&&!closed&&SystemClock.elapsedRealtime()<until)creditLock.wait(100);
                if(closed||credit==0)throw new IllegalStateException("Bluetooth flow-control timeout");
                n=Math.min(Math.min(mtu-3,Math.min(128,credit)),data.length-pos);credit-=n;
            }
            rx.setWriteType(mode);rx.setValue(Arrays.copyOfRange(data,pos,pos+n));
            begin(Step.WRITE);if(!gatt.writeCharacteristic(rx))throw new IllegalStateException("Bluetooth write rejected");await(8);pos+=n;
        }
    }
    public void close(){closed=true;rpc.fail(new IllegalStateException("Disconnected"));BluetoothGatt old=gatt;gatt=null;if(old!=null){old.disconnect();old.close();}synchronized(creditLock){creditLock.notifyAll();}}
}
