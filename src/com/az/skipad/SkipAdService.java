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
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Map;

/** 仅对当前窗口中经过复核的跳过控件发 ACTION_CLICK。 */
public class SkipAdService extends AccessibilityService {
    private static final int MAX_NODES=360;
    private static final int EVENT_GAP_MS=32;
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

    // 所有广告操作都在主线程。计时器只引用自身会话，不复用上一次的节点。
    private final class Session implements Runnable {
        final String pkg, activity, page;
        final int window;
        final long start=SystemClock.elapsedRealtime(), wall=System.currentTimeMillis();
        long scannedAt=-1;
        int firstNodes=-1;
        boolean sawLabel,sawCandidate,snapshot;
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
            long gap=age<1200?80:age<3000?160:age<6000?400:800;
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
        // 启动确认：让用户知道服务活着（反馈开关关时也提示）
        try {
            Toast.makeText(this, "净界已启动", Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
            // Toast 失败不影响服务本身
        }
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
        Prefs.setLastDetect(this,s.pkg,result);
        Prefs.addDiagnostic(this,s.wall,s.pkg,shortActivity(s.activity),"开屏",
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
            return;
        }
        if(type!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return;
        String name=e.getClassName()==null?"":e.getClassName().toString();
        boolean change=!pkg.equals(foregroundPackage);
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
            (!change && !Rules.splash(page)) || (sensitive(pkg) && !Rules.dedicated(page)))return;
        Long until=quietUntil.get(pkg);
        if(until!=null && until>SystemClock.elapsedRealtime())return;
        current=new Session(pkg,name,wid);
        current.run();
    }
    private static boolean belongs(AccessibilityNodeInfo n,String pkg,int window){
        return n!=null && window>=0 && n.getWindowId()==window && pkg.contentEquals(
            n.getPackageName()==null?"":n.getPackageName());
    }
    private static Rect bounds(AccessibilityNodeInfo node){
        Rect r=new Rect();
        node.getBoundsInScreen(r);
        return r;
    }
    private static boolean content(AccessibilityNodeInfo node){
        if(node.isEditable() || node.isPassword() || node.getCollectionInfo()!=null)return true;
        CharSequence cls=node.getClassName();
        if(cls==null)return false;
        String name=cls.toString();
        return name.endsWith("ListView") || name.endsWith("RecyclerView") ||
               name.endsWith("EditText") || name.endsWith("GridView");
    }
    private static boolean nav(CharSequence t){
        if(t==null || t.length()>5)return false;
        switch(t.toString()){
            case "首页": case "我的": case "发现": case "通讯录": case "微信":
            case "我": case "消息": case "购物车": case "朋友": case "视频": return true;
            default: return false;
        }
    }
    private static boolean actionable(AccessibilityNodeInfo n){
        return n.isEnabled() && n.isVisibleToUser() && !n.isEditable() && !n.isPassword()
                && !n.isCheckable() && !n.isScrollable();
    }
    private static final class Hit {
        final AccessibilityNodeInfo n;
        final Rect box;
        final String id,text,desc;
        final Rules.Kind kind;
        Hit(AccessibilityNodeInfo n,Rect b,Rules.Kind k){
            this.n=n; box=b; kind=k; id=n.getViewIdResourceName();
            text=Rules.clean(n.getText()); desc=Rules.clean(n.getContentDescription());
        }
        boolean same(){
            return n.refresh() && actionable(n) && box.equals(bounds(n))
                && text.equals(Rules.clean(n.getText())) && desc.equals(Rules.clean(n.getContentDescription()))
                && Objects.equals(id,n.getViewIdResourceName());
        }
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
        Hit hit=null;
        boolean ad=false;
        while(!todo.isEmpty()){
            AccessibilityNodeInfo n=todo.pop();
            if(++visited>MAX_NODES || n.getChildCount()>MAX_NODES-visited-todo.size()){
                finish("页面节点过多","",false);return;
            }
            if(!belongs(n,s.pkg,s.window))continue;
            if(n.isVisibleToUser()){
                Rect b=bounds(n);
                if(content(n) || (b.centerY()>h*.78 && (nav(n.getText()) || nav(n.getContentDescription())) && ++tabs>=2)){
                    finish("已进入内容页","",false);return;
                }
                if(Rules.corner(b,w,h) && !b.isEmpty()){
                    if(Rules.adMarker(Rules.clean(n.getText())) || Rules.adMarker(Rules.clean(n.getContentDescription())))ad=true;
                    Rules.Kind kind=Rules.match(n.getText(),n.getContentDescription(),n.getViewIdResourceName(),b,w,h);
                    if(kind!=null && actionable(n)){
                        if(hit!=null){finish("多个候选，未操作","",false);return;}
                        hit=new Hit(n,b,kind);
                    }
                }
            }
            for(int i=n.getChildCount()-1;i>=0;--i){
                AccessibilityNodeInfo child=n.getChild(i);
                if(child!=null)todo.push(child);
            }
        }
        if(s.firstNodes<0)s.firstNodes=visited;
        s.sawLabel|=ad; s.sawCandidate|=hit!=null;
        if(hit!=null && Rules.allowed(hit.kind,ad,Rules.adId(hit.id),s.page,sensitive(s.pkg),Prefs.isStrongModeEnabled(this))){
            click(s,root,hit,w,h,ad);
        }else if(!s.snapshot && ad && Rules.splash(s.page) && !sensitive(s.pkg)
                && Prefs.saveSnapshots(this) && !Snapshot.isNoisePackage(s.pkg)
                && !Snapshot.isNoiseActivity(s.activity) && live(s)){
            s.snapshot=true;
            Snapshot.capture(this,root,s.pkg,s.activity);
        }
    }
    private void click(Session s,AccessibilityNodeInfo root,Hit hit,int w,int h,boolean marker){
        AccessibilityNodeInfo target=hit.n;
        if(!belongs(target,s.pkg,s.window))return;
        // 可点击的卡片可能包含子文案和多个操作，不作为纯跳过按钮处理。
        if(target.getChildCount()!=0)return;
        if(!target.isClickable()){
            // 只接受单子节点、大小紧贴按钮、没有其他功能文案的直接容器。
            AccessibilityNodeInfo p=target.getParent();
            if(p==null || !p.refresh() || !belongs(p,s.pkg,s.window) || !actionable(p)
                || !p.isClickable() || p.getChildCount()!=1 || !target.equals(p.getChild(0))
                || p.getText()!=null || p.getContentDescription()!=null || sensitive(s.pkg))return;
            Rect b=bounds(p);
            if(!Rules.corner(b,w,h) || !b.contains(hit.box) || b.width()>hit.box.width()*2
                    || b.height()>hit.box.height()*2)return;
            target=p;
        }
        AccessibilityNodeInfo fresh=getRootInActiveWindow();
        if(!belongs(fresh,s.pkg,s.window) || !root.equals(fresh) || !target.isClickable() || !live(s)
                || !Rules.allowed(hit.kind,marker,Rules.adId(hit.id),s.page,sensitive(s.pkg),Prefs.isStrongModeEnabled(this))){
            finish("窗口或设置已变化","",false);return;
        }
        if(!hit.same() || !belongs(hit.n,s.pkg,s.window) || hit.n.getChildCount()!=0)return;
        if(target==hit.n){
            if(!target.isClickable())return;
        }else if(hit.n.isClickable() || !target.equals(hit.n.getParent()))return;
        // 单次尝试。无论目标是否受理，都没有坐标补点或下一轮连点。
        pause(s.pkg);
        boolean ok=target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        String route=hit.kind==Rules.Kind.AD_ID?"广告按钮标识":hit.kind==Rules.Kind.TIMED?"倒计时跳过":"跳过控件";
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
