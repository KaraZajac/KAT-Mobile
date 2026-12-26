package io.kat.pocket;
public final class ScreenImage {
    public final int[] pixels=new int[128*64];
    public final int orientation;
    public ScreenImage(byte[] bytes,int turn){
        if(bytes.length!=1024)throw new IllegalArgumentException("Screen dimensions");
        orientation=turn;
        for(int y=0;y<64;y++)for(int x=0;x<128;x++)
            pixels[y*128+x]=(bytes[(y/8)*128+x]&(1<<(y%8)))!=0?0xff171f1b:0xffffb057;
    }
}