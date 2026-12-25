package tw.watchpush.local;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.*;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.*;
import android.view.WindowManager;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import java.util.*;

public final class MainActivity extends Activity {
    private static final int PERM=100,PICK=101,PROJECT=102,EXPORT=103;
    private static final int BG=0xff101721,CARD=0xff1A2531,INSET=0xff111C27,BORDER=0xff31404E,CHIP=0xff283744,TEXT=0xffEDF5F9,MUTED=0xffA2B3BF,ACCENT=0xff56E5CC,GREEN=0xff70EED5,ERROR=0xffFFB4AB;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private LinearLayout page,transfer;
    private ScrollView scroll;
    private TextView fileTitle,percent,readyHint;
    private TextView fileStatus,connectionStatus,connectionDetail,status,detail;
    private Button pick,bundled,connect,disconnect,install,project,exportRpk;
    private ImageView preview;
    private RpkInspector exportPending;
    private boolean reading=false;
    private ProgressBar progress;
    private Switch fast;
    private RpkInspector selected;
    private int versionCode;
    private String name,pkg;
    private InstallLink link;
    private boolean installing=false;
    private int generation=0,fileGeneration=0;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        LinearLayout root=vertical();root.setBackgroundColor(BG);
        setContentView(root);
        if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets safe=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
                view.setPadding(safe.left,safe.top,safe.right,safe.bottom);
            }else{
                view.setPadding(insets.getSystemWindowInsetLeft(),0,insets.getSystemWindowInsetRight(),0);
            }
            return insets.consumeSystemWindowInsets();
        });
        root.requestApplyInsets();
        // Compact app bar, separate from the scrolling content.
        LinearLayout header=row();header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18),dp(6),dp(18),dp(9));
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.watchpush_mark);
        mark.setBackground(rounded(0xff19313A,14,0));mark.setPadding(dp(3),dp(3),dp(3),dp(3));
        header.addView(mark,new LinearLayout.LayoutParams(dp(43),dp(43)));
        LinearLayout identity=vertical();LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(0,-2,1);ip.leftMargin=dp(12);header.addView(identity,ip);
        TextView title=txt("WatchPush",23,TEXT,true);identity.addView(title);
        TextView subtitle=txt("本地錶盤工作室",12,MUTED,false);identity.addView(subtitle);
        TextView version=txt("v1.6",12,MUTED,true);header.addView(version);
        root.addView(header,new LinearLayout.LayoutParams(-1,-2));
        rule(root);

        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        page=vertical();page.setPadding(dp(16),dp(16),dp(16),dp(20));
        scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));

        // Device card: readable connection status, with separate disconnect action.
        LinearLayout device=card(page);
        LinearLayout deviceHeader=row();deviceHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        ImageView watch=icon(R.drawable.ic_watch);watch.setPadding(dp(10),dp(10),dp(10),dp(10));
        watch.setBackground(rounded(0xff213F43,14,0));deviceHeader.addView(watch,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout deviceHeadText=vertical();LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(0,-2,1);hp.leftMargin=dp(10);deviceHeader.addView(deviceHeadText,hp);
        deviceHeadText.addView(txt("藍牙裝置",16,TEXT,true));
        deviceHeadText.addView(txt("iQOO WATCH",12,MUTED,false));
        connectionStatus=txt("未連線",12,MUTED,true);
        connectionStatus.setGravity(android.view.Gravity.CENTER);connectionStatus.setPadding(dp(10),dp(6),dp(10),dp(6));
        connectionStatus.setBackground(rounded(CHIP,30,0));deviceHeader.addView(connectionStatus,new LinearLayout.LayoutParams(-2,-2));
        device.addView(deviceHeader,new LinearLayout.LayoutParams(-1,-2));
        connectionDetail=txt("選擇已配對的手錶，不需要重新配對。",13,MUTED,false);
        add(device,connectionDetail,12);
        LinearLayout deviceActions=row();
        connect=action("連接手錶",R.drawable.ic_bluetooth,true,()->checkBluetooth());
        disconnect=action("中斷連線",0,false,()->{if(link!=null)link.close();});
        pair(deviceActions,connect,disconnect);add(device,deviceActions,13);
        disconnect.setEnabled(false);

        // Selected RPK and genuine bundled previews.
        LinearLayout face=card(page);
        face.addView(txt("錶盤設計",18,TEXT,true));
        LinearLayout heroine=row();heroine.setGravity(android.view.Gravity.CENTER_VERTICAL);
        heroine.setBackground(rounded(INSET,17,0));heroine.setPadding(dp(12),dp(15),dp(12),dp(15));
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription("錶盤預覽");preview.setImageResource(R.drawable.placeholder_watch);
        heroine.addView(preview,new LinearLayout.LayoutParams(dp(104),dp(104)));
        LinearLayout heroText=vertical();LinearLayout.LayoutParams ht=new LinearLayout.LayoutParams(0,-2,1);ht.leftMargin=dp(13);heroine.addView(heroText,ht);
        fileTitle=txt("尚未選擇錶盤",17,TEXT,true);heroText.addView(fileTitle);
        fileStatus=txt("匯入設計檔或 RPK，\n也可從內建錶盤挑選。",12,MUTED,false);add(heroText,fileStatus,6);
        add(face,heroine,13);
        LinearLayout importRow=row();
        project=action("WFP2 打包",R.drawable.ic_package,true,()->chooseFile(PROJECT));
        pick=action("匯入 RPK",R.drawable.ic_import,false,()->chooseFile(PICK));
        pair(importRow,project,pick);add(face,importRow,13);
        LinearLayout otherRow=row();
        bundled=action("內建錶盤",R.drawable.ic_grid,false,()->showGallery());
        exportRpk=action("另存 RPK",R.drawable.ic_save,false,()->saveRpk());
        pair(otherRow,bundled,exportRpk);add(face,otherRow,8);exportRpk.setEnabled(false);

        transfer=card(page);
        transfer.addView(txt("傳輸與安裝",18,TEXT,true));
        LinearLayout speed=row();speed.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout speedText=vertical();speedText.addView(txt("高速傳輸",15,TEXT,true));
        TextView speedMode=txt("最多 16 封包／批",12,MUTED,false);speedText.addView(speedMode);
        speed.addView(speedText,new LinearLayout.LayoutParams(0,-2,1));
        fast=new Switch(this);fast.setContentDescription("高速傳輸");fast.setChecked(true);fast.setOnCheckedChangeListener((v,checked)->speedMode.setText(checked?"最多 16 封包／批":"逐包確認 · 相容模式"));
        fast.setThumbTintList(new android.content.res.ColorStateList(new int[][]{
          new int[]{android.R.attr.state_checked},new int[]{}},new int[]{ACCENT,0xff8B99A7}));
        fast.setTrackTintList(new android.content.res.ColorStateList(new int[][]{
          new int[]{android.R.attr.state_checked},new int[]{}},new int[]{0xff2C6F67,0xff384451}));
        speed.addView(fast,new LinearLayout.LayoutParams(-2,dp(48)));add(transfer,speed,7);
        rule(transfer);
        LinearLayout statusRow=row();statusRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        status=txt("尚未開始",16,TEXT,true);
        statusRow.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        percent=txt("0%",15,ACCENT,true);statusRow.addView(percent);
        add(transfer,statusRow,16);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff344451));
        add(transfer,progress,9,-1,dp(8));
        detail=txt("連接手錶並選擇錶盤後即可安裝。",13,MUTED,false);add(transfer,detail,12);
        TextView foot=txt("直接藍牙傳輸 · 不需網路\n維持既有配對，遇額外驗證時停止。",12,MUTED,false);
        foot.setGravity(android.view.Gravity.CENTER);add(page,foot,15);

        // Persistent primary button is always accessible, even while browsing.
        LinearLayout footer=vertical();footer.setPadding(dp(16),dp(8),dp(16),dp(12));
        footer.setBackgroundColor(BG);rule(root);
        readyHint=txt("請先連接手錶並選擇錶盤",12,MUTED,false);
        readyHint.setGravity(android.view.Gravity.CENTER);add(footer,readyHint,0);
        install=action("安裝至手錶",R.drawable.ic_send,true,()->{if(installing){if(link!=null)link.close();}else confirmInstall();});
        add(footer,install,7,-1,dp(54));
        root.addView(footer,new LinearLayout.LayoutParams(-1,-2));
        refreshInstall();
    }
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+0.5f);}
    private LinearLayout vertical(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);return l;}
    private android.graphics.drawable.GradientDrawable rounded(int color,int radius,int stroke){
        android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
        d.setColor(color);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;
    }
    private TextView txt(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setLineSpacing(dp(1),1.04f);return t;
    }
    private void add(LinearLayout parent,View view,int margin){add(parent,view,margin,-1,-2);}
    private void add(LinearLayout parent,View view,int margin,int width,int height){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(width,height);p.topMargin=dp(margin);parent.addView(view,p);
    }
    private LinearLayout card(LinearLayout parent){
        LinearLayout c=vertical();c.setPadding(dp(15),dp(15),dp(15),dp(15));c.setBackground(rounded(CARD,20,BORDER));
        add(parent,c,parent.getChildCount()==0?0:12);return c;
    }
    private void rule(LinearLayout parent){View v=new View(this);v.setBackgroundColor(BORDER);parent.addView(v,new LinearLayout.LayoutParams(-1,dp(1)));}
    private ImageView icon(int resource){ImageView i=new ImageView(this);i.setImageResource(resource);i.setScaleType(ImageView.ScaleType.FIT_CENTER);return i;}
    private Button action(String s,int image,boolean primary,Runnable onClick){
        Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setMinWidth(0);b.setMinimumWidth(0);
        b.setPadding(dp(8),dp(9),dp(8),dp(9));b.setGravity(android.view.Gravity.CENTER);
        b.setStateListAnimator(null);
        int fg=primary?0xff0B2626:TEXT;
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{
            new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff74828E,fg}));
        android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},rounded(0xff29343F,13,0));
        states.addState(new int[]{},rounded(primary?ACCENT:CHIP,13,primary?0:0xff3B4A58));
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2873E6D0),states,null));
        if(image!=0){
            android.graphics.drawable.Drawable glyph=getDrawable(image).mutate();
            glyph.setTintList(new android.content.res.ColorStateList(new int[][]{
                new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff70818C,primary?fg:ACCENT}));
            glyph.setBounds(0,0,dp(18),dp(18));b.setCompoundDrawablePadding(dp(5));b.setCompoundDrawablesRelative(glyph,null,null,null);
        }
        b.setOnClickListener(v->onClick.run());return b;
    }
    private void pair(LinearLayout row,Button a,Button b){
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams l=new LinearLayout.LayoutParams(0,-2,1);l.rightMargin=dp(4);
        LinearLayout.LayoutParams r=new LinearLayout.LayoutParams(0,-2,1);r.leftMargin=dp(4);
        row.addView(a,l);row.addView(b,r);
    }
    private void connectionState(String text,int color){
        connectionStatus.setText(text);connectionStatus.setTextColor(color);
        connectionStatus.setBackground(rounded(color==GREEN?0xff1C413E:CHIP,30,0));
    }
    private void updateProgress(int p){progress.setProgress(p);percent.setText(p+"%");}
    private void revealTransfer(){scroll.post(()->scroll.smoothScrollTo(0,transfer.getTop()));}
    private static final String[] FACE_NAMES={"直排冰藍","直排螢光綠","直排紫","直排粉紅"};
    private static final String[] FACE_ASSETS={"1-cyan","2-lime","3-violet","4-pink"};
    private void showGallery(){
        if(installing||reading)return;
        ScrollView galleryScroll=new ScrollView(this);
        LinearLayout gallery=vertical();gallery.setPadding(dp(14),dp(5),dp(14),dp(8));galleryScroll.addView(gallery);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle("選擇內建錶盤")
            .setView(galleryScroll).setNegativeButton("取消",null).create();
        for(int row=0;row<2;row++){
            LinearLayout entries=row();
            for(int col=0;col<2;col++){
                final int i=row*2+col;
                LinearLayout option=vertical();option.setGravity(android.view.Gravity.CENTER);option.setPadding(dp(7),dp(12),dp(7),dp(12));
                option.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x3373E6D0),rounded(INSET,16,BORDER),null));
                ImageView art=new ImageView(this);art.setScaleType(ImageView.ScaleType.FIT_CENTER);
                try(InputStream in=getAssets().open(FACE_ASSETS[i]+".png")){art.setImageBitmap(BitmapFactory.decodeStream(in));}
                catch(Exception ignored){art.setImageResource(R.drawable.placeholder_watch);}
                option.addView(art,new LinearLayout.LayoutParams(-1,dp(112)));
                TextView title=txt(FACE_NAMES[i],13,TEXT,true);title.setGravity(android.view.Gravity.CENTER);add(option,title,8);
                option.setContentDescription("選擇 "+FACE_NAMES[i]);option.setFocusable(true);option.setClickable(true);
                option.setOnClickListener(v->{dlg.dismiss();loadFile(null,FACE_ASSETS[i]+".rpk");});
                LinearLayout.LayoutParams op=new LinearLayout.LayoutParams(0,-2,1);
                if(col==0)op.rightMargin=dp(4);else op.leftMargin=dp(4);
                entries.addView(option,op);
            }
            add(gallery,entries,row==0?0:8);
        }
        dlg.show();
    }
    private void refreshInstall(){
        boolean connected=link!=null&&link.isReady();
        install.setText(installing?"停止傳輸":"安裝至手錶");
        android.graphics.drawable.Drawable footerGlyph=getDrawable(installing?R.drawable.ic_stop:R.drawable.ic_send).mutate();
        footerGlyph.setTintList(new android.content.res.ColorStateList(new int[][]{
            new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff70818C,0xff0B2626}));
        footerGlyph.setBounds(0,0,dp(18),dp(18));install.setCompoundDrawablesRelative(footerGlyph,null,null,null);
        install.setEnabled(installing?link!=null:!reading&&selected!=null&&connected);
        readyHint.setText(installing?"正在安裝，請保持手錶靠近手機":reading?"正在處理錶盤檔案…":selected==null&&!connected?"請先連接手錶並選擇錶盤":selected==null?"已連線 · 請選擇錶盤":!connected?"已選擇錶盤 · 請連接手錶":"已就緒 · 可安裝至手錶");
        exportRpk.setEnabled(!installing&&!reading&&selected!=null&&exportPending==null);
        project.setEnabled(!installing&&!reading);pick.setEnabled(!installing&&!reading);
        bundled.setEnabled(!installing&&!reading);
    }
    private void chooseFile(int request){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("*/*");
        try{startActivityForResult(i,request);}catch(RuntimeException e){fileStatus.setText("無法開啟檔案選擇器");}
    }
    private void saveRpk(){
        if(selected==null||installing||reading||exportPending!=null)return;
        exportPending=selected;refreshInstall();
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");i.putExtra(Intent.EXTRA_TITLE,pkg+"-"+versionCode+".rpk");
        try{startActivityForResult(i,EXPORT);}catch(RuntimeException e){exportPending=null;refreshInstall();Toast.makeText(this,"無法另存 RPK",Toast.LENGTH_SHORT).show();}
    }
    private void exportTo(Uri uri,RpkInspector rpk){
        new Thread(()->{
            String msg;
            try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                if(out==null)throw new java.io.IOException("output");
                out.write(rpk.copyBytes());msg="RPK 已另存";
            }catch(Exception e){msg="另存 RPK 失敗";}
            final String notice=msg;
            ui.post(()->{if(!isFinishing()){exportPending=null;refreshInstall();Toast.makeText(this,notice,Toast.LENGTH_LONG).show();}});
        },"watchpush-export").start();
    }
    private void checkBluetooth(){
        if(link!=null)return;
        if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},PERM);return;
        }showPaired();
    }
    @Override public void onRequestPermissionsResult(int req,String[] p,int[] grants){
        super.onRequestPermissionsResult(req,p,grants);
        if(req==PERM){if(grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)showPaired();else connectionDetail.setText("需要附近裝置權限才能連線。");}
    }
    private void showPaired(){
        if(link!=null)return;
        try{
            BluetoothManager manager=getSystemService(BluetoothManager.class);
            BluetoothAdapter a=manager==null?null:manager.getAdapter();
            if(a==null){connectionDetail.setText("手機不支援藍牙。");return;}
            if(!a.isEnabled()){connectionDetail.setText("請開啟藍牙。");startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));return;}
            List<BluetoothDevice> devices=new ArrayList<>(a.getBondedDevices());
            devices.sort(Comparator.comparing(d->{String n=d.getName();return n==null?"":n;}));
            if(devices.isEmpty()){connectionDetail.setText("沒有既有配對裝置。請保留原配對。");return;}
            String[] names=new String[devices.size()];
            for(int j=0;j<names.length;j++){BluetoothDevice d=devices.get(j);names[j]=(d.getName()==null?"未命名裝置":d.getName())+"\n"+d.getAddress();}
            new AlertDialog.Builder(this).setTitle("選擇自己的手錶").setItems(names,(dlg,w)->startConnection(devices.get(w),names[w]))
                .setNegativeButton("取消",null).show();
        }catch(SecurityException e){connectionDetail.setText("附近裝置權限不足。");}
    }
    private void startConnection(BluetoothDevice device,String deviceLabel){
        if(link!=null)return;
        final int g=++generation;
        connect.setEnabled(false);disconnect.setEnabled(true);refreshInstall();
        connectionState("連線中",ACCENT);
        connectionDetail.setText(deviceLabel+"\n正在建立安全藍牙通道。");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        link=new InstallLink(device,ui,new InstallLink.Listener(){
            @Override public void connected(){
                if(g!=generation||isFinishing())return;
                connectionState("● 已連線",GREEN);
                connectionDetail.setText(deviceLabel+"\n已建立 SPP 通道；尚未確認安裝授權。閒置 90 秒會斷線。");
                if(!installing)detail.setText("已連線，選擇錶盤後可安裝。");
                refreshInstall();
            }
            @Override public void progress(String s,int p){
                if(g!=generation||isFinishing())return;
                if(s.startsWith("藍牙已確認")){status.setText("傳輸中");detail.setText(s);}
                else{status.setText(s);detail.setText("依據手錶回覆確認傳輸與安裝。");}
                updateProgress(p);
            }
            @Override public void finished(boolean success,String s){
                if(g!=generation||isFinishing())return;
                boolean hadInstall=installing;installing=false;link=null;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                connectionState("未連線",MUTED);connectionDetail.setText(hadInstall?deviceLabel:s);
                if(hadInstall){status.setText(success?"手錶回報成功":"未確認安裝成功");status.setTextColor(success?GREEN:ERROR);if(success)updateProgress(100);detail.setText(s);}
                else detail.setText("需要先連接手錶。");
                connect.setEnabled(true);disconnect.setEnabled(false);disconnect.setText("中斷連線");pick.setEnabled(true);bundled.setEnabled(true);fast.setEnabled(true);refreshInstall();
            }
        });link.start();
    }
    private void confirmInstall(){
        if(selected==null||link==null||!link.isReady()){refreshInstall();return;}
        new AlertDialog.Builder(this).setTitle("安裝 "+name)
            .setMessage((fast.isChecked()?"高速批次傳輸。":"逐包確認相容模式。")+" 手錶確認完整接收後才發出安裝請求。同名套件可能被更新。")
            .setPositiveButton("開始安裝",(d,w)->startInstall()).setNegativeButton("取消",null).show();
    }
    private void startInstall(){
        if(selected==null||link==null||!link.isReady()){refreshInstall();return;}
        if(!link.install(selected,pkg,versionCode,fast.isChecked()?NativeRpkInstallSession.MAX_WINDOW:1)){refreshInstall();return;}
        installing=true;pick.setEnabled(false);bundled.setEnabled(false);fast.setEnabled(false);refreshInstall();
        status.setText("等待原生檔案通道");status.setTextColor(TEXT);updateProgress(0);revealTransfer();
        detail.setText("原生藍牙檔案傳輸；依據手錶回覆更新進度。");disconnect.setText("停止傳輸並斷線");
    }
    @Override public void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(req==PICK&&res==RESULT_OK&&data!=null&&data.getData()!=null)loadFile(data.getData(),null);
        if(req==PROJECT&&res==RESULT_OK&&data!=null&&data.getData()!=null)loadDesign(data.getData());
        if(req==EXPORT){
            RpkInspector r=exportPending;
            if(r!=null&&res==RESULT_OK&&data!=null&&data.getData()!=null)exportTo(data.getData(),r);
            else{exportPending=null;refreshInstall();}
        }
    }
    private void loadFile(Uri uri,String asset){load(uri,asset,false);}
    private void loadDesign(Uri uri){load(uri,null,true);}
    private void load(Uri uri,String asset,boolean design){
        if(installing||reading)return;
        final int g=++fileGeneration;selected=null;reading=true;refreshInstall();preview.setImageResource(R.drawable.placeholder_watch);
        fileTitle.setText(design?"正在打包…":"讀取錶盤…");fileTitle.setTextColor(TEXT);fileStatus.setText("正在檢查檔案完整性");
        new Thread(()->{
            try(InputStream in=asset!=null?getAssets().open(asset):getContentResolver().openInputStream(uri)){
                DesignPackager.Result result=design?DesignPackager.pack(in):null;
                RpkInspector r=design?result.rpk:RpkInspector.inspect(in);
                JSONObject m=new JSONObject(r.manifest);
                int v=m.optInt("versionCode",-1);
                if(v<=0)throw new java.io.IOException("版本號無效");
                String n=m.optString("name","").trim(),p=m.optString("package","");
                if(n.isEmpty()||n.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>255||!p.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")||p.length()>255)throw new java.io.IOException("RPK 名稱或套件無效");
                if(design){
                    if(!result.archivePackage.equals(p))throw new java.io.IOException("VRU 與 manifest 套件不符");
                    org.json.JSONArray device=m.optJSONArray("deviceTypeList");
                    boolean round=false;
                    if(device!=null)for(int i=0;i<device.length();i++)if("watch-round".equals(device.optString(i)))round=true;
                    JSONObject router=m.optJSONObject("router"),faces=router==null?null:router.optJSONObject("watchfaces");
                    if(!round||faces==null||faces.length()!=1)throw new java.io.IOException("設計檔不是單一圓形 BlueOS 錶盤");
                }
                Bitmap bmp=null;
                if(design&&result.preview!=null){
                    BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(result.preview,0,result.preview.length,options);
                    if(options.outWidth>0&&options.outHeight>0&&options.outWidth<=1024&&options.outHeight<=1024){
                        options.inJustDecodeBounds=false;bmp=BitmapFactory.decodeByteArray(result.preview,0,result.preview.length,options);
                    }
                }else if(asset!=null){
                    try(InputStream img=getAssets().open(asset.replace(".rpk",".png"))){bmp=BitmapFactory.decodeStream(img);}
                    catch(Exception ignored){}
                }
                final Bitmap art=bmp;
                ui.post(()->{
                    if(g!=fileGeneration||isFinishing())return;
                    reading=false;selected=r;versionCode=v;name=n;pkg=p;
                    fileTitle.setText(n);fileTitle.setTextColor(TEXT);
                    fileStatus.setText((design?"✓ RPK 打包完成\n":"")+String.format(Locale.ROOT,"%.1f KB · v%d",r.bytes/1024.0,v)+"\n"+p);
                    if(art!=null){preview.setImageBitmap(art);preview.setContentDescription(n+" 錶盤預覽");}else{preview.setContentDescription("此檔案沒有可用的預覽圖");}
                    status.setText("準備安裝");status.setTextColor(TEXT);updateProgress(0);detail.setText(design?"已完整保留原始 RPK 簽章與 SHA-256。":"錶盤已選擇。");
                    refreshInstall();
                });
            }catch(Exception e){
                final String message=e.getMessage();
                ui.post(()->{
                    if(g!=fileGeneration||isFinishing())return;reading=false;selected=null;
                    fileTitle.setText(design?"打包失敗":"無法讀取 RPK");fileTitle.setTextColor(ERROR);fileStatus.setText(message==null?"格式不符":message);
                    refreshInstall();
                });
            }
        },"watchpush-read-and-pack").start();
    }
    @Override protected void onDestroy(){fileGeneration++;generation++;if(link!=null)link.close();super.onDestroy();}
}
