package com.az.skipad;

import android.graphics.Rect;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.time.Duration;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import static android.view.accessibility.AccessibilityEvent.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={34,37},manifest=Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
public class SkipBaselineTest extends SkipTestFixture {
    @Test public void wechatPlusDuringScroll(){
        open(WX,7);
        var plus=corner("＋");
        state(WX,WX+".ui.LauncherUI");
        for(int i=0;i<26;i++){waitMs(200);event(TYPE_VIEW_SCROLLED,WX,"android.widget.ListView");}
        assertEquals(0,gestures());
        assertEquals(0,actions(plus));
    }
    @Test public void sparseSplashWithNoAdMustNeverBeTapped(){
        open(APP,7);
        state(APP,SPLASH);
        waitMs(5200);
        assertEquals(0,gestures());
    }
    @Test public void normalChapterControlIsNotAnAd(){
        open(APP,7);
        var skip=corner("跳过章节");
        state(APP,SPLASH); waitMs(300);
        assertEquals(0,actions(skip)+gestures());
    }
    int delayUntilAction(AccessibilityNodeInfo target){
        for(int ms=0;ms<=1200;ms++){
            if(actions(target)>0 || gestures()>0)return ms;
            // 6.7 uses wall time for its 120 ms throttle. Pace both builds for A/B comparisons.
            if(Boolean.getBoolean("paceBaseline")) try {Thread.sleep(1);}catch(InterruptedException e){throw new AssertionError(e);}
            waitMs(1);
        }
        return -1;
    }
    @Test public void firstFrame(){
        open(APP,2);
        var button=corner("跳过 5 秒");
        Shadows.shadowOf(button).setOnPerformActionListener((a,b)->true);
        state(APP,SPLASH);
        int ms=delayUntilAction(button);
        System.out.println("first-frame-ms="+ms);
        assertEquals(0,ms);
        assertEquals(1,actions(button));
        assertEquals(1,Prefs.getSkipCount(service));
        for(int i=0;i<200;i++){content();state(APP,SPLASH); waitMs(5);}
        assertEquals(1,actions(button)); assertEquals(0,gestures());
    }
    @Test public void delayedWithEvent(){
        open(APP,2); state(APP,SPLASH); waitMs(5);
        var n=corner("3s | 跳过");
        content();
        int ms=delayUntilAction(n);
        System.out.println("delayed-event-ms="+ms);
        assertTrue(ms>=0 && ms<=32);
        assertEquals(1,actions(n));
    }
    @Test public void delayedWithoutEvent(){
        open(APP,2); state(APP,SPLASH); waitMs(5);
        var n=corner("跳过 3");
        int ms=delayUntilAction(n);
        System.out.println("delayed-silent-ms="+ms);
        assertTrue(ms>=0 && ms<=80);
        assertEquals(1,actions(n));
    }
}

abstract class SkipTestFixture {
    static final String WX="com.tencent.mm", APP="test.video", SPLASH=APP+".SplashActivity";
    public static class Fixture extends SkipAdService {
        AccessibilityNodeInfo root;
        @Override public AccessibilityNodeInfo getRootInActiveWindow(){ return root; }
    }
    Fixture service;
    AccessibilityWindowInfo window;
    @Before public void setup(){
        service=Robolectric.buildService(Fixture.class).create().get();
        Prefs.get(service).edit().clear().putBoolean("enabled",true)
            .putBoolean("wechat_alipay",true).putBoolean("strong_mode",true)
            .putBoolean("feedback",false).commit();
        service.getResources().getDisplayMetrics().widthPixels=1080;
        service.getResources().getDisplayMetrics().heightPixels=2344;
        SkipAdService.cleanupMode=false;
        Shadows.shadowOf(service).setCanDispatchGestures(true);
    }
    void open(String pkg,int id){
        window=AccessibilityWindowInfo.obtain();
        Shadows.shadowOf(window).setId(id);
        service.root=make(pkg,null,0,0,1080,2344,false);
    }
    AccessibilityNodeInfo make(String pkg,String text,int l,int t,int r,int b,boolean click){
        AccessibilityNodeInfo n=AccessibilityNodeInfo.obtain();
        Shadows.shadowOf(n).setAccessibilityWindowInfo(window);
        Shadows.shadowOf(n).setRefreshReturnValue(true);
        n.setPackageName(pkg);
        n.setText(text); n.setClickable(click); n.setEnabled(true); n.setVisibleToUser(true);
        n.setBoundsInScreen(new Rect(l,t,r,b));
        return n;
    }
    AccessibilityNodeInfo corner(String text){
        var n=make(service.root.getPackageName().toString(),text,875,140,1045,235,true);
        Shadows.shadowOf(service.root).addChild(n);
        return n;
    }
    void event(int type,String pkg,String activity){
        var e=AccessibilityEvent.obtain(type);
        e.setPackageName(pkg); e.setClassName(activity);
        Shadows.shadowOf(e).setWindowId(window.getId());
        service.onAccessibilityEvent(e);
    }
    void state(String pkg,String activity){event(TYPE_WINDOW_STATE_CHANGED,pkg,activity);}
    void waitMs(int ms){Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));}
    int actions(AccessibilityNodeInfo n){return Shadows.shadowOf(n).getPerformedActions().size();}
    int gestures(){return Shadows.shadowOf(service).getGesturesDispatched().size();}

    void content(){event(TYPE_WINDOW_CONTENT_CHANGED,APP,"android.widget.FrameLayout");}
}
