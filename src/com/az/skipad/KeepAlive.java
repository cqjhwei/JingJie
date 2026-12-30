package com.az.skipad;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Short post-boot recovery window. No privilege requests, no ADB, no periodic re-enabling. */
final class KeepAlive {
    private static final String START="jj_boot_start", BOOT="jj_boot_count", STAGE="jj_boot_stage";
    private static final String OFF="jj_boot_closed", PAUSE="jj_recovery_paused", HISTORY="jj_boot_timeline";
    private static final String SEEN="jj_boot_observed", BOUND="jj_last_bound", LAUNCH="jj_install_boot";
    private static final String LIST=Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    private static final String MASTER=Settings.Secure.ACCESSIBILITY_ENABLED;
    private static final int JOB=6700;
    private static Handler handler;
    private static boolean watching;
    private static synchronized Handler worker(){
        if(handler==null){
            HandlerThread t=new HandlerThread("jingjie-observe");
            t.start();
            handler=new Handler(t.getLooper());
        }
        return handler;
    }
    private static String now(){return new SimpleDateFormat("MM-dd HH:mm:ss",Locale.CHINA).format(new Date());}
    private static int boot(Context c){
        try {return Settings.Global.getInt(c.getContentResolver(),Settings.Global.BOOT_COUNT,-1);}
        catch(RuntimeException e){return -1;}
    }
    static Recovery.State state(Context c){
        boolean grant=ClockSeconds.hasDirectWritePermission(c);
        try {
            String list=Settings.Secure.getString(c.getContentResolver(),LIST);
            int master=Settings.Secure.getInt(c.getContentResolver(),MASTER,-1);
            return new Recovery.State(list,master==1,SkipAdService.instance!=null,grant,
                    master==0 || (master==1 && list!=null));
        } catch(RuntimeException e){
            return new Recovery.State(null,false,SkipAdService.instance!=null,grant,false);
        }
    }
    static boolean eligible(Context c){
        return Prefs.isAutoRestoreAccessibility(c) && Prefs.isEnabled(c)
                && !Prefs.getServiceStarted(c).isEmpty() && !Prefs.get(c).getBoolean(PAUSE,false);
    }
    static void noteLaunch(Context c){
        SharedPreferences p=Prefs.get(c);
        if(!p.contains(LAUNCH))p.edit().putInt(LAUNCH,boot(c)).apply();
    }
    static String history(Context c){
        String track=Prefs.get(c).getString(HISTORY,"");
        return track.isEmpty()?"尚无检查记录":track;
    }
    static String diagnostic(Context c){
        SharedPreferences p=Prefs.get(c);
        int id=boot(c);
        boolean current=id>=0 && p.getInt(BOOT,-2)==id && SystemClock.elapsedRealtime()>=p.getLong(START,Long.MAX_VALUE);
        String record=id<0?"系统未提供开机编号，仅检查":current?p.getString("jj_boot_result","检查中"):
                p.getInt(LAUNCH,-2)==id?"设置完成后请重启并解锁":"未记录本次开机广播，请检查自启动";
        String last=p.getString(BOUND,Prefs.getServiceStarted(c));
        return "开机记录  "+record+"\n最近绑定  "+(last.isEmpty()?"暂无":last)
                +"\n重启恢复  "+(!Prefs.isAutoRestoreAccessibility(c)?"未启用":!Prefs.isEnabled(c)?"自动跳过已暂停":
                p.getBoolean(PAUSE,false)?"检测到关闭，请在系统中重新启用":!eligible(c)?"先手动启用一次":
                !ClockSeconds.hasDirectWritePermission(c)?"缺少直写权限，仅检查":id<0?"仅检查":"就绪");
    }
    static void onBoot(Context c){
        SharedPreferences p=Prefs.get(c);
        int id=boot(c);
        long start=SystemClock.elapsedRealtime();
        synchronized(KeepAlive.class){
            if(id>=0 && p.getInt(BOOT,-2)==id) return;
            if(!p.edit().putInt(BOOT,id).putLong(START,start).putInt(STAGE,-1)
                    .putBoolean(OFF,!eligible(c)||id<0).putBoolean(SEEN,false)
                    .remove(HISTORY).putString("jj_boot_result",now()+" 已收到广播").commit()) return;
        }
        Prefs.setAdbConnectPort(c,0);
        Prefs.appendCleanupLog(c,"收到 BOOT_COMPLETED · "+state(c).detail());
        if(eligible(c) || Prefs.isClockSecondsEnabled(c)) {
            for(int seconds:Recovery.DELAYS) schedule(c,start,seconds);
        }
        if(Prefs.isKeepAliveForeground(c)) syncForegroundService(c);
        if(eligible(c)) observe(c);
        check(c,start,0,"开机");
    }
    private static void schedule(Context c,long start,int seconds){
        long delay=seconds*1000L;
        worker().postDelayed(()->check(c,start,seconds,"本地复查"),delay);
        PersistableBundle extras=new PersistableBundle();
        extras.putLong("start",start);
        extras.putInt("seconds",seconds);
        try {
            JobInfo j=new JobInfo.Builder(JOB+seconds,new ComponentName(c,BootCheckJob.class))
                    .setExtras(extras).setMinimumLatency(delay).setOverrideDeadline(delay+12000).build();
            JobScheduler js=c.getSystemService(JobScheduler.class);
            if(js==null || js.schedule(j)!=JobScheduler.RESULT_SUCCESS)
                Prefs.appendCleanupLog(c,"系统未接收 "+seconds+" 秒复查任务");
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"复查调度失败 "+e.getClass().getSimpleName());}
    }
    static synchronized void check(Context c,long start,int phase,String source){
        SharedPreferences p=Prefs.get(c);
        long elapsed=SystemClock.elapsedRealtime();
        if(start<0 || elapsed<start || p.getLong(START,-1)!=start || phase<=p.getInt(STAGE,-1)
                || (phase!=0 && phase!=30 && phase!=90)
                || (phase>0 && (elapsed-start<phase*1000L || p.getInt(BOOT,-2)!=boot(c)))) return;
        try {
            Recovery.State initial=state(c);
            if(p.getBoolean(SEEN,false) && initial.readable && (!initial.listed || !initial.master))
                p.edit().putBoolean(PAUSE,true).putBoolean(OFF,true).commit();
            Recovery.Result r=Recovery.reconcile(new Recovery.Store(){
                public Recovery.State read(){return state(c);}
                public boolean permitted(){
                    return eligible(c) && !p.getBoolean(OFF,true)
                        && Recovery.inWindow(start,SystemClock.elapsedRealtime(),p.getInt(BOOT,-2),boot(c));
                }
                public boolean writeList(String joined){return Settings.Secure.putString(c.getContentResolver(),LIST,joined);}
                public boolean enableMaster(){return Settings.Secure.putInt(c.getContentResolver(),MASTER,1);}
            });
            Recovery.State actual=state(c);
            boolean terminal=phase==90 || actual.running() || (r!=Recovery.Result.UNREADABLE &&
                    r!=Recovery.Result.DENIED && r!=Recovery.Result.PENDING);
            String label=actual.running()?"运行中":r==Recovery.Result.ACTIVE?"绑定状态发生变化":
                    phase==90 && actual.readable && actual.listed && actual.master?"仍未绑定，请检查后台限制":r.text;
            String msg=now()+" "+source+" +"+(elapsed-start)/1000+" 秒  "+label;
            String track=p.getString(HISTORY,"");
            p.edit().putInt(STAGE,phase).putString("jj_boot_result",msg)
                    .putString(HISTORY,track+(track.isEmpty()?"":"\n")+msg+"\n"+actual.detail())
                    .putBoolean(SEEN,(actual.readable && actual.listed && actual.master)||p.getBoolean(SEEN,false))
                    .putBoolean(OFF,terminal || p.getBoolean(OFF,true)).commit();
            Prefs.setLastHealResult(c,msg);
            Prefs.appendCleanupLog(c,msg+" · "+actual.detail());
            ClockSeconds.ensureRestored(c,source);
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"复查异常 "+e.getClass().getSimpleName());}
    }
    static void onConnected(Context context){
        Context app=context.getApplicationContext();
        Prefs.markAccessibilitySeenEnabled(app);
        Prefs.get(app).edit().putBoolean(PAUSE,false).putBoolean(OFF,true).putString(BOUND,now()).apply();
        observe(app);
        worker().post(()->{
            Prefs.appendCleanupLog(app,"onServiceConnected · "+state(app).detail());
            ClockSeconds.registerObserver(app);
            ClockSeconds.ensureRestored(app,"无障碍绑定后");
        });
    }
    static void onUnbound(Context context){
        Context app=context.getApplicationContext();
        worker().post(()->{removed(app);Prefs.appendCleanupLog(app,"解除绑定 · "+state(app).detail());});
    }
    private static void removed(Context c){
        SharedPreferences p=Prefs.get(c);
        Recovery.State s=state(c);
        if(s.readable && !s.listed && !p.getBoolean(PAUSE,false)
                && (p.getBoolean(SEEN,false)||p.getBoolean(OFF,true))){
            p.edit().putBoolean(PAUSE,true).putBoolean(OFF,true).commit();
            Prefs.appendCleanupLog(c,"系统名单已移除净界。暂停重启恢复，等待用户重新启用。");
        }
    }
    static synchronized void observe(Context ctx){
        if(watching)return;
        Context c=ctx.getApplicationContext();
        try{
            ContentObserver observer=new ContentObserver(worker()){
                @Override public void onChange(boolean self){removed(c);}
            };
            c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(LIST),false,observer);
            watching=true;
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"无法监听名单变化");}
    }
    static void cancelRecovery(Context c){
        Prefs.get(c).edit().putBoolean(OFF,true).apply();
        if(Prefs.isClockSecondsEnabled(c)) return;
        try{
            JobScheduler js=c.getSystemService(JobScheduler.class);
            if(js!=null) for(int t:Recovery.DELAYS) js.cancel(JOB+t);
        }catch(RuntimeException ignored){}
    }
    static boolean isBatteryUnrestricted(Context c){
        try{
            PowerManager pm=c.getSystemService(PowerManager.class);
            return pm!=null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        }catch(RuntimeException ex){return false;}
    }
    static void syncForegroundService(Context c){
        try{
            Intent i=new Intent(c,KeepAliveService.class);
            if(Prefs.isKeepAliveForeground(c)) c.startForegroundService(i);else c.stopService(i);
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"前台服务启停失败 "+e.getClass().getSimpleName());}
    }
    private KeepAlive(){}
}
