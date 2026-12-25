package tw.watchpush.local;

import java.io.*;
import java.nio.*;

/**
 * Standard eRPC network-status event used by the paired device transport.
 * A real connected Wi-Fi interface and local-only file endpoint are required.
 * No account identity, authentication, binding, external proxy, or credential
 * data is sent. Unknown/reserved bytes are zero.
 */
final class NetworkStateNotice {
    static final int SERVICE=2,METHOD=2,EVENT_NETWORK=2,NETWORK_WIFI=1;
    static byte[] request(long sequence){
        ByteBuffer args=ByteBuffer.allocate(140).order(ByteOrder.LITTLE_ENDIAN);
        args.putInt(EVENT_NETWORK).putInt(132).putInt(NETWORK_WIFI);
        return WatchPushProtocolCore.erpcFrame(0,SERVICE,METHOD,sequence,args.array());
    }
    static boolean isReply(WatchPushProtocolCore.ErpcMessage m,long seq){
        return m.type==2&&m.service==SERVICE&&m.method==METHOD&&m.sequence==seq;
    }
    static int status(WatchPushProtocolCore.ErpcMessage m)throws IOException{
        if(m.args.length!=4)throw new IOException("網路狀態回覆格式不相容。");
        return ByteBuffer.wrap(m.args).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }
}
