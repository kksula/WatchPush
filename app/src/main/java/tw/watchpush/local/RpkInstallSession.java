package tw.watchpush.local;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One local RPK installation transaction. The selected watch's installation server
 * must explicitly accept the request. No binding messages, credentials, cloud
 * proxy, DRM modification, or responses to authentication/unknown requests.
 */
final class RpkInstallSession implements AutoCloseable {
    interface Listener { void progress(String stage,int percent); }
    static final String HOST="127.0.0.1:23101", PATH="/selected.rpk";
    static final String URL="http://"+HOST+PATH;
    private final byte[] rpk;
    private final String pkg,name;
    private final WatchPushProtocolCore.LocalRpkRpcAdapter server;
    private final LocalLanEndpoint endpoint;
    private final String packageUrl,iconUrl;
    private int sequence=1;
    RpkInstallSession(byte[] bytes,String pkg,String name){
        this(bytes,pkg,name,null,null);
    }
    RpkInstallSession(byte[] bytes,String pkg,String name,LocalLanEndpoint endpoint,byte[] icon){
        if(bytes.length==0||bytes.length>RpkInspector.MAX_FILE)throw new IllegalArgumentException("RPK size");
        if(!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")||name.isEmpty())throw new IllegalArgumentException("RPK metadata");
        this.rpk=bytes.clone();this.pkg=pkg;this.name=name;
        this.endpoint=endpoint;
        if(endpoint==null){
            packageUrl=URL;iconUrl="";
            server=new WatchPushProtocolCore.LocalRpkRpcAdapter(rpk,new byte[]{127,0,0,1},23101,PATH,HOST);
        }else{
            packageUrl="http://"+endpoint.host+endpoint.rpkPath;iconUrl="http://"+endpoint.host+endpoint.iconPath;
            server=new WatchPushProtocolCore.LocalRpkRpcAdapter(rpk,endpoint.address,endpoint.port,endpoint.rpkPath,endpoint.host,icon,endpoint.iconPath);
        }
    }
    private int next(){int s=sequence;sequence=(sequence+1)&65535;return s;}
    private void send(OutputStream out,byte[] data)throws IOException{out.write(data);out.flush();}
    static byte[] readFrame(InputStream source)throws IOException{
        DataInputStream in=new DataInputStream(source);
        int v=in.readUnsignedByte(),l=in.readUnsignedByte()|(in.readUnsignedByte()<<8);
        if(v!=0x10||l<3||l>4160)throw new IOException("不支援的封包格式");
        byte[] p=new byte[l+9];p[0]=(byte)v;p[1]=(byte)l;p[2]=(byte)(l>>>8);
        in.readFully(p,3,p.length-3);
        if(!WatchPushProtocolCore.validVscpCrc(p))throw new IOException("CRC 驗證失敗");
        return p;
    }
    private static int msgInt(DataInputStream in)throws IOException{
        int h=in.readUnsignedByte();
        if(h<128)return h;
        if(h>=224)return h-256;
        switch(h){
            case 0xcc:return in.readUnsignedByte();
            case 0xcd:return in.readUnsignedShort();
            case 0xce:{long v=Integer.toUnsignedLong(in.readInt());if(v>Integer.MAX_VALUE)throw new IOException("invalid integer");return (int)v;}
            case 0xd0:return in.readByte();
            case 0xd1:return in.readShort();
            case 0xd2:return in.readInt();
            default:throw new IOException("unexpected MessagePack integer");
        }
    }
    private static String msgString(DataInputStream in)throws IOException{
        int h=in.readUnsignedByte(),n;
        if((h&0xe0)==0xa0)n=h&31;
        else if(h==0xd9)n=in.readUnsignedByte();
        else if(h==0xda)n=in.readUnsignedShort();
        else throw new IOException("unexpected MessagePack string");
        if(n>512)throw new IOException("string too long");
        byte[] b=new byte[n];in.readFully(b);
        return new String(b,StandardCharsets.UTF_8);
    }

    /**
     * Publish the actual Wi-Fi transport state on the already paired connection.
     * Only proceed if the watch itself returns a matching successful reply.
     */
    private void initializeNetwork(InputStream in,OutputStream out,Listener listener)throws IOException {
        listener.progress("初始化藍牙下載通道（Wi-Fi）",0);
        long rpcSequence=1;
        send(out,WatchPushProtocolCore.wrapRawErpcV2(next(),NetworkStateNotice.request(rpcSequence)));
        for(int frames=0;frames<128;frames++){
            byte[] wire=readFrame(in);
            int bid=wire[7]&255,cid=wire[9]&255;
            if(bid==0x0f)throw new IOException("手錶要求額外應用程式驗證；已停止。");
            if(bid!=0x26||cid!=0x03)continue;
            if(wire[3]!=0||wire[4]!=0||wire[8]!=0)throw new IOException("網路初始化要求不同的通訊通道；已停止。");
            WatchPushProtocolCore.VscpMessage frame=WatchPushProtocolCore.readSinglePlainVscpV2(new ByteArrayInputStream(wire));
            ByteArrayInputStream b=new ByteArrayInputStream(frame.payload);
            WatchPushProtocolCore.ErpcMessage rpc=WatchPushProtocolCore.readErpc(b);
            if(b.available()!=0)throw new IOException("網路初始化回覆格式不相容。");
            if(!NetworkStateNotice.isReply(rpc,rpcSequence))continue;
            int status=NetworkStateNotice.status(rpc);
            if(status!=0)throw new IOException("手錶拒絕網路狀態通知，回覆碼 "+status+"；已停止。");
            sequence=(frame.sequence+1)&65535;
            listener.progress("手錶已確認下載通道",0);
            return;
        }
        throw new IOException("未收到手錶的網路初始化回覆。");
    }

    /**
     * Sends one installation request over a user-selected, normally paired secure
     * transport. The device is the authority: no transfer occurs before ACK==0.
     * A demand for separate authentication terminates the attempt.
     */
    void run(InputStream in,OutputStream out,Listener listener)throws IOException {
        if(endpoint!=null)initializeNetwork(in,out,listener);
        listener.progress("等待手錶接受安裝",0);
        if(endpoint!=null)endpoint.start(p->listener.progress("區域網路傳送錶盤資料",p));
        byte[] request=WatchPushProtocolCore.installPayload(pkg,name,rpk,packageUrl,iconUrl);
        send(out,WatchPushProtocolCore.singleVscpV2Plain(0x29,0x03,next(),request));
        boolean accepted=false;
        int lastProgress=-1;
        for(int frames=0;frames<50000;frames++){
            byte[] wire=readFrame(in);
            int bid=wire[7]&255,cid=wire[9]&255;
            // An actual link/account verification exchange is not implemented.
            // Never forge a response or extract any of its data.
            if(bid==0x0f)throw new IOException("手錶要求應用程式綁定驗證；已停止，未修改配對。");
            if(bid!=0x29 && bid!=0x26)continue; // no responses to unrelated traffic
            if(wire[3]!=0||wire[4]!=0||wire[8]!=0)
                throw new IOException("手錶要求不同的授權/分段通道；已停止。");
            WatchPushProtocolCore.VscpMessage p=WatchPushProtocolCore.readSinglePlainVscpV2(new ByteArrayInputStream(wire));
            sequence=(p.sequence+1)&65535;
            if(bid==0x29 && cid==0x83){
                DataInputStream m=new DataInputStream(new ByteArrayInputStream(p.payload));
                int result=msgInt(m);
                if(m.available()!=0)throw new IOException("無法辨識的安裝回覆");
                if(result!=0)throw new IOException("手錶拒絕安裝，回覆碼 "+result+"；未傳送檔案。");
                if(!accepted){accepted=true;listener.progress("手錶接受安裝請求，等待下載",0);if(endpoint!=null)endpoint.enable();}
                continue;
            }
            if(bid==0x26 && cid==0x03){
                if(!accepted)throw new IOException("尚未收到安裝接受回覆；已停止。");
                ByteArrayInputStream rpcInput=new ByteArrayInputStream(p.payload);
                WatchPushProtocolCore.ErpcMessage rpc=WatchPushProtocolCore.readErpc(rpcInput);
                if(rpcInput.available()!=0 || rpc.type!=0 || rpc.service!=1)
                    throw new IOException("收到非本地檔案的 RPC；已停止。");
                byte[] reply;
                try{reply=server.handle(rpc);}
                catch(IOException ex){throw new IOException("手錶要求未登錄的網路/檔案操作；已停止。");}
                send(out,WatchPushProtocolCore.wrapRawErpcV2(next(),reply));
                int progress=server.deliveredBytes()*100/rpk.length;
                if(progress!=lastProgress){lastProgress=progress;listener.progress("傳送錶盤資料",Math.min(99,progress));}
                continue;
            }
            if(bid==0x29 && cid==0x01){
                if(!accepted)throw new IOException("尚未收到安裝接受回覆；已停止。");
                DataInputStream m=new DataInputStream(new ByteArrayInputStream(p.payload));
                int source=msgInt(m);String appId=msgString(m);int state=msgInt(m),value=msgInt(m);
                if(m.available()!=0)throw new IOException("無法辨識的進度回覆");
                if(!pkg.equals(appId))continue;
                if(source!=1)throw new IOException("非預期的安裝來源回覆");
                if(state==8){
                    if(!server.complete()&&(endpoint==null||!endpoint.complete()))throw new IOException("手錶回報完成，但本次 RPK 資料未完整傳送；不判定成功。");
                    listener.progress("手錶回報安裝成功",100);return;
                }
                if(state==1||state==4){listener.progress(state==4?"等待手錶完成安裝":"手錶正在下載",Math.max(0,Math.min(99,value)));continue;}
                throw new IOException("手錶回報其他安裝狀態 "+state+"；已停止。");
            }
            throw new IOException("手錶要求尚未支援的安裝通道；已停止。");
        }
        throw new IOException("安裝通訊超出限制");
    }
    @Override public void close(){if(endpoint!=null)endpoint.close();server.clear();Arrays.fill(rpk,(byte)0);}
}
