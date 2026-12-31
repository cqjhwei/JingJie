package com.az.skipad;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import android.os.SystemClock;
import java.util.Locale;
import static com.az.skipad.SplashButton.*;
import java.util.LinkedHashMap;
import java.util.Map;

/** 仅对当前窗口中经过复核的跳过控件发 ACTION_CLICK。 */
public class SkipAdService extends AccessibilityService {
    private static final int MAX_NODES=360;
    private static final int EVENT_GAP_MS=16;
    private static final long WINDOW_MS=12000;
    private static final long COOLDOWN_MS=5000;
    private static final String PKG_WECHAT = "com.tencent.mm";
    private static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";

    // 永不生效的包名：系统界面、设置、安装器、权限控制器、Meta 安装组件，
    // 以及各家桌面启动器。桌面上显示的 App 名若包含「跳过」会被误点并形成循环。
    // 注意：不再按 OEM 前缀整类排除——com.coloros.browser 等自带浏览器
    // 有开屏广告，需要生效；设置类页面靠显式名单 + App 已改名防误点。
    private static final Set<String> EXCLUDED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.systemui",
            "com.android.settings",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.facebook.aura", // Meta 安装组件，里面显示的 apk 文件名曾被误点
            // 系统选择器/组件（v4.4：android 包名的 ResolverActivity
            // 曾开会话抓快照；这类页面没有开屏广告）
            "android",
            "com.android.intentresolver",
            "com.android.documentsui",
            "com.android.photopicker",
            "com.google.android.photopicker",
            "com.android.bluetooth",
            "com.android.nfc",
            "com.android.printspooler",
            // 桌面启动器
            "com.android.launcher",
            "com.android.launcher3",
            "com.oplus.launcher",
            "com.oneplus.launcher",
            "com.miui.home",
            "com.huawei.android.launcher",
            "com.sec.android.app.launcher",
            "com.oppo.launcher",
            "com.vivo.launcher",
            "com.bbk.launcher2",
            "com.tencent.qlauncher"
    ));

    private static final Set<String> INSTALLER_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.oplus.appdetail",
            "com.coloros.packageinstaller",
            "com.oplus.packageinstaller",
            "com.oplus.safecenter",
            "com.coloros.safecenter",
            "com.oplus.securityguard",
            "com.coloros.securityguard"
    ));

    private final Handler handler = new Handler(Looper.getMainLooper());

    private volatile String foregroundPackage, foregroundActivity, cleanupPackage;
    private String homePackage;
    private int foregroundWindow=-1;
    private final Map<String,Long> quietUntil = new LinkedHashMap<>();
    private Session current;
    private boolean initialWindow=true;
    private int bindAttempts;
    private final Runnable afterBind=()->inspectInitialWindow(null,-1);

    // 所有广告操作都在主线程。计时器只引用自身会话，不复用上一次的节点。
    private final class Session implements Runnable {
        final String pkg, activity, page;
        final int window;
        final long start=SystemClock.elapsedRealtime(), wall=System.currentTimeMillis();
        long scannedAt=-1;
        int firstNodes=-1;
        boolean sawLabel,sawCandidate,snapshot,afterSplash;
        String reason="";
        Session(String pkg,String activity,int window) {
            this.pkg=pkg; this.activity=activity; this.window=window;
            this.page=shortActivity(activity).toLowerCase(Locale.ROOT);
        }
        @Override public void run(){
            if(current!=this)return;
            handler.removeCallbacks(this);
            if(!live(this)){finish("检测结束","",false);return;}
            scannedAt=SystemClock.elapsedRealtime();
            try{scan(this);}catch(RuntimeException stale){
                finish("页面已变化","",false);
            }
            if(current!=this)return;
            long age=SystemClock.elapsedRealtime()-start;
            // 首屏立即检查。无内容事件时短时间补扫，随后快速降频。
            long gap=age<800?40:age<1800?80:age<3000?160:age<6000?400:800;
            handler.postDelayed(this,Math.max(1,Math.min(gap,WINDOW_MS-age)));
        }
        void changed(){
            if(current!=this)return;
            long now=SystemClock.elapsedRealtime();
            long gap=now-start<3000?EVENT_GAP_MS:now-start<6000?80:160;
            long wait=scannedAt+gap-now;
            if(wait<=0){run();return;}
            // 合并同一帧的事件，按上次扫描计算，不因连续刷新而无限推迟。
            handler.removeCallbacks(this);
            handler.postDelayed(this,wait);
        }
    }
    static volatile SkipAdService instance;
    static volatile boolean cleanupMode;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        // 保留历史设置，记录启动时间供诊断区显示。
        Prefs.ensureStrongModeForcedOnce(this);
        Prefs.setServiceStarted(this);
        KeepAlive.onConnected(this);
        // 解析默认桌面启动器包名并缓存，覆盖硬编码清单之外的启动器
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo info = getPackageManager()
                    .resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (info != null && info.activityInfo != null) {
                homePackage = info.activityInfo.packageName;
            }
        } catch (Exception ignored) {
            // 解析失败不影响硬编码排除清单
        }
        // 恢复绑定时，首个窗口事件可能早已发完。只接管当下活动窗口。
        if(foregroundPackage==null)afterBind.run();
        // 启动确认：让用户知道服务活着（反馈开关关时也提示）
        try {
            Toast.makeText(this, "净界已启动", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
            // Toast 失败不影响服务本身
        }
    }


    private void endInitialWindow(){
        initialWindow=false;
        handler.removeCallbacks(afterBind);
    }
    private void inspectInitialWindow(String expectedPkg,int expectedWindow){
        if(!initialWindow || current!=null || foregroundPackage!=null || cleanupMode || !Prefs.isEnabled(this))return;
        AccessibilityNodeInfo root;
        try{root=getRootInActiveWindow();}catch(RuntimeException stale){root=null;}
        if(root==null || root.getPackageName()==null || root.getWindowId()<0){
            if(instance==this && bindAttempts<4){
                handler.removeCallbacks(afterBind);
                handler.postDelayed(afterBind,40L << bindAttempts++);
            }
            return;
        }
        String pkg=root.getPackageName().toString();
        int window=root.getWindowId();
        if(expectedPkg!=null && (!pkg.equals(expectedPkg) || window!=expectedWindow))return;
        endInitialWindow();
        if(pkg.isEmpty() || sensitive(pkg) || !isEligible(pkg))return;
        foregroundPackage=pkg;foregroundWindow=window;foregroundActivity="";
        current=new Session(pkg,"",window);
        current.run();
    }
    @Override public void onInterrupt(){ stopForInput(); }
    private void detach(){
        if(instance==this){instance=null; KeepAlive.onUnbound(this);}
        handler.removeCallbacksAndMessages(null);
        finish("服务已停止","",false);
        cleanupPackage=null;
    }
    @Override public boolean onUnbind(Intent intent){ detach(); return super.onUnbind(intent); }
    @Override public void onDestroy(){ detach(); super.onDestroy(); }
    private static boolean isInstallerPackage(String pkg) {
        if (pkg == null) return false;
        String lower = pkg.toLowerCase(java.util.Locale.ROOT);
        // v4.9：任何软件商店包名一律不是安装流程，兜底也不命中
        if (!lower.contains("installer") && (lower.contains(".market") || lower.endsWith("market"))) {
            return false;
        }
        if (INSTALLER_PACKAGES.contains(pkg)) return true;
        if (lower.contains("packageinstaller") || lower.contains("installer")) {
            return true;
        }
        boolean oem = lower.startsWith("com.oplus.")
                || lower.startsWith("com.coloros.")
                || lower.startsWith("com.heytap.")
                || lower.startsWith("com.oppo.");
        return oem && (lower.contains("appdetail")
                || lower.contains("security") || lower.contains("safe"));
    }

    /**
     * 窗口变化事件的 className 是否像 Activity：排除 Dialog/PopupWindow/
     * Toast 等非页面窗口，避免它们覆盖真实 Activity 记录。
     */
    private static boolean isActivityClass(String className) {
        if (className == null || !className.contains(".")) return false;
        if (className.startsWith("android.widget.")) return false;
        if (className.startsWith("android.view.")) return false;
        if ("android.app.Dialog".equals(className)) return false;
        if ("android.app.AlertDialog".equals(className)) return false;
        if (className.contains("PopupWindow")) return false;
        if (className.contains("Toast")) return false;
        return true;
    }

    /** Activity 简短类名（诊断日志用），未知返回「未知」。 */
    private static String shortActivity(String activity) {
        if (activity == null || activity.isEmpty()) return "未知";
        int dot = activity.lastIndexOf('.');
        return dot >= 0 ? activity.substring(dot + 1) : activity;
    }

    /** 该包名当前是否允许扫描/点击。每次动作前都检查主开关。 */
    private boolean isEligible(String pkg) {
        if (cleanupMode || !Prefs.isEnabled(this)) return false;
        if (pkg.equals(getPackageName())) return false;          // 自己
        if (!Prefs.isAppSkipEnabled(this, pkg)) return false;    // 应用管理里单独关掉的 App
        if (isInstallerPackage(pkg)) return false;               // 不操作安装器
        if (EXCLUDED_PACKAGES.contains(pkg)) return false;       // 系统/启动器/权限控制器
        if (pkg.equals(homePackage)) return false;               // 默认桌面启动器
        if ((PKG_WECHAT.equals(pkg) || PKG_ALIPAY.equals(pkg))
                && !Prefs.isWechatAlipayEnabled(this)) return false; // 微信/支付宝默认不生效

        return !pkg.equals("com.oplus.settings") && !pkg.contains("permissioncontroller")
            && !pkg.endsWith(".launcher") && !pkg.endsWith(".settings");
    }
    private static boolean sensitive(String pkg) {
        return PKG_WECHAT.equals(pkg) || PKG_ALIPAY.equals(pkg);
    }
    private void pause(String pkg){
        if(pkg==null)return;
        long now=SystemClock.elapsedRealtime();
        quietUntil.entrySet().removeIf(entry->entry.getValue()<=now);
        quietUntil.put(pkg,now+COOLDOWN_MS);
    }
    private void stopForInput(){
        endInitialWindow();
        if(current!=null) pause(current.pkg);
        finish("用户操作，已停止","",false);
    }
    private boolean live(Session s){
        return current==s && s.pkg.equals(foregroundPackage) && s.window==foregroundWindow
                && s.activity.equals(foregroundActivity) && isEligible(s.pkg)
                && SystemClock.elapsedRealtime()-s.start<WINDOW_MS;
    }
    private void finish(String result,String why,boolean enhanced){
        Session s=current;
        if(s==null)return;
        current=null;
        handler.removeCallbacks(s);
        if(!s.sawCandidate && !s.sawLabel && !Rules.splash(s.page))return;
        if(why.isEmpty() && !s.reason.isEmpty())why=s.reason;
        if(why.isEmpty() && s.sawLabel && !s.sawCandidate)why="有广告标识，未找到跳过控件";
        Prefs.setLastDetect(this,s.pkg,result);
        Prefs.addDiagnostic(this,s.wall,s.pkg,shortActivity(s.activity),s.activity.isEmpty()?"首窗补查":"开屏",
            s.firstNodes,s.sawLabel,s.sawCandidate,enhanced?1:0,0,result,why);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e){
        if(e==null)return;
        int type=e.getEventType();
        if(type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                type==AccessibilityEvent.TYPE_VIEW_CLICKED){
            CharSequence source=e.getPackageName();
            if(source!=null && (source.toString().endsWith(".settings")
                    || "com.android.permissioncontroller".contentEquals(source)))
                KeepAlive.settingsVisible(this);
        }
        if(type==AccessibilityEvent.TYPE_VIEW_SCROLLED ||
           type==AccessibilityEvent.TYPE_VIEW_CLICKED ||
           type==AccessibilityEvent.TYPE_VIEW_LONG_CLICKED ||
           type==AccessibilityEvent.TYPE_TOUCH_INTERACTION_START){
            stopForInput();
            return;
        }
        String pkg=e.getPackageName()==null?"":e.getPackageName().toString();
        int wid=e.getWindowId();
        if(type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED){
            if(current!=null && current.pkg.equals(pkg) && current.window==wid) current.changed();
            else if(initialWindow && wid>=0 && !pkg.isEmpty() && !sensitive(pkg) && isEligible(pkg))
                inspectInitialWindow(pkg,wid);
            return;
        }
        if(type!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return;
        String name=e.getClassName()==null?"":e.getClassName().toString();
        if("android.widget.Toast".equals(name))return;
        if(current!=null && current.pkg.equals(pkg) && current.window==wid
                && ("android.widget.FrameLayout".equals(name) || "android.view.View".equals(name))){
            current.changed();return;
        }
        endInitialWindow();
        boolean change=!pkg.equals(foregroundPackage);
        // 只让已开始的首屏检测跨一次启动页切换，不在普通应用内导航时重新启动。
        boolean enteringMain=!change && wid!=foregroundWindow && current!=null && SystemClock.elapsedRealtime()-current.start<4000
            && (Rules.splash(current.page) || current.activity.isEmpty());
        boolean same=!change && wid==foregroundWindow && name.equals(foregroundActivity);
        foregroundPackage=pkg; foregroundActivity=name; foregroundWindow=wid;
        if(change) cleanupPackage=null;
        if(same && !cleanupMode){
            if(current!=null)current.changed();
            return; // 不因同一页面的重复事件续期或重开
        }
        finish("页面已切换","",false);
        if(cleanupMode || pkg.isEmpty() || wid<0 || !isActivityClass(name))return;
        if(change && !EXCLUDED_PACKAGES.contains(pkg) && !pkg.equals(homePackage)
                && !pkg.equals(getPackageName()) && !isInstallerPackage(pkg)) Prefs.recordRecentApp(this,pkg);
        String page=shortActivity(name).toLowerCase(Locale.ROOT);
        if(!isEligible(pkg) || Rules.protectedPage(page) ||
            (!change && !enteringMain && !Rules.splash(page)) || (sensitive(pkg) && !Rules.dedicated(page)))return;
        Long until=quietUntil.get(pkg);
        if(until!=null && until>SystemClock.elapsedRealtime())return;
        current=new Session(pkg,name,wid);
        current.afterSplash=enteringMain && !Rules.splash(page);
        current.run();
    }
    private static boolean nav(CharSequence t){
        if(t==null || t.length()>5)return false;
        switch(t.toString()){
            case "首页": case "我的": case "发现": case "通讯录": case "微信":
            case "我": case "消息": case "购物车": case "朋友": case "视频": return true;
            default: return false;
        }
    }
    private static boolean marker(AccessibilityNodeInfo n,boolean distinctive) {
        String t=Rules.clean(n.getText()),d=Rules.clean(n.getContentDescription());
        return distinctive?Rules.launchCue(t)||Rules.launchCue(d):Rules.adMarker(t)||Rules.adMarker(d);
    }
    private static boolean landingCue(AccessibilityNodeInfo n,Rect b,int w,int h){
        if(b.isEmpty() || b.centerX()<w*.20f || b.centerX()>w*.80f || b.bottom<h*.60f)return false;
        return Rules.landingCue(Rules.clean(n.getText())) || Rules.landingCue(Rules.clean(n.getContentDescription()));
    }
    private boolean permitted(Session s,SplashButton hit,int w,int h,AccessibilityNodeInfo badge){
        if(s.afterSplash && badge==null)return false;
        boolean cue=badge!=null && (marker(badge,true) || landingCue(badge,bounds(badge),w,h));
        return hit.allowed(s.pkg,s.activity,s.page,w,h,badge!=null,cue,
            sensitive(s.pkg),Prefs.isStrongModeEnabled(this));
    }
    private void scan(Session s){
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(root==null)return;
        if(!belongs(root,s.pkg,s.window)){
            // 冷启动通知有时比活动根节点先到。短暂等待新根，绝不操作旧窗口。
            if(s.firstNodes>=0 || SystemClock.elapsedRealtime()-s.start>=400)
                finish("窗口不匹配","",false);
            return;
        }
        DisplayMetrics dm=getResources().getDisplayMetrics();
        int w=dm.widthPixels,h=dm.heightPixels;
        if(w<=0 || h<=0)return;
        ArrayDeque<AccessibilityNodeInfo> todo=new ArrayDeque<>();
        todo.push(root);
        int visited=0,tabs=0;
        SplashButton hit=null;
        AccessibilityNodeInfo badge=null;
        boolean inList=false;
        boolean sensitive=sensitive(s.pkg);
        while(!todo.isEmpty()){
            AccessibilityNodeInfo n=todo.pop();
            if(++visited>MAX_NODES || n.getChildCount()>MAX_NODES-visited-todo.size()){
                finish("页面节点过多","",false);return;
            }
            if(!belongs(n,s.pkg,s.window))continue;
            if(n.isVisibleToUser()){
                Rect b=bounds(n);
                if(content(n) || (b.centerY()>h*.78 && (nav(n.getText()) || nav(n.getContentDescription())) && ++tabs>=2)){
                    if(n.isEditable() || n.isPassword() || sensitive){finish("已进入内容页","",false);return;}
                    inList=true;
                }
                // 落地页提示仅提供环境证据，永远不把这段提示当作点击目标。
                if(!sensitive && landingCue(n,b,w,h) && (badge==null || !marker(badge,true)))badge=n;
                if(Rules.corner(b,w,h)){
                    if(marker(n,false) && (badge==null || marker(n,true)
                            || (s.pkg+":id/ad_dcloud_main_adtext").equals(n.getViewIdResourceName())))badge=n;
                    if(!n.isClickable() && Rules.match(n.getText(),n.getContentDescription(),n.getViewIdResourceName(),b,w,h)!=null){
                        s.sawCandidate=true;
                        s.reason="跳过文字没有可核验的点击控件";
                    }
                }
                SplashButton next=SplashButton.read(n,b,s.pkg,s.window,w,h,sensitive);
                if(next!=null){
                    s.sawCandidate=true;
                    if(hit==null || next.preferredTo(hit))hit=next;
                    else if(!hit.preferredTo(next)){finish("多个候选，未操作","",false);return;}
                    // 组合按钮的全部子项已逐一校验，不再作为相互独立的候选。
                    continue;
                }
            }
            for(int i=n.getChildCount()-1;i>=0;--i){
                AccessibilityNodeInfo child=n.getChild(i);
                if(child!=null)todo.push(child);
            }
        }
        if(s.firstNodes<0)s.firstNodes=visited;
        s.sawLabel|=badge!=null;
        if(inList && (hit==null || badge==null || !hit.isSeparateOverlay(s.pkg,s.window,w,h,badge))){
            finish("已进入内容页","",false);return;
        }
        if(hit!=null && permitted(s,hit,w,h,badge)){
            click(s,root,hit,w,h,badge,inList);
        }else{
            if(hit!=null)s.reason="缺少开屏依据或相应模式未开启";
            if(!s.snapshot && badge!=null && marker(badge,false) && Rules.splash(s.page) && !sensitive
                    && Prefs.saveSnapshots(this) && !Snapshot.isNoisePackage(s.pkg)
                    && !Snapshot.isNoiseActivity(s.activity) && live(s)){
                s.snapshot=true;
                Snapshot.capture(this,root,s.pkg,s.activity);
            }
        }
    }
    private void click(Session s,AccessibilityNodeInfo root,SplashButton hit,int w,int h,
                       AccessibilityNodeInfo badge,boolean inList){
        if(badge!=null && (!badge.refresh() || !belongs(badge,s.pkg,s.window) || !badge.isVisibleToUser()
                || (!(Rules.corner(bounds(badge),w,h) && marker(badge,false))
                    && !landingCue(badge,bounds(badge),w,h))))badge=null;
        if(!hit.fresh(s.pkg,s.window,w,h,sensitive(s.pkg)) || (inList &&
            (badge==null || !hit.isSeparateOverlay(s.pkg,s.window,w,h,badge)))){
            s.reason="点击前控件发生变化";return;
        }
        AccessibilityNodeInfo fresh=getRootInActiveWindow();
        if(!belongs(fresh,s.pkg,s.window) || !root.equals(fresh) || !live(s)
                || !permitted(s,hit,w,h,badge)){
            finish("窗口或设置已变化","",false);return;
        }
        // 单次尝试。无论目标是否受理，都没有坐标补点或下一轮连点。
        pause(s.pkg);
        boolean ok=hit.node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        String route=hit.path();
        long elapsed=SystemClock.elapsedRealtime()-s.start;
        finish(ok?"已请求跳过":"按钮未响应",route+" · "+elapsed+" ms",hit.kind==Rules.Kind.AD_ID);
        if(ok){
            Prefs.addLog(this,s.pkg,route);
            notifySkipped();
        }
    }
    private void notifySkipped() {
        if (!Prefs.isFeedbackEnabled(this)) return;
        handler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(SkipAdService.this, "已点击跳过",
                            Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {
                    // Toast 失败不影响跳过本身
                }
            }
        });
        try {
            Vibrator vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createOneShot(
                        60, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {
            // 震动失败不影响跳过本身
        }
    }


    // 系统清理仅在用户启动任务并确认预期的前台包后可操作。
    String fgPackage(){return foregroundPackage;}
    String fgActivity(){return foregroundActivity;}
    boolean bindCleanup(String pkg){
        cleanupPackage=null;
        if(!cleanupMode || pkg==null || !pkg.equals(foregroundPackage)
                || !belongs(getRootInActiveWindow(),pkg,foregroundWindow)) return false;
        cleanupPackage=pkg;
        return true;
    }
    AccessibilityNodeInfo rootNode(){
        String pkg=cleanupPackage;
        if(!cleanupMode || pkg==null || !pkg.equals(foregroundPackage))return null;
        try{
            AccessibilityNodeInfo root=getRootInActiveWindow();
            return belongs(root,pkg,foregroundWindow)?root:null;
        }catch(RuntimeException ex){return null;}
    }
    private boolean cleanupAction(AccessibilityNodeInfo n,int action){
        String pkg=cleanupPackage;
        return pkg!=null && belongs(n,pkg,foregroundWindow) && n.refresh()
                && n.isVisibleToUser() && n.isEnabled() && !n.isPassword()
                && belongs(n,pkg,foregroundWindow) && belongs(rootNode(),pkg,n.getWindowId())
                && n.performAction(action);
    }
    boolean tapNode(AccessibilityNodeInfo node){
        if(node==null || rootNode()==null)return false;
        String text=String.valueOf(node.getText()),desc=String.valueOf(node.getContentDescription());
        boolean checked=node.isChecked();
        Rect b=bounds(node);
        if(!node.refresh() || !node.isEnabled() || !node.isVisibleToUser()
            || !text.equals(String.valueOf(node.getText())) || !desc.equals(String.valueOf(node.getContentDescription()))
            || node.isChecked()!=checked || !b.equals(bounds(node)))return false;
        for(int i=0;i<4 && node!=null;i++,node=node.getParent()){
            if(node.isScrollable() || node.isEditable() || !node.isEnabled())return false;
            if(node.isClickable())return cleanupAction(node,AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }
    boolean swipeUp(){
        AccessibilityNodeInfo root=rootNode();
        if(root==null)return false;
        ArrayDeque<AccessibilityNodeInfo> queue=new ArrayDeque<>();
        queue.add(root);
        for(int i=0;i<MAX_NODES && !queue.isEmpty();i++){
            AccessibilityNodeInfo n=queue.remove();
            if(n.isScrollable() && n.isVisibleToUser())return cleanupAction(n,AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            for(int j=0;j<n.getChildCount() && queue.size()<MAX_NODES;j++){
                AccessibilityNodeInfo c=n.getChild(j);
                if(c!=null)queue.add(c);
            }
        }
        return false;
    }
    boolean pressBack(){return rootNode()!=null && performGlobalAction(GLOBAL_ACTION_BACK);}
}
