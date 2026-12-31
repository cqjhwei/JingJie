package com.az.skipad;

import android.app.Application;
import android.app.job.JobScheduler;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.provider.Settings;
import java.time.Duration;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

/** Event ordering observed on ColorOS. No activity is started in these tests. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,37},manifest=Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class BootOrderingTest {
    static final String WSS="android.permission.WRITE_SECURE_SETTINGS";
    static final String LIST="enabled_accessibility_services", MASTER="accessibility_enabled";
    static final String OTHER="org.reader/.Reader";
    Application app;
    ContentResolver cr;
    SkipAdService svc;
    @Before public void prepare(){
        String sdk=System.getProperty("jj.testSdk");
        if(sdk!=null)assertEquals(Integer.parseInt(sdk),android.os.Build.VERSION.SDK_INT);
        app=RuntimeEnvironment.getApplication();
        cr=app.getContentResolver();
        Prefs.get(app).edit().clear().putBoolean("enabled",true)
            .putBoolean("auto_restore_accessibility",true).putString("service_started","previous")
            .putBoolean("adb_paired",true).putInt("skip_count",172)
            .putInt("jj_boot_count",72).putInt("jj_install_boot",72)
            .putBoolean("jj_boot_closed",true).putBoolean("jj_boot_observed",true).commit();
        Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,73);
        Settings.Global.putInt(cr,"adb_wifi_enabled",0);
        Shadows.shadowOf(app.getSystemService(android.os.UserManager.class)).setUserUnlocked(true);
        Shadows.shadowOf(app).grantPermissions(WSS);
        PackageInfo info=Shadows.shadowOf(app.getPackageManager()).getInternalMutablePackageInfo(app.getPackageName());
        info.requestedPermissions=new String[]{WSS};
        info.requestedPermissionsFlags=new int[]{PackageInfo.REQUESTED_PERMISSION_GRANTED};
        SkipAdService.instance=null;
        set(true);
    }
    void set(boolean enabled){
        Settings.Secure.putString(cr,LIST,enabled?Recovery.SHORT:"");
        Settings.Secure.putInt(cr,MASTER,enabled?1:0);
    }
    void connect(){
        svc=Robolectric.buildService(SkipAdService.class).create().get();
        svc.onServiceConnected();
        drain();
        assertTrue(KeepAlive.state(app).running());
    }
    void drain(){
        Handler h=ReflectionHelpers.getStaticField(KeepAlive.class,"handler");
        if(h!=null)Shadows.shadowOf(h.getLooper()).idle();
    }
    void drop(){
        set(false);
        svc.onUnbind(new Intent());
        cr.notifyChange(Settings.Secure.getUriFor(LIST),null);
        drain();
        assertFalse(KeepAlive.state(app).running());
    }
    long start(){return Prefs.get(app).getLong("jj_boot_start",-1);}
    void advance(int seconds){ ShadowSystemClock.advanceBy(Duration.ofSeconds(seconds)); }
    void stage(int phase){ KeepAlive.check(app,start(),phase,"复查"); }
    void assertOff(){
        assertFalse(KeepAlive.state(app).listed);
        assertFalse(KeepAlive.state(app).master);
    }
    @Test public void beforeBroadcastFourSecondsThenRebind(){
        Prefs.setClockSecondsEnabled(app,true);
        connect(); advance(3); drop(); advance(1);
        KeepAlive.onBoot(app);
        boolean first=KeepAlive.state(app).listed && KeepAlive.state(app).master;
        if(first){
            assertFalse("only onServiceConnected may confirm binding",KeepAlive.state(app).running());
            connect();
        }
        advance(30); stage(30); advance(60); stage(90);
        assertTrue(KeepAlive.history(app),first && KeepAlive.state(app).running());
        assertEquals(1,ClockSeconds.currentValue(app));
        assertEquals(0,Settings.Global.getInt(cr,"adb_wifi_enabled",-1));
        assertTrue(Prefs.isAdbPaired(app));
        assertEquals(172,Prefs.getSkipCount(app));
    }
    @Test public void beforeBroadcastClockDisabled(){
        connect();advance(4);drop();
        KeepAlive.onBoot(app);
        assertTrue(KeepAlive.history(app),KeepAlive.state(app).listed);
        assertNotNull(app.getSystemService(JobScheduler.class).getPendingJob(6730));
        assertNotNull(app.getSystemService(JobScheduler.class).getPendingJob(6790));
        assertEquals(0,ClockSeconds.currentValue(app));
    }
    @Test public void userOptOutBeforeBroadcast(){
        connect();advance(2);
        Prefs.setAutoRestoreAccessibility(app,false);KeepAlive.cancelRecovery(app);
        drop();advance(2); KeepAlive.onBoot(app);assertOff();
        advance(30);stage(30);assertOff();
    }
    @Test public void afterConfirmedRunningDoNotUndoUserChoice(){
        connect(); KeepAlive.onBoot(app); advance(4); drop();
        advance(26);stage(30); advance(60);stage(90);
        assertOff(); assertFalse(KeepAlive.eligible(app));
        Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,74);
        KeepAlive.onBoot(app);assertOff();
    }
    @Test public void earlierPauseNeverSilentlyCleared(){
        Prefs.get(app).edit().putBoolean("jj_recovery_paused",true).commit();
        set(false);KeepAlive.onBoot(app);assertOff();
    }
    @Test public void noBroadcastDoesNotAuthorizeAnyWrite(){
        connect();advance(3);drop(); advance(180);drain();assertOff();
        KeepAlive.onBoot(app);assertOff();
    }
    @Test public void foregroundRecreatedByBootWithoutLaunchingApp()throws Exception{
        Prefs.setKeepAliveForeground(app,true);
        connect(); advance(4); drop();
        new BootReceiver().onReceive(app,new Intent(Intent.ACTION_BOOT_COMPLETED));
        Intent called=Shadows.shadowOf(app).getNextStartedService();
        assertNotNull(called);
        assertEquals(KeepAliveService.class.getName(),called.getComponent().getClassName());
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
        for(int i=0;i<200 && Prefs.get(app).getInt("jj_boot_stage",-1)<0;i++)Thread.sleep(10);
        assertTrue(KeepAlive.history(app),KeepAlive.state(app).listed);
        assertTrue(KeepAlive.state(app).master);
        assertFalse(KeepAlive.state(app).bound);
        assertTrue(KeepAlive.history(app).contains("等待系统绑定"));
        assertEquals(0,Settings.Global.getInt(cr,"adb_wifi_enabled",-1));
    }
    @Test public void upgradeRestartsOptedInMonitorWithoutChangingAccessibility()throws Exception{
        Prefs.setKeepAliveForeground(app,true);set(false);
        new BootReceiver().onReceive(app,new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));
        Intent called=Shadows.shadowOf(app).getNextStartedService();
        assertNotNull(called);
        assertEquals(KeepAliveService.class.getName(),called.getComponent().getClassName());
        for(int i=0;i<200 && !Prefs.getCleanupLog(app).contains("覆盖更新");i++)Thread.sleep(10);
        assertTrue(Prefs.getCleanupLog(app).contains("覆盖更新"));
        assertOff();assertEquals(-1,start());
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
    }
    @Test public void monitorWithoutOptInStaysOff()throws Exception{
        Prefs.setKeepAliveForeground(app,false);
        new BootReceiver().onReceive(app,new Intent(Intent.ACTION_BOOT_COMPLETED));
        for(int i=0;i<200 && Prefs.get(app).getInt("jj_boot_stage",-1)<0;i++)Thread.sleep(10);
        assertTrue(start()>=0);
        assertNull(Shadows.shadowOf(app).getNextStartedService());
        assertNull(Shadows.shadowOf(app).getNextStartedActivity());
    }
    @Test public void manualSettingsChangeBeforeReceiverIsRespected(){
        connect();
        android.view.accessibility.AccessibilityEvent event=android.view.accessibility.AccessibilityEvent.obtain(
                android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        event.setPackageName("com.android.settings");
        svc.onAccessibilityEvent(event);
        advance(3);drop();advance(1);KeepAlive.onBoot(app);
        assertOff();advance(30);stage(30);assertOff();
        assertTrue(KeepAlive.history(app).contains("已检测到关闭"));
        assertFalse(KeepAlive.history(app).contains("仅检查，未写入"));
    }
    @Test public void controlsDuringProvisionalLossCancelIt(){
        connect();advance(2);drop();
        KeepAlive.noteLaunch(app);advance(2);KeepAlive.onBoot(app);
        assertOff();assertFalse(KeepAlive.eligible(app));
    }
    @Test public void quickManualStopEvenBeforeObserverRuns(){
        connect(); advance(3);
        KeepAlive.settingsVisible(app);set(false);KeepAlive.onBoot(app);
        assertOff();
    }
    @Test public void staleProvisionalStateCannotFollowAnotherBoot(){
        connect();advance(2);drop();advance(1);
        Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,74);
        KeepAlive.onBoot(app);assertOff();assertFalse(KeepAlive.eligible(app));
    }
    @Test public void anotherServiceIsPreserved(){
        connect();advance(3);drop();advance(1);
        Settings.Secure.putString(cr,LIST,OTHER);
        Settings.Secure.putInt(cr,MASTER,1);
        KeepAlive.onBoot(app);
        assertEquals(OTHER+":"+Recovery.FULL,Settings.Secure.getString(cr,LIST));
        String first=KeepAlive.history(app);
        KeepAlive.onBoot(app);assertEquals(first,KeepAlive.history(app));
    }
    @Test public void lateDisableNoRepairAndClockRestores(){
        Prefs.setClockSecondsEnabled(app,true);
        connect();advance(2);drop();advance(2);KeepAlive.onBoot(app);
        assertTrue(KeepAlive.state(app).listed);
        connect();advance(2);drop();
        Settings.Secure.putInt(cr,"clock_seconds",0);
        advance(28);stage(30);assertOff();assertEquals(1,ClockSeconds.currentValue(app));
        advance(60);stage(90);assertOff();
        assertTrue(KeepAlive.history(app).contains("已检测到关闭"));
    }
    @Test public void staleJobAndWrongJobAreIgnored(){
        set(false);KeepAlive.onBoot(app);
        var j=app.getSystemService(JobScheduler.class).getPendingJob(6730);
        assertNotNull(j);
        var args=new android.os.PersistableBundle(j.getExtras());
        args.putInt("boot",72);
        // PAUSED controls the main looper only. Advancing 31s also makes the
        // worker's valid local 30s check runnable. Hold it until the OS jobs
        // have been tested, then run it and verify that it cannot log twice.
        Handler worker=ReflectionHelpers.getStaticField(KeepAlive.class,"handler");
        assertNotNull(worker);
        var queue=Shadows.shadowOf(worker.getLooper());
        queue.pause();
        String second;
        try{
            String history=KeepAlive.history(app);
            advance(31);BootCheckJob.dispatch(app,6730,args);
            assertEquals(history,KeepAlive.history(app));
            BootCheckJob.dispatch(app,6790,j.getExtras());
            assertEquals(history,KeepAlive.history(app));
            BootCheckJob.dispatch(app,6730,j.getExtras());
            second=KeepAlive.history(app);
            assertNotEquals(history,second);
            assertTrue(second.contains("系统任务"));
            assertEquals(30,Prefs.get(app).getInt("jj_boot_stage",-1));
        }finally{
            queue.unPause();
        }
        drain();
        assertEquals(second,KeepAlive.history(app));
        stage(30);assertEquals(second,KeepAlive.history(app));
    }
    @Test public void clockOffAndPreviouslyPausedStillGetReasonAtBothJobs(){
        Prefs.get(app).edit().putBoolean("jj_recovery_paused",true).commit();
        set(false);KeepAlive.onBoot(app);assertOff();
        for(int i:new int[]{30,90}){
            var task=app.getSystemService(JobScheduler.class).getPendingJob(6700+i);
            assertNotNull(task);
            advance(i==30?30:60);BootCheckJob.dispatch(app,6700+i,task.getExtras());
            assertEquals(i,Prefs.get(app).getInt("jj_boot_stage",-1));assertOff();
        }
        assertTrue(KeepAlive.history(app).contains("已检测到关闭"));
    }
    @Test public void revokedPermissionDuringEarlyBindIsNotRegranted(){
        connect();advance(2);drop();
        Shadows.shadowOf(app).denyPermissions(WSS);
        advance(2);KeepAlive.onBoot(app);assertOff();
        assertFalse(ClockSeconds.hasDirectWritePermission(app));
        assertEquals(0,Settings.Global.getInt(cr,"adb_wifi_enabled",-1));
    }
    @Test public void lateBindingConfirmedOnlyBySystemCallback(){
        connect();advance(4);drop();KeepAlive.onBoot(app);
        advance(30);stage(30);
        assertFalse(KeepAlive.state(app).running());
        assertTrue(KeepAlive.history(app).contains("等待系统绑定"));
        advance(60);stage(90);
        assertFalse(KeepAlive.state(app).running());
        assertTrue(KeepAlive.history(app).contains("仍未绑定"));
        connect();assertTrue(KeepAlive.diagnostic(app).contains("服务已绑定"));
    }
    @Test public void userCanStopStickyForegroundMonitorFromNotification(){
        Prefs.setKeepAliveForeground(app,true);
        set(false);
        var monitor=Robolectric.buildService(KeepAliveService.class).create().get();
        assertEquals(android.app.Service.START_STICKY,monitor.onStartCommand(null,0,1));
        assertTrue(KeepAliveService.running);
        var n=Shadows.shadowOf(monitor).getLastForegroundNotification();
        assertNotNull(n);
        assertTrue(n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("未启用"));
        assertOff();
        Intent stop=Shadows.shadowOf(n.actions[0].actionIntent).getSavedIntent();
        assertEquals(android.app.Service.START_NOT_STICKY,monitor.onStartCommand(stop,0,2));
        assertFalse(Prefs.isKeepAliveForeground(app));
        monitor.onDestroy();
        assertFalse(KeepAliveService.running);
        assertOff();
    }
    @Test public void boundaryIsMeasuredFromFirstConnection(){
        connect();advance(8);
        svc.onServiceConnected();
        advance(5);drop();advance(3);KeepAlive.onBoot(app);
        assertOff();
        assertFalse(KeepAlive.eligible(app));
    }
    @Test public void durableEarlyLossSurvivesWorkerRecreation(){
        connect();advance(3);drop();
        // Throw away transient state like Android would on process recreation.
        ReflectionHelpers.setStaticField(KeepAlive.class,"waitingForBoot",false);
        ReflectionHelpers.setStaticField(KeepAlive.class,"watching",false);
        advance(1);KeepAlive.onBoot(app);
        assertTrue(KeepAlive.state(app).listed);
        assertTrue(KeepAlive.state(app).master);
        assertFalse(KeepAlive.state(app).bound);
        assertFalse(Prefs.get(app).contains("jj_preboot_loss"));
    }
    @Test public void updateKeepsPreviousChoicesWithoutRePairing(){
        Prefs.get(app).edit().putBoolean("keepalive_foreground",true)
            .putBoolean("clock_seconds",true).putBoolean("jj_recovery_paused",true)
            .putString("log","existing").putStringSet("disabled_apps",java.util.Set.of("org.sample"))
            .putBoolean("legacy_unknown",true).commit();
        set(false);KeepAlive.afterUpdate(app);
        assertOff();assertFalse(KeepAlive.eligible(app));
        assertTrue(Prefs.get(app).getBoolean("legacy_unknown",false));
        assertTrue(Prefs.isAutoRestoreAccessibility(app));
        assertTrue(Prefs.isClockSecondsEnabled(app));
        assertTrue(Prefs.isKeepAliveForeground(app));
        assertEquals(1,ClockSeconds.currentValue(app));
        assertEquals(172,Prefs.getSkipCount(app));
        assertTrue(Prefs.isAdbPaired(app));assertEquals("existing",Prefs.getLog(app));
        assertFalse(Prefs.isAppSkipEnabled(app,"org.sample"));
        assertEquals(0,Settings.Global.getInt(cr,"adb_wifi_enabled",-1));
    }
    @Test public void foregroundNotificationFollowsRealBindingAndLoss(){
        Prefs.setKeepAliveForeground(app,true);
        var monitor=Robolectric.buildService(KeepAliveService.class).create().get();
        assertEquals(android.app.Service.START_STICKY,monitor.onStartCommand(null,0,1));
        var nm=Shadows.shadowOf(app.getSystemService(android.app.NotificationManager.class));
        connect();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        var n=nm.getNotification(4701);
        assertNotNull(n);
        assertTrue(n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("已绑定"));
        drop();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        n=nm.getNotification(4701);
        assertTrue(n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("未启用"));
        monitor.onDestroy();
    }
}
