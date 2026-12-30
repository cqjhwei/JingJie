package com.az.skipad;

import android.app.Application;
import android.app.job.JobScheduler;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Rect;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import java.lang.reflect.Method;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE,packageName="com.az.skipad")
@LooperMode(LooperMode.Mode.PAUSED)
public class AndroidBootTest {
    Application app;
    ContentResolver cr;
    static final String WSS="android.permission.WRITE_SECURE_SETTINGS";
    static final String LIST="enabled_accessibility_services";
    static final String MASTER="accessibility_enabled";
    static final String OTHER="org.example.reader/.TextReader";
    @Before public void reset(){
        app=RuntimeEnvironment.getApplication();cr=app.getContentResolver();
        Prefs.get(app).edit().clear().putBoolean("enabled",true).putInt("skip_count",123)
             .putBoolean("auto_restore_accessibility",true).putString("service_started","6.6").commit();
        Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,73);
        Settings.Global.putInt(cr,"adb_wifi_enabled",0);
        Settings.Secure.putString(cr,LIST,OTHER);
        Settings.Secure.putInt(cr,MASTER,0);
        SkipAdService.instance=null;
    }
    void allow(){
        Shadows.shadowOf(app).grantPermissions(WSS);
        PackageInfo p=Shadows.shadowOf(app.getPackageManager()).getInternalMutablePackageInfo(app.getPackageName());
        p.requestedPermissions=new String[]{WSS};
        p.requestedPermissionsFlags=new int[]{PackageInfo.REQUESTED_PERMISSION_GRANTED};
        assertTrue(ClockSeconds.hasDirectWritePermission(app));
    }
    void unchanged(){
        assertEquals(OTHER,Settings.Secure.getString(cr,LIST));
        assertEquals(0,Settings.Secure.getInt(cr,MASTER,-1));
    }
    long start(){return Prefs.get(app).getLong("jj_boot_start",-1);}
    @Test public void offlineUpgradeAndBind(){
        allow();
        Prefs.setAdbConnectPort(app,33333);
        KeepAlive.onBoot(app);
        assertEquals(OTHER+":"+Recovery.FULL,Settings.Secure.getString(cr,LIST));
        assertEquals(1,Settings.Secure.getInt(cr,MASTER,-1));
        assertEquals(0,Settings.Global.getInt(cr,"adb_wifi_enabled",-1));
        assertEquals(0,Prefs.getAdbConnectPort(app));
        assertEquals(123,Prefs.get(app).getInt("skip_count",-1));
        assertEquals(2,app.getSystemService(JobScheduler.class).getAllPendingJobs().size());
        assertFalse(KeepAlive.state(app).running());
        SkipAdService svc=Robolectric.buildService(SkipAdService.class).create().get();
        svc.onServiceConnected(); assertTrue(KeepAlive.state(app).running());
        svc.onUnbind(new Intent()); assertFalse(KeepAlive.state(app).running());
        svc.onDestroy();
    }
    @Test public void pairedWithoutPermission(){
        Prefs.setAdbPaired(app,true);
        KeepAlive.onBoot(app); unchanged();
        assertTrue(KeepAlive.history(app).contains("缺少直写权限"));
        assertTrue(Prefs.isAdbPaired(app));
    }
    @Test public void noPriorService(){
        allow();Prefs.get(app).edit().remove("service_started").commit();
        KeepAlive.onBoot(app);unchanged();
    }
    @Test public void defaultOptOut(){
        allow();Prefs.get(app).edit().remove("auto_restore_accessibility").commit();
        KeepAlive.onBoot(app);unchanged();
    }
    @Test public void masterSkipOff(){
        allow();Prefs.get(app).edit().putBoolean("enabled",false).commit();
        KeepAlive.onBoot(app);unchanged();
    }
    @Test public void repeatBroadcastAndUserRemoval(){
        allow();KeepAlive.onBoot(app);long t=start();
        Settings.Secure.putString(cr,LIST,OTHER);
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31));
        KeepAlive.onBoot(app);assertEquals(t,start());
        KeepAlive.check(app,t,30,"job");assertFalse(KeepAlive.eligible(app));
        assertEquals(OTHER,Settings.Secure.getString(cr,LIST));
        Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,74);
        KeepAlive.onBoot(app);assertEquals(OTHER,Settings.Secure.getString(cr,LIST));
    }
    @Test public void staleWorkAfterTimeout(){
        KeepAlive.onBoot(app);
        allow();ShadowSystemClock.advanceBy(Duration.ofSeconds(155));
        KeepAlive.check(app,start(),90,"job");unchanged();
    }
    @Test public void cancelBetweenChecks(){
        KeepAlive.onBoot(app);allow();Prefs.setAutoRestoreAccessibility(app,false);
        KeepAlive.cancelRecovery(app);
        assertTrue(app.getSystemService(JobScheduler.class).getAllPendingJobs().isEmpty());
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31));KeepAlive.check(app,start(),30,"job");unchanged();
    }
    @Test public void onlyRepairMissingMaster(){
        allow();Settings.Secure.putString(cr,LIST,OTHER+":"+Recovery.SHORT);
        KeepAlive.onBoot(app);
        assertEquals(OTHER+":"+Recovery.SHORT,Settings.Secure.getString(cr,LIST));
        assertEquals(1,Settings.Secure.getInt(cr,MASTER,-1));
    }
    @Test public void lateGrantAndDuplicateCheck(){
        KeepAlive.onBoot(app);unchanged();
        allow();ShadowSystemClock.advanceBy(Duration.ofSeconds(31));
        KeepAlive.check(app,start(),30,"job");
        assertTrue(KeepAlive.state(app).listed);
        String log=KeepAlive.history(app);KeepAlive.check(app,start(),30,"local");
        assertEquals(log,KeepAlive.history(app));
    }
    @Test public void noBootNumber(){
        allow();Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,-1);
        KeepAlive.onBoot(app);unchanged();
    }
    @Test public void homeIsReadOnly(){
        allow();
        try(var activity=Robolectric.buildActivity(MainActivity.class).setup()){
            assertNotNull(activity.get().getWindow().getDecorView());unchanged();
        }
    }
    @Test public void adButtonGuard() throws Exception{
        var svc=Robolectric.buildService(SkipAdService.class).create().get();
        ReflectionHelpers.setField(svc,"sessionPackage","com.example.video");
        Rect corner=new Rect(800,100,1010,190);
        assertNotNull(match(svc,"跳过 3",corner));
        assertNull(match(svc,"跳过广告.apk",corner));
        assertNull(match(svc,"支付",corner));
        assertNull(match(svc,"跳过",new Rect(440,1100,640,1200)));
        svc.onDestroy();
    }
    @Test public void dispatchUnlockedBootBroadcast() throws Exception {
        allow();
        Shadows.shadowOf(app.getSystemService(android.os.UserManager.class)).setUserUnlocked(true);
        new BootReceiver().onReceive(app,new Intent(Intent.ACTION_BOOT_COMPLETED));
        for(int n=0;n<200 && Prefs.get(app).getInt("jj_boot_stage",-1)<0;n++) Thread.sleep(10);
        assertTrue(KeepAlive.state(app).listed);
        assertTrue(KeepAlive.history(app).contains("开机"));
    }
    @Test public void noLockedOrUnrelatedBroadcast(){
        allow();
        BootReceiver receiver=new BootReceiver();
        Shadows.shadowOf(app.getSystemService(android.os.UserManager.class)).setUserUnlocked(false);
        receiver.onReceive(app,new Intent(Intent.ACTION_BOOT_COMPLETED));
        receiver.onReceive(app,new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));
        receiver.onReceive(app,new Intent(Intent.ACTION_USER_PRESENT));
        assertEquals(-1,start());unchanged();
    }
    @Test public void snapshotPrivacy(){
        assertFalse(Prefs.saveSnapshots(app));
        assertNull(Snapshot.truncate("123456"));
        assertNull(Snapshot.truncate("hello@example.org"));
        assertNull(Snapshot.truncate("跳过广告 123456"));
        assertEquals("跳过",Snapshot.truncate("跳过广告 5秒"));
    }
    @Test public void retainLegacyRecords() throws Exception {
        java.io.File dir=new java.io.File(app.getFilesDir(),"adb");
        dir.mkdirs();
        java.io.File cert=new java.io.File(dir,"cert.der"), key=new java.io.File(dir,"key.pk8");
        java.nio.file.Files.writeString(cert.toPath(),"test-cert");
        java.nio.file.Files.writeString(key.toPath(),"test-key");
        app.getSharedPreferences("skipad",0).edit().putBoolean("adb_paired",true)
                .putString("log","legacy").putStringSet("disabled_apps",java.util.Set.of("org.sample"))
                .putString("legacy_unrelated_key","v6.6").commit();
        KeepAlive.onBoot(app);
        assertTrue(Prefs.isAdbPaired(app));
        assertEquals("test-cert",java.nio.file.Files.readString(cert.toPath()));
        assertEquals("test-key",java.nio.file.Files.readString(key.toPath()));
        assertEquals("legacy",Prefs.getLog(app));
        assertFalse(Prefs.isAppSkipEnabled(app,"org.sample"));
        assertEquals("v6.6",Prefs.get(app).getString("legacy_unrelated_key",null));
    }
    @Test public void wrongBootCannotRepair(){
        KeepAlive.onBoot(app);unchanged();allow();
        Settings.Global.putInt(cr,Settings.Global.BOOT_COUNT,74);
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31));
        KeepAlive.check(app,start(),30,"job");unchanged();
    }
    @Test public void clockIsIndependent(){
        allow();Prefs.setAutoRestoreAccessibility(app,false);
        Prefs.setClockSecondsEnabled(app,true);
        Settings.Secure.putInt(cr,"clock_seconds",0);
        KeepAlive.onBoot(app);unchanged();
        assertEquals(1,ClockSeconds.currentValue(app));
    }
    Object match(SkipAdService svc,String label,Rect r)throws Exception{
        Method m=SkipAdService.class.getDeclaredMethod("matchRules",AccessibilityNodeInfo.class,String.class,
            String.class,String.class,int.class,int.class,long.class,Rect.class,long.class,String[].class,boolean[].class,boolean[].class);
        m.setAccessible(true);
        return m.invoke(svc,AccessibilityNodeInfo.obtain(),label,null,null,1080,2400,2592000L,r,
            (long)r.width()*r.height(),new String[1],new boolean[1],new boolean[1]);
    }
}
