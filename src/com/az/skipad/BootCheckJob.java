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
                if(jobs.get(id)==job) KeepAlive.check(app,job.getExtras().getLong("start",-1),
                        job.getExtras().getInt("seconds",-1),"系统任务");
            } finally {
                main.post(()->{ if(jobs.remove(id,job)) jobFinished(job,false); });
            }
        },"jingjie-job").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters job) {
        jobs.remove(job.getJobId(),job);
        return false;
    }
}
