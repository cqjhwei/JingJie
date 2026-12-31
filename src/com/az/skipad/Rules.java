package com.az.skipad;

import android.graphics.Rect;
import java.util.Locale;
import java.util.regex.Pattern;

/** 识别整个控件文案，不在其他文字、文件名或任意资源名里搜索子串。 */
final class Rules {
    enum Kind { AD, TIMED, SKIP, AD_ID }
    private static final String NUMBER = "[0-9]{1,2}(?:s|秒)?";
    private static final Pattern COUNTDOWN = Pattern.compile(NUMBER);
    private static final String SKIP = "(?:跳过|跳過|skip)";
    private static final String AD = "(?:跳过广告|跳過廣告|关闭广告|關閉廣告|广告跳过|廣告跳過|skipads?|closead)";
    private static final Pattern EXPLICIT = Pattern.compile("(?:"+AD+NUMBER+"|"+NUMBER+AD+"|"+AD+")");
    private static final Pattern TIMED = Pattern.compile("(?:"+SKIP+NUMBER+"|"+NUMBER+SKIP+")");
    private static final Pattern PLAIN = Pattern.compile(SKIP);
    private static final Pattern SEPARATOR = Pattern.compile("[\\s\\u00a0\\u3000()（）|｜·:：]+");
    private static final Pattern ID = Pattern.compile(
        "(?:[a-z0-9]+_)*(?:splash_ad_skip|splash_skip|ad_skip|skip_ad|skip_splash|splashadskip|skipad|adskip|ad_close|close_ad)(?:_?(?:btn|button|text|tv|view|layout|container))?");
    private static final Pattern NON_AD_ID=Pattern.compile(
        ".*(?:skip_?(?:intro|outro|video|chapter|tutorial|login|guide|opening|ending|head|tail|next|prev)|(?:intro|outro|chapter|tutorial|login|guide|video|opening|ending)_?skip).*");
    private static final Pattern AD_SCREEN = Pattern.compile(
        "(?:[a-z0-9_]*splash_?ad|[a-z0-9_]*ad_?splash|openad|adlaunch|appopenad|advertisement)(?:activity|view|screen|ui)?");
    private static final Pattern PROTECTED = Pattern.compile(
        "launcher|chat|wallet|payment|checkout|cashier|payactivity|login|signin|register|permission|install|setting|password|security|auth|consent|privacy|dialog|popup|keyboard|editor|contacts?|conversation|guide|onboard|tutorial|download|lockscreen|miniapp|appbrand|webview|playeractivity|videoplay|playback|signup|preference");
    private Rules() {}
    static boolean dedicated(String page) { return AD_SCREEN.matcher(page).matches(); }
    static boolean splash(String page) {
        return dedicated(page) || page.contains("splash") || page.equals("welcomeactivity")
            || page.equals("launchactivity") || page.equals("startupactivity") || page.equals("adactivity");
    }
    static boolean protectedPage(String page) {return PROTECTED.matcher(page).find();}
    static String clean(CharSequence value){
        if (value==null) return "";
        if (value.length()>40) return "!"; // 长文本一律不能用作短按钮
        return SEPARATOR.matcher(value.toString().toLowerCase(Locale.ROOT)).replaceAll("");
    }
    static boolean number(String s){return COUNTDOWN.matcher(s).matches();}
    static boolean launchCue(String s){
        return "互动广告".equals(s) || "互動廣告".equals(s)
            || "广告a".equals(s) || "廣告a".equals(s);
    }
    static boolean landingCue(String s){
        return "跳转至第三方应用或详情页面".equals(s) || "跳转至第三方应用或详情页".equals(s)
            || "上滑或点击查看详情".equals(s) || "摇一摇，跳转详情页面".equals(s);
    }
    static boolean adMarker(String s){
        if(launchCue(s))return true;
        return "广告".equals(s)||"廣告".equals(s)||"ad".equals(s)||"advertisement".equals(s);
    }
    static boolean adId(String id) {
        if(id==null || id.length()>180) return false;
        String name=id.substring(id.lastIndexOf('/')+1).toLowerCase(Locale.ROOT);
        return "tobid_splash_skip_ll".equals(name) || "ad_dcloud_main_skip".equals(name)
            || ID.matcher(name).matches();
    }
    static Kind classify(String s){
        if(s.isEmpty())return null;
        if(EXPLICIT.matcher(s).matches()) return Kind.AD;
        if(TIMED.matcher(s).matches()) return Kind.TIMED;
        if(PLAIN.matcher(s).matches()) return Kind.SKIP;
        return null;
    }
    static boolean corner(Rect b,int w,int h){
        if(w<=0 || h<=0 || b.isEmpty() || b.left<0 || b.top<0 || b.right>w || b.bottom>h) return false;
        return b.width()<=w*.40f && b.height()<=h*.15f
            && (b.centerY()<=h*.26f || b.centerY()>=h*.74f)
            && (b.centerX()<=w*.32f || b.centerX()>=w*.68f);
    }
    static boolean nonAdId(String id) {
        return id!=null && (id.length()>180 || NON_AD_ID.matcher(
                id.substring(id.lastIndexOf('/')+1).toLowerCase(Locale.ROOT)).matches());
    }
    static Kind match(CharSequence text,CharSequence desc,String id,Rect b,int w,int h) {
        if(!corner(b,w,h)) return null;
        if(nonAdId(id))return null;
        String t=clean(text), d=clean(desc);
        Kind a=classify(t), c=classify(d);
        if((a==Kind.SKIP && number(d)) || (c==Kind.SKIP && number(t)))return Kind.TIMED;
        if((a==Kind.AD && number(d)) || (c==Kind.AD && number(t)))return Kind.AD;
        // 一个明确的功能名就足以否决另一个字段或资源 ID。
        if((!t.isEmpty() && a==null) || (!d.isEmpty() && c==null)) return null;
        if(a==Kind.AD || c==Kind.AD)return Kind.AD;
        if(a==Kind.TIMED || c==Kind.TIMED)return Kind.TIMED;
        if(a!=null || c!=null)return Kind.SKIP;
        return adId(id)?Kind.AD_ID:null;
    }
    static boolean allowed(Kind k,boolean marker,boolean specificId,String page,
                           boolean sensitive,boolean enhanced) {
        if(k==null || protectedPage(page)) return false;
        if(sensitive) return dedicated(page) && k==Kind.AD;
        if(k==Kind.AD) return true;
        if(k==Kind.AD_ID) return enhanced && splash(page) && (marker || dedicated(page));
        if(k==Kind.TIMED) return splash(page) || marker || specificId;
        return dedicated(page) || specificId || (marker && splash(page));
    }
}
