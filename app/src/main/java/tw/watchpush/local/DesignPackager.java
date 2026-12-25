package tw.watchpush.local;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** Reassemble compiler-produced, signed ZIP records without recompressing or
 * modifying them. Both BlueOS signature blocks remain intact. The watch is
 * responsible for its normal cryptographic signature and install checks. */
final class DesignPackager {
    static final String MARKER="watchpush-project.txt";
    static final byte[] FORMAT="WatchPushDesign/2\n".getBytes(StandardCharsets.US_ASCII);
    private static final long MAX_INPUT=20L*1024*1024, MAX_UNPACK=24L*1024*1024;
    private static final String CERT="META-INF/CERT", MANIFEST="manifest.json", BUILD="META-INF/build.txt";
    private static final Pattern VRU=Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+\\.vru");
    private static final Pattern RECORD=Pattern.compile("records/[0-9]{4}\\.bin");
    private static final byte[] MAGIC="RPK Sig Block 42".getBytes(StandardCharsets.US_ASCII);
    static final class Result {
        final RpkInspector rpk; final String archivePackage; final byte[] preview;
        Result(RpkInspector rpk,String pkg,byte[] preview){this.rpk=rpk;archivePackage=pkg;this.preview=preview;}
    }
    private static byte[] limited(InputStream in,long limit)throws IOException{
        if(in==null)throw new IOException("無法讀取設計檔");
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[8192];
        for(int n;(n=in.read(b))!=-1;){
            if(n==0)continue;
            if((long)out.size()+n>limit)throw new IOException("設計檔超過大小限制");
            out.write(b,0,n);
        }return out.toByteArray();
    }
    private static String sha(byte[] b)throws IOException{
        try{
            StringBuilder s=new StringBuilder();
            for(byte v:MessageDigest.getInstance("SHA-256").digest(b))s.append(String.format(Locale.ROOT,"%02x",v&255));
            return s.toString();
        }catch(NoSuchAlgorithmException e){throw new IOException("SHA-256 無法使用");}
    }
    private static boolean supported(String n){return n.equals("META-INF/")||n.equals(CERT)||n.equals(MANIFEST)||n.equals(BUILD)||VRU.matcher(n).matches();}
    private static Map<String,byte[]> readBundle(InputStream in)throws IOException{
        Map<String,byte[]> result=new LinkedHashMap<>();Set<String> seen=new HashSet<>();long total=0;
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(limited(in,MAX_INPUT)))){
            for(ZipEntry e;(e=z.getNextEntry())!=null;){
                String n=e.getName();
                if(!seen.add(n)||seen.size()>24)throw new IOException("設計檔有重複或過多項目");
                if(n.startsWith("payload/"))throw new IOException("這是舊版 WFP1，缺少外層簽章；請下載 WFP2 設計檔。");
                long max;
                if(e.isDirectory()){
                    if(!n.equals("records/"))throw new IOException("不支援的目錄");
                    if(limited(z,0).length!=0)throw new IOException("目錄內容不符");
                    continue;
                }
                if(n.equals(MARKER)||n.equals("sha256.txt"))max=256;
                else if(n.equals("preview.png"))max=2L*1024*1024;
                else if(n.equals("signature.bin")||n.equals("directory.bin"))max=1024*1024;
                else if(RECORD.matcher(n).matches())max=RpkInspector.MAX_FILE;
                else throw new IOException("不支援的設計檔內容："+n);
                byte[] rec=limited(z,Math.min(max,MAX_UNPACK-total));total+=rec.length;
                result.put(n,rec);z.closeEntry();
            }
        }
        if(!Arrays.equals(result.get(MARKER),FORMAT))throw new IOException("不是 WatchPush WFP2 預編譯設計檔");
        return result;
    }
    private static int u16(byte[] b,int o)throws IOException{
        if(o<0||o>b.length-2)throw new IOException("封裝結構截斷");
        return (b[o]&255)|((b[o+1]&255)<<8);
    }
    private static long u32(byte[] b,int o)throws IOException{return u16(b,o)|((long)u16(b,o+2)<<16);}
    private static long u64(byte[] b,int o)throws IOException{
        long lo=u32(b,o),hi=u32(b,o+4);
        if(hi>Integer.MAX_VALUE)throw new IOException("封裝區塊大小不符");
        return lo|(hi<<32);
    }
    private static boolean at(byte[] b,int o,byte[] expected){
        if(o<0||o>b.length-expected.length)return false;
        for(int i=0;i<expected.length;i++)if(b[o+i]!=expected[i])return false;
        return true;
    }
    private static String name(byte[] b,int off,int len)throws IOException{
        if(off<0||len<=0||off>b.length-len||len>256)throw new IOException("ZIP 項目名稱不符");
        for(int i=off;i<off+len;i++)if((b[i]&255)>=128)throw new IOException("ZIP 名稱不相容");
        String n=new String(b,off,len,StandardCharsets.US_ASCII);
        if(!supported(n))throw new IOException("不支援的 RPK 項目："+n);
        return n;
    }
    private static final class Record {
        final byte[] bytes;final String name;final int offset,flags,method;final long crc,compressed,expanded;
        Record(byte[] b,int offset)throws IOException{
            if(u32(b,0)!=0x04034b50L||b.length<30)throw new IOException("ZIP 區塊無效");
            this.bytes=b;this.offset=offset;
            flags=u16(b,6);method=u16(b,8);crc=u32(b,14);compressed=u32(b,18);expanded=u32(b,22);
            int n=u16(b,26),extra=u16(b,28);
            if((flags&~0x800)!=0||(method!=0&&method!=8)||
               30L+n+extra+compressed!=b.length||expanded>128L*1024*1024)
                throw new IOException("ZIP 區塊格式或大小不符");
            name=name(b,30,n);
            if(name.equals("META-INF/")&&(compressed!=0||expanded!=0||method!=0))throw new IOException("ZIP 目錄不符");
        }
    }
    private static void verifySignatureBlock(byte[] block)throws IOException{
        if(block==null||block.length<32||!at(block,block.length-16,MAGIC)||
            u64(block,0)!=block.length-8||u64(block,block.length-24)!=block.length-8)
            throw new IOException("缺少完整外層 RPK 簽章區塊");
    }
    private static void verifyDirectory(byte[] directory,List<Record> records,int offset)throws IOException{
        if(directory==null)throw new IOException("缺少 ZIP 中央目錄");
        int pos=0;
        for(Record r:records){
            if(u32(directory,pos)!=0x02014b50L||pos>directory.length-46)throw new IOException("ZIP 中央目錄截斷");
            int n=u16(directory,pos+28),extra=u16(directory,pos+30),comment=u16(directory,pos+32);
            if(!name(directory,pos+46,n).equals(r.name)||u16(directory,pos+8)!=r.flags||
               u16(directory,pos+10)!=r.method||u32(directory,pos+16)!=r.crc||
               u32(directory,pos+20)!=r.compressed||u32(directory,pos+24)!=r.expanded||
               u32(directory,pos+42)!=r.offset||u16(directory,pos+34)!=0)
                throw new IOException("中央目錄與原始封裝區塊不符");
            long next=(long)pos+46+n+extra+comment;
            if(next>directory.length)throw new IOException("中央目錄長度不符");
            pos=(int)next;
        }
        if(u32(directory,pos)!=0x06054b50L||positionsInvalid(directory,pos,records.size(),offset))
            throw new IOException("ZIP 結尾記錄不符");
    }
    private static boolean positionsInvalid(byte[] d,int pos,int count,int offset)throws IOException{
        return pos>d.length-22||u16(d,pos+4)!=0||u16(d,pos+6)!=0||
            u16(d,pos+8)!=count||u16(d,pos+10)!=count||u32(d,pos+12)!=pos||
            u32(d,pos+16)!=offset||(long)pos+22+u16(d,pos+20)!=d.length;
    }
    private static String verifyMembers(byte[] raw)throws IOException{
        Map<String,byte[]> members=new LinkedHashMap<>();
        long total=0;String vru=null;
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(raw))){
            for(ZipEntry e;(e=z.getNextEntry())!=null;){
                if(e.isDirectory())continue;
                String n=e.getName();
                if(!supported(n)||members.containsKey(n))throw new IOException("RPK 項目重複或不相容");
                long max=n.endsWith(".vru")?128L*1024*1024:1024*1024;
                byte[] b=limited(z,Math.min(max,128L*1024*1024-total));total+=b.length;
                if(VRU.matcher(n).matches()){
                    if(vru!=null)throw new IOException("一次只能打包一款錶盤");
                    vru=n;
                }
                members.put(n,b);z.closeEntry();
            }
        }
        if(vru==null||!members.keySet().equals(new HashSet<>(Arrays.asList(CERT,MANIFEST,BUILD,vru))))
            throw new IOException("RPK 缺少必要檔案");
        byte[] inner=members.remove(CERT);
        byte[] hashes=null;
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(inner))){
            for(ZipEntry e;(e=z.getNextEntry())!=null;){
                if(!e.getName().equals("hash.json")||hashes!=null)throw new IOException("內層簽章格式不相容");
                hashes=limited(z,16384);z.closeEntry();
            }
        }
        if(hashes==null)throw new IOException("缺少內層雜湊清單");
        // Also require the inner signed block; preservation verified by
        // the full RPK digest, not by trying to alter or generate signatures.
        boolean magic=false;
        for(int i=0;i<=inner.length-MAGIC.length;i++)if(at(inner,i,MAGIC)){magic=true;break;}
        if(!magic)throw new IOException("缺少內層 RPK 簽章區塊");
        String json=new String(hashes,StandardCharsets.UTF_8);
        Matcher m=Pattern.compile("\\s*\\{\\s*\"algorithm\"\\s*:\\s*\"SHA-256\"\\s*,\\s*\"digests\"\\s*:\\s*\\{(.*)\\}\\s*\\}\\s*",Pattern.DOTALL).matcher(json);
        if(!m.matches())throw new IOException("簽章雜湊格式不符");
        Pattern pair=Pattern.compile("\\s*\"([A-Za-z0-9_./-]+)\"\\s*:\\s*\"([0-9a-fA-F]{64})\"\\s*");
        Set<String> seen=new HashSet<>();
        for(String entry:m.group(1).split(",",-1)){
            Matcher a=pair.matcher(entry);
            if(!a.matches()||!seen.add(a.group(1))||!members.containsKey(a.group(1))||
               !sha(members.get(a.group(1))).equalsIgnoreCase(a.group(2)))throw new IOException("內層檔案雜湊不符");
        }
        if(!seen.equals(members.keySet()))throw new IOException("內層雜湊項目不完整");
        if(!at(members.get(vru),0,"vivo union file".getBytes(StandardCharsets.US_ASCII)))throw new IOException("VRU 格式不相容");
        return vru.substring(0,vru.length()-4);
    }
    static Result pack(InputStream in)throws IOException{
        Map<String,byte[]> m=readBundle(in);
        List<String> names=new ArrayList<>();
        for(String n:m.keySet())if(RECORD.matcher(n).matches())names.add(n);
        Collections.sort(names);
        if(names.size()<4||names.size()>5)throw new IOException("設計封裝區塊數量不符");
        List<Record> records=new ArrayList<>();Set<String> members=new HashSet<>();int offset=0;
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        for(int n=0;n<names.size();n++){
            if(!names.get(n).equals(String.format(Locale.ROOT,"records/%04d.bin",n)))throw new IOException("封裝區塊不連續");
            Record r=new Record(m.get(names.get(n)),offset);
            if(!members.add(r.name))throw new IOException("重複的 RPK 項目");
            records.add(r);out.write(r.bytes);offset=out.size();
        }
        byte[] block=m.get("signature.bin");verifySignatureBlock(block);out.write(block);
        byte[] directory=m.get("directory.bin");verifyDirectory(directory,records,out.size());out.write(directory);
        byte[] raw=out.toByteArray();
        if(raw.length>RpkInspector.MAX_FILE)throw new IOException("RPK 大小超過 16 MB");
        byte[] digest=m.get("sha256.txt");
        String expected=digest==null?"":new String(digest,StandardCharsets.US_ASCII).trim();
        if(!expected.matches("[a-fA-F0-9]{64}")||!expected.equalsIgnoreCase(sha(raw)))throw new IOException("重建 RPK SHA-256 不符；已停止");
        String pkg=verifyMembers(raw);
        RpkInspector inspected=RpkInspector.inspect(new ByteArrayInputStream(raw));
        return new Result(inspected,pkg,m.get("preview.png"));
    }
}
