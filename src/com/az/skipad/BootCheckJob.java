package com.az.skipad;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ConcurrentHashMap;

public final class BootCheckJob extends JobService {
    private final ConcurrentHashMap<Integer,JobParameters> jobs=new ConcurrentHashMap<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    @Override public boolean onStartJob(JobParameters job) {
        int id=job.getJobId();
        Context app=getApplicationContext();
        jobs.put(id,job);
        new Thread(()->{
            try {
                if(jobs.get(id)==job) dispatch(app,id,job.getExtras());
            } finally {
                main.post(()->{ if(jobs.remove(id,job)) jobFinished(job,false); });
            }
        },"jingjie-job").start();
        return true;
    }
    static void dispatch(Context app,int id,android.os.PersistableBundle extras){
        if(id==ClockSeconds.JOB){
            ClockSeconds.ensureRestored(app,"周期复查");
            return;
        }
        if(extras==null)return;
        int seconds=extras.getInt("seconds",-1);
        if(id!=KeepAlive.JOB+seconds || (seconds!=30 && seconds!=90))return;
        KeepAlive.checkJob(app,extras.getInt("boot",-1),extras.getLong("start",-1),seconds);
    }
    @Override public boolean onStopJob(JobParameters job) {
        jobs.remove(job.getJobId(),job);
        return false;
    }
}
