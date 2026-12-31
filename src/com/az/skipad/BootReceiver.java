package com.az.skipad;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.UserManager;

/** BOOT_COMPLETED follows first unlock. The receiver never sleeps or waits for ADB. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if(intent==null)return;
        final boolean upgrade=Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction());
        if(!upgrade && !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()))return;
        Context app=context.getApplicationContext();
        UserManager users=app.getSystemService(UserManager.class);
        if(users==null || !users.isUserUnlocked()) return;
        // Start the opt-in, visible monitor while the broadcast is being delivered.
        // A failure here must not cancel the independent accessibility or clock checks.
        if(Prefs.isKeepAliveForeground(app)) KeepAlive.syncForegroundService(app);
        PendingResult pending=goAsync();
        new Thread(()->{
            try {
                if(upgrade) KeepAlive.afterUpdate(app);
                else KeepAlive.onBoot(app);
            }
            catch(RuntimeException e) { Prefs.appendCleanupLog(app,"开机检查异常 "+e.getClass().getSimpleName()); }
            finally { if(pending!=null) pending.finish(); }
        },"jingjie-boot").start();
    }
}
