package com.az.skipad;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在本机识别开屏广告。系统安装和安全提示始终交还用户。 */
public class SkipAdService extends AccessibilityService {

    private static final long SCAN_WINDOW_MS = 30_000;        // 打开 App 后监控窗口
    private static final long POPUP_WINDOW_MS = 8_000;        // 插屏/弹窗短会话窗口
    private static final long BURST_PHASE_MS = 3_000;         // 会话前 3 秒加密重扫（v3.3 提速）
    private static final long FAST_PHASE_MS = 10_000;         // 会话前 10 秒快速重扫
    private static final long RESCAN_BURST_MS = 200;          // 前 3 秒重扫间隔
    private static final long RESCAN_FAST_MS = 500;           // 快速阶段重扫间隔
    private static final long RESCAN_SLOW_MS = 1_000;         // 10 秒后重扫间隔
    private static final long CONTENT_SCAN_THROTTLE_MS = 200; // 内容变化触发扫描的节流
    private static final long MIN_CLICK_INTERVAL_MS = 3_000;  // 同包名点击间隔
    private static final long SUPPRESS_AFTER_CLICK_MS = 5_000; // 点成功后抑制时长
    private static final long STRONG_RECHECK_MS = 1_000;      // 强力序列每点后复查间隔
    private static final int STRONG_MAX_CLICKS = 12;          // 强力序列最多点数
    private static final long STRONG_MAX_DURATION_MS = 15_000; // 强力序列最长持续
    private static final int AD_LABEL_MAX_NODES = 120;        // 节点数 < 此值才按标签强力点
    private static final long COORD_WINDOW_MS = 10_000;       // v3.6 坐标点击只允许开屏前 10 秒
    private static final long GENERIC_WINDOW_MS = 15_000;     // v3.6 通用规则常规窗口（开屏特征共现可延长）
    private static final int SPLASH_MAX_NODES = 120;          // 开屏期判定节点数上限
    private static final int BLIND_SPARSE_NODES = 35;         // 无开屏 Activity 时盲点要求极稀疏
    private static final long[] BLIND_DELAYS_MS = {1_500, 3_000, 5_000}; // 盲点兜底时点
    private static final int BLIND_MAX_NODES = 150;           // 节点数 < 此值才盲点
    private static final int MAX_NODES = 3000;                // 单次扫描节点上限
    private static final long SNAPSHOT_FIRST_DELAY_MS = 1_000;  // 首次抓快照时点（v3.4 提前）
    private static final long SNAPSHOT_SECOND_DELAY_MS = 3_500; // 第二张快照时点（页面变了才抓）
    // 掌阅坐标规则（v3.4）：WelcomeActivity 节点很少时点左下跳过圆圈
    private static final String PKG_IREADER = "com.chaozh.iReaderFree";
    private static final int IREADER_MAX_NODES = 40;          // 节点总数 <= 此值才坐标点（22:12 快照 23 节点）
    private static final int IREADER_MAX_CLICKS = 2;          // 每会话最多点 2 次
    private static final long IREADER_FIRST_DELAY_MS = 1_000; // 会话开始后至少 1 秒才首点
    private static final long IREADER_CLICK_INTERVAL_MS = 1_000; // 两次间隔 1 秒
    private static final float IREADER_TAP_X = 0.11f;         // 左下跳过圆圈（截图证据）
    private static final float IREADER_TAP_Y = 0.76f;         // 22:12 快照左下可点击 View 中心约 y=0.77

    // 强力序列点击位置轮换（屏宽/屏高比例）：只点右上角一带。
    // v3.6 去掉左下角轮换——左下是底部导航/功能区，通用强力点
    // 那里误点风险高；掌阅左下跳过有专属坐标规则单独处理。
    private static final float[][] STRONG_POSITIONS = {
            {0.88f, 0.085f}, {0.84f, 0.065f}, {0.90f, 0.06f}, {0.82f, 0.10f}
    };

    // 信息流类 App（抖音/微博/小红书/头条/快手/B站/知乎）：应用内
    // 页面节点稀疏、广告标签常驻信息流，通用规则与盲点要求更严
    // （必须广告标签或开屏 Activity 共现）。这是全局策略的加强档，
    // 不是只针对这几个 App 打补丁——所有 App 都走同一套门控。
    private static final Set<String> FEED_PACKAGES = new HashSet<>(Arrays.asList(
            "com.ss.android.ugc.aweme",       // 抖音
            "com.sina.weibo",                 // 微博
            "com.xingin.xhs",                 // 小红书
            "com.ss.android.article.news",    // 今日头条
            "com.smile.gifmaker",             // 快手
            "com.kuaishou.nebula",
            "tv.danmaku.bili",                // 哔哩哔哩
            "com.zhihu.android"               // 知乎
    ));

    // 底部导航标签：底部区域出现 >=3 个即判定已进首页/内容页
    private static final Set<String> BOTTOM_NAV_LABELS = new HashSet<>(Arrays.asList(
            "首页", "发现", "消息", "我", "我的", "视频", "关注", "推荐",
            "商城", "购物车", "订单", "朋友", "同城", "直播", "发布"
    ));
    // 明确功能入口文字：坐标点位/右上启发式命中这些一律不点
    private static final String[] ACTION_LABELS = {
            "搜索", "发布", "发微博", "写微博", "消息", "通知", "分享",
            "更多", "菜单", "相机", "扫一扫", "客服", "设置", "签到",
            "关注", "点赞", "评论", "收藏", "下载", "返回", "筛选"
    };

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

    // 右上角节点启发式要避开的文字：点了会跳落地页/开通页，不是跳过钮
    private static final String[] TOP_RIGHT_AVOID = {
            "进入", "SVIP", "会员", "开通", "搜索", "发布", "发微博",
            "写微博", "消息", "通知", "分享", "更多", "菜单", "相机",
            "扫一扫", "客服", "设置", "签到"
    };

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
    private final Map<String, Long> lastClickMs = new HashMap<>();
    private final Map<String, Long> suppressUntilMs = new HashMap<>();

    private String foregroundPackage;   // 当前前台包名
    private String foregroundActivity;  // 当前前台 Activity 类名（窗口变化事件记录）
    private String homePackage;         // 默认桌面启动器包名（连接时解析缓存）
    private String sessionPackage;      // 正在监控扫描的包名
    private String sessionActivity;     // 本会话 Activity 类名（规则限定/快照/诊断用）
    private int snapshotCount;          // 本会话已抓快照数（v3.4 每会话最多 2 张）
    private String snapshotFirstActivity; // 首次抓快照时的 Activity（第二张比对用）
    private Runnable snapshotRunnable;  // 首次快照抓取定时器
    private Runnable snapshotSecondRunnable; // 第二张快照抓取定时器
    private int iReaderCoordClicks;     // 本会话掌阅坐标点击次数（最多 2）
    private long lastIReaderCoordMs;    // 上次掌阅坐标点击时间
    private long sessionStartMs;        // 扫描窗口开始时间
    private long sessionWindowMs;       // 本会话窗口时长（30 秒开屏 / 8 秒弹窗）
    private boolean sessionIsPopup;     // 本会话是否为插屏/弹窗短会话
    private int sessionGeneration;      // 会话代次，防旧会话的延迟盲点串到新会话
    private long lastContentScanMs;     // 上次内容变化触发扫描时间
    private long lastScanAtMs;          // v4.6 上次实际扫描时间（双路触发去重）
    private Runnable rescanRunnable;    // 主动重扫定时器
    private boolean sessionResultWritten; // 本会话结果是否已写入「最近检测」
    private boolean lastScanAdLabel;    // 最近一次 collectCandidates 是否检出广告标签
    private int lastScanNodeCount = -1; // 最近一次实际扫描的节点总数
    private int lastScanSequence;       // 实际扫描计数，盲点前确认复扫真的发生了

    // 本会话诊断状态（会话结束时写入最近 8 次诊断记录）
    private int diagFirstNodeCount = -1; // 首次实际扫描的节点总数
    private boolean diagSkipTextSeen;    // 是否检出过跳过/关闭文字候选
    private int diagBlindClicks;         // 盲点兜底次数
    private String diagResult;           // 成功结果；为空表示结束时记未找到
    private boolean diagWritten;         // 本会话诊断是否已写入
    private final List<String> diagClickPaths = new ArrayList<>(); // 本会话每次点击触发路径
    private boolean lastScanContentLikely; // 最近一次扫描是否像首页/内容页
    private int lastScanClickableCount;    // 最近一次扫描可点击节点数（快照门控用）
    private int lastScanLongTextCount;     // 最近一次扫描长文本节点数（快照门控用）
    private int lastIReaderTapX = -1;    // 掌阅左下可点击节点中心（快照证据，-1=用固定坐标）
    private int lastIReaderTapY = -1;
    private String strongStartActivity;  // 强力序列开始时 Activity（复查防串页）
    private String lastStrongClickKind = "强力坐标右上"; // 强力最近一次点击方式

