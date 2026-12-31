package com.az.skipad;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Objects;

/** 单一动作的控件。位置只用于筛选，最终只给控件本身发 ACTION_CLICK。 */
final class SplashButton {
    private static final String KG="com.kugou.android";
    private enum Type { NORMAL, GROUP, CARD, GDT, GDT_PARENT }
    private final Type type;
    final AccessibilityNodeInfo node;
    final Rect box;
    final Rules.Kind kind;
    private final String id,text,desc;
    private final AccessibilityNodeInfo context;
    private final AccessibilityNodeInfo[] parts;

    private SplashButton(AccessibilityNodeInfo n, Rect b, Rules.Kind k, Type type,
                         AccessibilityNodeInfo context, AccessibilityNodeInfo... parts){
        node=n;box=b;kind=k;this.type=type;this.context=context;this.parts=parts;
        id=n.getViewIdResourceName();text=Rules.clean(n.getText());desc=Rules.clean(n.getContentDescription());
    }

    static boolean belongs(AccessibilityNodeInfo n,String pkg,int window){
        return n!=null && window>=0 && n.getWindowId()==window && pkg.contentEquals(
            n.getPackageName()==null?"":n.getPackageName());
    }
    static Rect bounds(AccessibilityNodeInfo n){
        Rect r=new Rect();n.getBoundsInScreen(r);return r;
    }
    static boolean content(AccessibilityNodeInfo node){
        if(node.isEditable() || node.isPassword() || node.getCollectionInfo()!=null)return true;
        CharSequence cls=node.getClassName();
        if(cls==null)return false;
        String name=cls.toString();
        return name.endsWith("ListView") || name.endsWith("RecyclerView") ||
               name.endsWith("EditText") || name.endsWith("GridView");
    }
    private static boolean actionable(AccessibilityNodeInfo n){
        return n.isEnabled() && n.isVisibleToUser() && !content(n) && !n.isCheckable() && !n.isScrollable();
    }
    private static boolean upperRight(Rect b,int w,int h){
        return b.centerX()>=w*.68f && b.centerY()<=h*.22f;
    }
    private static boolean expandedBox(Rect b,int w,int h){
        return !b.isEmpty() && b.left>=w*.53f && b.right<=w && b.right>=w*.86f
            && b.top>=0 && b.top<=h*.12f && b.bottom<=h*.28f;
    }
    private static boolean named(AccessibilityNodeInfo n,String name,String pkg,int window){
        return belongs(n,pkg,window) && n.isVisibleToUser() && n.isEnabled()
            && name.contentEquals(n.getContentDescription()==null?"":n.getContentDescription());
    }

    /** 仅酷狗的专用开屏容器允许扩展的点击范围。普通广告卡片不能借用此规则。 */
    private static SplashButton music(AccessibilityNodeInfo n,Rect b,int w,int h,int window){
        if(!expandedBox(b,w,h) || !Rules.clean(n.getText()).isEmpty())return null;
        int count=n.getChildCount();
        String d=Rules.clean(n.getContentDescription());
        AccessibilityNodeInfo p=n.getParent();
        if(count==0){
            if(("createskipview".equals(d) || "跳过".equals(d)) && named(p,"SplashCard",KG,window))
                return new SplashButton(n,b,"跳过".equals(d)?Rules.Kind.SKIP:Rules.Kind.AD_ID,Type.CARD,p);
            if("gdtcountdownview".equals(d) && Rules.corner(b,w,h) && named(p,"GdtAdFrame",KG,window))
                return new SplashButton(n,b,Rules.Kind.AD_ID,Type.GDT,p);
        }
        if(count!=1 || !d.isEmpty() || !named(p,"GdtAdFrame",KG,window))return null;
        AccessibilityNodeInfo child=n.getChild(0);
        if(!named(child,"跳过",KG,window) || !actionable(child) || child.isClickable()
                || child.getChildCount()!=0 || !Rules.clean(child.getText()).isEmpty()
                || !n.equals(child.getParent()))return null;
        Rect c=bounds(child);
        if(!Rules.corner(c,w,h) || !upperRight(c,w,h) || !b.contains(c))return null;
        return new SplashButton(n,b,Rules.Kind.SKIP,Type.GDT_PARENT,p,child);
    }

