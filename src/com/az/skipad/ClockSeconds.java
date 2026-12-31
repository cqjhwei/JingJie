package com.az.skipad;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.os.SystemClock;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;

/** 按用户选择恢复时钟秒数，权限以系统两处读回为准。 */
final class ClockSeconds {

    static final String SETTING = "clock_seconds";

    static final int JOB=6801;
    private static final long PERIOD_MS=15*60*1000L;
    private static final long MIN_HEAL_INTERVAL_MS=5000;
    private static Watch watch;

    private ClockSeconds() {
    }

    /** 是否已拿到 WRITE_SECURE_SETTINGS（单独授权）。 */
    static boolean hasDirectWritePermission(Context ctx) {
        try {
            return ctx.checkSelfPermission(
                    "android.permission.WRITE_SECURE_SETTINGS")
                    == PackageManager.PERMISSION_GRANTED
                    && ctx.getPackageManager().checkPermission("android.permission.WRITE_SECURE_SETTINGS",ctx.getPackageName())==PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** 系统当前 clock_seconds；读不到返回 -1。 */
    static int currentValue(Context ctx) {
        try {
            return Settings.Secure.getInt(
                    ctx.getContentResolver(), SETTING, 0);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * 直写 clock_seconds 并读回验证。成功（读回一致）返回 true。
     * 无权限/写入抛错/读回不一致返回 false，调用方决定退回 shell。
     */
    static boolean writeDirect(Context ctx, boolean enabled) {
        if (!hasDirectWritePermission(ctx)) return false;
        int value = enabled ? 1 : 0;
        try {
            boolean put = Settings.Secure.putInt(
                    ctx.getContentResolver(), SETTING, value);
            return put && currentValue(ctx) == value;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 观察者按开关注册，每次执行时重新核实意愿。短时间反复掉秒时保留一次尾部复查，
     * 避免把最后一次重置吞掉。与无障碍绑定、无线调试和净界主开关相互独立。
     */
    private static final class Watch implements Runnable {
        final Context app;
        final HandlerThread thread=new HandlerThread("jingjie-clock");
        final Handler handler;
        final ContentObserver observer;
        long nextAllowed;
        boolean pending;
        Watch(Context app){
            this.app=app;
            thread.start();
            handler=new Handler(thread.getLooper());
            observer=new ContentObserver(handler){
                @Override public void onChange(boolean self){
                    synchronized(ClockSeconds.class){
                        if(watch!=Watch.this || pending || !Prefs.isClockSecondsEnabled(app) || currentValue(app)==1)return;
                        pending=true;
                        handler.postDelayed(Watch.this,Math.max(100L,nextAllowed-SystemClock.elapsedRealtime()));
                    }
                }
            };
        }
        @Override public void run(){
            synchronized(ClockSeconds.class){
                pending=false;
                if(watch!=this || !Prefs.isClockSecondsEnabled(app) || currentValue(app)==1)return;
                nextAllowed=SystemClock.elapsedRealtime()+MIN_HEAL_INTERVAL_MS;
                restore(app,"系统值变化");
            }
        }
        void close(){
            handler.removeCallbacksAndMessages(null);
            try{app.getContentResolver().unregisterContentObserver(observer);}catch(RuntimeException ignored){}
            thread.quitSafely();
        }
    }
    static synchronized void registerObserver(Context context) {
        Context app=context.getApplicationContext();
        if(!Prefs.isClockSecondsEnabled(app)){stop(app);return;}
        if(watch!=null && watch.app!=app){watch.close();watch=null;}
        if(watch==null){
            Watch w=new Watch(app);
            try{
                app.getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(SETTING),false,w.observer);
                watch=w;
            }catch(RuntimeException ex){
                w.close();
                Prefs.appendCleanupLog(app,"秒数监听注册失败，将按系统任务复查");
            }
        }
        try{
            JobScheduler jobs=app.getSystemService(JobScheduler.class);
            // 同一 ID 已在排队时不要重排，避免频繁打开界面推迟任务。
            if(jobs!=null && jobs.getPendingJob(JOB)!=null)return;
            JobInfo task=new JobInfo.Builder(JOB,new ComponentName(app,BootCheckJob.class))
                    .setPeriodic(PERIOD_MS).setPersisted(true).build();
            if(jobs==null || jobs.schedule(task)!=JobScheduler.RESULT_SUCCESS)
                Prefs.appendCleanupLog(app,"系统未接收秒数周期复查");
        }catch(RuntimeException ex){Prefs.appendCleanupLog(app,"秒数周期复查注册失败");}
    }
    private static void stop(Context c){
        if(watch!=null){watch.close();watch=null;}
        try{
            JobScheduler jobs=c.getSystemService(JobScheduler.class);
            if(jobs!=null && jobs.getPendingJob(JOB)!=null)jobs.cancel(JOB);
        }catch(RuntimeException ignored){}
    }
    private static void restore(Context c,String source){
        if(!Prefs.isClockSecondsEnabled(c) || currentValue(c)==1)return;
        boolean ok=writeDirect(c,true);
        String status=ok?"已恢复并读回 1":hasDirectWritePermission(c)?"系统未确认写入":"缺少直写权限";
        String key="clock_recovery_result";
        String result=source+" · "+status;
        if(!result.equals(Prefs.get(c).getString(key,null))){
            Prefs.get(c).edit().putString(key,result).apply();
            Prefs.appendCleanupLog(c,"状态栏秒数 · "+result);
        }
    }
    static synchronized void ensureRestored(Context c,String source){
        try{
            registerObserver(c);
            restore(c,source);
        }catch(RuntimeException ex){Prefs.appendCleanupLog(c,"秒数复查失败 · "+source);}
    }
    // 关掉托管优先于写系统值。即使权限已被收回，也不留自动写回 1 的任务。
    static synchronized boolean userToggle(Context c,boolean enabled){
        if(!enabled){
            Prefs.setClockSecondsEnabled(c,false);
            stop(c);
        }
        boolean done=currentValue(c)==(enabled?1:0) || writeDirect(c,enabled);
        if(done && enabled) confirmEnabled(c);
        return done;
    }
    static synchronized void confirmEnabled(Context c){
        Prefs.setClockSecondsEnabled(c,true);
        ensureRestored(c,"开启后");
    }
    static String diagnostic(Context c){
        int value=currentValue(c);
        String actual=value==1?"开":value==0?"关":"未知";
        String state="状态栏秒数  系统值"+actual;
        if(!Prefs.isClockSecondsEnabled(c))return state+" · 自动恢复关";
        if(!hasDirectWritePermission(c))return state+" · 待授予直写权限";
        boolean pending=false;
        try{
            JobScheduler jobs=c.getSystemService(JobScheduler.class);
            pending=jobs!=null && jobs.getPendingJob(JOB)!=null;
        }catch(RuntimeException ignored){}
        return state+" · 自动恢复开 · "+(pending?"已安排周期复查":"周期复查未登记");
    }
}