    // 强力模式会话状态
    private boolean adLabelSeenEver;    // 本会话是否检出过「广告」标签
    private int strongClicks;           // 本会话强力点击次数（最多 12）
    private long strongStartMs;         // 强力序列开始时间（最长持续 15 秒）
    private int lastStrongPosIndex;     // 上次强力点击位置下标（2=左下角）
    private boolean strongSequenceRunning; // 强力序列是否进行中
    private Runnable strongRunnable;    // 强力序列复查定时器
    private final List<Runnable> blindRunnables = new ArrayList<>(); // 盲点兜底定时器

    // ---------- 系统广告清理桥接（v3.0） ----------
    // 清理引擎（Cleanup.java）在后台线程里借无障碍服务读屏、点开关：
    // shell 负责直达设置页/挂起组件，无障碍负责认开关文字、读状态、点击回读
    // （肉呆去广告用 ADB+uiautomator 做同样的事，我们已有无障碍，更快）。
    // cleanupMode 打开期间暂停开屏跳过会话，只追踪前台包名/Activity，
    // 避免清理途中点到「跳过」类文字干扰流程。
    static volatile SkipAdService instance;
    static volatile boolean cleanupMode;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        // 1.8 首次运行强制开一次强力模式；记录启动时间供诊断区显示。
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

    @Override
    public void onInterrupt() {
        // 无需处理
    }

    private void detach(){
        if(instance==this){ instance=null; KeepAlive.onUnbound(this); }
        handler.removeCallbacksAndMessages(null);
        endSession();
    }
    @Override public boolean onUnbind(Intent intent){ detach(); return super.onUnbind(intent); }
    @Override public void onDestroy(){ detach(); super.onDestroy(); }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        int type = event.getEventType();

