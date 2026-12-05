package io.kat.pocket;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class RpcPipe {
    public interface Transport {void send(byte[] b)throws Exception;}
    public final Transport transport;
    public Runnable onRemoteExit=()->{};
    private final AtomicInteger sequence=new AtomicInteger(1);
    private final Map<Integer,CompletableFuture<Integer>> acks=new ConcurrentHashMap<>();
    private final Map<Integer,CompletableFuture<byte[]>> responses=new ConcurrentHashMap<>();
    private final Wire.Frames frames=new Wire.Frames();
    public RpcPipe(Transport t){transport=t;}
    public void feed(byte[] bytes) {
        for(byte[] body:frames.feed(bytes)) {
            Map<Integer,Object> m=Wire.fields(body);int id=(int)Wire.number(m,1),status=(int)Wire.number(m,2);
            CompletableFuture<Integer> ack=acks.remove(id);if(ack!=null)ack.complete(status);
            if(m.containsKey(65)) {
                byte[] packet=Wire.data(Wire.fields(Wire.data(m,65)),1);
                if(packet.length<7||packet[0]!=1)continue;
                int request=(int)new Wire.Reader(Arrays.copyOfRange(packet,2,6)).u32();
                CompletableFuture<byte[]> result=responses.remove(request);if(result!=null)result.complete(packet);
            }
            if(m.containsKey(58) && Wire.number(Wire.fields(Wire.data(m,58)),1)==0)onRemoteExit.run();
        }
    }
    public int start()throws Exception {
        return rpc(16,Wire.cat(Wire.str(1,"KAT Pocket Remote"),Wire.str(2,"RPC")));
    }
    public int rpc(int kind,byte[] payload)throws Exception {
        int id=sequence.incrementAndGet();CompletableFuture<Integer> future=new CompletableFuture<>();acks.put(id,future);
        try{transport.send(Wire.frame(id,kind,payload));return future.get(8,TimeUnit.SECONDS);}
        finally{acks.remove(id);}
    }
    public byte[] call(int op,byte[] payload)throws Exception {
        int id=sequence.incrementAndGet();CompletableFuture<byte[]> result=new CompletableFuture<>();responses.put(id,result);
        byte[] packet=Wire.cat(new byte[]{1,(byte)op},Wire.le(id),payload);
        CompletableFuture<Integer> ack=new CompletableFuture<>();acks.put(id,ack);
        try {
            transport.send(Wire.frame(id,65,Wire.bytes(1,packet)));
            byte[] reply=result.get(8,TimeUnit.SECONDS);
            int rpcStatus=ack.get(3,TimeUnit.SECONDS);
            if(rpcStatus!=0)throw new IllegalStateException("RPC error "+rpcStatus);
            if((reply[1]&255)!=(op|128))throw new IllegalStateException("Mismatched reply");
            int status=reply[6]&255;
            if(status!=0)throw new IllegalStateException(new String[]{"OK","Invalid request","Busy: stop recording or try again","Record not found","SD operation failed","Unsupported file or operation"}[Math.min(status,5)]);
            return Arrays.copyOfRange(reply,7,reply.length);
        } finally {responses.remove(id);acks.remove(id);}
    }
    public void fail(Throwable error){for(CompletableFuture<?> f:acks.values())f.completeExceptionally(error);for(CompletableFuture<?> f:responses.values())f.completeExceptionally(error);acks.clear();responses.clear();}
}
