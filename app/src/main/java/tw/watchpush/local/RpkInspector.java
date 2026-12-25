package tw.watchpush.local;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Read a user-selected archive without extracting it or transmitting its contents. */
public final class RpkInspector {
    public static final long MAX_FILE = 16L * 1024 * 1024;
    private static final int MAX_MANIFEST = 256 * 1024;
    private static final long MAX_EXPANDED = 128L * 1024 * 1024;
    public final int bytes;
    public final String md5,manifest;
    public final int entries;
    private final byte[] contents;
    public byte[] copyBytes(){return contents.clone();}
    private RpkInspector(int bytes, String digest, String manifest, int entries,byte[] data) {
        this.bytes=bytes; this.md5=digest; this.manifest=manifest; this.entries=entries; this.contents=data;
    }
    public static RpkInspector inspect(InputStream source) throws IOException {
        if(source==null)throw new IOException("無法開啟文件");
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        byte[] chunk=new byte[8192];
        for(int count;(count=source.read(chunk))!=-1;){
            if(count==0)continue;
            if((long)archive.size()+count>MAX_FILE)throw new IOException("文件超過 16 MB");
            archive.write(chunk,0,count);
        }
        byte[] data=archive.toByteArray();
        if(data.length<4 || data[0]!='P'||data[1]!='K'||data[2]!=3||data[3]!=4)throw new IOException("不是 ZIP 格式的 RPK");
        String manifest=null;
        Set<String> names=new HashSet<>();
        long expanded=0;
        boolean vru=false;
        try(ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(data))){
            for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                String name=e.getName();
                if(!names.add(name)||names.size()>2048)throw new IOException("重複或過多 ZIP 項目");
                if(name.startsWith("/")||name.contains("\\")||Arrays.asList(name.split("/")).contains(".."))
                    throw new IOException("不安全的 ZIP 項目路徑");
                ByteArrayOutputStream manifestBytes=name.equals("manifest.json")?new ByteArrayOutputStream():null;
                for(int count;(count=zip.read(chunk))!=-1;){
                    if(count==0)continue;
                    expanded+=count;
                    if(expanded>MAX_EXPANDED)throw new IOException("展開資料超過 128 MB");
                    if(manifestBytes!=null){
                        if(manifestBytes.size()+count>MAX_MANIFEST)throw new IOException("manifest 過大");
                        manifestBytes.write(chunk,0,count);
                    }
                }
                if(manifestBytes!=null)manifest=new String(manifestBytes.toByteArray(),StandardCharsets.UTF_8);
                if(!e.isDirectory()&&name.endsWith(".vru"))vru=true;
                zip.closeEntry();
            }
        }
        if(manifest==null||!vru)throw new IOException("缺少 manifest.json 或 .vru");
        try{
            StringBuilder digest=new StringBuilder();
            for(byte b:MessageDigest.getInstance("MD5").digest(data))
                digest.append(String.format(Locale.ROOT,"%02x",b&255));
            return new RpkInspector(data.length,digest.toString(),manifest,names.size(),data);
        }catch(NoSuchAlgorithmException e){throw new IOException("MD5 unavailable",e);}
    }
}
