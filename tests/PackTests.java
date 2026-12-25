package tw.watchpush.local;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
public class PackTests {
 static void check(boolean c){if(!c)throw new AssertionError();}
 static byte[] bytes(InputStream in)throws Exception{
    ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] chunk=new byte[8192];for(int n;(n=in.read(chunk))!=-1;)b.write(chunk,0,n);return b.toByteArray();
 }
 static Map<String,byte[]> unzip(byte[] data)throws Exception{
    Map<String,byte[]> result=new LinkedHashMap<>();
    try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(data))){
       for(ZipEntry e;(e=z.getNextEntry())!=null;){result.put(e.getName(),bytes(z));z.closeEntry();}
    }return result;
 }
 static byte[] zip(Map<String,byte[]> m)throws Exception{
    ByteArrayOutputStream b=new ByteArrayOutputStream();
    try(ZipOutputStream z=new ZipOutputStream(b)){for(Map.Entry<String,byte[]> e:m.entrySet()){
       z.putNextEntry(new ZipEntry(e.getKey()));z.write(e.getValue());z.closeEntry();
    }}return b.toByteArray();
 }
 static void reject(byte[] bytes,String mode)throws Exception{
    try{DesignPackager.pack(new ByteArrayInputStream(bytes));throw new AssertionError("unexpected success "+mode);}
    catch(IOException e){System.out.println(mode+" PASS: "+e.getMessage());}
 }
 static void altered(Map<String,byte[]> original,String item,int index,String label)throws Exception{
    Map<String,byte[]> x=new LinkedHashMap<>(original);byte[] b=x.get(item).clone();b[index]^=1;x.put(item,b);
    reject(zip(x),label);
 }
 public static void main(String[] args)throws Exception{
    Path assets=Paths.get(args[0]);Path projects=Paths.get(args[1]);
    for(String n:new String[]{"1-cyan","2-lime","3-violet","4-pink"}){
       byte[] original=Files.readAllBytes(assets.resolve(n+".rpk"));
       DesignPackager.Result r=DesignPackager.pack(Files.newInputStream(projects.resolve(n+".wfp2.zip")));
       check(Arrays.equals(original,r.rpk.copyBytes()));check(Arrays.equals(r.preview,Files.readAllBytes(assets.resolve(n+".png"))));
       Files.write(projects.resolve(n+".repacked.rpk"),r.rpk.copyBytes());
       System.out.println(n+" PASS: original and reconstructed RPK are byte-for-byte identical, "+r.rpk.bytes+" bytes");
    }
    Map<String,byte[]> good=unzip(Files.readAllBytes(projects.resolve("2-lime.wfp2.zip")));
    altered(good,"records/0003.bin",100,"changed-compressed-data");
    altered(good,"signature.bin",0,"invalid-outer-signature-size");
    altered(good,"signature.bin",100,"altered-outer-signature");
    altered(good,"directory.bin",42,"changed-directory-offset");
    altered(good,"sha256.txt",0,"changed-package-digest");
    Map<String,byte[]> bad=new LinkedHashMap<>(good);
    bad.remove("signature.bin");reject(zip(bad),"missing-outer-signature");
    bad=new LinkedHashMap<>(good);bad.remove("records/0002.bin");reject(zip(bad),"missing-record");
    bad=new LinkedHashMap<>(good);bad.put("../escape",new byte[]{1});reject(zip(bad),"path-traversal");
    reject(Files.readAllBytes(Paths.get(args[2])),"legacy-wfp1");
 }
}
