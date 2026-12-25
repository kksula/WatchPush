package tw.watchpush.local;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.CRC32;

/**
 * Original, dependency-free WatchPush protocol building blocks.
 * No Bluetooth I/O, credentials, pairing emulation, TLS interception, or live proxy.
 * Use only with a normally authorized device session. Tested in a local JVM.
 */
public final class WatchPushProtocolCore {
    public static final int INSTALL_BID = 0x29, INSTALL_CID = 0x03;
    public static final int ERPC_BID = 0x26, ERPC_ASK_CID = 0x01, ERPC_DATA_CID = 0x03;
    private static final int MAX_RPC_BODY = 65534;

    private static void le16(ByteArrayOutputStream out, int v) {
        out.write(v); out.write(v >>> 8);
    }
    private static void le32(ByteArrayOutputStream out, long v) {
        for (int i=0; i<4; i++) out.write((int)(v >>> (8*i)));
    }
    private static void be(ByteArrayOutputStream out, long v, int n) {
        for(int i=n-1; i>=0; i--) out.write((int)(v >>> (8*i)));
    }
    private static int u(byte b) { return b & 255; }
    private static void put(ByteArrayOutputStream out, byte[] b) { out.write(b,0,b.length); }
    private static void string(ByteArrayOutputStream out, String s) {
        byte[] b = Objects.requireNonNull(s).getBytes(StandardCharsets.UTF_8);
        if (b.length < 32) out.write(0xa0 | b.length);
        else if (b.length <= 255) { out.write(0xd9); be(out,b.length,1); }
        else if (b.length <= 65535) { out.write(0xda); be(out,b.length,2); }
        else { throw new IllegalArgumentException("String too long"); }
        put(out,b);
    }
    private static void uint(ByteArrayOutputStream out, int n) {
        if(n<0) throw new IllegalArgumentException("negative size");
        if(n<128) out.write(n);
        else if(n<=255) { out.write(0xcc); be(out,n,1); }
        else if(n<=65535) { out.write(0xcd); be(out,n,2); }
        else { out.write(0xce); be(out,n,4); }
    }
    public static String md5(byte[] b) {
        try {
            byte[] d=MessageDigest.getInstance("MD5").digest(b);
            StringBuilder s=new StringBuilder();
            for(byte x:d) s.append(String.format(Locale.ROOT,"%02x",u(x)));
            return s.toString();
        } catch(Exception e) { throw new IllegalStateException(e); }
    }

    // Six consecutive MessagePack values, without an array or map wrapper.
    public static byte[] installPayload(String id, String name, byte[] rpk,
                                        String authorizedPackageUrl, String iconUrl) {
        Objects.requireNonNull(rpk);
        if(rpk.length==0 || id==null || id.isEmpty() || name==null || name.isEmpty())
            throw new IllegalArgumentException("Empty package metadata");
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        string(o,id); string(o,name); uint(o,rpk.length);
        string(o,authorizedPackageUrl); string(o,md5(rpk)); string(o,iconUrl);
        return o.toByteArray();
    }

    // One VSCP V2 PDU (nonfragmented). This message form is used ONLY when
    // the authorized session has negotiated/permits this message unencrypted;
    // never use it to override required session authentication or encryption.
    public static byte[] singleVscpV2Plain(int bid, int cid, int sequence, byte[] payload) {
        if((bid|cid|sequence)<0 || bid>255 || cid>255 || sequence>65535 ||
           payload.length>65532) throw new IllegalArgumentException("PDU bounds");
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        o.write(0x10); le16(o,payload.length+3); o.write(0); o.write(0);
        le16(o,sequence); o.write(bid); o.write(0); o.write(cid); put(o,payload);
        byte[] prefix=o.toByteArray();
        CRC32 crc=new CRC32(); crc.update(prefix,0,prefix.length);
        le16(o,(int)(crc.getValue()>>>16));
        return o.toByteArray();
    }
    public static boolean validVscpCrc(byte[] p) {
        if(p==null || p.length<12) return false;
        CRC32 crc=new CRC32(); crc.update(p,0,p.length-2);
        return ((crc.getValue()>>>16)&65535)==(u(p[p.length-2])|(u(p[p.length-1])<<8))
            && (u(p[1])|(u(p[2])<<8))==p.length-9;
    }

