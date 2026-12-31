package com.az.skipad;

import android.view.accessibility.AccessibilityNodeInfo;
import org.junit.After;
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
public class SplashRulesTest extends SkipTestFixture {
    static final String KG="com.kugou.android", YK="com.youku.phone", MG="com.hunantv.imgo.activity";
    static final String KG_START=KG+".app.splash.SplashActivity";
    @After public void reset(){SkipAdService.instance=null;SkipAdService.cleanupMode=false;}
    private void screen(String pkg,int id){
        open(pkg,id);
        var dm=service.getResources().getDisplayMetrics();
        dm.widthPixels=707;dm.heightPixels=1536;
        service.root.setBoundsInScreen(new android.graphics.Rect(0,0,707,1536));
    }
    private AccessibilityNodeInfo add(AccessibilityNodeInfo parent,String text,int x,int y,int r,int b,boolean click){
        var n=make(service.root.getPackageName().toString(),text,x,y,r,b,click);
        Shadows.shadowOf(parent).addChild(n);
        Shadows.shadowOf(n).setOnPerformActionListener((a,args)->true);
        return n;
    }
    private AccessibilityNodeInfo top(String t){return add(service.root,t,565,107,678,164,true);}
    private AccessibilityNodeInfo interactive(){return add(service.root,"互动广告",590,196,676,227,false);}
    private AccessibilityNodeInfo mango(){return add(service.root,"广告·A",575,1475,663,1513,false);}
    private void once(AccessibilityNodeInfo expected, AccessibilityNodeInfo... others){
        assertEquals("first scan",1,actions(expected));
        waitMs(1000);
        assertEquals(1,actions(expected));
        assertEquals(1,Prefs.getSkipCount(service));
        for(var n:others)assertEquals(0,actions(n));
        assertEquals(0,gestures());
    }
    @Test public void youkuMergedCountdownInDescription(){
        screen(YK,1);
        var skip=add(service.root,null,480,101,674,158,true);
        skip.setContentDescription("4 跳过广告");
        var store=add(service.root,"跳转至天猫",149,901,557,994,true);
        state(YK,YK+".MainActivity");once(skip,store);
    }
    @Test public void youkuSplitCountdownInOneButton(){
        screen(YK,1);
        var p=add(service.root,null,480,101,674,158,true);
        var digit=add(p,"4",500,112,530,147,false);
        var word=add(p,"跳过广告",536,112,654,147,false);
        var store=add(service.root,"跳转至天猫",149,901,557,994,true);
        state(YK,YK+".MainActivity");once(p,digit,word,store);
    }
    @Test public void kugouInteractiveTopRightOnUnknownActivity(){
        screen(KG,2);var n=top("跳过");var ad=interactive();
        var shop=add(service.root,"倾斜或点击",110,1310,590,1450,true);
        state(KG,"test.c");once(n,ad,shop);
    }
    @Test public void mangoTimedWithAdBadgeInMainWindow(){
        screen(MG,3);var n=top("4 跳过");var badge=mango();
        var shop=add(service.root,"上滑或点击",140,1170,579,1330,true);
        state(MG,MG+".MainActivity");once(n,badge,shop);
    }
    @Test public void mangoSeparateViewsWithParentLabelCountOnce(){
        screen(MG,3);var p=add(service.root,null,552,94,669,144,true);
        p.setContentDescription("4 跳过");
        var count=add(p,"4",565,103,593,137,false);
        var text=add(p,"跳过",600,103,661,137,false);
        var ad=mango();state(MG,MG+".MainActivity");once(p,count,text,ad);
    }
    @Test public void lateBindWithoutAnyWindowEvent(){
        screen(KG,4);var n=top(null);n.setContentDescription("跳过");var ad=interactive();
        service.onServiceConnected();once(n,ad);
        state(KG,KG_START);assertEquals(1,actions(n));
    }
    @Test public void bindWithInitiallyMissingRoot(){
        screen(MG,5);var n=top("4 跳过");mango();
        var active=service.root;service.root=null;service.onServiceConnected();waitMs(12);
        service.root=active;waitMs(120);once(n);
    }
    @Test public void firstContentEventMayBeOnlyNotification(){
        screen(YK,6);var n=top("4 跳过广告");
        event(TYPE_WINDOW_CONTENT_CHANGED,YK,"android.widget.TextView");once(n);
    }
    @Test public void sameAppSplashToMainMayDeliverAdAfterTransition(){
        screen(MG,7);state(MG,MG+".SplashActivity");
        screen(MG,8);var n=top("4 跳过");mango();state(MG,MG+".MainActivity");once(n);
    }
    @Test public void interactiveAloneOrWithUnrelatedActionCannotTap(){
        int id=1;
        for(String word:new String[]{null,"关闭","购买","跳转至京东","跳过登录","跳过片头","跳过视频","跳过剧情","5秒后跳过"}){
            screen(KG,id++);var n=top(word);interactive();state(KG,KG_START);waitMs(50);
            assertEquals(word,0,actions(n)+gestures());
        }
    }
    private AccessibilityNodeInfo card(){
        var c=add(service.root,null,0,0,707,1536,false);c.setContentDescription("SplashCard");return c;
    }
    private AccessibilityNodeInfo sdk(AccessibilityNodeInfo p,String name){
        var v=add(p,null,398,0,707,360,true);v.setContentDescription(name);return v;
    }
    @Test public void kugouLargeNamedSkipWithinSplashCard(){
        screen(KG,1);var c=card();var n=sdk(c,"跳过");state(KG,KG_START);once(n,c);
    }
    @Test public void kugouSdkSkipWithoutActivity(){
        screen(KG,1);var c=card();var n=sdk(c,"createSkipView");service.onServiceConnected();once(n,c);
    }
    @Test public void kugouSpecificGdtButtonWinsOverOverlappingWrapper(){
        screen(KG,1);var c=card();var wrapper=sdk(c,"createSkipView");
        var frame=add(c,null,0,0,707,1536,false);frame.setContentDescription("GdtAdFrame");
        var n=add(frame,null,540,82,682,154,true);n.setContentDescription("GdtCountDownView");
        state(KG,KG_START);once(n,wrapper,frame,c);
    }
    @Test public void kugouCanOnlyUseExpandedParentInTheVerifiedFrame(){
        screen(KG,1);var c=card();
        var frame=add(c,null,0,0,707,1536,false);frame.setContentDescription("GdtAdFrame");
        var p=add(frame,null,400,0,707,389,true);
        var n=add(p,null,538,112,681,186,false);n.setContentDescription("跳过");
        state(KG,KG_START);once(p,n,frame,c);
    }
    @Test public void noGeneralizationOfSdkNames(){
        for(int i=0;i<6;i++){
            String pkg=i==0?APP:KG;
            screen(pkg,10+i);
            var c=card();var n=sdk(c,"createSkipView");
            if(i==1)c.setContentDescription("ProductCard");
            if(i==2)n.setText("购买");
            if(i==3)n.setBoundsInScreen(new android.graphics.Rect(0,0,707,1536));
            if(i==4)Prefs.get(service).edit().putBoolean("strong_mode",false).apply();
            if(i==5){Prefs.get(service).edit().putBoolean("strong_mode",true).apply();Shadows.shadowOf(c).setRefreshReturnValue(false);}
            state(pkg,pkg+".SplashActivity");waitMs(100);
            assertEquals("case "+i,0,actions(n)+actions(c)+gestures());
        }
    }
    @Test public void noUserActionAfterScrollOrInterruptAtBind(){
        screen(KG,4);var n=top("跳过");interactive();
        var active=service.root; service.root=null;service.onServiceConnected();
        event(TYPE_VIEW_SCROLLED,KG,"android.widget.ListView");service.root=active;
        event(TYPE_WINDOW_CONTENT_CHANGED,KG,"android.view.View");waitMs(1000);
        assertEquals(0,actions(n)+gestures());
    }
    @Test public void protectedOrSensitiveAppsNeverUseLateBindPath(){
        for(String pkg:new String[]{WX,"com.eg.android.AlipayGphone","com.android.settings",APP}){
            screen(pkg,2);var n=top("4 跳过广告");interactive();
            if(APP.equals(pkg))Prefs.setAppSkipEnabled(service,pkg,false);
            service.onServiceConnected();waitMs(150);assertEquals(0,actions(n));
        }
    }
    @Test public void parentWithSecondActionOrStaleTextIsNeverUsed(){
        for(int i=0;i<7;i++){
            screen(YK,10+i);
            var p=add(service.root,null,480,101,674,158,true);
            var digit=add(p,i==0?"立即下单":"4",500,112,530,147,i==1);
            var word=add(p,"跳过广告",536,112,654,147,false);
            if(i==2)Shadows.shadowOf(digit).setRefreshReturnValue(false);
            if(i==3)p.setContentDescription("加入购物车");
            if(i==4)digit.setContentDescription("查看详情");
            if(i==5)word.setEnabled(false);
            if(i==6)digit.setPackageName("test.foreign");
            state(YK,YK+".SplashActivity");waitMs(70);
            assertEquals("case "+i,0,actions(p)+actions(digit)+actions(word)+gestures());
        }
    }
    @Test public void newMainWindowNeedsFreshEvidence(){
        screen(APP,1);state(APP,SPLASH);
        screen(APP,2);var n=top("跳过广告");state(APP,APP+".MainActivity");
        waitMs(500);assertEquals(0,actions(n)+gestures());
    }
    @Test public void toastDoesNotDiscardLaunchAndTapNeverTargetsLandingLink(){
        screen(MG,2);state(MG,MG+".MainActivity");
        event(TYPE_WINDOW_STATE_CHANGED,service.getPackageName(),"android.widget.Toast");
        var n=top("4 跳过");
        var link=add(service.root,"跳转至第三方应用或详情页面",99,1240,598,1370,true);
        event(TYPE_WINDOW_CONTENT_CHANGED,MG,"android.widget.TextView");waitMs(16);
        once(n,link);
    }
    @Test public void mixedCountdownFieldsAndPureVideoControls(){
        screen(APP,1);var n=top("4s");n.setContentDescription("跳过");
        state(APP,SPLASH);once(n);
        screen(YK,2);var skip=top("跳过");skip.setViewIdResourceName(YK+":id/video_skip_intro");
        interactive();state(YK,YK+".PlayerActivity");waitMs(250);assertEquals(0,actions(skip));
    }
    @Test public void ambiguousPromotionAndExpiredBadgeAreNotEvidence(){
        screen(MG,1);var skip=top("跳过");var badge=interactive();
        Shadows.shadowOf(badge).setRefreshReturnValue(false);
        state(MG,MG+".MainActivity");waitMs(250);assertEquals(0,actions(skip));
        screen(APP,2);var skip2=top("跳过");
        var link=add(service.root,"查看详情",50,1140,630,1390,true);
        state(APP,APP+".MainActivity");waitMs(250);
        assertEquals(0,actions(skip2)+actions(link)+gestures());
    }
    @Test public void exactOverlayAboveListOnly(){
        for(int i=0;i<4;i++){
            screen(APP,i+1);
            var list=add(service.root,null,0,70,707,1536,false);
            list.setClassName("androidx.recyclerview.widget.RecyclerView");
            var overlay=add(i==0?list:service.root,null,0,0,707,1536,false);
            if(i!=1)overlay.setViewIdResourceName(APP+":id/ad_dcloud_splash_container");
            var n=add(overlay,"跳 过",551,80,659,145,true);
            n.setViewIdResourceName(APP+":id/ad_dcloud_main_skip");
            var badge=add(i==2?service.root:overlay,"广告",12,1390,85,1450,false);
            badge.setViewIdResourceName(APP+":id/ad_dcloud_main_adtext");
            state(APP,APP+".SplashActivity");waitMs(100);
            if(i<3)assertEquals("invalid overlay "+i,0,actions(n)+gestures());
            else once(n,badge,overlay,list);
        }
    }
    @Test public void skipIntroIdAndNormalSkipTextNeverHandleAdvertising(){
        screen(YK,2);var skip=top("跳过");skip.setViewIdResourceName(YK+":id/skip_intro");
        interactive();state(YK,YK+".MainActivity");waitMs(100);assertEquals(0,actions(skip));
    }
    @Test public void blockedGroupExplainsFailureWithoutLoggingAdText(){
        screen(YK,1);var group=top(null);
        add(group,"跳过广告",570,110,656,150,false);
        add(group,"打开商品详情",657,110,670,150,true);
        state(YK,YK+".SplashActivity");waitMs(100);
        service.onInterrupt();String detail=Prefs.getDiagnosticLog(service);
        assertTrue(detail.contains("跳过文字没有可核验的点击控件"));
        assertFalse(detail.contains("打开商品详情"));assertEquals(0,actions(group)+gestures());
    }
    @Test public void groupedIntroControlCannotInheritAdEvidence(){
        screen(YK,3);var box=top(null);
        box.setViewIdResourceName(YK+":id/video_skip_intro");
        var label=add(box,"跳过",580,110,663,160,false);
        interactive();state(YK,YK+".MainActivity");waitMs(500);
        assertEquals(0,actions(box)+actions(label)+gestures());
    }
    @Test public void countdownBelongingToVideoIsNotPartOfAnAd(){
        screen(YK,3);var box=top(null);
        var num=add(box,"4",570,110,591,160,false);
        num.setViewIdResourceName(YK+":id/skip_chapter");
        var label=add(box,"跳过",597,110,663,160,false);
        interactive();state(YK,YK+".MainActivity");waitMs(500);
        assertEquals(0,actions(box)+actions(num)+actions(label)+gestures());
    }
}
