package tw.watchpush.local;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.Handler;
import java.io.*;
import java.util.UUID;

final class InstallLink implements AutoCloseable {
    interface Listener {
        void connected();
        void progress(String stage,int percent);
        void finished(boolean success,String message);
    }
    private static final UUID SPP=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private final BluetoothDevice device;
    private final Handler ui;
    private final Listener listener;
    private final Object lock=new Object();
    private boolean done=false,connected=false,installing=false;
    private String lastStage="建立藍牙連線";
    private int lastPercent=0;
    private BluetoothSocket socket;
    private PipedInputStream transferInput;
    private PipedOutputStream transferFeed;
    private final Runnable connectTimeout=()->finish(false,"藍牙連線逾時。請暫停其他手錶管理 App 的連線，不要取消配對。");
    private final Runnable idleTimeout=()->finish(false,"連線閒置超過 90 秒；已中斷，可重新連接。");
    private final Runnable stepTimeout=()->finish(false,"手錶未在 25 秒內回覆原生檔案或安裝指令；結果未確認。");
    private final Runnable installTimeout=()->finish(false,"傳輸超過 10 分鐘；已停止，未確認安裝。");
    InstallLink(BluetoothDevice device,Handler ui,Listener listener){
        this.device=device;this.ui=ui;this.listener=listener;
    }
    boolean isReady(){
        synchronized(lock){return !done&&connected&&!installing&&socket!=null&&socket.isConnected();}
    }
    void start(){
        ui.postDelayed(connectTimeout,15000);
        new Thread(()->{
            try{
                if(device.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IOException("手錶沒有既有配對；已停止。");
                BluetoothSocket s=device.createRfcommSocketToServiceRecord(SPP);
                synchronized(lock){if(done){s.close();return;}socket=s;}
                s.connect();
                InputStream input=s.getInputStream();
                final PipedInputStream pipe=new PipedInputStream(32768);
                final PipedOutputStream feed=new PipedOutputStream(pipe);
                synchronized(lock){
                    if(done){pipe.close();feed.close();return;}
                    transferInput=pipe;transferFeed=feed;connected=true;lastStage="藍牙通道已建立";
                    ui.removeCallbacks(connectTimeout);ui.postDelayed(idleTimeout,90000);
                }
                ui.post(()->{if(isReady())listener.connected();});
                // Keep a real receiver running even before installation. A remote disconnect
                // is detected by the read rather than simply trusting the bonded-device list.
                // Never respond to, store, or replay unsolicited authentication messages.
                for(;;){
                    byte[] frame=RpkInstallSession.readFrame(input);
                    boolean active;
                    synchronized(lock){if(done)return;active=installing;}
                    if((frame[7]&255)==0x0f){
                        finish(false,"手錶要求額外應用程式驗證；已停止。");return;
                    }
                    if(active){feed.write(frame);feed.flush();}
                    // Other unsolicited messages are ignored, not queued as replies to a
                    // future installation request.
                }
            }catch(SecurityException e){finish(false,"Android 附近裝置權限不足。");}
            catch(IOException e){
                boolean active,wasConnected;
                PipedOutputStream feed;
                synchronized(lock){if(done)return;active=installing;wasConnected=connected;feed=transferFeed;}
                // During transfer the RPC worker drains received frames first; it decides
                // success only from a valid completion notification, not just an open socket.
                if(active&&feed!=null){try{feed.close();}catch(IOException ignored){}}
                else finish(false,wasConnected?"手錶藍牙通道已中斷或回覆格式不相容。":"無法連上既有配對的手錶；請暫停其他連線。");
            }catch(RuntimeException e){finish(false,"藍牙通訊異常。");}
        },"watchpush-connect-and-receive").start();
    }
    boolean install(RpkInspector rpk,String pkg,int version,int window){
        final BluetoothSocket s;
        final PipedInputStream input;
        synchronized(lock){
            if(!isReady())return false;
            installing=true;lastStage="等待原生檔案通道";lastPercent=0;
            s=socket;input=transferInput;
            ui.removeCallbacks(idleTimeout);ui.postDelayed(stepTimeout,25000);ui.postDelayed(installTimeout,600000);
        }
        new Thread(()->{
            try{
                NativeRpkInstallSession session=new NativeRpkInstallSession(rpk.copyBytes(),pkg,version,window);
                session.run(input,s.getOutputStream(),(stage,percent)->{
                    synchronized(lock){
                        if(done)return;
                        lastStage=stage;lastPercent=percent;
                        ui.removeCallbacks(stepTimeout);ui.postDelayed(stepTimeout,25000);
                    }
                    ui.post(()->{synchronized(lock){if(!done)listener.progress(stage,percent);}});
                });
                finish(true,"手錶回報安裝成功。請到手錶錶盤清單確認。");
            }catch(IOException e){
                String m=e.getMessage();
                finish(false,(m!=null&&m.matches(".*[\\p{IsHan}].*"))?m:"手錶關閉連線或通訊失敗；未確認安裝成功。");
            }catch(RuntimeException e){finish(false,"安裝通訊異常；結果未確認。");}
        },"watchpush-native-install").start();
        return true;
    }
    private void finish(boolean ok,String message){
        BluetoothSocket s;PipedInputStream input;PipedOutputStream feed;String finalMessage;
        synchronized(lock){
            if(done)return;done=true;connected=false;
            ui.removeCallbacks(connectTimeout);ui.removeCallbacks(idleTimeout);ui.removeCallbacks(stepTimeout);ui.removeCallbacks(installTimeout);
            s=socket;socket=null;input=transferInput;feed=transferFeed;transferFeed=null;transferInput=null;
            finalMessage=message+(ok?"":"\n最後階段："+lastStage+"（"+lastPercent+"%）");
        }
        if(input!=null)try{input.close();}catch(IOException ignored){}
        if(feed!=null)try{feed.close();}catch(IOException ignored){}
        if(s!=null)try{s.close();}catch(IOException ignored){}
        ui.post(()->listener.finished(ok,finalMessage));
    }
    @Override public void close(){finish(false,"已手動中斷連線。");}
}
