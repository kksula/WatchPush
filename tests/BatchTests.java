package tw.watchpush.local;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import static tw.watchpush.local.NativeTests.*;

public class BatchTests {
    static final int FAST=NativeRpkInstallSession.MAX_WINDOW;
    static void testBatch(byte[] data,int limit,String mode)throws Exception{
        int negotiated=limit>0?Math.min(FAST,limit):FAST;
        int initial=mode.equals("resume")?1800:0;
        final String id=id(data),filename="watchpush_"+id+".rpk";
        ByteArrayOutputStream replies=new ByteArrayOutputStream();
        CRC32 crc=new CRC32();crc.update(data,0,initial);
        frame(replies,0x40,0x81,0,id,initial,initial==0?0:(int)(crc.getValue()>>>16),limit);
        int offset=initial,ackCount=0,expectedFrames=1,packCount=0;
        while(offset<data.length){
            int n=Math.min(CHUNK,data.length-offset);
            crc.update(data,offset,n);offset+=n;packCount++;expectedFrames++;
            boolean groupEnd=packCount%negotiated==0||offset==data.length;
            if(mode.equals("early-ack")&&!groupEnd){
                frame(replies,0x40,0x82,0,id,offset,0,1);ackCount++;
            }
            if(!groupEnd)continue;
            if(mode.equals("bad-offset")){
                frame(replies,0x40,0x82,0,id,offset-1,0,negotiated);ackCount++;break;
            }
            if(mode.equals("denied")){
                frame(replies,0x40,0x82,-16);ackCount++;break;
            }
            if(mode.equals("no-ack"))break;
            if(mode.equals("auth")){frame(replies,0x0f,0x01,0);break;}
            int checksum=offset==data.length?(int)(crc.getValue()>>>16):0;
            if(mode.equals("bad-crc")&&offset==data.length)checksum^=1;
            frame(replies,0x40,0x82,0,id,offset,checksum,negotiated);ackCount++;
        }
        boolean expectSuccess=mode.equals("normal")||mode.equals("resume")||mode.equals("early-ack");
        if(expectSuccess){frame(replies,0x40,0x83,0,id);frame(replies,0x28,0x81,0);expectedFrames+=2;}
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        int[] p={0};
        boolean success=true;
        try{new NativeRpkInstallSession(data,PKG,10010,FAST).run(
            new ByteArrayInputStream(replies.toByteArray()),output,(stage,pct)->p[0]=pct);}
        catch(IOException e){success=false;}
        check(success==expectSuccess);check((p[0]==100)==expectSuccess);
        ByteArrayInputStream in=new ByteArrayInputStream(output.toByteArray());
        int frames=0,sent=initial,packets=0,requestCount=0;
        boolean end=false,install=false;
        while(in.available()>0){
            WatchPushProtocolCore.VscpMessage m=WatchPushProtocolCore.readSinglePlainVscpV2(in);
            DataInputStream d=new DataInputStream(new ByteArrayInputStream(m.payload));frames++;
            if(frames==1){
                check(m.bid==0x40&&m.cid==1);check(str(d).equals(id));
                check(str(d).equals("/sdcard/apps/apparch/"));check(str(d).equals(filename));
                check(num(d)==data.length);check(num(d)==1);check(num(d)==984);check(num(d)==FAST);check(num(d)==0);
            }else if(m.bid==0x40&&m.cid==2){
                check(!end&&!install);check(str(d).equals(id));check(num(d)==sent);
                int n=(int)num(d);int flag=(int)num(d);packets++;
                check(n==Math.min(CHUNK,data.length-sent));
                boolean expectedAck=packets%negotiated==0||sent+n==data.length;
                check(flag==(expectedAck?1:2));
                if(flag==1)requestCount++;
                check(Arrays.equals(bin(d),Arrays.copyOfRange(data,sent,sent+n)));
                sent+=n;
            }else if(m.bid==0x40&&m.cid==3){
                check(sent==data.length&&!end);check(str(d).equals(id));check(num(d)==0);check(num(d)==1);end=true;
            }else if(m.bid==0x28&&m.cid==1){
                check(end&&!install);check(str(d).equals(PKG));check(str(d).equals(filename));check(str(d).equals(id));check(num(d)==10010);install=true;
            }else throw new AssertionError("unexpected command");
            check(d.available()==0);
        }
        check(frames==expectedFrames);
        check(end==expectSuccess&&install==expectSuccess);
        if(expectSuccess){
            check(sent==data.length);
            check(requestCount==(packets+negotiated-1)/negotiated);
        }
        System.out.println("batch "+mode+" PASS ("+data.length+" bytes, "+negotiated+" packets/window, "+packets+" data packets, "+requestCount+" ACK requests)");
    }
    public static void main(String[] args)throws Exception{
        for(String path:args)testBatch(Files.readAllBytes(Paths.get(path)),FAST,"normal");
        byte[] data=Files.readAllBytes(Paths.get(args[0]));
        testBatch(data,0,"normal");
        testBatch(data,4,"normal");
        testBatch(data,1,"normal");
        testBatch(data,FAST,"resume");
        testBatch(data,FAST,"early-ack");
        testBatch(data,FAST,"bad-crc");
        testBatch(data,FAST,"bad-offset");
        testBatch(data,FAST,"denied");
        testBatch(data,FAST,"no-ack");
        testBatch(data,FAST,"auth");
    }
}