        if (cleanupMode) {
            // 系统广告清理进行中：只追踪前台，不启跳过会话、不扫描
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                CharSequence classCs = event.getClassName();
                String activity = classCs == null ? null : classCs.toString();
                if (!pkg.equals(foregroundPackage)) {
                    foregroundPackage = pkg;
                    foregroundActivity = isActivityClass(activity) ? activity : null;
                } else if (isActivityClass(activity)) {
                    foregroundActivity = activity;
                }
            }
            return;
        }

        if (isInstallerPackage(pkg) || "com.android.settings".equals(pkg)
                || "com.oplus.settings".equals(pkg) || pkg.contains("permissioncontroller")) {
            if (sessionPackage!=null) endSession();
            foregroundPackage=pkg;
            foregroundActivity=null;
            return;
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // 记录 Activity 类名（GKD 式按页面限定规则、快照/诊断都要用）。
            // 弹窗/Toast 等非 Activity 窗口的 className 不覆盖。
            CharSequence classCs = event.getClassName();
            String activity = classCs == null ? null : classCs.toString();
            boolean activityLike = isActivityClass(activity);
            if (activityLike) foregroundActivity = activity;
            if (pkg.equals(foregroundPackage)) {
                if (PKG_IREADER.equals(pkg) && pkg.equals(sessionPackage)
                        && iReaderCoordClicks > 0 && activityLike
                        && activity != null
                        && !activity.contains("WelcomeActivity")) {
                    // 掌阅坐标点后离开 WelcomeActivity = 跳过生效
                    // （或广告自然播完），记成功收尾，继续监控的
                    // 要求已满足，不再等会话超时记未找到。
                    iReaderCoordSuccess(pkg);
                    return;
                }
                if (pkg.equals(sessionPackage) && (inScanWindow() || strongSequenceRunning)) {
                    // 监控会话进行中：更新 Activity，顺手扫一次
                    if (activityLike) sessionActivity = activity;
                    if (inScanWindow()) scan();
                } else if (isEligible(pkg)) {
                    // 插屏/弹窗广告拦截：同 App 内新页面/弹窗出现，
                    // 会话已结束且不在抑制期，重启 8 秒短会话继续检测
                    startSession(pkg, POPUP_WINDOW_MS);
                }
                return;
            }
            foregroundPackage = pkg;
            if (!activityLike) foregroundActivity = null;
            if (!EXCLUDED_PACKAGES.contains(pkg) && !pkg.equals(homePackage)
                    && !pkg.equals(getPackageName())) {
                Prefs.recordRecentApp(this, pkg); // 应用管理列表（关掉的也记，方便再打开）
            }
            if (isEligible(pkg)) {
                startSession(pkg, SCAN_WINDOW_MS);
            } else {
                endSession();
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            // 跳过按钮可能延迟 1–2 秒出现，或倒计时数字后才变「跳过」，
            // 靠内容变化事件在窗口内反复扫（节流 200ms 防烧 CPU）。
            if (!pkg.equals(sessionPackage) || !inScanWindow()) return;
            long now = System.currentTimeMillis();
            if (now - lastContentScanMs < CONTENT_SCAN_THROTTLE_MS) return;
            lastContentScanMs = now;
            scan();
        }
    }

    private static boolean isInstallerPackage(String pkg) {
        if (pkg == null) return false;
        String lower = pkg.toLowerCase(java.util.Locale.ROOT);
        // v4.9：任何软件商店包名一律不是安装流程，兜底也不命中
        if (lower.contains(".market") || lower.endsWith("market")) {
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
        Long suppress = suppressUntilMs.get(pkg);
        if (suppress != null && System.currentTimeMillis() < suppress) return false;
        return true;
    }

    private boolean inScanWindow() {
        return sessionPackage != null
                && System.currentTimeMillis() - sessionStartMs <= sessionWindowMs;
    }

    /** 强力序列是否还在可执行窗口内（序列开始后 15 秒内）。 */
    private boolean inSequenceWindow() {
        return sessionPackage != null && strongSequenceRunning
                && System.currentTimeMillis() - strongStartMs <= STRONG_MAX_DURATION_MS;
    }

    private void startSession(String pkg, long windowMs) {
        // 直接切到另一个 App 时上个会话没走 endSession，先把它的
        // 最近检测（仅开屏长会话）和诊断记录补上，再开始新会话。
        finalizeSessionRecords();
        stopStrongTimers();
        sessionPackage = pkg;
        sessionActivity = foregroundActivity;
        snapshotCount = 0;
        snapshotFirstActivity = null;
        iReaderCoordClicks = 0;
        lastIReaderCoordMs = 0;
        sessionStartMs = System.currentTimeMillis();
        sessionWindowMs = windowMs;
        sessionIsPopup = windowMs == POPUP_WINDOW_MS;
        sessionGeneration++;
        final int generation = sessionGeneration;
        sessionResultWritten = false;
        lastScanAdLabel = false;
        lastScanNodeCount = -1;
        lastScanSequence = 0;
        lastScanAtMs = 0; // 冷启动首扫不被去重节流挡住
        diagFirstNodeCount = -1;
        diagSkipTextSeen = false;
        diagBlindClicks = 0;
        diagResult = null;
        diagWritten = false;
        diagClickPaths.clear();
        lastScanContentLikely = false;
        lastScanClickableCount = 0;
        lastScanLongTextCount = 0;
        lastIReaderTapX = -1;
        lastIReaderTapY = -1;
        strongStartActivity = null;
        adLabelSeenEver = false;
        strongClicks = 0;
        strongSequenceRunning = false;
        scan();
        // 首次扫描可能已经点中并结束会话；只有会话还活着才挂定时器。
        if (pkg.equals(sessionPackage) && generation == sessionGeneration) {
            scheduleRescan();
            if (!sessionIsPopup) {
                scheduleBlindChecks(pkg, generation); // 盲点只用于开屏长会话
                if (Prefs.saveSnapshots(this)) scheduleSnapshot(pkg, generation);    // 快照只抓开屏会话，防弹窗刷屏
            }
        }
    }

    /**
     * 快照自动抓取（GKD 式快照审查）：开屏会话还没跳过成功时，
     * 把当前窗口节点树存成文本文件，用户在界面分享发回后对着
     * 真实 vid/Activity 写精确规则。
     * v3.3：系统/工具包与排除名单不抓快照（photopicker、MT管理器、
     * appdetail、文件管理等噪音曾占满名额挤掉目标 App 快照）；
     * 只过滤快照，跳过扫描照常。
     * v3.4 时机改进：2026-12-13 发回的 8 张快照全是热启动页面、
     * 没抓到开屏广告。首次抓取提前到会话+1 秒（更贴近开屏页）；
     * 到 3.5 秒仍未跳过且前台 Activity 与首次抓取时不同，再抓
     * 第二张（开屏页→广告页/落地页的转变也能留证）。每会话
     * 最多 2 张；首抓时根节点取不到落空的，3.5 秒补抓一张。
     */
    private void scheduleSnapshot(final String pkg, final int generation) {
        if (Snapshot.isNoisePackage(pkg) || EXCLUDED_PACKAGES.contains(pkg)
                || pkg.equals(homePackage)) {
            return;
        }
        // 信息流 App 的快照门控在抓取时判定（hasSnapshotEvidence）：
        // 会话开始时可能还在首页、随后才切到开屏 Activity，
        // 排定时器时不能先否决。
        snapshotRunnable = new Runnable() {
            @Override
            public void run() {
                snapshotCheck(pkg, generation, false);
            }
        };
        handler.postDelayed(snapshotRunnable, SNAPSHOT_FIRST_DELAY_MS);
        snapshotSecondRunnable = new Runnable() {
            @Override
            public void run() {
                snapshotCheck(pkg, generation, true);
            }
        };
        handler.postDelayed(snapshotSecondRunnable, SNAPSHOT_SECOND_DELAY_MS);
    }

    private void snapshotCheck(String pkg, int generation, boolean second) {
        if(!Prefs.saveSnapshots(this)) return;
        if (generation != sessionGeneration || !pkg.equals(sessionPackage)) return;
        if (Snapshot.isNoisePackage(pkg) || EXCLUDED_PACKAGES.contains(pkg)) return;
        if (diagResult != null) return; // 已跳过成功
        // v4.4 快照门控：先强制复扫拿最新页面特征（复扫可能直接
        // 点中跳过或判定进内容页结束会话，那就不抓了），只在
        // 开屏证据成立时抓。旧逻辑会话+1 秒无条件抓，Claude/
        // ChatGPT/文件管理/首页内容页全被存成快照（34 张里
        // 29 张噪音）。
        scan(true);
        if (generation != sessionGeneration || !pkg.equals(sessionPackage)) return;
        if (diagResult != null) return;
        if (!hasSnapshotEvidence(pkg)) return;
        if (!second && snapshotCount > 0) return;
        if (second) {
            if (snapshotCount >= 2) return;
            // 首抓成功时：Activity 没变就不重复抓同一页；
            // 首抓落空（count=0）时直接补抓，不比 Activity。
            if (snapshotCount == 1
                    && sameActivity(snapshotFirstActivity, sessionActivity)) {
                return;
            }
        }
        if (!pkg.equals(foregroundPackage)) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        CharSequence rootPkg = root.getPackageName();
        if (rootPkg == null || !pkg.equals(rootPkg.toString())) return;
        if (Snapshot.capture(this, root, pkg, sessionActivity) != null) {
            if (snapshotCount == 0) snapshotFirstActivity = sessionActivity;
            snapshotCount++;
        }
    }

    /**
     * 当前页面是否值得抓快照（v4.4）：广告标签/跳过候选出现过
     * 但没点掉、开屏 Activity、或稀疏且少可点击少长文本的
     * 疑似图片开屏（掌阅 2 节点型）。内容页、信息流非开屏页、
     * 选择器/文件/游戏/播放器等页面类型一律不抓。
     */
    private boolean hasSnapshotEvidence(String pkg) {
        if (Snapshot.isNoiseActivity(sessionActivity)) return false;
        boolean splashAct = isSplashActivity(sessionActivity);
        if (FEED_PACKAGES.contains(pkg) && !splashAct
                && !adLabelSeenEver && !diagSkipTextSeen) {
            return false;
        }
        if (lastScanContentLikely
                && !(splashAct && lastScanNodeCount <= 120)) {
            return false; // 已进首页/内容页（淘宝 Welcome 宿主首页型）
        }
        if (adLabelSeenEver || diagSkipTextSeen) return true;
        if (splashAct) return lastScanNodeCount <= 150;
        if (isContentActivity(sessionActivity)) return false;
        // 稀疏疑似图片开屏：节点少、可点击少、长文本少。
        // 拼多多拍照搜索页 20 节点 11 可点击、文件管理 61 节点
        // 26 可点击都被这条挡住；真图片开屏通常个位数可点击。
        return lastScanNodeCount > 0 && lastScanNodeCount <= 80
                && lastScanClickableCount <= 10
                && lastScanLongTextCount <= 3;
    }

    private static boolean sameActivity(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private void endSession() {
        finalizeSessionRecords();
        sessionPackage = null;
        strongSequenceRunning = false;
        stopRescan();
        stopStrongTimers();
    }

    /**
     * 会话收尾记录：成功结果已由文字/强力路径写入 diagResult；
     * 没成功则记「未找到跳过按钮」。最近检测只记开屏长会话，
     * 免得弹窗短会话频繁重启刷掉成功记录；诊断则每次会话都记。
     * 会话只对 eligible 包名启动，桌面/设置等排除包名不会写到这里。
     */
    private void finalizeSessionRecords() {
        if (sessionPackage == null) return;
        String result = diagResult != null ? diagResult : "未找到跳过按钮";
        if (!sessionResultWritten && !sessionIsPopup) {
            Prefs.setLastDetect(this, sessionPackage, result);
            sessionResultWritten = true;
        }
        // v4.4：浏览中每个窗口变化都会开弹窗短会话，无广告证据
        // 的弹窗会话不记诊断，免得 8 条诊断被导航记录刷满、
        // 把真开屏记录挤掉。
        boolean popupNoEvidence = sessionIsPopup && diagResult == null
                && !adLabelSeenEver && !diagSkipTextSeen
                && diagClickPaths.isEmpty();
        if (!diagWritten && !popupNoEvidence) {
            Prefs.addDiagnostic(this, sessionStartMs, sessionPackage,
                    shortActivity(sessionActivity),
                    sessionIsPopup ? "弹窗" : "开屏", diagFirstNodeCount,
                    adLabelSeenEver, diagSkipTextSeen, strongClicks,
                    diagBlindClicks, result, clickPathSummary());
            diagWritten = true;
        }
    }

    /** 记录一次点击触发路径（诊断用，同路径只记一次带次数）。 */
    private void addClickPath(String path) {
        if (path != null && !diagClickPaths.contains(path)) {
            diagClickPaths.add(path);
        }
    }

    private String clickPathSummary() {
        if (diagClickPaths.isEmpty()) return "无点击";
        StringBuilder sb = new StringBuilder();
        for (String p : diagClickPaths) {
            if (sb.length() > 0) sb.append("、");
            sb.append(p);
        }
        return sb.toString();
    }

    /** Activity 是否开屏/广告页特征（Splash/Welcome/Launch/Loading/Advert 等）。 */
    private static boolean isSplashActivity(String activity) {
        if (activity == null) return false;
        String simple = shortActivity(activity).toLowerCase(java.util.Locale.ROOT);
        return simple.contains("splash") || simple.contains("welcome")
                || simple.contains("launch") || simple.contains("startup")
                || simple.contains("loading") || simple.contains("advert")
                || simple.contains("openscreen") || simple.contains("boot")
                || simple.contains("adactivity") || simple.contains("adsactivity")
                || simple.contains("guide") || simple.contains("intro");
    }

    /** Activity 是否内容页特征（Main/Home/Index/Search/Detail 等，开屏特征优先）。 */
    private static boolean isContentActivity(String activity) {
        if (activity == null || isSplashActivity(activity)) return false;
        String simple = shortActivity(activity).toLowerCase(java.util.Locale.ROOT);
        return simple.contains("main") || simple.contains("home")
                || simple.contains("index") || simple.contains("search")
                || simple.contains("detail") || simple.contains("feed")
                || simple.contains("profile") || simple.contains("message")
                || simple.contains("setting") || simple.contains("discover")
                || simple.contains("player") || simple.contains("videopage")
                || simple.contains("chatactivity") || simple.contains("filelist")
                || simple.contains("resolver") || simple.contains("chooser")
                || simple.contains("picker") || simple.contains("gameactivity");
    }

    /**
     * 主动重扫：会话前 3 秒每 200ms（v3.3 提速，开屏广告多在头
     * 1–2 秒出现，目标出现 1 秒内点掉；真机芒果TV 曾出现同一分钟
     * 既有快照又有跳过记录，说明点中发生在开屏 2 秒之后，偏慢），
     * 3–10 秒每 500ms，之后每 1000ms，直到点中或窗口超时。
     * 首次扫描在 startSession 里窗口事件到达即同步执行，这里只挂
     * 后续重扫。强力序列进行中时允许活到序列结束（最长 15 秒），
     * 免得序列被扫描窗口掐断。规则不变，加密扫描不增加误点。
     */
    private void scheduleRescan() {
        stopRescan();
        rescanRunnable = new Runnable() {
            @Override
            public void run() {
                if (sessionPackage == null) return;
                boolean alive = inScanWindow() || inSequenceWindow();
                if (!alive || !sessionPackage.equals(foregroundPackage)) {
                    endSession();
                    return;
                }
                if (inScanWindow()) scan();
                if (sessionPackage != null) {
                    long elapsed = System.currentTimeMillis() - sessionStartMs;
                    long interval = elapsed <= BURST_PHASE_MS ? RESCAN_BURST_MS
                            : elapsed <= FAST_PHASE_MS ? RESCAN_FAST_MS
                            : RESCAN_SLOW_MS;
                    handler.postDelayed(this, interval);
                }
            }
        };
        handler.postDelayed(rescanRunnable, RESCAN_BURST_MS);
    }

    private void stopRescan() {
        if (rescanRunnable != null) {
            handler.removeCallbacks(rescanRunnable);
            rescanRunnable = null;
        }
    }

    private void stopStrongTimers() {
        if (strongRunnable != null) {
            handler.removeCallbacks(strongRunnable);
            strongRunnable = null;
        }
        if (snapshotRunnable != null) {
            handler.removeCallbacks(snapshotRunnable);
            snapshotRunnable = null;
        }
        if (snapshotSecondRunnable != null) {
            handler.removeCallbacks(snapshotSecondRunnable);
            snapshotSecondRunnable = null;
        }
        for (Runnable r : blindRunnables) {
            handler.removeCallbacks(r);
        }
        blindRunnables.clear();
    }

    // ------------------------------------------------------------------
    // 强力模式：广告标签触发的点击序列
    // ------------------------------------------------------------------

    /**
     * 扫描时检出「广告」标签且文字匹配没点中：立即第 1 点。
     * 先找右上角小可点击节点（避开「进入/SVIP/会员/开通」），
     * 找不到手势点轮换位置第 1 个 (0.88, 0.085)。
     * 随后每 1 秒复查标签，消失即停，还在就轮换位置继续点，
     * 最多 12 点或持续 15 秒——广告多长都跟它耗到底。
     */
    private void startStrongSequence(String pkg, AccessibilityNodeInfo root,
                                     int w, int h, long screenArea) {
        // 掌阅右上是「立即进入」落地页入口，强力序列的右上点击
        // 绝不能用在它身上；掌阅只靠通用文字规则+左下坐标规则。
        if (PKG_IREADER.equals(pkg)) return;
        if (strongSequenceRunning || strongClicks > 0) return;
        if (!Prefs.isStrongModeEnabled(this)) return;
        // v3.6 全局门控：坐标/启发式点击只允许冷启动开屏会话
        // 前 10 秒、非内容页时。弹窗短会话与浏览中一律不做。
        if (sessionIsPopup || lastScanContentLikely) return;
        if (System.currentTimeMillis() - sessionStartMs > COORD_WINDOW_MS) return;
        strongSequenceRunning = true;
        strongStartMs = System.currentTimeMillis();
        strongStartActivity = sessionActivity;
        strongClicks = 1;
        lastStrongPosIndex = 0;
        AccessibilityNodeInfo target = findTopRightClickable(root, w, h, screenArea);
        // v4.4：强力节点点击与坐标点击同查点位——目标中心压着
        // 搜索/发布等功能图标、或目标子树带功能文字时不点，
        // 也不退到坐标点同一区域（旧逻辑只查坐标路径，节点
        // 路径可绕过防误点检查）。
        if (target != null) {
            Rect tb = new Rect();
            target.getBoundsInScreen(tb);
            if (isTapPointBlocked(root, tb.centerX(), tb.centerY())
                    || subtreeHasActionText(target, 40)) {
                addClickPath("强力节点右上（点位有功能图标，未点）");
                strongSequenceRunning = false;
                return;
            }
        }
        if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            lastStrongClickKind = "强力节点右上";
        } else {
            int x = (int) (w * STRONG_POSITIONS[0][0]);
            int y = (int) (h * STRONG_POSITIONS[0][1]);
            if (isTapPointBlocked(root, x, y)) {
                // 点位正压着搜索/发布等明确功能图标：宁可不点，结束序列
                addClickPath("强力坐标右上（点位有功能图标，未点）");
                strongSequenceRunning = false;
                return;
            }
            gestureTap(x, y);
            lastStrongClickKind = "强力坐标右上";
        }
        addClickPath(lastStrongClickKind);
        scheduleStrongRecheck(pkg);
    }

    private void scheduleStrongRecheck(final String pkg) {
        if (strongRunnable != null) handler.removeCallbacks(strongRunnable);
        strongRunnable = new Runnable() {
            @Override
            public void run() {
                strongRecheck(pkg);
            }
        };
        handler.postDelayed(strongRunnable, STRONG_RECHECK_MS);
    }

    /**
     * 强力序列复查（每 1 秒）：广告标签没了 = 成功停手；还在则轮换
     * 位置继续点 [(0.88,0.085),(0.84,0.065),(0.11,0.72),(0.90,0.06)]。
     * 最多 12 点或持续 15 秒，之后标签还在记「未找到跳过按钮」结束。
     * 每次点前复查标签还在、前台包名未变、isEligible、强力模式开。
     */
    private void strongRecheck(String pkg) {
        if (!pkg.equals(sessionPackage) || !strongSequenceRunning) return;
        if (!pkg.equals(foregroundPackage)
                || !Prefs.isStrongModeEnabled(this) || !isEligible(pkg)) {
            endSession();
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        long screenArea = (long) w * h;
        if (w <= 0 || h <= 0 || screenArea <= 0) {
            endSession();
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) { // 取不到根节点：保守停手，不盲点
            endSession();
            return;
        }
        CharSequence rootPkg = root.getPackageName();
        if (rootPkg == null || !pkg.equals(rootPkg.toString())) {
            endSession();
            return;
        }
        // 复查页面特征：已进内容页/换到内容 Activity 立即停，
        // 标签消失若是因为用户已在浏览，不冒充跳过成功。
        List<Candidate> ignored = new ArrayList<>();
        int nodeCount = collectCandidates(root, w, h, screenArea, ignored);
        boolean adLabel = lastScanAdLabel;
        if (lastScanContentLikely
                || (isContentActivity(sessionActivity)
                && !isSplashActivity(sessionActivity))) {
            diagResult = "已进内容页，停止监控（防误点）";
            endSession();
            return;
        }
        if (!adLabel) {
            strongSuccess(pkg, "强力模式右上角");
            return;
        }
        // v3.6：坐标点击只在开屏前 10 秒；超时/点满即停，不再耗
        if (System.currentTimeMillis() - sessionStartMs > COORD_WINDOW_MS
                || strongClicks >= STRONG_MAX_CLICKS
                || System.currentTimeMillis() - strongStartMs >= STRONG_MAX_DURATION_MS
                || nodeCount >= AD_LABEL_MAX_NODES) {
            endSession();
            return;
        }
        strongClicks++;
        lastStrongPosIndex = (strongClicks - 1) % STRONG_POSITIONS.length;
        int x = (int) (w * STRONG_POSITIONS[lastStrongPosIndex][0]);
        int y = (int) (h * STRONG_POSITIONS[lastStrongPosIndex][1]);
        if (isTapPointBlocked(root, x, y)) {
            addClickPath("强力坐标右上（点位有功能图标，未点）");
            scheduleStrongRecheck(pkg);
            return;
        }
        gestureTap(x, y);
        lastStrongClickKind = "强力坐标右上";
        addClickPath(lastStrongClickKind);
        scheduleStrongRecheck(pkg);
    }

    /**
     * 盲点兜底（仅初始 30 秒开屏会话）：广告标签和跳过文字都读不到时，
     * 在会话开始后约 1.5 秒、3 秒、5 秒各手势点一次右上角。
     * 每次点前先强制复扫一次：期间检出标签就转入强力序列，检出
     * 跳过文字就走文字点击，都不再盲点。当前窗口节点总数 >=150
     * 像内容丰富的首页，不盲点。盲点后不立即记成功，继续监控；
     * 会话结束仍无成功记录时记「未找到跳过按钮」，诊断里记盲点次数。
     */
    private void scheduleBlindChecks(final String pkg, final int generation) {
        for (long delay : BLIND_DELAYS_MS) {
            Runnable r = new Runnable() {
                @Override
                public void run() {
                    blindCheck(pkg, generation);
                }
            };
            blindRunnables.add(r);
            handler.postDelayed(r, delay);
        }
    }

    private void blindCheck(String pkg, int generation) {
        // 掌阅盲点右上会点中「立即进入」进广告落地页，禁用；
        // 左下坐标规则负责掌阅开屏。
        if (PKG_IREADER.equals(pkg)) return;
        if (generation != sessionGeneration || !pkg.equals(sessionPackage)) return;
        if (sessionIsPopup || adLabelSeenEver || diagSkipTextSeen) return;
        if (strongSequenceRunning || strongClicks > 0) return;
        if (!inScanWindow() || !pkg.equals(foregroundPackage)) return;
        if (!Prefs.isStrongModeEnabled(this) || !isEligible(pkg)) return;

        // 点前强制复扫：更新标签/跳过文字检出状态和当前节点总数。
        // 复扫可能直接文字点中结束会话，或检出标签启动强力序列。
        int scanSequenceBefore = lastScanSequence;
        scan(true);
        if (lastScanSequence == scanSequenceBefore) return; // 没扫成，不拿旧节点数盲点
        if (generation != sessionGeneration || !pkg.equals(sessionPackage)) return;
        if (adLabelSeenEver || diagSkipTextSeen) return;
        if (strongSequenceRunning || strongClicks > 0) return;
        if (!inScanWindow() || !pkg.equals(foregroundPackage)) return;
        if (!Prefs.isStrongModeEnabled(this) || !isEligible(pkg)) return;
        if (lastScanNodeCount < 0 || lastScanNodeCount >= BLIND_MAX_NODES) return;
        // v4.4：盲点是纯猜测，门控最严——只认开屏 Activity。
        // 旧逻辑「节点极稀疏也可盲点」会点进 QQ 小游戏（3 节点
        // SurfaceView）、视频播放器（19 节点）、工具 App
        // （8 节点）的右上角（23:34 快照包实证这些页面都被开
        // 会话扫描）。宁可漏跳图片开屏，不可误点游戏/播放器。
        if (lastScanContentLikely) return;
        if (!isSplashActivity(sessionActivity)) return;
        if (System.currentTimeMillis() - sessionStartMs > COORD_WINDOW_MS) return;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        if (w <= 0 || h <= 0) return;
        int x = (int) (w * STRONG_POSITIONS[0][0]);
        int y = (int) (h * STRONG_POSITIONS[0][1]);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && isTapPointBlocked(root, x, y)) {
            addClickPath("盲点右上（点位有功能图标，未点）");
            return;
        }
        if (gestureTap(x, y)) {
            diagBlindClicks++;
            addClickPath("盲点右上");
        }
        // 不记成功、不结束会话：后续扫描继续找标签/跳过文字。
    }

    /** 强力模式成功收尾：抑制、日志、最近检测、反馈、结束会话。 */
    private void strongSuccess(String pkg, String logText) {
        long t = System.currentTimeMillis();
        lastClickMs.put(pkg, t);
        suppressUntilMs.put(pkg, t + SUPPRESS_AFTER_CLICK_MS);
        Prefs.addLog(this, pkg, lastStrongClickKind);
        diagResult = "已点右上角（强力）";
        Prefs.setLastDetect(this, pkg, diagResult);
        sessionResultWritten = true;
        notifySkipped();
        endSession();
    }

    /**
     * 掌阅坐标规则（v3.4）：WelcomeActivity 节点总数很少（快照
     * 只有 2 个节点：全屏 FrameLayout + 右上一个无文字 TextView，
     * 跳过圆圈是画布/图片绘制、节点树里没有）时，手势点左下角
     * 跳过圆圈 (0.11, 0.72)（用户截图位置）。右上是「立即进入」，
     * 点了进广告落地页，绝不点右上——本规则生效期间 scan 直接
     * 返回，不跑通用候选/广告标签强力，盲点与强力序列对掌阅
     * 整体禁用。会话开始后至少 1 秒才首点（等广告渲染），
     * 每会话最多 2 次、间隔 1 秒；点后不立即记成功，继续监控，
     * 离开 WelcomeActivity 才由窗口事件记成功收尾。
     */
    private void maybeTapIReaderCoord(String pkg, int w, int h) {
        if (iReaderCoordClicks >= IREADER_MAX_CLICKS) return;
        long now = System.currentTimeMillis();
        if (now - sessionStartMs < IREADER_FIRST_DELAY_MS) return;
        if (iReaderCoordClicks > 0
                && now - lastIReaderCoordMs < IREADER_CLICK_INTERVAL_MS) {
            return;
        }
        if (!isEligible(pkg)) return;
        if (now - sessionStartMs > COORD_WINDOW_MS) return;
        int x = lastIReaderTapX >= 0 ? lastIReaderTapX : (int) (w * IREADER_TAP_X);
        int y = lastIReaderTapY >= 0 ? lastIReaderTapY : (int) (h * IREADER_TAP_Y);
        if (gestureTap(x, y)) {
            iReaderCoordClicks++;
            lastIReaderCoordMs = now;
            addClickPath("掌阅坐标左下");
        }
    }

    /** 掌阅坐标点后离开 WelcomeActivity：抑制、日志、反馈、结束会话。 */
    private void iReaderCoordSuccess(String pkg) {
        long t = System.currentTimeMillis();
        lastClickMs.put(pkg, t);
        suppressUntilMs.put(pkg, t + SUPPRESS_AFTER_CLICK_MS);
        Prefs.addLog(this, pkg, "掌阅坐标左下");
        diagResult = "已跳过（掌阅坐标）";
        Prefs.setLastDetect(this, pkg, diagResult);
        sessionResultWritten = true;
        notifySkipped();
        endSession();
    }

    /**
     * 当前窗口是否还有「广告」标签（强力序列复查用）。
     * 根节点取不到或包名对不上时保守地当作还在，避免误判成功；
     * 用户切走 App 由 foregroundPackage 检查在调用前拦下。
     */
    private boolean hasAdLabel(String pkg, int w, int h, long screenArea) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return true;
        CharSequence rootPkg = root.getPackageName();
        if (rootPkg == null || !pkg.equals(rootPkg.toString())) return true;
        return hasAdLabel(root, w, h, screenArea);
    }

    private boolean hasAdLabel(AccessibilityNodeInfo root, int w, int h, long screenArea) {
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        Rect rect = new Rect();
        while (!stack.isEmpty() && visited < MAX_NODES) {
            AccessibilityNodeInfo node = stack.pop();
            visited++;
            if (isAdLabelNode(node, w, h, screenArea, rect)) return true;
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        return false;
    }

    /**
     * 节点是否为开屏广告的「广告」标签：text/contentDescription 恰为
     * 「广告」或以「广告」开头且长度 ≤8（如「广告·beizi」），可见，
     * 面积 < 屏幕 3%，位于四角区域（中心 x<屏宽25% 或 x>屏宽75%，
     * 且 y<屏高20% 或 y>屏高75%）。
     */
    private boolean isAdLabelNode(AccessibilityNodeInfo node, int w, int h,
                                  long screenArea, Rect rect) {
        if (!isAdLabelText(node.getText()) && !isAdLabelText(node.getContentDescription())) {
            return false;
        }
        if (!node.isVisibleToUser()) return false;
        node.getBoundsInScreen(rect);
        if (rect.width() <= 0 || rect.height() <= 0) return false;
        long area = (long) rect.width() * rect.height();
        if (area * 100 >= screenArea * 3) return false; // 面积 < 屏幕 3%
        int cx = rect.centerX();
        int cy = rect.centerY();
        boolean cornerX = cx < w * 0.25f || cx > w * 0.75f;
        boolean cornerY = cy < h * 0.20f || cy > h * 0.75f;
        return cornerX && cornerY;
    }

    /** v4.6 热路径版：text/desc/rect 已由 collectCandidates 读好
     *  （可见且宽高 >0 已确认），判定条件与 isAdLabelNode 一致。 */
    private boolean isAdLabelText(String text, String desc, Rect rect,
                                  int w, int h, long screenArea) {
        if (!isAdLabelText(text) && !isAdLabelText(desc)) return false;
        long area = (long) rect.width() * rect.height();
        if (area * 100 >= screenArea * 3) return false; // 面积 < 屏幕 3%
        int cx = rect.centerX();
        int cy = rect.centerY();
        boolean cornerX = cx < w * 0.25f || cx > w * 0.75f;
        boolean cornerY = cy < h * 0.20f || cy > h * 0.75f;
        return cornerX && cornerY;
    }

    private boolean isAdLabelText(CharSequence cs) {
        if (cs == null) return false;
        String s = cs.toString().trim();
        return s.length() <= 8 && s.startsWith("广告");
    }

    /**
     * 在节点树里找右上角小可点击节点：中心 x > 屏宽 72%、中心 y < 屏高 16%、
     * 面积 < 屏幕 6%、可见，自身或父节点（≤2 层）可点击（父节点面积 < 屏幕 25%）。
     * 节点或其可点击目标文字含「进入/SVIP/会员/开通」的排除（点了跳落地页）。
     * 多个候选取面积最小的那个的可点击目标；没有返回 null。
     */
    private AccessibilityNodeInfo findTopRightClickable(AccessibilityNodeInfo root,
                                                        int w, int h, long screenArea) {
        AccessibilityNodeInfo best = null;
        long bestArea = Long.MAX_VALUE;
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        Rect rect = new Rect();
        while (!stack.isEmpty() && visited < MAX_NODES) {
            AccessibilityNodeInfo node = stack.pop();
            visited++;
            if (node.isVisibleToUser()) {
                node.getBoundsInScreen(rect);
                if (rect.width() > 0 && rect.height() > 0
                        && rect.centerX() > w * 0.72f
                        && rect.centerY() < h * 0.16f) {
                    long area = (long) rect.width() * rect.height();
                    if (area * 100 < screenArea * 6 && area < bestArea // 面积 < 屏幕 6%
                            && !hasAvoidText(node) && !hasMeaningfulActionText(node)) {
                        AccessibilityNodeInfo target = clickableSelfOrParent(node, screenArea);
                        if (target != null && !hasAvoidText(target)
                                && !hasMeaningfulActionText(target)) {
                            best = target;
                            bestArea = area;
                        }
                    }
                }
            }
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        return best;
    }

    /** 节点文字/contentDescription 是否含要避开的词（进入/SVIP/会员/开通）。 */
    private boolean hasAvoidText(AccessibilityNodeInfo node) {
        return containsAvoid(node.getText()) || containsAvoid(node.getContentDescription());
    }

    private boolean containsAvoid(CharSequence cs) {
        if (cs == null) return false;
        String s = cs.toString();
        for (String avoid : TOP_RIGHT_AVOID) {
            if (s.contains(avoid)) return true;
        }
        return false;
    }

    /**
     * 节点文字/desc 是否明确功能入口（搜索/发布/消息等）且不是
     * 跳过/关闭/倒计时。右上启发式与坐标点位检查共用：抖音搜索
     * 钮 desc=「搜索」bounds 正覆盖右上坐标，必须挡住。
     */
    private boolean hasMeaningfulActionText(AccessibilityNodeInfo node) {
        return isMeaningfulActionText(node.getText())
                || isMeaningfulActionText(node.getContentDescription());
    }

    private boolean isMeaningfulActionText(CharSequence cs) {
        if (cs == null) return false;
        String s = cs.toString().trim();
        if (s.isEmpty()) return false;
        if (s.contains("跳过") || s.contains("关闭") || s.contains("广告")) return false;
        for (String label : ACTION_LABELS) {
            if (s.contains(label)) return true;
        }
        return false;
    }

    /** 子树（限节点数）里是否有明确功能入口文字（搜索/发布等）。 */
    private boolean subtreeHasActionText(AccessibilityNodeInfo root, int maxNodes) {
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        while (!stack.isEmpty() && visited < maxNodes) {
            AccessibilityNodeInfo node = stack.pop();
            visited++;
            if (hasMeaningfulActionText(node) || hasAvoidText(node)) return true;
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        return false;
    }

    /**
     * 坐标点位是否正压着明确功能图标：遍历可见节点，点位落在
     * 带功能文字/desc（搜索/发布等）的节点 bounds 内即挡住。
     * 坐标点击（强力/盲点）点前必查，宁可漏跳不可误点。
     */
    private boolean isTapPointBlocked(AccessibilityNodeInfo root, int x, int y) {
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        Rect rect = new Rect();
        while (!stack.isEmpty() && visited < MAX_NODES) {
            AccessibilityNodeInfo node = stack.pop();
            visited++;
            if (node.isVisibleToUser() && hasMeaningfulActionText(node)) {
                node.getBoundsInScreen(rect);
                if (rect.contains(x, y)) return true;
            }
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        return false;
    }

    /** 节点自身或向上 ≤2 层父节点里第一个可点击的（父节点面积须 < 屏幕 25%）。 */
    private AccessibilityNodeInfo clickableSelfOrParent(AccessibilityNodeInfo node,
                                                        long screenArea) {
        if (node.isClickable() && node.isEnabled()) return node;
        AccessibilityNodeInfo parent = node.getParent();
        Rect rect = new Rect();
        for (int i = 0; i < 2 && parent != null; i++) {
            if (parent.isClickable() && parent.isEnabled()) {
                parent.getBoundsInScreen(rect);
                long area = (long) Math.max(0, rect.width()) * Math.max(0, rect.height());
                return area * 4 < screenArea ? parent : null;
            }
            parent = parent.getParent();
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 文字匹配扫描
    // ------------------------------------------------------------------

    private void scan() {
        scan(false);
    }

    /**
     * 扫描当前窗口：文字匹配「跳过/关闭」最优先，点中即结束；
     * 没点中但检出「广告」标签时，触发强力点击序列。
     * force=true 时绕过同包名点击间隔（盲点前复扫用，确保检出
     * 状态和节点总数是最新的）。
     */
    private void scan(boolean force) {
        String pkg = sessionPackage;
        if (pkg == null || !inScanWindow()) return;
        if (!isEligible(pkg)) return;

        long now = System.currentTimeMillis();
        // v4.6 扫描去重：内容变化事件（节流 200ms）与定时重扫
        // （前 3 秒 200ms）双路触发，常在同一瞬间重复遍历同一棵
        // 节点树。距上次实际扫描 <120ms 的非强制扫描直接跳过，
        // 跳过速度不受影响（下一次触发最多晚 200ms 且树已变化
        // 才有新信息），省一半无谓遍历与耗电。force（盲点前
        // 复扫）与冷启动首扫（lastScanAtMs 已清零）不受影响。
        if (!force && now - lastScanAtMs < 120) return;
        Long last = lastClickMs.get(pkg);
        if (!force && last != null && now - last < MIN_CLICK_INTERVAL_MS) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        CharSequence rootPkg = root.getPackageName();
        if (rootPkg == null || !pkg.equals(rootPkg.toString())) return;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        long screenArea = (long) w * h;
        if (w <= 0 || h <= 0 || screenArea <= 0) return;

        lastScanAtMs = now;
        List<Candidate> candidates = new ArrayList<>();
        int nodeCount = collectCandidates(root, w, h, screenArea, candidates);
        boolean adLabel = lastScanAdLabel;
        boolean contentLikely = lastScanContentLikely;
        lastScanNodeCount = nodeCount;
        lastScanSequence++;
        if (diagFirstNodeCount < 0) diagFirstNodeCount = nodeCount;
        if (adLabel) adLabelSeenEver = true;
        long elapsed = now - sessionStartMs;
        boolean splashAct = isSplashActivity(sessionActivity);

        if (PKG_IREADER.equals(pkg) && sessionActivity != null
                && sessionActivity.contains("WelcomeActivity")
                && nodeCount <= IREADER_MAX_NODES) {
            // 掌阅开屏：只点左下跳过圆圈，通用候选（尤其右上
            // 「关闭」类）与广告标签强力都不跑，绝不点右上。
            maybeTapIReaderCoord(pkg, w, h);
            return;
        }

        // ---- v3.6 全局防误点门控 ----
        // 开屏期判定：冷启动会话 +（广告标签 / 开屏 Activity /
        // 节点稀疏且非内容页且前 10 秒）。信息流 App 更严：
        // 必须广告标签或开屏 Activity，稀疏不算。
        boolean splashContext;
        if (sessionIsPopup) {
            // 弹窗短会话（浏览中同包窗口变化重启）：判定外只跑
            // 专属规则；仅当明确插屏特征（广告标签+非内容页+
            // 节点少+开屏/广告 Activity）才放行通用规则，
            // 坐标点击永不放行。
            splashContext = adLabel && !contentLikely
                    && nodeCount <= SPLASH_MAX_NODES && splashAct;
        } else if (FEED_PACKAGES.contains(pkg)) {
            splashContext = !contentLikely && (adLabel || splashAct)
                    && elapsed <= SCAN_WINDOW_MS;
        } else {
            splashContext = !contentLikely && elapsed <= SCAN_WINDOW_MS
                    && (adLabel || splashAct
                    || (nodeCount <= SPLASH_MAX_NODES
                    && elapsed <= COORD_WINDOW_MS));
        }
        // 通用规则常规窗口 15 秒；广告标签/开屏 Activity 共现时
        // 可延长到会话结束（长广告倒计时晚出现的跳过钮）。
        boolean genericAllowed = splashContext
                && (elapsed <= GENERIC_WINDOW_MS || adLabel || splashAct);

        // 专属规则优先、面积小优先
        Collections.sort(candidates, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                if (a.specific != b.specific) return a.specific ? -1 : 1;
                return Long.compare(a.area, b.area);
            }
        });
        boolean anyCandidateSeen = false;
        for (Candidate c : candidates) {
            // 例外：开屏广告覆盖在首页 Activity 上（底部导航可见、
            // contentLikely=true）时，广告标签与「跳过/关闭广告」
            // 文字共现是强证据，放行文字规则（不放行坐标/vid/关闭）。
            boolean adTextException = !sessionIsPopup && adLabel
                    && elapsed <= GENERIC_WINDOW_MS
                    && (c.ruleName.contains("跳过") || c.ruleName.contains("关闭广告"));
            if (!c.specific && !genericAllowed && !adTextException) continue;
            anyCandidateSeen = true;
            if (tryClick(c, screenArea)) {
                long t = System.currentTimeMillis();
                lastClickMs.put(pkg, t);
                suppressUntilMs.put(pkg, t + SUPPRESS_AFTER_CLICK_MS);
                Prefs.addLog(this, pkg, c.text + "（" + c.ruleName + "）");
                addClickPath(c.ruleName);
                diagResult = "已跳过（文字）";
                Prefs.setLastDetect(this, pkg, diagResult);
                sessionResultWritten = true;
                notifySkipped();
                endSession();
                return;
            }
        }
        if (anyCandidateSeen) diagSkipTextSeen = true;

        // 已进首页/内容页且无开屏特征：立即停监控，浏览中不再扫
        // （同包后续窗口变化只会开专属规则短会话，不做坐标点击）。
        if (contentLikely && !splashAct && !adLabel && !sessionIsPopup) {
            diagResult = "已进内容页，停止监控（防误点）";
            endSession();
            return;
        }
        // v4.4 弹窗短会话快速结束：浏览导航每个窗口变化都开
        // 8 秒会话在内容页反复扫，既耗电又扩大误点面。内容页
        // 且无广告标签/候选立即结束；2.5 秒仍无任何证据也结束
        // （真插屏出现时会发窗口变化事件重新开会话）。
        if (sessionIsPopup && !adLabel && !anyCandidateSeen
                && (contentLikely || elapsed > 2_500)) {
            endSession();
            return;
        }
        // v4.4 无广告特征会话快速结束：开屏 4 秒后仍无广告标签、
        // 无跳过候选、非开屏 Activity，且页面内容丰富（节点
        // >80）或是明确内容页 Activity（Claude/ChatGPT/文件
        // 管理型），判定无开屏广告，停扫。图片开屏节点稀疏、
        // 长广告有标签/候选，都不受影响。
        if (!sessionIsPopup && elapsed > 4_000 && !adLabel
                && !diagSkipTextSeen && !splashAct
                && (nodeCount > 80 || isContentActivity(sessionActivity))) {
            endSession();
            return;
        }
        // 开屏期已过且无广告特征：结束会话，不在浏览中反复扫
        if (!sessionIsPopup && elapsed > GENERIC_WINDOW_MS
                && !adLabel && !splashAct) {
            endSession();
            return;
        }

        if (adLabel && !sessionIsPopup && !contentLikely
                && elapsed <= COORD_WINDOW_MS
                && nodeCount < AD_LABEL_MAX_NODES
                && (splashAct || nodeCount <= 80)
                && (!FEED_PACKAGES.contains(pkg) || splashAct)) {
            startStrongSequence(pkg, root, w, h, screenArea);
        }
    }

    /**
     * 遍历节点树，按规则表（Rules.java）收集跳过按钮候选：先跑当前
     * 包名的专属规则，再跑通用规则，命中任一即为候选（同节点只收一次）。
     * 同时检测四角区域的「广告」标签（结果写入 lastScanAdLabel），
     * 返回遍历到的节点总数（广告标签强力触发的节点数门槛用）。
     */
    private int collectCandidates(AccessibilityNodeInfo root, int w, int h,
                                  long screenArea, List<Candidate> out) {
        boolean adLabel = false;
        Set<String> bottomNav = new HashSet<>();
        boolean searchBox = false;
        boolean largeList = false;
        boolean meaningfulAction = false;
        int clickableCount = 0;
        int longTextCount = 0;
        lastIReaderTapX = -1;
        lastIReaderTapY = -1;
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        Rect rect = new Rect();
        String[] ruleNameOut = new String[1];
        boolean[] tapCenterOut = new boolean[1];
        boolean[] specificOut = new boolean[1];
        while (!stack.isEmpty() && visited < MAX_NODES) {
            AccessibilityNodeInfo node = stack.pop();
            visited++;
            if (node.isVisibleToUser()) {
                node.getBoundsInScreen(rect);
                if (rect.width() > 0 && rect.height() > 0) {
                    long area = (long) rect.width() * rect.height();
                    // ---- 内容页特征（v3.6 进首页即停监控） ----
                    // v4.6 节点属性单次读取：text/desc/vid 只读一遍，
                    // 广告标签/内容特征/规则匹配共用（旧版每处各读
                    // 一遍，200ms 一扫时重复开销明显）。判定逻辑不变。
                    String text = trimOrNull(node.getText());
                    String desc = trimOrNull(node.getContentDescription());
                    String vid = node.getViewIdResourceName();
                    if (!adLabel && isAdLabelText(text, desc, rect, w, h,
                            screenArea)) {
                        adLabel = true;
                    }
                    int cx = rect.centerX();
                    int cy = rect.centerY();
                    if (cy > h * 0.88f) {
                        if (text != null && BOTTOM_NAV_LABELS.contains(text)) {
                            bottomNav.add(text);
                        }
                        if (desc != null) {
                            for (String label : BOTTOM_NAV_LABELS) {
                                if (desc.startsWith(label)) bottomNav.add(label);
                            }
                        }
                        if (vid != null) {
                            String vl = vid.toLowerCase(java.util.Locale.ROOT);
                            if (vl.contains("bottom") && (vl.contains("nav")
                                    || vl.contains("tab"))) {
                                bottomNav.add("__vid__");
                            }
                        }
                    }
                    CharSequence cls = node.getClassName();
                    String clsName = cls == null ? "" : cls.toString();
                    if (clsName.contains("EditText") && cy < h * 0.25f) {
                        searchBox = true;
                    }
                    if ((clsName.contains("RecyclerView")
                            || clsName.contains("ListView")
                            || clsName.contains("ViewPager"))
                            && area > screenArea * 0.35f) {
                        largeList = true;
                    }
                    if (node.isClickable()) clickableCount++;
                    if (text != null && text.length() > 12) longTextCount++;
                    if ((cy < h * 0.16f || cy > h * 0.88f)
                            && (isMeaningfulActionText(text)
                            || isMeaningfulActionText(desc))) {
                        meaningfulAction = true;
                    }
                    // 掌阅左下可点击节点中心（22:12 快照：View
                    // bounds=[62,1845][217,2000]，中心约 (0.115,0.77)）
                    if (PKG_IREADER.equals(sessionPackage) && node.isClickable()
                            && cx < w * 0.25f && cy > h * 0.62f && cy < h * 0.88f
                            && area < screenArea * 0.06f) {
                        lastIReaderTapX = cx;
                        lastIReaderTapY = cy;
                    }
                    String label = matchRules(node, text, desc, vid,
                            w, h, screenArea, rect, area,
                            ruleNameOut, tapCenterOut, specificOut);
                    if (label != null) {
                        out.add(new Candidate(node, new Rect(rect), area, label,
                                ruleNameOut[0], tapCenterOut[0], specificOut[0]));
                    }
                }
            }
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        lastScanAdLabel = adLabel;
        lastScanClickableCount = clickableCount;
        lastScanLongTextCount = longTextCount;
        lastScanContentLikely = bottomNav.size() >= 3
                || (searchBox && largeList)
                || (meaningfulAction && largeList)
                || visited >= 180
                || (clickableCount >= 35 && longTextCount >= 5)
                || (isContentActivity(sessionActivity)
                && (largeList || meaningfulAction || bottomNav.size() >= 2));
        return visited;
    }

    /**
     * 规则匹配（李跳跳/GKD 式）：专属规则优先于通用规则。
     * 命中返回日志标签（命中的 text/desc，或 vid:xxx），规则名写入
     * ruleNameOut；没命中返回 null。
     * 文件名守卫：「跳过广告.apk」这类文件名不是跳过按钮，一律忽略。
     */
    private String matchRules(AccessibilityNodeInfo node, String text,
                              String desc, String vid, int w, int h,
                              long screenArea, Rect rect, long area,
                              String[] ruleNameOut, boolean[] tapCenterOut,
                              boolean[] specificOut) {
        if (containsApk(text) || containsApk(desc)) return null;
        String vidLower = vid == null ? null : vid.toLowerCase(java.util.Locale.ROOT);

        // v4.6 预筛：先跑本包专属规则，再跑通用规则（Rules 已分组，
        // 顺序与旧版两遍全表一致），不再逐节点全表判包名。
        for (int pass = 0; pass < 2; pass++) {
            java.util.List<Rules.Rule> rules = pass == 0
                    ? Rules.specificFor(sessionPackage)
                    : Rules.GENERIC_RULES;
            for (Rules.Rule rule : rules) {
                boolean specific = rule.pkg != null;
                if (rule.activityContains != null
                        && (sessionActivity == null
                        || !sessionActivity.contains(rule.activityContains))) {
                    continue;
                }
                String label = matchRule(rule, text, desc, vid, vidLower);
                if (label == null) continue;
                if (area > screenArea * rule.maxAreaRatio) continue;
                if (rule.clickableOnly && !node.isClickable()) continue;
                if (rule.topRightOnly
                        && !(rect.centerX() > w * 0.68f && rect.centerY() < h * 0.18f)) {
                    continue;
                }
                if (rule.cornerOnly) {
                    boolean cornerX = rect.centerX() < w * 0.35f
                            || rect.centerX() > w * 0.65f;
                    boolean cornerY = rect.centerY() < h * 0.25f
                            || rect.centerY() > h * 0.65f;
                    if (!cornerX || !cornerY) continue;
                }
                ruleNameOut[0] = rule.name;
                tapCenterOut[0] = rule.tapCenterOnly;
                specificOut[0] = specific;
                return label;
            }
        }
        return null;
    }

    /** 单条规则的条件命中判断：text/desc/vid 任一命中返回标签。 */
    private String matchRule(Rules.Rule rule, String text, String desc,
                             String vid, String vidLower) {
        if (rule.textContains != null && text != null
                && (rule.maxLen == 0 || text.length() <= rule.maxLen)
                && contains(text, rule.textContains, rule.caseInsensitive)) {
            return text;
        }
        if (rule.descContains != null && desc != null
                && (rule.maxLen == 0 || desc.length() <= rule.maxLen)
                && contains(desc, rule.descContains, rule.caseInsensitive)) {
            return desc;
        }
        if (rule.vidContains != null && vidLower != null
                && vidLower.contains(rule.vidContains)) {
            int slash = vid.lastIndexOf('/');
            return "vid:" + (slash >= 0 ? vid.substring(slash + 1) : vid);
        }
        return null;
    }

    private static String trimOrNull(CharSequence cs) {
        if (cs == null) return null;
        String s = cs.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean containsApk(String s) {
        return s != null && s.toLowerCase(java.util.Locale.ROOT).contains(".apk");
    }

    private static boolean contains(String s, String needle, boolean caseInsensitive) {
        if (!caseInsensitive) return s.contains(needle);
        return s.toLowerCase(java.util.Locale.ROOT)
                .contains(needle.toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * 精确点击候选节点：
     * 1. 节点本身可点击 → ACTION_CLICK；
     * 2. 向上找可点击父节点（最多 3 层，父节点面积须 < 屏幕 25%）→ ACTION_CLICK；
     * 3. 手势点节点中心，但节点面积必须 < 屏幕 10%，否则宁可不点，绝不误触广告。
     * tapCenterOnly 候选（头条气泡）跳过 1/2 直接手势点中心：
     * 其可点击父容器是整个气泡，点父容器会打开气泡内容。
     */
    private boolean tryClick(Candidate c, long screenArea) {
        if (c.tapCenterOnly) {
            return c.area * 16 < screenArea
                    && gestureTap(c.bounds.centerX(), c.bounds.centerY());
        }
        AccessibilityNodeInfo node = c.node;
        if (node.isClickable() && node.isEnabled()) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        }
        AccessibilityNodeInfo parent = node.getParent();
        Rect rect = new Rect();
        for (int i = 0; i < 3 && parent != null; i++) {
            if (parent.isClickable() && parent.isEnabled()) {
                parent.getBoundsInScreen(rect);
                long area = (long) Math.max(0, rect.width()) * Math.max(0, rect.height());
                if (area * 10 < screenArea
                        && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                break; // 已找到可点击父节点但不适合点，不再往上找（越往上越可能是广告容器）
            }
            parent = parent.getParent();
        }
        if (c.area * 16 < screenArea) { // v3.6 面积 < 屏幕 6% 才允许手势点击
            return gestureTap(c.bounds.centerX(), c.bounds.centerY());
        }
        return false;
    }

    /**
     * 跳过成功即时反馈：Toast 小字 + 短震动一次（开关默认开，关掉则都无）。
     * 让用户当场知道起作用了，不用翻日志。Toast 由 systemui 显示，
     * 我们排除 systemui，不会被自己的文字匹配点中。
     */
    private void notifySkipped() {
        if (!Prefs.isFeedbackEnabled(this)) return;
        handler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(SkipAdService.this, "已拦截广告",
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

    private boolean gestureTap(int x, int y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    // ---------- 清理引擎桥接方法（Cleanup.java 调用，后台线程） ----------

    /** 当前活动窗口根节点（清理引擎读屏用），可能为 null。 */
    AccessibilityNodeInfo rootNode() {
        try {
            return getRootInActiveWindow();
        } catch (Exception e) {
            return null;
        }
    }

    String fgPackage() {
        return foregroundPackage;
    }

    String fgActivity() {
        return foregroundActivity;
    }

    /**
     * 点击节点（清理引擎用）：节点本身可点击就 ACTION_CLICK，
     * 否则向上找可点击祖先（最多 5 层，设置页行容器常比文字大，
     * 这里不做面积限制），再不行手势点节点中心。
     */
    boolean tapNode(AccessibilityNodeInfo node) {
        if (node == null) return false;
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 6 && cur != null; i++) {
            if (cur.isClickable() && cur.isEnabled()
                    && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
            cur = cur.getParent();
        }
        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        if (rect.width() > 0 && rect.height() > 0) {
            return gestureTap(rect.centerX(), rect.centerY());
        }
        return false;
    }

    /** 上滑一屏（清理引擎翻长列表用）：优先对可滚动节点发滚动动作。 */
    boolean swipeUp() {
        AccessibilityNodeInfo root = rootNode();
        if (root != null) {
            ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
            stack.push(root);
            int visited = 0;
            while (!stack.isEmpty() && visited < MAX_NODES) {
                AccessibilityNodeInfo node = stack.pop();
                visited++;
                if (node.isScrollable()
                        && node.performAction(
                                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    return true;
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) stack.push(child);
                }
            }
        }
        // 没有可滚动节点就手势上滑
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int w = metrics.widthPixels;
        int h = metrics.heightPixels;
        Path path = new Path();
        path.moveTo(w / 2f, h * 0.75f);
        path.lineTo(w / 2f, h * 0.35f);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 300))
                .build();
        return dispatchGesture(gesture, null, null);
    }

    /** 返回键（清理引擎退回上一页用）。 */
    boolean pressBack() {
        return performGlobalAction(GLOBAL_ACTION_BACK);
    }

    private static final class Candidate {
        final AccessibilityNodeInfo node;
        final Rect bounds;
        final long area;
        final String text;
        final String ruleName; // 命中的规则名，日志用
        final boolean tapCenterOnly; // 只点节点中心，不点可点击父/祖先
        final boolean specific;      // 专属规则（判定外可触发）vs 通用规则

        Candidate(AccessibilityNodeInfo node, Rect bounds, long area,
                  String text, String ruleName, boolean tapCenterOnly,
                  boolean specific) {
            this.node = node;
            this.bounds = bounds;
            this.area = area;
            this.text = text;
            this.ruleName = ruleName;
            this.tapCenterOnly = tapCenterOnly;
            this.specific = specific;
        }
    }
}
