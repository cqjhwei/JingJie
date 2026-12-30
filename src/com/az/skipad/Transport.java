package com.az.skipad;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import java.io.File;
import rikka.shizuku.Shizuku;

final class Transport {
    static final String MANAGER="moe.shizuku.privileged.api";
    static int setting(Context c,String key){
        try{return Settings.Global.getInt(c.getContentResolver(),key,-1);}
        catch(RuntimeException e){return -1;}
    }
    static String wifi(Context c){
        try{
            WifiManager w=c.getApplicationContext().getSystemService(WifiManager.class);
            if(w!=null && !w.isWifiEnabled()) return "关";
            ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
            if(cm==null) return "未知";
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities cap=cm.getNetworkCapabilities(n);
                if(cap!=null && cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && !cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return "已连接";
            }
            return "未检测到连接";
        }catch(RuntimeException e){return "未知";}
    }
    static String shizuku(Context c){
        try{
            if(Shizuku.pingBinder()) return "已连接 · "+
                (Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED?"已授权":"未授权（可选）");
            c.getPackageManager().getApplicationInfo(MANAGER,0);
            return "未连接，可查看管理器";
        }catch(PackageManager.NameNotFoundException e){return "未安装或不可见";}
        catch(RuntimeException|LinkageError e){return "暂不可用";}
    }
    static String summary(Context c){
        int v=setting(c,"adb_wifi_enabled");
        File d=new File(c.getFilesDir(),"adb");
        String paired=!Prefs.isAdbPaired(c)?"无历史记录":
            new File(d,"key.pk8").length()>0 && new File(d,"cert.der").length()>0?"有本机记录":"记录不完整";
        return "Wi-Fi "+wifi(c)+" · 无线调试 "+(v==1?"开":v==0?"关":"系统未提供")
            +"\n净界配对 "+paired+" · ADB "+(AdbManager.connectedIfInitialized()?"已连接":"未连接")
            +"\nShizuku "+shizuku(c);
    }
    private Transport(){}
}