    // Official ERpcBusinessMsgpackRequest binary payload representation.
    public static byte[] binaryMessagePack(byte[] b) {
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        if(b.length<=255) {o.write(0xc4);be(o,b.length,1);}
        else if(b.length<=65535) {o.write(0xc5);be(o,b.length,2);}
        else {o.write(0xc6);be(o,b.length,4);}
        put(o,b);return o.toByteArray();
    }

    // Native eRPC FramedTransport prefix/suffix. This is the inner transport,
    // not bytes that should be written directly to a raw Bluetooth socket.
    public static byte[] erpcFrame(int type,int service,int method,long sequence,byte[] args) {
        if((type|service|method)<0 || type>255 || service>255 || method>255 ||
           sequence<0 || sequence>0xffffffffL || args.length>MAX_RPC_BODY-8)
            throw new IllegalArgumentException("eRPC bounds");
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        o.write(0x9f);o.write(0xf9);le16(o,9+args.length);
        o.write(type);o.write(method);o.write(service);o.write(1);
        le32(o,sequence);put(o,args);o.write(0x9f);
        return o.toByteArray();
    }
    public static final class ErpcMessage {
        public final int type, service, method;
        public final long sequence;
        public final byte[] args;
        ErpcMessage(int t,int s,int m,long q,byte[] a) {
            type=t;service=s;method=m;sequence=q;args=a;
        }
    }
    public static ErpcMessage readErpc(InputStream in) throws IOException {
        DataInputStream d=new DataInputStream(in);
        if(d.readUnsignedByte()!=0x9f || d.readUnsignedByte()!=0xf9)
            throw new IOException("Bad eRPC prefix");
        int n=d.readUnsignedByte()|(d.readUnsignedByte()<<8);
        if(n<9) throw new IOException("Bad eRPC length");
        byte[] body=new byte[n]; d.readFully(body);
        if(body[3]!=1 || u(body[n-1])!=0x9f) throw new IOException("Bad version or suffix");
        long q=0;for(int i=0;i<4;i++)q|=(long)u(body[4+i])<<(8*i);
        return new ErpcMessage(u(body[0]),u(body[2]),u(body[1]),q,Arrays.copyOfRange(body,8,n-1));
    }

    // Local-file-only HTTP response. Caller must explicitly bind the already
    // authorized request to this one file; no network forwarding or domain spoofing.
    public static byte[] localRpkHttpResponse(byte[] data,String range,boolean head) {
        return localHttpResponse(data,range,head,"application/octet-stream");
    }
    public static byte[] localHttpResponse(byte[] data,String range,boolean head,String contentType) {
        Objects.requireNonNull(data);
        int from=0,to=data.length-1,status=200;
        if(range!=null) {
            status=206;
            try {
                if(!range.matches("bytes=[0-9]*-[0-9]*") || data.length==0)
                    throw new IllegalArgumentException();
                String[] a=range.substring(6).split("-", -1);
                if(a[0].isEmpty()) {
                    long suffix=Long.parseLong(a[1]);
                    if(suffix<=0) throw new IllegalArgumentException();
                    from=(int)Math.max(0L,(long)data.length-suffix);
                } else {
                    long start=Long.parseLong(a[0]);
                    if(start>=data.length) throw new IllegalArgumentException();
                    from=(int)start;
                    if(!a[1].isEmpty()) {
                        long end=Long.parseLong(a[1]);
                        if(end<start) throw new IllegalArgumentException();
                        to=(int)Math.min((long)to,end);
                    }
                }
            } catch(IllegalArgumentException ex) { status=416; }
        }
        String reason=status==200?"OK":status==206?"Partial Content":"Range Not Satisfiable";
        int length=status==416?0:to-from+1;
        StringBuilder headers=new StringBuilder("HTTP/1.1 "+status+" "+reason+"\r\n")
                .append("Content-Type: ").append(contentType).append("\r\n")
                .append("Accept-Ranges: bytes\r\n")
                .append("Content-Length: ").append(length).append("\r\n");
        if(status==206) headers.append("Content-Range: bytes ").append(from).append('-').append(to)
            .append('/').append(data.length).append("\r\n");
        if(status==416) headers.append("Content-Range: bytes */").append(data.length).append("\r\n");
        headers.append("Connection: keep-alive\r\n\r\n");
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        put(o,headers.toString().getBytes(StandardCharsets.US_ASCII));
        if(!head && length>0) o.write(data,from,length);
        return o.toByteArray();
    }

