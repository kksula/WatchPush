package tw.watchpush.local;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.*;

/** Serves only the selected user's two files at random, short-lived local paths.
 * Bound to one local private IPv4 interface. No outgoing connections or DNS.
 */
final class LocalLanEndpoint implements AutoCloseable {
    interface Progress { void update(int p); }
    final byte[] address;
    final int port;
    final String host,rpkPath,iconPath;
    private final byte[] rpk,icon;
    private final ServerSocket listener;
    private final BitSet delivered=new BitSet();
    private volatile boolean stopped=false,enabled=false;
    private volatile Socket current;
    private Progress progress;
    LocalLanEndpoint(InetAddress local,byte[] bytes,byte[] preview)throws IOException{
        if(!(local instanceof Inet4Address)||local.isLoopbackAddress()||!local.isSiteLocalAddress())
            throw new IOException("請先連接手機的 Wi-Fi 區域網路。");
        address=local.getAddress();rpk=bytes.clone();icon=preview.clone();
        listener=new ServerSocket();
        try{listener.bind(new InetSocketAddress(local,0),4);listener.setSoTimeout(1000);}
        catch(IOException e){try{listener.close();}catch(IOException ignored){}throw e;}
        port=listener.getLocalPort();host=local.getHostAddress()+":"+port;
        byte[] token=new byte[16];new SecureRandom().nextBytes(token);
        StringBuilder prefix=new StringBuilder("/");
        for(byte b:token)prefix.append(String.format(Locale.ROOT,"%02x",b&255));
        rpkPath=prefix+"/selected.rpk";iconPath=prefix+"/icon.png";
    }
    void start(Progress p){
        progress=p;new Thread(this::serve,"watchpush-local-rpk").start();
    }
    synchronized void enable(){enabled=true;notifyAll();}
    synchronized boolean complete(){return delivered.cardinality()==rpk.length;}
    private synchronized void mark(int start,int count){
        if(stopped||count<=0)return;
        delivered.set(start,start+count);
        if(progress!=null)progress.update(Math.min(99,delivered.cardinality()*100/rpk.length));
    }
    private void serve(){
        for(int i=0;!stopped&&i<4096;){
            try(Socket s=listener.accept()){
                i++;current=s;
                if(stopped)break;
                s.setSoTimeout(5000);
                if(!s.getInetAddress().isSiteLocalAddress())continue;
                synchronized(this){
                    if(!enabled&&!stopped)try{wait(3000);}catch(InterruptedException e){Thread.currentThread().interrupt();return;}
                    if(!enabled||stopped)continue;
                }
                handle(s);
            }catch(SocketTimeoutException ignored){}
            catch(IOException e){if(stopped)return;}
            finally{current=null;}
        }
    }
    private static String headers(InputStream in)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        int suffix=0;for(int i=0;i<8192;i++){
            int c=in.read();if(c<0)throw new EOFException();
            b.write(c);suffix=(suffix<<8)|c;
            if(suffix==0x0d0a0d0a)return new String(b.toByteArray(),StandardCharsets.US_ASCII);
        }throw new IOException("headers too long");
    }
    private void handle(Socket s)throws IOException{
        String[] lines=headers(s.getInputStream()).split("\r\n");
        if(lines.length<2)return;
        boolean file=lines[0].equals("GET "+rpkPath+" HTTP/1.1")||lines[0].equals("HEAD "+rpkPath+" HTTP/1.1");
        boolean img=lines[0].equals("GET "+iconPath+" HTTP/1.1")||lines[0].equals("HEAD "+iconPath+" HTTP/1.1");
        if(!file&&!img)return;
        boolean head=lines[0].startsWith("HEAD ");String range=null;boolean hostOk=false;
        for(int i=1;i<lines.length;i++){
            if(lines[i].isEmpty())continue;
            int p=lines[i].indexOf(':');if(p<1)return;
            String key=lines[i].substring(0,p).trim(),value=lines[i].substring(p+1).trim();
            if(key.equalsIgnoreCase("Host")){if(hostOk||!host.equalsIgnoreCase(value))return;hostOk=true;}
            if(key.equalsIgnoreCase("Range")){if(range!=null)return;range=value;}
            if(key.equalsIgnoreCase("Transfer-Encoding")||(key.equalsIgnoreCase("Content-Length")&&!value.equals("0")))return;
        }
        if(!hostOk)return;
        byte[] response=WatchPushProtocolCore.localHttpResponse(file?rpk:icon,range,head,file?"application/octet-stream":"image/png");
        String h=new String(response,0,Math.min(response.length,512),StandardCharsets.ISO_8859_1);
        int end=h.indexOf("\r\n\r\n")+4;if(end<4)throw new IOException("bad generated header");
        String header=h.substring(0,end).replace("Connection: keep-alive","Connection: close");
        OutputStream o=s.getOutputStream();o.write(header.getBytes(StandardCharsets.US_ASCII));
        int body=response.length-end;
        if(body>0)o.write(response,end,body);o.flush();
        if(file&&!head&&body>0){
            int start=0;
            Matcher m=Pattern.compile("Content-Range: bytes ([0-9]+)-[0-9]+/[0-9]+").matcher(header);
            if(m.find())start=Integer.parseInt(m.group(1));
            mark(start,body);
        }
    }
    @Override public void close(){
        stopped=true;synchronized(this){notifyAll();}
        try{listener.close();}catch(IOException ignored){}
        Socket s=current;if(s!=null)try{s.close();}catch(IOException ignored){}
    }
}
