package com.az.skipad;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** 用户可见、可停止的前台监测。 */
public class KeepAliveService extends Service {

    private static final String CHANNEL_ID = "jingjie_keepalive";
    private static final int NOTIFICATION_ID = 4701;
    static volatile boolean running;
    private static final String STOP="com.az.skipad.STOP_MONITOR";
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if(intent!=null && STOP.equals(intent.getAction())) Prefs.setKeepAliveForeground(this,false);
        if(!Prefs.isKeepAliveForeground(this)){stopSelf();return START_NOT_STICKY;}
        NotificationManager nm = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "净界保活",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("净界前台保活常驻通知，可在净界内关闭");
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
        Notification notification = build(this,status(this));
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Exception e) {
            Prefs.appendCleanupLog(this, "保活前台服务启动失败（"
                    + e.getClass().getSimpleName()
                    + "），请确认通知权限已允许后重试。");
            stopSelf();
            return START_NOT_STICKY;
        }
        running=true;
        ClockSeconds.registerObserver(getApplicationContext());
        KeepAlive.observe(this);
        return START_STICKY;
    }
    private static String status(Context c){
        Recovery.State state=KeepAlive.state(c);
        if(!Prefs.isEnabled(c))return "自动跳过已暂停";
        if(state.running())return "无障碍已绑定 · 自动跳过已开启";
        if(!state.readable)return "暂时无法读取无障碍状态";
        if(state.listed && state.master)return "无障碍已启用 · 等待系统绑定";
        return "无障碍未启用 · 点按查看状态";
    }
    private static Notification build(Context c,String status){
        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CHANNEL_ID)
                : new Notification.Builder(c);
        return builder
                .setContentTitle("净界 · 前台监测")
                .setContentText(status)
                .setOnlyAlertOnce(true)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentIntent(pending)
                .addAction(new Notification.Action.Builder(null,"停止监测",PendingIntent.getService(c,4702,
                        new Intent(c,KeepAliveService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)).build())
                .setOngoing(true)
                .build();
    }
    static void refresh(Context context){
        if(!running)return;
        final Context app=context.getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->{
            if(!running || !Prefs.isKeepAliveForeground(app))return;
            try {
                NotificationManager nm=app.getSystemService(NotificationManager.class);
                if(nm!=null)nm.notify(NOTIFICATION_ID,build(app,status(app)));
            } catch(RuntimeException e){
                Prefs.appendCleanupLog(app,"前台状态通知未更新 "+e.getClass().getSimpleName());
            }
        });
    }
    @Override public void onDestroy(){
        running=false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
