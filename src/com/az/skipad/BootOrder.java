package com.az.skipad;

import android.content.SharedPreferences;

/**
 * BOOT_COMPLETED and the first service connection can arrive in either order.
 * A short-lived pre-broadcast binding is provisional. Never carry that exception
 * to a later boot, a user interaction, or a post-broadcast removal.
 * Called only under the KeepAlive lock. Times are elapsedRealtime, never wall time.
 */
final class BootOrder {
    private static final String BIND_ID="jj_preboot_binding", BIND_TIME="jj_preboot_at";
    private static final String LOSS_ID="jj_preboot_loss", CONTROL_ID="jj_user_controls";
    private static final long MAX_GAP=15000L;
    private BootOrder(){}

    static void connected(SharedPreferences p,SharedPreferences.Editor e,int id,long now,boolean allowed){
        if(id<0 || !allowed || p.getInt(CONTROL_ID,-1)==id)return;
        // Repeated callbacks must not extend the exception indefinitely.
        if(p.getInt(BIND_ID,-1)!=id)e.putInt(BIND_ID,id).putLong(BIND_TIME,now);
    }
    static boolean seen(SharedPreferences p,int id){
        return id>=0 && p.getInt(BIND_ID,-1)==id;
    }
    static boolean recent(SharedPreferences p,int id,long now){
        long at=p.getLong(BIND_TIME,-1);
        return seen(p,id) && p.getInt(CONTROL_ID,-1)!=id && at>=0 && now>=at && now-at<=MAX_GAP;
    }
    static boolean controlled(SharedPreferences p,int id){
        return id>=0 && p.getInt(CONTROL_ID,-1)==id;
    }
    static void control(SharedPreferences p,int id){
        if(id>=0 && p.getInt(CONTROL_ID,-1)!=id)
            p.edit().putInt(CONTROL_ID,id).remove(LOSS_ID).apply();
    }
    static void pending(SharedPreferences.Editor e,int id){
        e.putInt(LOSS_ID,id);
    }
    static boolean pending(SharedPreferences p,int id){
        return id>=0 && p.getInt(LOSS_ID,-1)==id;
    }
    static void clear(SharedPreferences.Editor e){
        e.remove(BIND_ID).remove(BIND_TIME).remove(LOSS_ID);
    }
}
