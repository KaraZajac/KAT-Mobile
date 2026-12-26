package io.kat.pocket;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
public class ScreenTest {
    @Test public void pages() {
        byte[] data=new byte[1024];data[128]=1;data[1023]=(byte)128;
        ScreenImage img=new ScreenImage(data,0);
        assertEquals(0xff171f1b,img.pixels[8*128]);
        assertEquals(0xff171f1b,img.pixels[8191]);
        assertEquals(0xffffb057,img.pixels[0]);
    }
    @Test public void partialAndMalformed() {
        RpcPipe rpc=new RpcPipe(b->{});
        int[] count={0};
        rpc.screen=(pixels,orientation)->{assertEquals(1024,pixels.length);count[0]++;};
        byte[] f=Wire.frame(0,22,Wire.bytes(1,new byte[1024]));
        rpc.feed(Arrays.copyOf(f,64));assertEquals(0,count[0]);
        rpc.feed(Arrays.copyOfRange(f,64,f.length));assertEquals(1,count[0]);
        rpc.feed(Wire.frame(0,22,Wire.bytes(1,new byte[45])));assertEquals(1,count[0]);
    }
    @Test public void keySequence()throws Exception {
        RpcPipe[] pipe=new RpcPipe[1];int[] pos={0}; int[] events={0,2,1};
        pipe[0]=new RpcPipe(b->{
            java.util.Map<Integer,Object> p=Wire.fields(new Wire.Frames().feed(b).get(0));
            java.util.Map<Integer,Object> input=Wire.fields(Wire.data(p,23));
            assertEquals(4,Wire.number(input,1));assertEquals(events[pos[0]++],Wire.number(input,2));
            pipe[0].feed(Wire.frame((int)Wire.number(p,1),4,new byte[0]));
        });
        for(int e:events)pipe[0].key(4,e);
        assertEquals(3,pos[0]);
    }
}