    /** A strictly bounded V2 stream receiver. RFCOMM reads need not match PDU boundaries. */
    public static final class VscpMessage {
        public final int bid,cid,sequence;
        public final byte[] payload;
        VscpMessage(int b,int c,int s,byte[] p){bid=b;cid=c;sequence=s;payload=p;}
    }
    public static VscpMessage readSinglePlainVscpV2(InputStream stream) throws IOException {
        DataInputStream in=new DataInputStream(stream);
        int v=in.readUnsignedByte(), l=in.readUnsignedByte()|(in.readUnsignedByte()<<8);
        if(v!=0x10 || l<3 || l>4096+64) throw new IOException("Unsupported VSCP version or length");
        byte[] p=new byte[l+9];
        p[0]=(byte)v;p[1]=(byte)l;p[2]=(byte)(l>>>8);in.readFully(p,3,p.length-3);
        if(!validVscpCrc(p)) throw new IOException("Bad VSCP CRC");
        if(p[3]!=0 || p[4]!=0) throw new IOException("VSCP multi-PDU reassembly not implemented");
        if(p[8]!=0) throw new IOException("Encrypted/control-flagged VSCP requires negotiated session handler");
        return new VscpMessage(u(p[7]),u(p[9]),u(p[5])|(u(p[6])<<8),Arrays.copyOfRange(p,10,p.length-2));
    }
    public static byte[] wrapRawErpcV2(int sequence,byte[] frame) throws IOException {
        ByteArrayInputStream input=new ByteArrayInputStream(frame);
        readErpc(input);
        if(input.available()!=0)throw new IOException("Multiple eRPC frames not supported in one PDU");
        if(frame.length>4096+61)throw new IOException("Frame too large for this tested profile");
        return singleVscpV2Plain(ERPC_BID,ERPC_DATA_CID,sequence,frame);
    }
    public static ErpcMessage readRawErpcV2(InputStream input) throws IOException {
        VscpMessage v=readSinglePlainVscpV2(input);
        if(v.bid!=ERPC_BID || v.cid!=ERPC_DATA_CID)throw new IOException("Not a raw eRPC carrier");
        ByteArrayInputStream body=new ByteArrayInputStream(v.payload);
        ErpcMessage m=readErpc(body);
        if(body.available()!=0)throw new IOException("Unexpected trailing eRPC data");
        return m;
    }

    private static byte[] rpcInts(int... values) {
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        for(int v:values)le32(o,v&0xffffffffL);
        return o.toByteArray();
    }
    private static int rpcInt(DataInputStream d)throws IOException {
        return Integer.reverseBytes(d.readInt());
    }
    private static void rpcEnd(DataInputStream d)throws IOException {
        if(d.available()!=0)throw new IOException("Unexpected RPC argument bytes");
    }
    private static byte[] rpcSendArgs(int fd,int tag1,int tag2,byte[] bytes,int flags) {
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        put(o,rpcInts(fd,tag1,tag2,bytes.length));
        put(o,bytes);put(o,rpcInts(flags));return o.toByteArray();
    }

