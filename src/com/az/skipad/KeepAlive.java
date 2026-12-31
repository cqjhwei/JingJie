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
    static final int JOB=6700;
    private static final String REASON="jj_boot_stop_reason", RESULT="jj_boot_result";
    private static volatile boolean waitingForBoot;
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
    private static boolean requested(Context c){
        return Prefs.isAutoRestoreAccessibility(c) && Prefs.isEnabled(c)
                && !Prefs.getServiceStarted(c).isEmpty();
    }
    static boolean eligible(Context c){
        return requested(c) && !Prefs.get(c).getBoolean(PAUSE,false);
    }
    static synchronized void noteLaunch(Context c){
        SharedPreferences p=Prefs.get(c);
        int id=boot(c);
        if(!p.contains(LAUNCH))p.edit().putInt(LAUNCH,id).apply();
        BootOrder.control(p,id);
    }
    // A settings visit before boot makes the origin of a removal ambiguous. Fail closed.
    static void settingsVisible(Context c){
        if(!waitingForBoot)return;
        synchronized(KeepAlive.class){
            if(waitingForBoot)BootOrder.control(Prefs.get(c),boot(c));
        }
    }
    static void afterUpdate(Context c){
        ClockSeconds.ensureRestored(c,"覆盖更新");
        if(requested(c)) observe(c);
        Prefs.appendCleanupLog(c,"覆盖更新 · "+state(c).detail());
    }
    static String history(Context c){
        SharedPreferences p=Prefs.get(c);
        String track=p.getString(HISTORY,"");
        int id=boot(c);
        if(id>=0 && p.getInt(BOOT,-2)!=id)
            return "尚未收到本次开机广播"+(track.isEmpty()?"":"\n\n上次开机记录\n"+track);
        return track.isEmpty()?"尚无检查记录":track;
    }
    static String diagnostic(Context c){
        SharedPreferences p=Prefs.get(c);
        int id=boot(c);
        boolean current=id>=0 && p.getInt(BOOT,-2)==id && SystemClock.elapsedRealtime()>=p.getLong(START,Long.MAX_VALUE);
        String record=id<0?"系统未提供开机编号，仅检查":current?p.getString("jj_boot_result","检查中"):
                p.getInt(LAUNCH,-2)==id?"设置完成后请重启并解锁":"未记录本次开机广播，请检查自启动";
        String last=p.getString(BOUND,Prefs.getServiceStarted(c));
        Recovery.State live=state(c);
        return "开机记录  "+record+"\n最近绑定  "+(last.isEmpty()?"暂无":last)
                +"\n重启恢复  "+(!Prefs.isAutoRestoreAccessibility(c)?"未启用":!Prefs.isEnabled(c)?"自动跳过已暂停":
                p.getBoolean(PAUSE,false)?"检测到关闭，请在系统中重新启用":!eligible(c)?"先手动启用一次":
                !live.granted?"缺少直写权限，仅检查":id<0?"开机编号不可用":
                live.running()?"已开启 · 服务已绑定":live.listed && live.master?"已开启 · 等待系统绑定":
                current && !p.getBoolean(OFF,true)?"正在检查":"已开启 · 当前未运行")
                +"\n"+ClockSeconds.diagnostic(c);
    }
    static void onBoot(Context c){
        final long start=SystemClock.elapsedRealtime();
        final int id=boot(c);
        SharedPreferences p=Prefs.get(c);
        synchronized(KeepAlive.class){
            if(id>=0 && p.getInt(BOOT,-2)==id)return;
            waitingForBoot=false;
            Recovery.State initial=state(c);
            boolean early=BootOrder.seen(p,id);
            boolean loss=early && initial.readable && (!initial.listed || !initial.master);
            boolean provisional=BootOrder.pending(p,id);
            boolean paused=p.getBoolean(PAUSE,false);
            // An old, explicit stop cannot be reclassified as a transient loss.
            boolean transientLoss=loss && (!paused || provisional) && requested(c)
                    && initial.granted && BootOrder.recent(p,id,start);
            if(initial.readable && (!initial.listed || !initial.master) && BootOrder.controlled(p,id))paused=true;
            else if(loss) paused=!transientLoss;
            else if(provisional && initial.running())paused=false;
            boolean allow=id>=0 && requested(c) && !paused;
            String trace=transientLoss?"广播前已绑定后断开，按已开启的重启恢复核验":
                    early?"开机广播前已收到服务绑定回调":"已收到开机广播";
            SharedPreferences.Editor update=p.edit().putInt(BOOT,id).putLong(START,start)
                    .putInt(STAGE,-1).putBoolean(PAUSE,paused).putBoolean(OFF,!allow)
                    .putBoolean(SEEN,initial.readable && initial.listed && initial.master)
                    .putString(HISTORY,now()+" "+trace).putString(RESULT,now()+" 已收到广播")
                    .remove(REASON);
            BootOrder.clear(update);
            if(!update.commit()){
                p.edit().putBoolean(OFF,true).apply();
                Prefs.appendCleanupLog(c,"开机状态保存失败，停止恢复");
                return;
            }
        }
        Prefs.setAdbConnectPort(c,0);
        Prefs.appendCleanupLog(c,"收到 BOOT_COMPLETED · "+state(c).detail());
        // Queue both checks even if the first one can only explain a paused state.
        if(requested(c) || Prefs.isClockSecondsEnabled(c)){
            for(int seconds:Recovery.DELAYS)schedule(c,start,id,seconds);
        }
        if(requested(c))observe(c);
        try { check(c,start,0,"开机"); }
        finally { ClockSeconds.ensureRestored(c,"开机"); }
    }
    private static void schedule(Context c,long start,int id,int seconds){
        long delay=seconds*1000L;
        worker().postDelayed(()->{
            if(id==boot(c))check(c,start,seconds,"本地复查");
        },delay);
        PersistableBundle extras=new PersistableBundle();
        extras.putLong("start",start);
        extras.putInt("boot",id);
        extras.putInt("seconds",seconds);
        try {
            JobInfo j=new JobInfo.Builder(JOB+seconds,new ComponentName(c,BootCheckJob.class))
                    .setExtras(extras).setMinimumLatency(delay).setOverrideDeadline(delay+12000).build();
            JobScheduler js=c.getSystemService(JobScheduler.class);
            if(js==null || js.schedule(j)!=JobScheduler.RESULT_SUCCESS)
                Prefs.appendCleanupLog(c,"系统未接收 "+seconds+" 秒复查任务");
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"复查调度失败 "+e.getClass().getSimpleName());}
    }
    static synchronized void checkJob(Context c,int id,long start,int phase){
        if(id>=0 && id==boot(c) && Prefs.get(c).getInt(BOOT,-2)==id)check(c,start,phase,"系统任务");
    }
    private static String whyIdle(Context c,SharedPreferences p,long start){
        if(!Prefs.isAutoRestoreAccessibility(c))return "未启用重启恢复";
        if(!Prefs.isEnabled(c))return "自动跳过已暂停";
        if(Prefs.getServiceStarted(c).isEmpty())return "尚未在系统中启用过净界";
        if(p.getBoolean(PAUSE,false))return "已检测到关闭，等待在系统中重新启用";
        if(boot(c)<0)return "缺少开机编号";
        if(!Recovery.inWindow(start,SystemClock.elapsedRealtime(),p.getInt(BOOT,-2),boot(c)))return "已过本次恢复时间";
        return p.getString(REASON,"本轮恢复已结束");
    }
    static synchronized void check(Context c,long start,int phase,String source){
        SharedPreferences p=Prefs.get(c);
        long elapsed=SystemClock.elapsedRealtime();
        if(start<0 || elapsed<start || p.getLong(START,-1)!=start || phase<=p.getInt(STAGE,-1)
                || (phase!=0 && phase!=30 && phase!=90)
                || (phase>0 && (elapsed-start<phase*1000L || p.getInt(BOOT,-2)!=boot(c)))) return;
        if(phase>0)ClockSeconds.ensureRestored(c,source+" +"+phase+"秒");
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
            if(r==Recovery.Result.OFF && !actual.running())label=whyIdle(c,p,start);
            if(!initial.listed && actual.listed && actual.master &&
                    (r==Recovery.Result.PENDING || r==Recovery.Result.ACTIVE))
                label=actual.running()?"已恢复并绑定":"已恢复名单和总开关，等待系统绑定";
            String msg=now()+" "+source+" +"+(elapsed-start)/1000+" 秒  "+label;
            String track=p.getString(HISTORY,"");
            SharedPreferences.Editor record=p.edit();
            if(terminal && r!=Recovery.Result.OFF)record.putString(REASON,label);
            record.putInt(STAGE,phase).putString(RESULT,msg)
                    .putString(HISTORY,track+(track.isEmpty()?"":"\n")+msg+"\n"+actual.detail())
                    .putBoolean(SEEN,(actual.readable && actual.listed && actual.master)||p.getBoolean(SEEN,false))
                    .putBoolean(OFF,terminal || p.getBoolean(OFF,true)).commit();
            KeepAliveService.refresh(c);
            Prefs.setLastHealResult(c,msg);
            Prefs.appendCleanupLog(c,msg+" · "+actual.detail());
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"复查异常 "+e.getClass().getSimpleName());}
    }
    static synchronized void onConnected(Context context){
        Context app=context.getApplicationContext();
        Prefs.markAccessibilitySeenEnabled(app);
        SharedPreferences p=Prefs.get(app);
        int id=boot(app);
        Recovery.State actual=state(app);
        boolean pre=id>=0 && p.getInt(BOOT,-2)!=id;
        waitingForBoot=pre;
        SharedPreferences.Editor e=p.edit().putString(BOUND,now());
        if(pre){
            BootOrder.connected(p,e,id,SystemClock.elapsedRealtime(),eligible(app) && actual.granted);
        }else if(actual.running()){
            e.putBoolean(SEEN,true).putBoolean(OFF,true);
        }
        // Never reset an old pause on a stale callback with a missing component.
        if(actual.running())e.putBoolean(PAUSE,false);
        e.apply();
        observe(app);
        KeepAliveService.refresh(app);
        worker().post(()->{
            Prefs.appendCleanupLog(app,"onServiceConnected · "+actual.detail());
            ClockSeconds.ensureRestored(app,"无障碍绑定后");
        });
    }
    static void onUnbound(Context context){
        Context app=context.getApplicationContext();
        worker().post(()->{removed(app);KeepAliveService.refresh(app);Prefs.appendCleanupLog(app,"解除绑定 · "+state(app).detail());});
    }
    private static synchronized void removed(Context c){
        SharedPreferences p=Prefs.get(c);
        Recovery.State s=state(c);
        if(!s.readable || (s.listed && s.master) || p.getBoolean(PAUSE,false))return;
        int id=boot(c);
        boolean before=id>=0 && p.getInt(BOOT,-2)!=id;
        boolean early=before && BootOrder.recent(p,id,SystemClock.elapsedRealtime()) && requested(c);
        // While the list is being merged a master change may still be pending.
        // Never inherit the previous session's SEEN/OFF bits as evidence on a new boot.
        if(before && !BootOrder.seen(p,id) && !BootOrder.controlled(p,id))return;
        if(!before && !p.getBoolean(SEEN,false) && !p.getBoolean(OFF,true))return;
        SharedPreferences.Editor e=p.edit().putBoolean(PAUSE,true).putBoolean(OFF,true);
        if(early)BootOrder.pending(e,id);
        e.commit();
        Prefs.appendCleanupLog(c,early?"首次绑定在开机广播前断开，等本次开机核验":
                "已检测到无障碍关闭，暂停恢复，等待用户重新启用。");
    }
    static synchronized void observe(Context ctx){
        if(watching)return;
        Context c=ctx.getApplicationContext();
        try{
            ContentObserver observer=new ContentObserver(worker()){
                @Override public void onChange(boolean self){removed(c);KeepAliveService.refresh(c);}
            };
            c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(LIST),false,observer);
            c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(MASTER),false,observer);
            watching=true;
        }catch(RuntimeException e){Prefs.appendCleanupLog(c,"无法监听名单变化");}
    }
    static synchronized void cancelRecovery(Context c){
        SharedPreferences p=Prefs.get(c);
        BootOrder.control(p,boot(c));
        p.edit().putBoolean(OFF,true).putString(REASON,"已停止重启恢复").apply();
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
