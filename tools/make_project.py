#!/usr/bin/env python3
"""Create WFP2 from the authorized compiler's complete original signed RPK."""
import argparse,hashlib,pathlib,struct,zipfile
def pack(src,dst,preview=None):
    b=pathlib.Path(src).read_bytes()
    with zipfile.ZipFile(src) as z:
        files=sorted(z.infolist(),key=lambda i:i.header_offset)
        assert 4<=len(files)<=5
        chunks=[]
        offset=0
        for i in files:
            assert i.header_offset==offset
            assert b[offset:offset+4]==b'PK\x03\x04'
            n,x=struct.unpack_from('<HH',b,offset+26)
            end=offset+30+n+x+i.compress_size
            chunks.append(b[offset:end]);offset=end
        block=b[offset:z.start_dir]
        assert len(block)>=32 and block.endswith(b'RPK Sig Block 42')
        assert struct.unpack_from('<Q',block,0)[0]==len(block)-8
        assert struct.unpack_from('<Q',block,len(block)-24)[0]==len(block)-8
        directory=b[z.start_dir:]
        assert directory.startswith(b'PK\x01\x02')
        assert b''.join(chunks)+block+directory==b
        with zipfile.ZipFile(dst,'w',compression=zipfile.ZIP_DEFLATED) as w:
            w.writestr('watchpush-project.txt','WatchPushDesign/2\n')
            for j,r in enumerate(chunks):w.writestr(f'records/{j:04}.bin',r)
            w.writestr('signature.bin',block)
            w.writestr('directory.bin',directory)
            w.writestr('sha256.txt',hashlib.sha256(b).hexdigest()+'\n')
            if preview:w.writestr('preview.png',pathlib.Path(preview).read_bytes())
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('rpk');p.add_argument('wfp');p.add_argument('--preview');a=p.parse_args();pack(a.rpk,a.wfp,a.preview)
