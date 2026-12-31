package com.az.skipad;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import static android.view.accessibility.AccessibilityEvent.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,37},manifest=Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class SkipSafetyTest extends SkipTestFixture {
    @Test public void protectedPagesEvenIfEnabled(){
        String pay="com.eg.android.AlipayGphone";
        for(String pkg:new String[]{WX,pay,APP}){
            for(String page:new String[]{"LauncherUI","SettingsActivity","WalletActivity","ChattingUI",
                "DownloadActivity","LoginActivity","PermissionActivity","AppBrandUI","GuideActivity"}){
                open(pkg,2);var n=corner("跳过广告");
                state(pkg,pkg+"."+page);waitMs(100);assertEquals(page,0,actions(n));
            }
        }
        assertEquals(0,gestures());
    }
    @Test public void wechatAndAlipayOnlyExplicitDedicatedOptIn(){
        String pay="com.eg.android.AlipayGphone";
        open(WX,2);var a=corner("跳过广告");state(WX,WX+".MainActivity");
        assertEquals(0,actions(a));
        open(WX,3);var b=corner("跳过 3");state(WX,WX+".SplashAdActivity");
        assertEquals(0,actions(b));
        open(pay,4);var c=corner("跳过广告");state(pay,pay+".SplashAdActivity");
        assertEquals(1,actions(c));
        Prefs.get(service).edit().putBoolean("wechat_alipay",false).commit();
        open(WX,5);var d=corner("跳过广告");state(WX,WX+".SplashAdActivity");
        assertEquals(0,actions(d));
    }
    @Test public void hideAndIgnoreUnrelatedTargets(){
        int i=1;
        for(String word:new String[]{"跳过章节","跳过片头","关闭","跳过广告.apk","关闭气泡",
            "更多","搜索","立即进入","跳过教程","Skip intro","5秒后跳过","+","3","开通会员","返回","关闭通知"}){
            open(APP,i++);var n=corner(word); n.setViewIdResourceName(APP+":id/splash_ad_skip");
            state(APP,SPLASH);waitMs(85);assertEquals(word,0,actions(n));
        }
        assertEquals(0,gestures());
    }
    @Test public void adLabelAloneDoesNotAllowTap(){
        open(APP,2);
        var other=corner(null);
        Shadows.shadowOf(service.root).addChild(make(APP,"广告",20,155,112,215,false));
        state(APP,SPLASH); waitMs(12100);
        assertEquals(0,actions(other)+gestures());
        var late=corner("跳过广告");state(APP,SPLASH);content();waitMs(100);
        assertEquals(0,actions(late));
    }
    @Test public void bareSkipNeedsAdEvidence(){
        open(APP,2);var n=corner("跳过");state(APP,SPLASH);waitMs(200);
        assertEquals(0,actions(n));
        Shadows.shadowOf(service.root).addChild(make(APP,"广告",20,155,112,215,false));
        content();waitMs(40);assertEquals(1,actions(n));
    }
    @Test public void onlySpecificImageIdWithEvidenceAndOptIn(){
        open(APP,2);var n=corner(null); n.setViewIdResourceName(APP+":id/btn_close");
        Shadows.shadowOf(service.root).addChild(make(APP,"广告",20,155,112,215,false));
        state(APP,SPLASH);waitMs(100);assertEquals(0,actions(n));
        Prefs.get(service).edit().putBoolean("strong_mode",false).apply();
        n.setViewIdResourceName(APP+":id/splash_ad_skip");content();waitMs(250);
        assertEquals(0,actions(n));
        Prefs.get(service).edit().putBoolean("strong_mode",true).apply();
        content();waitMs(40);assertEquals(1,actions(n));
    }
    @Test public void englishAndTraditionalLabelsAndPosition(){
        for(String word:new String[]{"5s 跳过","跳过 5 秒","跳過廣告","關閉廣告","Skip Ad","SKIP ADS",
            "3 秒 | 跳過","skip (4s)","关闭广告","广告跳过"}){
            assertNotNull(word,Rules.match(word,null,null,new Rect(25,1990,250,2120),1080,2344));
        }
        for(String id:new String[]{"btn_close","count_down","skip","skip_intro","jump_countdown","btn_skip_title"}){
            assertNull(Rules.match(null,null,APP+":id/"+id,new Rect(880,150,1030,230),1080,2344));
        }
        assertNull(Rules.match("跳过","去支付",null,new Rect(880,150,1030,230),1080,2344));
        assertNull(Rules.match("跳过广告",null,null,new Rect(0,0,1080,2344),1080,2344));
        assertNull(Rules.match("跳过广告",null,null,new Rect(900,210,1120,280),1080,2344));
    }
    @Test public void scrollClickTouchAndLongPressCancelPendingAndDuplicateWindow(){
        int i=0;
        for(int event:new int[]{TYPE_VIEW_SCROLLED,TYPE_VIEW_CLICKED,TYPE_VIEW_LONG_CLICKED,TYPE_TOUCH_INTERACTION_START}){
            open(APP,++i);state(APP,SPLASH);waitMs(5);
            event(event,APP,"android.view.View");
            var n=corner("跳过广告");content();state(APP,SPLASH);
            waitMs(5300);
            assertEquals(0,actions(n));
        }
        assertEquals(0,gestures());
    }
    @Test public void switchingWindowsCancelsAdAndKeepsNewAppFast(){
        open(APP,2);state(APP,SPLASH);
        var old=corner("跳过广告");
        open("test.music",3);var fresh=corner("Skip Ad");
        state("test.music","test.music.SplashActivity");
        assertEquals(1,actions(fresh));
        waitMs(5200);assertEquals(0,actions(old)+gestures());
    }
    @Test public void activeWindowMustMatchEvenInSamePackage(){
        open(APP,10);state(APP,SPLASH);
        open(APP,11);var fresh=corner("跳过广告");content();waitMs(500);
        assertEquals(0,actions(fresh));assertEquals(0,gestures());
    }
    @Test public void dialogAndInterruptCancelTimers(){
        open(APP,7);state(APP,SPLASH);
        var first=corner("跳过广告");
        state(APP,"android.app.AlertDialog");waitMs(300);
        assertEquals(0,actions(first));
        open(APP,8);state(APP,SPLASH);
        var second=corner("跳过广告");
        service.onInterrupt();waitMs(5200);
        assertEquals(0,actions(second)+gestures());
    }
    @Test public void invisibleDisabledExpiredForeignAndMixedLabels(){
        int id=0;
        for(int mode=0;mode<7;mode++){
            open(APP,++id);var n=corner("跳过广告");
            if(mode==0)n.setVisibleToUser(false);
            if(mode==1)n.setEnabled(false);
            if(mode==2)Shadows.shadowOf(n).setRefreshReturnValue(false);
            if(mode==3)n.setPackageName("test.other");
            if(mode==4)n.setContentDescription("购买");
            if(mode==5)n.setCheckable(true);
            if(mode==6)n.setClickable(false);
            state(APP,SPLASH);waitMs(180);assertEquals(0,actions(n));
        }
        assertEquals(0,gestures());
    }
    @Test public void rejectListsEditorsAndTabBar(){
        for(int mode=0;mode<3;mode++){
            open(APP,mode+3);var n=corner("跳过广告");
            var content=make(APP,"微信",15,2050,180,2170,false);
            if(mode==0)content.setClassName("android.widget.ListView");
            if(mode==1)content.setEditable(true);
            if(mode==2)Shadows.shadowOf(service.root).addChild(make(APP,"通讯录",225,2050,390,2170,false));
            Shadows.shadowOf(service.root).addChild(content);
            state(APP,SPLASH);waitMs(200);
            assertEquals(0,actions(n));
        }
    }
    @Test public void disallowPaymentSystemAndHomePackages(){
        for(String pkg:new String[]{"com.android.systemui","com.android.settings","com.oplus.safecenter",
                "com.android.packageinstaller","com.android.permissioncontroller","com.oplus.launcher",service.getPackageName()}){
            open(pkg,2);var n=corner("跳过广告");state(pkg,pkg+".SplashActivity");assertEquals(pkg+" self="+service.getPackageName(),0,actions(n));
        }
    }
    @Test public void togglingOffDuringScan(){
        open(APP,7);state(APP,SPLASH);var n=corner("跳过广告");
        Prefs.setAppSkipEnabled(service,APP,false);waitMs(120);
        assertEquals(0,actions(n));
        Prefs.setAppSkipEnabled(service,APP,true);
        open(APP,8);state(APP,SPLASH);var next=corner("跳过广告");
        Prefs.get(service).edit().putBoolean("enabled",false).commit();
        waitMs(120);assertEquals(0,actions(next));
    }
    @Test public void rejectedActionDoesNotCountRetryOrGesture(){
        open(APP,7);var n=corner("跳过广告");
        Shadows.shadowOf(n).setOnPerformActionListener((a,b)->false);
        state(APP,SPLASH);waitMs(500);
        for(int i=0;i<80;i++){content();state(APP,SPLASH);waitMs(20);}
        assertEquals(1,actions(n));assertEquals(0,gestures());assertEquals(0,Prefs.getSkipCount(service));
    }
    @Test public void cleanupCannotContinueInAnotherApp(){
        SkipAdService.cleanupMode=true;
        String settings="com.android.settings";
        open(settings,7);state(settings,settings+".Settings");
        assertTrue(service.bindCleanup(settings));
        var old=corner("控制");
        open(WX,9);state(WX,WX+".ui.LauncherUI");var other=corner("控制");
        assertFalse(service.tapNode(old));assertFalse(service.tapNode(other));assertFalse(service.swipeUp());
        assertFalse(service.pressBack());assertEquals(0,actions(old)+actions(other)+gestures());
        SkipAdService.cleanupMode=false;
    }
    @Test public void eventBeforeRootNeverClicksOldWindow(){
        open(WX,1);var old=corner("跳过广告");
        var stale=service.root;
        open(APP,2);var n=corner("跳过广告");
        var active=service.root;
        service.root=stale;
        state(APP,SPLASH);
        waitMs(30);assertEquals(0,actions(old));
        service.root=active;content();
        waitMs(50);assertEquals(1,actions(n));assertEquals(0,actions(old));
    }
    @Test public void prohibitLargeOrMultiActionParent(){
        open(APP,2);
        var parent=make(APP,null,0,0,1080,2344,true);
        var skip=make(APP,"跳过广告",880,150,1040,222,false);
        Shadows.shadowOf(parent).addChild(skip);
        Shadows.shadowOf(service.root).addChild(parent);
        state(APP,SPLASH);waitMs(200);
        assertEquals(0,actions(parent)+actions(skip)+gestures());
        open(APP,3);
        var ad=corner("跳过广告");
        Shadows.shadowOf(ad).addChild(make(APP,"下单",890,142,1040,220,true));
        state(APP,SPLASH);waitMs(200);
        assertEquals(0,actions(ad)+gestures());
    }
    @Test public void allowOnlyTightButtonParent(){
        open(APP,2);
        var p=make(APP,null,865,140,1050,234,true);
        var child=make(APP,"跳过广告",880,150,1040,222,false);
        Shadows.shadowOf(p).addChild(child);
        Shadows.shadowOf(service.root).addChild(p);
        state(APP,SPLASH);
        assertEquals(1,actions(p));assertEquals(0,actions(child)+gestures());
    }
    @Test public void repeatedContentChangesCoalesceAndDoNotStarve(){
        open(APP,2);state(APP,SPLASH);
        waitMs(1);var n=corner("跳过广告");
        for(int i=0;i<14;i++){content();waitMs(1);}
        assertEquals(0,actions(n));
        waitMs(2);assertEquals(1,actions(n));assertEquals(0,gestures());
    }
    @Test public void noDuplicateCandidatesOrCrossWindowRetries(){
        open(APP,2);
        var one=corner("跳过广告");
        var two=corner("跳过 3");
        state(APP,SPLASH);
        waitMs(300);
        assertEquals(0,actions(one)+actions(two)+gestures());
    }
    @Test public void countdownOnlyBecomesEnabledLater(){
        open(APP,2);
        var n=corner("跳过 5");n.setEnabled(false);
        state(APP,SPLASH);
        waitMs(800);assertEquals(0,actions(n));
        n.setEnabled(true);content();
        waitMs(33);assertEquals(1,actions(n));
    }
    @Test public void reenteringContentPageDoesNotResumeSplash(){
        open(APP,2);state(APP,SPLASH);waitMs(10);
        var n=corner("跳过广告");
        state(APP,APP+".MainActivity");
        content();waitMs(6000);assertEquals(0,actions(n)+gestures());
    }
    private Cleanup manual() throws Exception{
        SkipAdService.cleanupMode=true;
        SkipAdService.instance=service;
        String settings="com.android.settings";
        open(settings,7);state(settings,settings+".Settings");
        assertTrue(service.bindCleanup(settings));
        var ctor=Cleanup.class.getDeclaredConstructor(android.content.Context.class,Cleanup.Logger.class);
        ctor.setAccessible(true);
        var c=ctor.newInstance(service,null);
        org.robolectric.util.ReflectionHelpers.setField(c,"backup",new org.json.JSONArray());
        return c;
    }
    private java.util.Set<?> disable(Cleanup c,String title)throws Exception{
        var m=Cleanup.class.getDeclaredMethod("setSwitches",String.class,String.class,java.util.Map.class,int.class,boolean.class);
        m.setAccessible(true);
        return (java.util.Set<?>)m.invoke(c,"test","test",java.util.Collections.singletonMap(title,false),0,false);
    }
    private AccessibilityNodeInfo toggle(String name){
        var control=corner(name);control.setCheckable(true);control.setChecked(true);return control;
    }
    @Test public void manualRejectedActionIsNeverRepeated()throws Exception{
        var c=manual();var n=toggle("广告跟踪");
        Shadows.shadowOf(n).setOnPerformActionListener((a,b)->{
            if(actions(n)>1)throw new AssertionError("Repeated action");return false;
        });
        assertTrue(disable(c,"广告跟踪").isEmpty());assertEquals(1,actions(n));
    }
    @Test public void manualUnchangedToggleNotRetriedOrCounted()throws Exception{
        var c=manual();var n=toggle("广告跟踪");
        Shadows.shadowOf(n).setOnPerformActionListener((a,b)->{
            if(actions(n)>1)throw new AssertionError("Repeated action");return true;
        });
        assertTrue(disable(c,"广告跟踪").isEmpty());assertEquals(1,actions(n));
    }
    @Test public void manualAmbiguousRowsStayUntouched()throws Exception{
        var c=manual();var first=toggle("广告跟踪");var second=toggle("广告跟踪");
        assertTrue(disable(c,"广告跟踪").isEmpty());
        assertEquals(0,actions(first)+actions(second));
    }
    @Test public void manualUnrelatedSwitchInDifferentRow()throws Exception{
        var c=manual();var other=toggle("其他功能");
        Shadows.shadowOf(service.root).addChild(make("com.android.settings","广告跟踪",50,550,350,650,false));
        assertTrue(disable(c,"广告跟踪").isEmpty());
        assertEquals(0,actions(other));
    }
    @Test public void manualVerifiedSwitchChange()throws Exception{
        var c=manual();var n=toggle("广告跟踪");
        Shadows.shadowOf(n).setOnPerformActionListener((a,b)->{n.setChecked(false);return true;});
        assertTrue(disable(c,"广告跟踪").contains("广告跟踪"));assertEquals(1,actions(n));
    }
    @Test public void restoredExclusionsImmediatelyBlockQueuedAction(){
        open(APP,7);state(APP,SPLASH);
        assertTrue(Prefs.isAppSkipEnabled(service,APP));
        var n=corner("跳过广告");
        Prefs.get(service).edit().putStringSet("disabled_apps",java.util.Set.of(APP)).commit();
        assertFalse(Prefs.isAppSkipEnabled(service,APP));
        content();waitMs(600);assertEquals(0,actions(n)+gestures());
        Prefs.get(service).edit().remove("disabled_apps").commit();
        assertTrue(Prefs.isAppSkipEnabled(service,APP));
    }
    @org.junit.After public void tearDown(){
        SkipAdService.instance=null;SkipAdService.cleanupMode=false;
    }
}
