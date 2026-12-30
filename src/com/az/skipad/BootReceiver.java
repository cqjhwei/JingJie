package com.az.skipad;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.UserManager;

/** BOOT_COMPLETED follows first unlock. The receiver never sleeps or waits for ADB. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent==null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        Context app=context.getApplicationContext();
        UserManager users=app.getSystemService(UserManager.class);
        if(users==null || !users.isUserUnlocked()) return;
        PendingResult pending=goAsync();
        new Thread(()->{
            try { KeepAlive.onBoot(app); }
            catch(RuntimeException e) { Prefs.appendCleanupLog(app,"开机检查异常 "+e.getClass().getSimpleName()); }
            finally { if(pending!=null) pending.finish(); }
        },"jingjie-boot").start();
    }
}