    /**
     * Local RPK-only socket RPC adapter, not a general network proxy.
     * Input is a file-transfer request accepted by the selected owner-authorized watch.
     * The endpoint and path must be explicitly registered by the user.
     * No DNS, network, TLS, account state changes or Bluetooth operations.
     */
    public static final class LocalRpkRpcAdapter {
        private final byte[] file, address;
        private final int port;
        private final String path,host,iconPath;
        private final byte[] icon;
        private boolean responseIsRpk;
        private boolean opened,connected;
        private final int fd=38; // local virtual socket descriptor
        private final ByteArrayOutputStream request=new ByteArrayOutputStream();
        private byte[] response;
        private int cursor, responseHeaderEnd, responseFileOffset;
        private final BitSet delivered=new BitSet();
        public int deliveredBytes(){return delivered.cardinality();}
        public boolean complete(){return delivered.cardinality()==file.length;}
        public void clear(){Arrays.fill(file,(byte)0);if(response!=null)Arrays.fill(response,(byte)0);request.reset();delivered.clear();}
        public LocalRpkRpcAdapter(byte[] file,byte[] explicitIpv4,int explicitPort,String explicitPath,String explicitHost){
            this(file,explicitIpv4,explicitPort,explicitPath,explicitHost,null,null);
        }
        public LocalRpkRpcAdapter(byte[] file,byte[] explicitIpv4,int explicitPort,String explicitPath,String explicitHost,byte[] icon,String iconPath){
            if(file.length==0||explicitIpv4.length!=4||explicitPort<1||explicitPort>65535
                ||!explicitPath.startsWith("/")||explicitPath.contains("\r")||explicitPath.contains("\n")
                ||explicitHost.contains("\r")||explicitHost.contains("\n"))
                throw new IllegalArgumentException("Invalid registered local endpoint");
            this.file=file.clone();address=explicitIpv4.clone();port=explicitPort;path=explicitPath;host=explicitHost;
            this.icon=icon==null?null:icon.clone();this.iconPath=iconPath;
        }
        private void requireFd(int got,boolean needConnected)throws IOException{
            if(got!=fd||!opened||(needConnected&&!connected))throw new IOException("Unregistered descriptor");
        }
        private byte[] reply(ErpcMessage m,byte[] payload){
            return erpcFrame(2,1,m.method,m.sequence,payload);
        }
        public byte[] handle(ErpcMessage m) throws IOException{
            if(m.type!=0||m.service!=1)throw new IOException("Not a supported synchronous socket call");
            DataInputStream d=new DataInputStream(new ByteArrayInputStream(m.args));
            switch(m.method){
                case 16:{ // socket(int family,int type,int protocol)
                    int family=rpcInt(d),type=rpcInt(d),protocol=rpcInt(d);rpcEnd(d);
                    if(opened||family!=2||type!=1||(protocol!=0&&protocol!=6))
                        throw new IOException("Only one explicit IPv4 stream socket is supported");
                    opened=true;return reply(m,rpcInts(fd));
                }
                case 9:{ // Offline accepted socket-option shapes observed in authorized file transfer.
                    requireFd(rpcInt(d),false);
                    int level=rpcInt(d),option=rpcInt(d),shape=rpcInt(d);
                    // This adapter owns no real socket. Limit simulation to observed options.
                    if(level!=0)throw new IOException("Unregistered socket-option level");
                    if((option==17||option==18||option==6)&&shape==2){
                        for(int i=0;i<4;i++)rpcInt(d);
                        int length=rpcInt(d);if(length!=(option==6?8:16))throw new IOException("Option length");
                    }else if(option==2&&shape==1){
                        rpcInt(d);rpcInt(d);if(rpcInt(d)!=4)throw new IOException("Option length");
                    }else throw new IOException("Unsupported socket option");
                    rpcEnd(d);return reply(m,rpcInts(0));
                }
                case 10:{ // connect(int fd, 16-byte sockaddr, int addrlen)
                    requireFd(rpcInt(d),false);
                    byte[] sa=new byte[16];d.readFully(sa);
                    int len=rpcInt(d);rpcEnd(d);
                    boolean ipv4=(u(sa[0])==16&&u(sa[1])==2) || (u(sa[0])==2&&sa[1]==0);
                    if(len!=16||!ipv4||
                        ((u(sa[2])<<8)|u(sa[3]))!=port||
                        !Arrays.equals(address,Arrays.copyOfRange(sa,4,8)))
                       throw new IOException("Destination is not the registered local endpoint");
                    if(connected)throw new IOException("Already connected");
                    connected=true;return reply(m,rpcInts(0));
                }
                case 14:{ // send(fd, two uint32 tag fields, binary, int flags)
                    int f=rpcInt(d),tag1=rpcInt(d),tag2=rpcInt(d),n=rpcInt(d);
                    requireFd(f,true);
                    if(response!=null && cursor==response.length){response=null;cursor=0;request.reset();}
                    if(n<0||n>8192||request.size()+n>8192||response!=null)throw new IOException("Unsupported request");
                    byte[] bytes=new byte[n];d.readFully(bytes);int flags=rpcInt(d);rpcEnd(d);
                    if(flags!=0)throw new IOException("Unverified send flag");
                    request.write(bytes);
                    String text=new String(request.toByteArray(),StandardCharsets.US_ASCII);
                    if(text.contains("\r\n\r\n")){
                        String[] lines=text.split("\r\n",-1);
                        if(!text.endsWith("\r\n\r\n"))throw new IOException("Unexpected request body");
                        boolean isRpk=lines[0].equals("HEAD "+path+" HTTP/1.1")||lines[0].equals("GET "+path+" HTTP/1.1");
                        boolean isIcon=icon!=null&&iconPath!=null&&(lines[0].equals("HEAD "+iconPath+" HTTP/1.1")||lines[0].equals("GET "+iconPath+" HTTP/1.1"));
                        if(!isRpk&&!isIcon)throw new IOException("Path is not an authorized local file");
                        boolean head=lines[0].startsWith("HEAD ");
                        responseIsRpk=isRpk;
                        String range=null;boolean hostOk=false;
                        for(int i=1;i<lines.length;i++){
                            if(lines[i].isEmpty())continue;
                            int colon=lines[i].indexOf(':');if(colon<1)throw new IOException("Bad header");
                            String key=lines[i].substring(0,colon).trim();
                            String val=lines[i].substring(colon+1).trim();
                            if(key.equalsIgnoreCase("Host")){
                                if(hostOk||!val.equalsIgnoreCase(host))throw new IOException("Host not authorized");
                                hostOk=true;
                            }
                            if(key.equalsIgnoreCase("Range")){
                                if(range!=null)throw new IOException("Duplicate Range");
                                range=val;
                            }
                            if(key.equalsIgnoreCase("Transfer-Encoding")||
                               (key.equalsIgnoreCase("Content-Length")&&!val.equals("0")))
                                throw new IOException("Request body not allowed");
                        }
                        if(!hostOk)throw new IOException("Host missing");
                        response=localHttpResponse(isRpk?file:icon,range,head,isRpk?"application/octet-stream":"image/png");
                        String headerText=new String(response,0,Math.min(response.length,512),StandardCharsets.ISO_8859_1);
                        int sep=headerText.indexOf("\r\n\r\n");
                        if(sep<0)throw new IOException("Generated HTTP header");
                        responseHeaderEnd=sep+4;responseFileOffset=0;
                        if(range!=null&&!head){
                            java.util.regex.Matcher match=java.util.regex.Pattern.compile("Content-Range: bytes ([0-9]+)-([0-9]+)/[0-9]+").matcher(headerText.substring(0,responseHeaderEnd));
                            if(match.find())responseFileOffset=Integer.parseInt(match.group(1));
                        }
                    }
                    return reply(m,rpcInts(f,tag1+1,tag2,n));
                }
                case 12:{ // recv(fd, two uint32 tag fields, length, flags)
                    int f=rpcInt(d),tag1=rpcInt(d),tag2=rpcInt(d),n=rpcInt(d),flags=rpcInt(d);rpcEnd(d);
                    requireFd(f,true);
                    if(flags!=0||n<0||n>65535||response==null)throw new IOException("Unverified recv request");
                    int read=Math.min(Math.min(n,4032),response.length-cursor);
                    ByteArrayOutputStream o=new ByteArrayOutputStream();
                    put(o,rpcInts(f,tag1,tag2,read));o.write(response,cursor,read);
                    put(o,rpcInts(read));
                    int bodyStart=Math.max(0,cursor-responseHeaderEnd);
                    int bodyEnd=Math.max(0,cursor+read-responseHeaderEnd);
                    if(responseIsRpk&&bodyEnd>bodyStart)delivered.set(responseFileOffset+bodyStart,responseFileOffset+bodyEnd);
                    cursor+=read;return reply(m,o.toByteArray());
                }
                case 17:{
                    requireFd(rpcInt(d),false);rpcEnd(d);
                    opened=false;connected=false;request.reset();response=null;cursor=0;return reply(m,rpcInts(0));
                }
                default:throw new IOException("Unimplemented RPC method "+m.method);
            }
        }
    }

}
