package tw.watchpush.local;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;

public class NativeTests{
 static final int CHUNK=NativeRpkInstallSession.CHUNK;
 static final String PKG="com.vivo.wf.watch990042";
 static byte[] pack(Object...vals)throws Exception{
   ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(b);
   for(Object v:vals){
     if(v instanceof String){byte[] s=((String)v).getBytes("UTF-8");d.writeByte(0xa0|s.length);d.write(s);}
     else{d.writeByte(0xd2);d.writeInt(((Number)v).intValue());}
   }
   return b.toByteArray();
 }
 static void frame(ByteArrayOutputStream b,int bid,int cid,Object...v)throws Exception{b.write(WatchPushProtocolCore.singleVscpV2Plain(bid,cid,1,pack(v)));}
 static long num(DataInputStream d)throws Exception{
   int h=d.readUnsignedByte();
   if(h<=127)return h;if(h>=224)return h-256;
   if(h==0xcc)return d.readUnsignedByte();if(h==0xcd)return d.readUnsignedShort();
   if(h==0xce)return Integer.toUnsignedLong(d.readInt());if(h==0xd2)return d.readInt();
   throw new AssertionError("Unexpected num "+h);
 }
 static String str(DataInputStream d)throws Exception{
   int h=d.readUnsignedByte(),n;if((h&0xe0)==0xa0)n=h&31;else if(h==0xd9)n=d.readUnsignedByte();else throw new AssertionError("str");
   byte[] s=new byte[n];d.readFully(s);return new String(s,"UTF-8");
 }
 static byte[] bin(DataInputStream d)throws Exception{
   int h=d.readUnsignedByte(),n;if(h==0xc4)n=d.readUnsignedByte();else if(h==0xc5)n=d.readUnsignedShort();else throw new AssertionError("bin");
   byte[] b=new byte[n];d.readFully(b);return b;
 }
 static void check(boolean c){if(!c)throw new AssertionError();}
 static String id(byte[] data){CRC32 c=new CRC32();c.update(data);return String.format(Locale.ROOT,"%08x",c.getValue());}
 static ByteArrayOutputStream responses(byte[] data,String mode)throws Exception{
   String id=id(data);ByteArrayOutputStream r=new ByteArrayOutputStream();
   if(mode.equals("auth")){frame(r,0x0f,1,0);return r;}
   if(mode.equals("setup-denied")){frame(r,0x40,0x81,-16);return r;}
   CRC32 crc=new CRC32();
   int off=mode.equals("resume")||mode.equals("resume-zero")?CHUNK:0;crc.update(data,0,off);
   frame(r,0x40,0x81,0,id,off,mode.equals("resume-zero")?0:(int)(crc.getValue()>>>16),0);
   for(;off<data.length;){
     int n=Math.min(CHUNK,data.length-off);crc.update(data,off,n);off+=n;
     if(off==data.length&&mode.equals("bad-crc")){frame(r,0x40,0x82,0,id,off,(int)(crc.getValue()>>>16)^1,1);return r;}
     if(mode.equals("bad-offset")){frame(r,0x40,0x82,0,id,off-1,(int)crc.getValue(),1);return r;}
     frame(r,0x40,0x82,0,id,off,off==data.length?(int)(crc.getValue()>>>16):0,1);
   }
   if(mode.equals("end-denied")){frame(r,0x40,0x83,4);return r;}
   frame(r,0x40,0x83,0,id);
   if(!mode.equals("no-install-ack"))frame(r,0x28,0x81,mode.equals("install-denied")?-16:0);
   return r;
 }
 static void test(byte[] data,String mode)throws Exception{
   ByteArrayOutputStream out=new ByteArrayOutputStream();
   int[] progress={0};
   boolean success=mode.equals("success")||mode.equals("resume")||mode.equals("resume-zero"),actual=true;
   try{new NativeRpkInstallSession(data,PKG,10010).run(new ByteArrayInputStream(responses(data,mode).toByteArray()),out,(s,p)->progress[0]=p);}
   catch(IOException e){actual=false;}
   check(actual==success);check((progress[0]==100)==success);
   ByteArrayInputStream stream=new ByteArrayInputStream(out.toByteArray());
   String id=id(data),fname="watchpush_"+id+".rpk";
   int off=mode.equals("resume")||mode.equals("resume-zero")?CHUNK:0,frames=0;boolean end=false,install=false;
   while(stream.available()>0){
     WatchPushProtocolCore.VscpMessage m=WatchPushProtocolCore.readSinglePlainVscpV2(stream);
     DataInputStream p=new DataInputStream(new ByteArrayInputStream(m.payload));frames++;
     if(frames==1){
       check(m.bid==0x40&&m.cid==1);check(str(p).equals(id));check(str(p).equals("/sdcard/apps/apparch/"));check(str(p).equals(fname));check(num(p)==data.length);
       check(num(p)==1);check(num(p)==984);check(num(p)==1);check(num(p)==0);
     }else if(m.bid==0x40&&m.cid==2){
       check(!end);check(str(p).equals(id));check(num(p)==off);int n=(int)num(p);check(num(p)==1);check(Arrays.equals(bin(p),Arrays.copyOfRange(data,off,off+n)));off+=n;
     }else if(m.bid==0x40&&m.cid==3){
       check(off==data.length);check(str(p).equals(id));check(num(p)==0);check(num(p)==1);end=true;
     }else if(m.bid==0x28&&m.cid==1){
       check(end&&!install);check(str(p).equals(PKG));check(str(p).equals(fname));check(str(p).equals(id));check(num(p)==10010);install=true;
     } else throw new AssertionError("unexpected bid/cid");
     check(p.available()==0);
   }
   if(success){check(end&&install&&off==data.length);}
   if(mode.equals("setup-denied")||mode.equals("auth"))check(frames==1);
   if(mode.equals("bad-offset"))check(frames==2&&!install);
   if(mode.equals("bad-crc"))check(off==data.length&&!end&&!install);
   if(mode.equals("end-denied"))check(end&&!install);
   if(mode.equals("no-install-ack")||mode.equals("install-denied"))check(install);
   System.out.println(mode+" PASS ("+data.length+" bytes, "+frames+" frames)");
 }
 public static void main(String[]args)throws Exception{
   for(String path:args) test(Files.readAllBytes(Paths.get(path)),"success");
   byte[] data=Files.readAllBytes(Paths.get(args[0]));
   for(String mode:new String[]{"resume","resume-zero","setup-denied","bad-crc","bad-offset","end-denied","no-install-ack","install-denied","auth"})test(data,mode);
 }
}
