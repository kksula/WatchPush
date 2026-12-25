package tw.watchpush.local;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;

/** Native file-transfer then package installation on the already paired watch.
 * The watch retains control of permissions and package verification. */
final class NativeRpkInstallSession {
    static final int CHUNK=900, FT=0x40, APP=0x28, MAX_WINDOW=16;
    private static final int ACK_REQUESTED=1, ACK_NOT_REQUESTED=2;
    private final byte[] data;
    private final String pkg, fileId, fileName;
    private final int version, requestedWindow;
    private final long fileCrc;
    private int sequence=1;

    NativeRpkInstallSession(byte[] data,String pkg,int version) {
        this(data,pkg,version,1);
    }
    NativeRpkInstallSession(byte[] data,String pkg,int version,int requestedWindow) {
        if(requestedWindow<1||requestedWindow>MAX_WINDOW)throw new IllegalArgumentException("window");
        this.requestedWindow=requestedWindow;
        if(data.length==0||data.length>RpkInspector.MAX_FILE||version<=0||
           !pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")||pkg.length()>255)
            throw new IllegalArgumentException("RPK metadata");
        this.data=data;this.pkg=pkg;this.version=version;
        CRC32 crc=new CRC32();crc.update(data);
        fileCrc=crc.getValue();
        fileId=String.format(Locale.ROOT,"%08x",fileCrc);
        fileName="watchpush_"+fileId+".rpk";
    }
    private static final class Pack {
        final ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        final DataOutputStream out=new DataOutputStream(buffer);
        Pack num(long v)throws IOException {
            if(v>=0&&v<=127)out.writeByte((int)v);
            else if(v>=-32&&v<0)out.writeByte((int)v);
            else if(v>=0&&v<=255){out.writeByte(0xcc);out.writeByte((int)v);}
            else if(v>=0&&v<=65535){out.writeByte(0xcd);out.writeShort((int)v);}
            else if(v>=0&&v<=0xffffffffL){out.writeByte(0xce);out.writeInt((int)v);}
            else if(v>=Integer.MIN_VALUE&&v<=Integer.MAX_VALUE){out.writeByte(0xd2);out.writeInt((int)v);}
            else{out.writeByte(0xd3);out.writeLong(v);}
            return this;
        }
        Pack str(String s)throws IOException {
            byte[] b=s.getBytes(StandardCharsets.UTF_8);
            if(b.length<=31)out.writeByte(0xa0|b.length);
            else if(b.length<=255){out.writeByte(0xd9);out.writeByte(b.length);}
            else{out.writeByte(0xda);out.writeShort(b.length);}
            out.write(b);return this;
        }
        Pack bin(byte[] b,int off,int n)throws IOException {
            if(n<=255){out.writeByte(0xc4);out.writeByte(n);}
            else{out.writeByte(0xc5);out.writeShort(n);}
            out.write(b,off,n);return this;
        }
        byte[] bytes(){return buffer.toByteArray();}
    }
    private static long integer(DataInputStream s)throws IOException{
        int h=s.readUnsignedByte();
        if(h<128)return h;
        if(h>=224)return h-256;
        switch(h){
            case 0xcc:return s.readUnsignedByte();
            case 0xcd:return s.readUnsignedShort();
            case 0xce:return Integer.toUnsignedLong(s.readInt());
            case 0xcf:{long v=s.readLong();if(v<0)throw new IOException("數值超出範圍");return v;}
            case 0xd0:return s.readByte();
            case 0xd1:return s.readShort();
            case 0xd2:return s.readInt();
            case 0xd3:return s.readLong();
            default:throw new IOException("手錶回覆數值格式不相容");
        }
    }
    private static String string(DataInputStream s)throws IOException{
        int h=s.readUnsignedByte(),n;
        if((h&0xe0)==0xa0)n=h&31;
        else if(h==0xd9)n=s.readUnsignedByte();
        else if(h==0xda)n=s.readUnsignedShort();
        else throw new IOException("手錶回覆字串格式不相容");
        if(n>512)throw new IOException("手錶回覆字串過長");
        byte[] b=new byte[n];s.readFully(b);
        return new String(b,StandardCharsets.UTF_8);
    }
    private void checkId(DataInputStream s)throws IOException{
        if(!fileId.equals(string(s)))throw new IOException("手錶回覆的檔案識別碼不符；已停止。");
    }
    private void checkResult(DataInputStream s,String stage)throws IOException{
        long code=integer(s);
        if(code!=0)throw new IOException(stage+"被手錶拒絕，回覆碼 "+code+"；已停止。");
    }
    private void send(OutputStream out,int bid,int cid,Pack payload)throws IOException{
        out.write(WatchPushProtocolCore.singleVscpV2Plain(bid,cid,sequence,payload.bytes()));
        out.flush();sequence=(sequence+1)&65535;
    }
    private DataInputStream await(InputStream in,int bid,int cid)throws IOException{
        for(int i=0;i<256;i++){
            byte[] w=RpkInstallSession.readFrame(in);
            int b=w[7]&255,c=w[9]&255;
            if(b==0x0f)throw new IOException("手錶要求額外驗證；已停止，未修改配對。");
            if(b!=bid||c!=cid)continue;
            if(w[3]!=0||w[4]!=0||w[8]!=0)throw new IOException("手錶要求不同的分段或加密通道；已停止。");
            WatchPushProtocolCore.VscpMessage p=WatchPushProtocolCore.readSinglePlainVscpV2(new ByteArrayInputStream(w));
            sequence=(p.sequence+1)&65535;
            return new DataInputStream(new ByteArrayInputStream(p.payload));
        }
        throw new IOException("未收到對應的手錶回覆；已停止。");
    }
    private static final class Ack {
        final int offset;
        final long crc,packetCount;
        Ack(int offset,long crc,long packetCount){this.offset=offset;this.crc=crc;this.packetCount=packetCount;}
    }
    private Ack fileAck(DataInputStream s,String stage)throws IOException{
        checkResult(s,stage);checkId(s);
        long offset=integer(s),crc=integer(s);
        long packetCount=integer(s); // negotiated count on setup; received packet count on data ACK
        if(offset<0||offset>data.length||crc<Integer.MIN_VALUE||crc>0xffffffffL||s.available()!=0)
            throw new IOException("手錶檔案回覆格式或範圍不符；已停止。");
        return new Ack((int)offset,crc&0xffffffffL,packetCount);
    }
    private static String hex(long crc){return String.format(Locale.ROOT,"0x%04X",crc);}
    void run(InputStream in,OutputStream out,RpkInstallSession.Listener progress)throws IOException {
        progress.progress("等待原生檔案通道",0);
        // FileTransfer V2: file ID, archive path, file name, length,
        // CRC check, data write size, acknowledgement interval, timeout.
        send(out,FT,0x01,new Pack().str(fileId).str("/sdcard/apps/apparch/")
                .str(fileName).num(data.length).num(1).num(984).num(requestedWindow).num(0));
        Ack a=fileAck(await(in,FT,0x81),"檔案通道初始化");
        CRC32 crc=new CRC32();crc.update(data,0,a.offset);
        // A setup/partial acknowledgement need not contain a final file checksum.
        // If an explicit setup checksum is present, compare the protocol's high
        // 16 bits. An omitted checkpoint must not be treated as verified.
        if(a.offset>0&&a.crc!=0&&a.crc!=(crc.getValue()>>>16))
            throw new IOException("續傳校驗不符：位移 "+a.offset+"；手錶 "+hex(a.crc)+"，預期 "+hex(crc.getValue()>>>16)+"。");
        int offset=a.offset;
        final int initialOffset=offset;
        final long startNs=System.nanoTime();
        long lastRemoteCrc=a.crc;
        // Never exceed our conservative requested window or a smaller
        // positive window returned by the watch during setup.
        final int window=a.packetCount>0?(int)Math.min(requestedWindow,a.packetCount):requestedWindow;
        progress.progress("原生檔案通道已接受（"+window+" 封包／批）",offset*95/data.length);
        while(offset<data.length){
            final int groupStart=offset;
            int sent=offset;
            // Same V2 data packet as 0.8, with the protocol's documented
            // no-callback mode for nonfinal packets. Last packet always ACK.
            for(int packet=0;packet<window&&sent<data.length;packet++){
                int n=Math.min(CHUNK,data.length-sent);
                int flag=(packet==window-1||sent+n==data.length)?ACK_REQUESTED:ACK_NOT_REQUESTED;
                send(out,FT,0x02,new Pack().str(fileId).num(sent).num(n).num(flag).bin(data,sent,n));
                sent+=n;
            }
            int reports=0;
            while(offset<sent){
                if(++reports>window+4)throw new IOException("過多重複回覆；未發出安裝請求。");
                Ack next=fileAck(await(in,FT,0x82),"檔案區塊");
                if(next.offset<offset||next.offset>sent||
                    (next.offset!=sent&&(next.offset-groupStart)%CHUNK!=0)||
                    (window==1&&next.offset!=sent))
                    throw new IOException("傳輸位移不符：手錶 "+next.offset+" bytes，預期至 "+sent+" bytes；CRC "+hex(next.crc)+"。未發出安裝請求。");
                if(next.offset==offset)continue;
                crc.update(data,offset,next.offset-offset);
                lastRemoteCrc=next.crc;
                offset=next.offset;
                double seconds=Math.max(0.001,(System.nanoTime()-startNs)/1e9);
                double rate=(offset-initialOffset)/seconds;
                String stats=String.format(Locale.ROOT,"%.1f KiB/s",rate/1024);
                if(rate>0&&offset<data.length)stats+=" · 約 "+(long)Math.ceil((data.length-offset)/rate)+" 秒";
                progress.progress("藍牙已確認 "+offset+" / "+data.length+" bytes\n"+window+" 封包／批 · "+stats,offset*95/data.length);
            }
        }
        // FileCrcManager.getFileCrc(path) in the V2 protocol uses
        // CRC32(file) >> 16; it is not the full CRC32 used for file ID.
        long expected=fileCrc>>>16;
        if(crc.getValue()!=fileCrc||lastRemoteCrc!=expected)
            throw new IOException("完整 RPK 校驗不符：手錶 "+hex(lastRemoteCrc)+"，預期 "+hex(expected)+"。未發出安裝請求。");
        progress.progress("等待手錶確認完整 RPK",96);
        send(out,FT,0x03,new Pack().str(fileId).num(0).num(1));
        DataInputStream end=await(in,FT,0x83);
        checkResult(end,"檔案結束");checkId(end);
        if(end.available()!=0)throw new IOException("無法辨識檔案結束回覆；已停止。");
        progress.progress("檔案已傳完，等待手錶安裝",98);
        send(out,APP,0x01,new Pack().str(pkg).str(fileName).str(fileId).num(version));
        DataInputStream installed=await(in,APP,0x81);
        checkResult(installed,"錶盤安裝");
        if(installed.available()!=0)throw new IOException("手錶回覆格式未確認；請檢查錶盤清單。");
        progress.progress("手錶回報安裝成功",100);
    }
}