    static SplashButton read(AccessibilityNodeInfo n,Rect b,String pkg,int window,int w,int h,boolean sensitive){
        if(!n.isClickable() || !actionable(n) || Rules.nonAdId(n.getViewIdResourceName()))return null;
        if(KG.equals(pkg)){
            SplashButton special=music(n,b,w,h,window);
            if(special!=null)return special;
        }
        if(!Rules.corner(b,w,h))return null;
        Rules.Kind label=Rules.match(n.getText(),n.getContentDescription(),n.getViewIdResourceName(),b,w,h);
        int count=n.getChildCount();
        if(count==0)return label==null?null:new SplashButton(n,b,label,Type.NORMAL,null);
        if(count>2 || sensitive || (label==null && (!Rules.clean(n.getText()).isEmpty()
                || !Rules.clean(n.getContentDescription()).isEmpty())))return null;
        // 只合并紧贴的跳过词和可选倒计时。其他操作、嵌套容器或混合文案都拒绝。
        Rect union=new Rect();
        Rules.Kind word=null;
        AccessibilityNodeInfo[] parts=new AccessibilityNodeInfo[count];
        for(int i=0;i<count;i++){
            AccessibilityNodeInfo c=parts[i]=n.getChild(i);
            if(!belongs(c,pkg,window) || !actionable(c) || c.isClickable() || c.getChildCount()!=0
                    || Rules.nonAdId(c.getViewIdResourceName())
                    || !n.equals(c.getParent()))return null;
            Rect r=bounds(c);
            if(!b.contains(r) || !Rules.corner(r,w,h))return null;
            union.union(r);
            String t=Rules.clean(c.getText()),d=Rules.clean(c.getContentDescription());
            if((Rules.number(t) && (d.isEmpty() || d.equals(t))) || (t.isEmpty() && Rules.number(d)))continue;
            Rules.Kind k=Rules.match(t,d,c.getViewIdResourceName(),r,w,h);
            if(k==null || word!=null || (k==Rules.Kind.AD_ID && count!=1))return null;
            word=k;
        }
        if(word==null || b.width()>union.width()*2 || b.height()>union.height()*2)return null;
        if(label==Rules.Kind.AD || word==Rules.Kind.AD)word=Rules.Kind.AD;
        else if(word==Rules.Kind.SKIP && (count==2 || label==Rules.Kind.TIMED))word=Rules.Kind.TIMED;
        return new SplashButton(n,b,word,Type.GROUP,null,parts);
    }
    boolean allowed(String pkg,String activity,String page,int w,int h,boolean marker,boolean launchCue,
                    boolean sensitive,boolean enhanced){
        if(Rules.protectedPage(page))return false;
        if(sensitive)return type==Type.NORMAL && Rules.allowed(kind,marker,false,page,true,enhanced);
        if(kind==Rules.Kind.AD_ID && !enhanced)return false;
        if(context!=null)return true;
        if(kind==Rules.Kind.SKIP && upperRight(box,w,h) && (launchCue
            || "com.kugou.android.app.splash.SplashActivity".equals(activity) && KG.equals(pkg)))return true;
        return Rules.allowed(kind,marker,Rules.adId(id),page,false,enhanced);
    }
    /** 某些酷狗版本同时暴露外层热区和其覆盖的倒计时按钮。只接受同一卡片里的内层。 */
    boolean preferredTo(SplashButton other){
        return type==Type.GDT && other.type==Type.CARD && other.kind==Rules.Kind.AD_ID
            && other.box.contains(box) && other.context.equals(context.getParent());
    }
    boolean fresh(String pkg,int window,int w,int h,boolean sensitive){
        if(!node.refresh() || !belongs(node,pkg,window) || !box.equals(bounds(node))
            || !text.equals(Rules.clean(node.getText())) || !desc.equals(Rules.clean(node.getContentDescription()))
            || !Objects.equals(id,node.getViewIdResourceName()))return false;
        if(context!=null && !context.refresh())return false;
        for(AccessibilityNodeInfo part:parts)if(!part.refresh())return false;
        SplashButton now=read(node,box,pkg,window,w,h,sensitive);
        return now!=null && now.type==type && now.kind==kind && Objects.equals(context,now.context)
            && java.util.Arrays.equals(parts,now.parts);
    }
    /** DCloud 会把已加载的列表留在启动广告下面。只接受同一独立开屏层中的专用控件。 */
    boolean isSeparateOverlay(String pkg,int window,int w,int h,AccessibilityNodeInfo badge){
        if(!upperRight(box,w,h) || type!=Type.NORMAL || kind==Rules.Kind.AD_ID
                || !(pkg+":id/ad_dcloud_main_skip").equals(id)
                || !(pkg+":id/ad_dcloud_main_adtext").equals(badge.getViewIdResourceName()))return false;
        AccessibilityNodeInfo layer=node.getParent();
        if(layer==null || !layer.equals(badge.getParent()))return false;
        boolean found=false;
        for(int depth=0;layer!=null && depth<16;depth++,layer=layer.getParent()){
            if(!layer.refresh() || !belongs(layer,pkg,window) || content(layer)
                    || layer.isScrollable() || !layer.isVisibleToUser())return false;
            if((pkg+":id/ad_dcloud_splash_container").equals(layer.getViewIdResourceName())){
                Rect r=bounds(layer);
                found=r.contains(box) && r.width()>=w*.90f && r.height()>=h*.80f;
            }
        }
        return found && layer==null;
    }
    String path(){
        if(context!=null)return "酷狗开屏控件";
        if(type==Type.GROUP)return "组合跳过按钮";
        return kind==Rules.Kind.AD_ID?"广告按钮标识":kind==Rules.Kind.TIMED?"倒计时跳过":"跳过控件";
    }
}
