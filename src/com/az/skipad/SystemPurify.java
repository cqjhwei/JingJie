package com.az.skipad;

import android.app.ActivityManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * v6.4 系统净化·底层纯净。
 *
 * AZ 原话：「我希望我的手机系统，手机最底层是纯净的，安全的，
 * 不臃肿，性能得到发挥和分配，拒绝不必要的」。
 *
 * 做法（无 root、经已有无线调试 shell 通道）：
 * 1. 系统体检（只读）：扫描预装应用并分类——臃肿候选（推广/
 *    广告/资讯/游戏中心/主题商店等，建议处理、预勾）、可选功能
 *    （默认不勾）、核心必需（锁定不可勾，电话/短信/相机/设置/
 *    系统 UI/Google Play 服务等绝不触碰）。未知系统组件默认不勾，
 *    无启动入口的底层组件只计数不列出、绝不自动处理。
 * 2. 一键净化：勾选项 pm suspend 挂起（可逆、不删数据），处理前
 *    备份原状态到 Prefs，逐项读回验证，失败如实报告；一键还原
 *    按备份 unsuspend/enable 并读回验证。
 * 3. 后台治理：UsageStats 列近 7 天活跃靠前应用（标注自启动），
 *    勾选项 appops 限制后台运行/后台弹出，逐项验证，可还原。
 *    营销通知渠道复用 Cleanup 既有扫描/关闭逻辑（见 MainActivity）。
 * 4. 性能概况（只读）：内存/存储/后台进程概况 + 净化前后计数
 *    对比（处理了多少项），不编造性能数字。
 */
final class SystemPurify {

    static final int CAT_SUGGEST = 0;  // 臃肿候选：建议处理，预勾
    static final int CAT_OPTIONAL = 1; // 可选功能/未知：默认不勾
    static final int CAT_CORE = 2;     // 核心必需：锁定不可勾

    private static final int FLAG_SUSPENDED = 0x40000000;

    /** 臃肿候选已知包名 → 中文名（ColorOS/OPPO/一加预装）。 */
    private static final Map<String, String> SUGGEST_PKGS =
            new LinkedHashMap<>();
    /** 可选功能已知包名 → 中文名（可能在用，默认不勾）。 */
    private static final Map<String, String> OPTIONAL_PKGS =
            new LinkedHashMap<>();
    /** 核心必需已知包名 → 中文名（绝不触碰）。 */
    private static final Map<String, String> CORE_PKGS =
            new LinkedHashMap<>();

    static {
        SUGGEST_PKGS.put("com.opos.ads", "OPPO 广告服务");
        SUGGEST_PKGS.put("com.heytap.themestore", "主题商店");
        SUGGEST_PKGS.put("com.nearme.themestore", "主题商店");
        SUGGEST_PKGS.put("com.oplus.games", "游戏中心");
        SUGGEST_PKGS.put("com.nearme.gamecenter", "游戏中心");
        SUGGEST_PKGS.put("com.coloros.video", "系统视频");
        SUGGEST_PKGS.put("com.heytap.video", "系统视频");
        SUGGEST_PKGS.put("com.oplus.aiunit", "小布建议");
        SUGGEST_PKGS.put("com.coloros.read", "阅读");
        SUGGEST_PKGS.put("com.oppo.read", "阅读");
        SUGGEST_PKGS.put("com.heytap.read", "阅读");
        SUGGEST_PKGS.put("com.nearme.instant.game", "快游戏");
        SUGGEST_PKGS.put("com.nearme.instant.platform", "快应用平台");
        SUGGEST_PKGS.put("com.oplus.statistics", "系统统计");
        SUGGEST_PKGS.put("com.nearme.statistics", "系统统计");
        SUGGEST_PKGS.put("com.oppo.afterservice", "服务");
        SUGGEST_PKGS.put("com.heytap.afterservice", "服务");
        SUGGEST_PKGS.put("com.coloros.weather.service", "天气服务");
        SUGGEST_PKGS.put("com.heytap.music", "系统音乐");
        SUGGEST_PKGS.put("com.oppo.music", "系统音乐");
        SUGGEST_PKGS.put("com.coloros.music", "系统音乐");

        OPTIONAL_PKGS.put("com.heytap.market", "软件商店");
        OPTIONAL_PKGS.put("com.oppo.market", "软件商店");
        OPTIONAL_PKGS.put("com.heytap.browser", "OPPO 浏览器");
        OPTIONAL_PKGS.put("com.coloros.browser", "OPPO 浏览器");
        OPTIONAL_PKGS.put("com.coloros.assistantscreen", "负一屏 / 智能助理");
        OPTIONAL_PKGS.put("com.heytap.quicksearchbox", "下拉搜索");
        OPTIONAL_PKGS.put("com.coloros.quicksearchbox", "下拉搜索");
        OPTIONAL_PKGS.put("com.heytap.pictorial", "乐划锁屏 / 锁屏轮播壁纸");
        OPTIONAL_PKGS.put("com.heytap.speechassist", "小布助手");
        OPTIONAL_PKGS.put("com.coloros.gamespace", "游戏空间");
        OPTIONAL_PKGS.put("com.oppo.gamespace", "游戏空间");
        OPTIONAL_PKGS.put("com.coloros.wallet", "钱包");
        OPTIONAL_PKGS.put("com.heytap.wallet", "钱包");
        OPTIONAL_PKGS.put("com.finshell.wallet", "钱包");
        OPTIONAL_PKGS.put("com.oplus.healthservice", "健康");
        OPTIONAL_PKGS.put("com.heytap.health", "健康");
        OPTIONAL_PKGS.put("com.coloros.note", "便签");
        OPTIONAL_PKGS.put("com.coloros.calendar", "日历");
        OPTIONAL_PKGS.put("com.heytap.cloud", "云服务");
        OPTIONAL_PKGS.put("com.coloros.backuprestore", "备份与恢复");
        OPTIONAL_PKGS.put("com.heytap.usercenter", "账号中心");
        OPTIONAL_PKGS.put("com.heytap.mcs", "消息推送服务");
        OPTIONAL_PKGS.put("com.coloros.childrenspace", "儿童空间");
        OPTIONAL_PKGS.put("com.oplus.linker", "跨屏互联");
        OPTIONAL_PKGS.put("com.coloros.oppopods", "耳机");
        OPTIONAL_PKGS.put("com.android.chrome", "Chrome");
        OPTIONAL_PKGS.put("com.google.android.youtube", "YouTube");
        OPTIONAL_PKGS.put("com.google.android.apps.maps", "Google 地图");
        OPTIONAL_PKGS.put("com.google.android.gm", "Gmail");
        OPTIONAL_PKGS.put("com.google.android.apps.photos", "Google 相册");
        OPTIONAL_PKGS.put("com.google.android.apps.docs", "Google 文档");
        OPTIONAL_PKGS.put("com.google.android.apps.drive", "Google 云端硬盘");

        CORE_PKGS.put("android", "Android 系统");
        CORE_PKGS.put("com.android.systemui", "系统界面");
        CORE_PKGS.put("com.android.settings", "设置");
        CORE_PKGS.put("com.android.phone", "电话服务");
        CORE_PKGS.put("com.android.dialer", "电话");
        CORE_PKGS.put("com.android.server.telecom", "通话服务");
        CORE_PKGS.put("com.android.incallui", "通话界面");
        CORE_PKGS.put("com.android.mms", "短信");
        CORE_PKGS.put("com.android.messaging", "短信");
        CORE_PKGS.put("com.android.contacts", "联系人");
        CORE_PKGS.put("com.android.providers.telephony", "短信/电话数据");
        CORE_PKGS.put("com.android.providers.contacts", "联系人数据");
        CORE_PKGS.put("com.android.providers.media", "媒体数据");
        CORE_PKGS.put("com.android.providers.downloads", "下载管理");
        CORE_PKGS.put("com.android.providers.settings", "系统设置数据");
        CORE_PKGS.put("com.android.packageinstaller", "应用安装器");
        CORE_PKGS.put("com.google.android.packageinstaller", "应用安装器");
        CORE_PKGS.put("com.android.permissioncontroller", "权限管理");
        CORE_PKGS.put("com.google.android.permissioncontroller", "权限管理");
        CORE_PKGS.put("com.google.android.gms", "Google Play 服务");
        CORE_PKGS.put("com.google.android.gsf", "Google 服务框架");
        CORE_PKGS.put("com.android.vending", "Google Play 商店");
        CORE_PKGS.put("com.android.bluetooth", "蓝牙");
        CORE_PKGS.put("com.android.nfc", "NFC");
        CORE_PKGS.put("com.android.shell", "Shell");
        CORE_PKGS.put("com.oplus.camera", "相机");
        CORE_PKGS.put("com.coloros.camera", "相机");
        CORE_PKGS.put("com.android.camera", "相机");
        CORE_PKGS.put("com.oneplus.launcher", "桌面");
        CORE_PKGS.put("com.coloros.launcher", "桌面");
        CORE_PKGS.put("com.oplus.launcher", "桌面");
        CORE_PKGS.put("com.android.launcher3", "桌面");
        CORE_PKGS.put("com.coloros.gallery3d", "相册");
        CORE_PKGS.put("com.coloros.filemanager", "文件管理");
        CORE_PKGS.put("com.oplus.filemanager", "文件管理");
        CORE_PKGS.put("com.coloros.clock", "时钟");
        CORE_PKGS.put("com.android.deskclock", "时钟");
        CORE_PKGS.put("com.oplus.safecenter", "手机管家 / 安全中心");
        CORE_PKGS.put("com.coloros.safecenter", "手机管家 / 安全中心");
        CORE_PKGS.put("com.android.emergency", "紧急求助");
    }

    /** 臃肿关键词（包名小写匹配）→ 理由。 */
    private static final String[][] SUGGEST_KEYS = {
            {"advert", "广告"}, {".ads", "广告"}, {"promotion", "推广"},
            {"recommend", "推荐"}, {"marketing", "营销"},
            {"themestore", "主题商店"}, {"gamecenter", "游戏中心"},
            {"statistics", "统计"}, {"analytics", "统计"},
            {"news", "资讯"}, {"feed", "信息流"},
    };

    /** 核心包名前缀：底层组件一律锁定，绝不触碰。 */
    private static final String[] CORE_PREFIXES = {
            "com.android.", "android.", "com.qualcomm.", "com.mediatek.",
            "vendor.", "com.google.android.gms", "com.google.android.gsf",
    };

    static final class App {
        final String pkg;
        final String label;
        final int category;
        final String reason;
        final long sizeBytes; // 安装包大小，-1 未知
        boolean suspended;
        boolean disabled;

        App(String pkg, String label, int category, String reason,
            long sizeBytes, boolean suspended, boolean disabled) {
            this.pkg = pkg;
            this.label = label;
            this.category = category;
            this.reason = reason;
            this.sizeBytes = sizeBytes;
            this.suspended = suspended;
            this.disabled = disabled;
        }

        String stateText() {
            if (suspended && disabled) return "已挂起 + 已禁用";
            if (suspended) return "已挂起";
            if (disabled) return "已禁用";
            return "启用中";
        }

        boolean alreadyHandled() {
            return suspended || disabled;
        }
    }

    static final class ScanResult {
        final List<App> apps = new ArrayList<>();
        String summary = "";
        int hiddenCoreCount;
    }

    static final class BgApp {
        final String pkg;
        final String label;
        final long foregroundMs;
        final long lastUsedMs;
        final boolean autostart;
        final boolean systemApp;

        BgApp(String pkg, String label, long foregroundMs,
              long lastUsedMs, boolean autostart, boolean systemApp) {
            this.pkg = pkg;
            this.label = label;
            this.foregroundMs = foregroundMs;
            this.lastUsedMs = lastUsedMs;
            this.autostart = autostart;
            this.systemApp = systemApp;
        }
    }

    private SystemPurify() {
    }

    // ---------- 系统体检（只读） ----------

    /**
     * 扫描预装应用并分类。只列：已知名单命中、有启动入口的预装
     * 应用、关键词命中项；无启动入口的未知底层组件只计数不列出
     * （默认不勾、绝不自动处理）。当前输入法与净界自身锁定核心。
     */
    static ScanResult scan(Context ctx, Cleanup.Logger logger)
            throws Exception {
        ScanResult result = new ScanResult();
        PackageManager pm = ctx.getPackageManager();
        OperationState.updateProgress(15, "正在枚举预装应用…");
        List<ApplicationInfo> installed = pm.getInstalledApplications(0);

        Set<String> launcherPkgs = new HashSet<>();
        try {
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
                if (ri.activityInfo != null) {
                    launcherPkgs.add(ri.activityInfo.packageName);
                }
            }
        } catch (Exception ignored) {
        }
        Set<String> imePkgs = new HashSet<>();
        try {
            InputMethodManager imm = (InputMethodManager)
                    ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                for (InputMethodInfo info : imm.getInputMethodList()) {
                    imePkgs.add(info.getPackageName());
                }
            }
            String current = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
            if (current != null && current.contains("/")) {
                imePkgs.add(current.substring(0, current.indexOf('/')));
            }
        } catch (Exception ignored) {
        }

        // shell 交叉核对禁用列表（读不到就用本机状态，不猜）
        Set<String> disabledSet = new HashSet<>();
        try {
            OperationState.updateProgress(35, "正在读取禁用列表…");
            Shell.Result r = Shell.exec(ctx, "pm list packages -d", 20_000);
            if (r.completed) {
                for (String line : r.output.split("\n")) {
                    String s = line.trim();
                    if (s.startsWith("package:")) {
                        disabledSet.add(s.substring(8).trim()
                                .split("\\s+")[0]);
                    }
                }
            } else {
                logger.log("系统净化：禁用列表读取未完成（"
                        + r.lastLine() + "），状态以本机枚举为准。");
            }
        } catch (Exception e) {
            logger.log("系统净化：禁用列表读取失败：" + e.getMessage());
        }

        OperationState.updateProgress(55, "正在分类…");
        int suggest = 0, optional = 0, core = 0, handled = 0;
        for (ApplicationInfo info : installed) {
            String pkg = info.packageName;
            boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || (info.flags
                    & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            boolean known = SUGGEST_PKGS.containsKey(pkg)
                    || OPTIONAL_PKGS.containsKey(pkg)
                    || CORE_PKGS.containsKey(pkg);
            if (!system && !known) continue; // 只看预装
            boolean suspended = (info.flags & FLAG_SUSPENDED) != 0;
            boolean disabled = !info.enabled || disabledSet.contains(pkg);
            int category = classify(ctx, pkg, imePkgs);
            boolean listed = known || launcherPkgs.contains(pkg)
                    || category == CAT_SUGGEST;
            if (!listed) {
                result.hiddenCoreCount++;
                continue;
            }
            String label = labelFor(ctx, pkg, info);
            String reason = reasonFor(pkg, category);
            result.apps.add(new App(pkg, label, category, reason,
                    apkSize(info), suspended, disabled));
            if (category == CAT_SUGGEST) suggest++;
            else if (category == CAT_OPTIONAL) optional++;
            else core++;
            if (suspended || disabled) handled++;
        }
        Collections.sort(result.apps, new Comparator<App>() {
            @Override
            public int compare(App a, App b) {
                if (a.category != b.category) return a.category - b.category;
                return a.label.compareTo(b.label);
            }
        });
        result.summary = "体检完成：臃肿候选 " + suggest + " 个（已预勾）、"
                + "可选功能/未知 " + optional + " 个（默认不勾）、"
                + "核心必需 " + core + " 个（锁定不可勾），"
                + "另有 " + result.hiddenCoreCount
                + " 个无入口底层组件未列出、绝不自动处理。"
                + "当前已挂起/禁用 " + handled + " 个。"
                + "先核对清单，只处理预勾项，处理后逐项试日常功能，"
                + "异常点一键还原。";
        logger.log("系统净化：" + result.summary);
        for (App app : result.apps) {
            if (app.category == CAT_SUGGEST) {
                logger.log("· 臃肿候选 " + app.label + "（" + app.pkg
                        + "，" + app.stateText() + "，"
                        + fmtSize(app.sizeBytes) + "）");
            }
        }
        OperationState.updateProgress(100, "系统体检完成");
        return result;
    }

    private static int classify(Context ctx, String pkg,
                                Set<String> imePkgs) {
        if (ctx.getPackageName().equals(pkg)) return CAT_CORE;
        if (imePkgs.contains(pkg)) return CAT_CORE; // 输入法绝不触碰
        if (CORE_PKGS.containsKey(pkg)) return CAT_CORE;
        if (SUGGEST_PKGS.containsKey(pkg)) return CAT_SUGGEST;
        if (OPTIONAL_PKGS.containsKey(pkg)) return CAT_OPTIONAL;
        String lower = pkg.toLowerCase(Locale.US);
        for (String prefix : CORE_PREFIXES) {
            if (lower.startsWith(prefix)) return CAT_CORE;
        }
        for (String[] pair : SUGGEST_KEYS) {
            if (lower.contains(pair[0])) return CAT_SUGGEST;
        }
        return CAT_OPTIONAL; // 未知默认不勾
    }

    private static String reasonFor(String pkg, int category) {
        if (category == CAT_CORE) return "核心必需·锁定";
        if (SUGGEST_PKGS.containsKey(pkg)) return "臃肿候选";
        if (OPTIONAL_PKGS.containsKey(pkg)) return "可选功能";
        String lower = pkg.toLowerCase(Locale.US);
        for (String[] pair : SUGGEST_KEYS) {
            if (lower.contains(pair[0])) return "臃肿候选·" + pair[1];
        }
        return "未知·默认不勾";
    }

    private static String labelFor(Context ctx, String pkg,
                                   ApplicationInfo info) {
        String known = SUGGEST_PKGS.get(pkg);
        if (known == null) known = OPTIONAL_PKGS.get(pkg);
        if (known == null) known = CORE_PKGS.get(pkg);
        if (known != null) return known;
        try {
            CharSequence label = ctx.getPackageManager()
                    .getApplicationLabel(info);
            if (label != null && label.length() > 0
                    && !pkg.equals(label.toString())) {
                return label.toString();
            }
        } catch (Exception ignored) {
        }
        return SuspendedApps.labelFor(ctx, pkg);
    }

    private static long apkSize(ApplicationInfo info) {
        try {
            long total = 0;
            if (info.sourceDir != null) {
                total += new File(info.sourceDir).length();
            }
            if (info.splitSourceDirs != null) {
                for (String dir : info.splitSourceDirs) {
                    total += new File(dir).length();
                }
            }
            return total > 0 ? total : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    static String fmtSize(long bytes) {
        return bytes < 0 ? "大小未知" : Insight.fmtBytes(bytes);
    }

    // ---------- 一键净化 / 还原 ----------

    /**
     * 挂起勾选应用：核心直接跳过，先备份原状态，再逐个
     * pm suspend --user 0 并读回验证（dumpsys suspended=）。
     * 返回 [成功数, 失败数]。
     */
    static int[] purifySelected(Context ctx, List<App> selected,
                                Cleanup.Logger logger) throws Exception {
        int ok = 0, fail = 0;
        List<App> targets = new ArrayList<>();
        for (App app : selected) {
            if (app.category == CAT_CORE) {
                logger.log("跳过核心必需（绝不触碰）：" + app.label
                        + "（" + app.pkg + "）");
                continue;
            }
            if (app.alreadyHandled()) {
                logger.log("已是" + app.stateText() + "，跳过："
                        + app.label + "（" + app.pkg + "）");
                ok++;
                continue;
            }
            targets.add(app);
        }
        if (targets.isEmpty()) {
            OperationState.updateProgress(100, "没有需要净化的应用");
            return new int[]{ok, fail};
        }
        backupBeforePurify(ctx, targets, logger);
        for (int i = 0; i < targets.size(); i++) {
            App app = targets.get(i);
            OperationState.updateProgress(10 + 70 * i / targets.size(),
                    "正在净化 " + app.label + "（" + (i + 1)
                            + "/" + targets.size() + "）…");
            Shell.Result r = Shell.exec(ctx,
                    "pm suspend --user 0 " + app.pkg, 20_000);
            logger.log("pm suspend " + app.pkg + " → "
                    + (r.completed
                    ? "退出码 " + r.exitCode + "，" + r.output.trim()
                    : "未完成：" + r.lastLine()));
        }
        OperationState.updateProgress(85, "正在读回验证净化状态…");
        for (App app : targets) {
            if (isSuspendedNow(ctx, app.pkg)) {
                ok++;
                app.suspended = true;
                logger.log("净化验证 ✓ " + app.label + "（" + app.pkg
                        + "）已挂起。");
            } else {
                fail++;
                logger.log("净化验证 ✗ " + app.label + "（" + app.pkg
                        + "）：读回未确认挂起，如实记失败，可重试。");
            }
        }
        Prefs.addSystemPurifyCount(ctx, ok);
        OperationState.updateProgress(100,
                "净化完成：成功 " + ok + "，失败 " + fail);
        logger.log("系统净化汇总：成功 " + ok + "，失败 " + fail
                + "。请逐项试日常功能（电话/短信/相机/桌面/商店/壁纸），"
                + "异常点一键还原。");
        return new int[]{ok, fail};
    }

    private static boolean isSuspendedNow(Context ctx, String pkg) {
        try {
            Shell.Result r = Shell.exec(ctx,
                    "dumpsys package " + pkg
                            + " | grep -m1 -E 'suspended='",
                    20_000);
            if (r.completed && r.output.contains("suspended=true")) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            ApplicationInfo info = ctx.getPackageManager()
                    .getApplicationInfo(pkg, 0);
            return (info.flags & FLAG_SUSPENDED) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** 净化前备份：每行 pkg\t原状态，同包只记第一次。 */
    private static void backupBeforePurify(Context ctx, List<App> targets,
                                           Cleanup.Logger logger) {
        String existing = Prefs.getSystemPurifyBackup(ctx);
        Set<String> recorded = new HashSet<>();
        StringBuilder sb = new StringBuilder();
        if (!existing.trim().isEmpty()) {
            sb.append(existing.trim()).append("\n");
            for (String line : existing.split("\n")) {
                String[] parts = line.split("\t");
                if (parts.length >= 1) recorded.add(parts[0]);
            }
        }
        int added = 0;
        for (App app : targets) {
            if (recorded.contains(app.pkg)) continue;
            sb.append(app.pkg).append("\t").append(app.stateText())
                    .append("\n");
            added++;
        }
        Prefs.setSystemPurifyBackup(ctx, sb.toString());
        logger.log("净化前备份完成：新增 " + added
                + " 条原状态记录（已存 Prefs，还原按此写回）。");
    }

    /**
     * 一键还原：按备份逐个 unsuspend + enable 并读回验证；
     * 全部成功才清备份。返回 [成功, 失败]；无备份返回 null。
     */
    static int[] restoreAll(Context ctx, Cleanup.Logger logger)
            throws Exception {
        String backup = Prefs.getSystemPurifyBackup(ctx);
        if (backup.trim().isEmpty()) {
            logger.log("系统净化：没有备份记录，无可还原。");
            OperationState.updateProgress(100, "没有备份，无可还原");
            return null;
        }
        List<String> pkgs = new ArrayList<>();
        for (String line : backup.split("\n")) {
            String[] parts = line.trim().split("\t");
            if (parts.length >= 1 && parts[0].contains(".")) {
                pkgs.add(parts[0]);
            }
        }
        int ok = 0, fail = 0;
        for (int i = 0; i < pkgs.size(); i++) {
            String pkg = pkgs.get(i);
            OperationState.updateProgress(10 + 70 * i / pkgs.size(),
                    "正在还原 " + pkg + "（" + (i + 1)
                            + "/" + pkgs.size() + "）…");
            Shell.Result unsuspend = Shell.exec(ctx,
                    "pm unsuspend --user 0 " + pkg, 20_000);
            Shell.Result enable = Shell.exec(ctx,
                    "pm enable " + pkg, 20_000);
            logger.log("还原 " + pkg + " → unsuspend "
                    + (unsuspend.completed
                    ? "退出码 " + unsuspend.exitCode
                    : "未完成") + "，enable "
                    + (enable.completed
                    ? "退出码 " + enable.exitCode : "未完成"));
        }
        OperationState.updateProgress(85, "正在读回验证还原状态…");
        for (String pkg : pkgs) {
            boolean suspended = isSuspendedNow(ctx, pkg);
            boolean localOk = false;
            try {
                ApplicationInfo info = ctx.getPackageManager()
                        .getApplicationInfo(pkg, 0);
                localOk = info.enabled
                        && (info.flags & FLAG_SUSPENDED) == 0;
            } catch (Exception ignored) {
            }
            if (!suspended && localOk) {
                ok++;
                logger.log("还原验证 ✓ " + pkg + " 已恢复启用。");
            } else {
                fail++;
                logger.log("还原验证 ✗ " + pkg
                        + "：仍挂起/禁用，如实记失败，备份保留可重试，"
                        + "也可在「修复被挂起的应用」逐项放行。");
            }
        }
        if (fail == 0) {
            Prefs.setSystemPurifyBackup(ctx, "");
            logger.log("系统净化：全部还原成功，备份已清除。");
        }
        OperationState.updateProgress(100,
                "还原完成：成功 " + ok + "，失败 " + fail);
        return new int[]{ok, fail};
    }

    static boolean hasBackup(Context ctx) {
        return !Prefs.getSystemPurifyBackup(ctx).trim().isEmpty();
    }

    // ---------- 后台治理 ----------

    /**
     * 近 7 天活跃靠前应用（UsageStats 前台时长排序，标注开机
     * 自启动）。需「使用情况访问」；没授权返回空并记日志。
     * 核心与净界自身不列入可限制清单。
     */
    static List<BgApp> scanBackground(Context ctx, Cleanup.Logger logger) {
        List<BgApp> out = new ArrayList<>();
        if (!StorageClean.hasUsageAccess(ctx)) {
            logger.log("后台治理：还没授予「使用情况访问」，"
                    + "读不到活跃排行。点授权按钮后回来再扫描。");
            OperationState.updateProgress(100, "未授予使用情况访问");
            return out;
        }
        OperationState.updateProgress(25, "正在统计近 7 天活跃…");
        UsageStatsManager usm = (UsageStatsManager)
                ctx.getSystemService(Context.USAGE_STATS_SERVICE);
        long end = System.currentTimeMillis();
        long start = end - 7L * 24 * 3600 * 1000;
        Map<String, UsageStats> stats = usm == null
                ? new HashMap<String, UsageStats>()
                : usm.queryAndAggregateUsageStats(start, end);
        Set<String> autostart = autostartPackages(ctx);
        PackageManager pm = ctx.getPackageManager();
        List<BgApp> all = new ArrayList<>();
        for (Map.Entry<String, UsageStats> e : stats.entrySet()) {
            String pkg = e.getKey();
            long fg = e.getValue().getTotalTimeInForeground();
            if (fg <= 0) continue;
            if (ctx.getPackageName().equals(pkg)) continue;
            if (CORE_PKGS.containsKey(pkg)) continue;
            String lower = pkg.toLowerCase(Locale.US);
            boolean corePrefix = false;
            for (String prefix : CORE_PREFIXES) {
                if (lower.startsWith(prefix)) corePrefix = true;
            }
            if (corePrefix) continue;
            boolean system = false;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            } catch (Exception ignored) {
            }
            all.add(new BgApp(pkg, SuspendedApps.labelFor(ctx, pkg),
                    fg, e.getValue().getLastTimeUsed(),
                    autostart.contains(pkg), system));
        }
        Collections.sort(all, new Comparator<BgApp>() {
            @Override
            public int compare(BgApp a, BgApp b) {
                return Long.compare(b.foregroundMs, a.foregroundMs);
            }
        });
        for (int i = 0; i < Math.min(20, all.size()); i++) {
            out.add(all.get(i));
        }
        logger.log("后台治理：近 7 天活跃靠前 " + out.size()
                + " 个（核心已排除）。勾选要限制后台的，"
                + "微信/QQ 等要收消息的别勾。");
        OperationState.updateProgress(100, "后台活跃扫描完成");
        return out;
    }

    private static Set<String> autostartPackages(Context ctx) {
        Set<String> set = new HashSet<>();
        try {
            Intent boot = new Intent(Intent.ACTION_BOOT_COMPLETED);
            for (ResolveInfo ri : ctx.getPackageManager()
                    .queryBroadcastReceivers(boot, 0)) {
                if (ri.activityInfo != null) {
                    set.add(ri.activityInfo.packageName);
                }
            }
        } catch (Exception ignored) {
        }
        return set;
    }

    private static final String[] BG_OPS = {
            "RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND",
            "BACKGROUND_START_ACTIVITY",
    };

    /**
     * 限制勾选应用后台：先备份各 appops 原模式，再逐项 set ignore
     * 并读回验证。返回 [成功应用数, 失败应用数]。
     */
    static int[] restrictBackground(Context ctx, List<BgApp> selected,
                                    Cleanup.Logger logger)
            throws Exception {
        int ok = 0, fail = 0;
        backupBeforeRestrict(ctx, selected, logger);
        for (int i = 0; i < selected.size(); i++) {
            BgApp app = selected.get(i);
            OperationState.updateProgress(
                    10 + 80 * i / Math.max(1, selected.size()),
                    "正在限制 " + app.label + " 后台（" + (i + 1)
                            + "/" + selected.size() + "）…");
            boolean appOk = true;
            for (String op : BG_OPS) {
                Shell.Result r = Shell.exec(ctx,
                        "appops set " + app.pkg + " " + op + " ignore",
                        20_000);
                logger.log("appops set " + app.pkg + " " + op
                        + " ignore → " + (r.completed
                        ? "退出码 " + r.exitCode : "未完成"));
                Shell.Result verify = Shell.exec(ctx,
                        "appops get " + app.pkg + " " + op, 20_000);
                String out = verify.output == null ? "" : verify.output;
                if (out.contains("ignore") || out.contains("deny")) {
                    logger.log("后台限制验证 ✓ " + app.pkg + " " + op);
                } else {
                    appOk = false;
                    logger.log("后台限制验证 ✗ " + app.pkg + " " + op
                            + "：读回未确认（" + verify.lastLine()
                            + "），如实记失败。");
                }
            }
            if (appOk) ok++;
            else fail++;
        }
        Prefs.addSystemBgRestrictCount(ctx, ok);
        OperationState.updateProgress(100,
                "后台限制完成：成功 " + ok + "，失败 " + fail);
        logger.log("后台治理汇总：成功 " + ok + "，失败 " + fail
                + "。被限制应用的后台通知可能延迟，异常点还原后台限制。");
        return new int[]{ok, fail};
    }

    /** 限制前备份：每行 pkg\tOP\t原模式，同项只记第一次。 */
    private static void backupBeforeRestrict(Context ctx,
                                             List<BgApp> selected,
                                             Cleanup.Logger logger) {
        String existing = Prefs.getSystemBgBackup(ctx);
        Set<String> recorded = new HashSet<>();
        StringBuilder sb = new StringBuilder();
        if (!existing.trim().isEmpty()) {
            sb.append(existing.trim()).append("\n");
            for (String line : existing.split("\n")) {
                String[] parts = line.split("\t");
                if (parts.length >= 2) recorded.add(parts[0] + "\t" + parts[1]);
            }
        }
        int added = 0;
        for (BgApp app : selected) {
            for (String op : BG_OPS) {
                if (recorded.contains(app.pkg + "\t" + op)) continue;
                String mode = "default";
                try {
                    Shell.Result r = Shell.exec(ctx,
                            "appops get " + app.pkg + " " + op, 20_000);
                    String out = r.output == null ? "" : r.output;
                    if (out.contains("ignore")) mode = "ignore";
                    else if (out.contains("deny")) mode = "deny";
                    else if (out.contains("allow")) mode = "allow";
                } catch (Exception ignored) {
                }
                sb.append(app.pkg).append("\t").append(op)
                        .append("\t").append(mode).append("\n");
                added++;
            }
        }
        Prefs.setSystemBgBackup(ctx, sb.toString());
        logger.log("后台限制前备份完成：新增 " + added
                + " 条原模式记录（还原按此写回）。");
    }

    /** 还原后台限制：按备份写回原模式并读回验证。 */
    static int[] restoreBackground(Context ctx, Cleanup.Logger logger)
            throws Exception {
        String backup = Prefs.getSystemBgBackup(ctx);
        if (backup.trim().isEmpty()) {
            logger.log("后台治理：没有备份记录，无可还原。");
            OperationState.updateProgress(100, "没有备份，无可还原");
            return null;
        }
        List<String[]> rows = new ArrayList<>();
        for (String line : backup.split("\n")) {
            String[] parts = line.trim().split("\t");
            if (parts.length >= 3) rows.add(parts);
        }
        int ok = 0, fail = 0;
        for (int i = 0; i < rows.size(); i++) {
            String pkg = rows.get(i)[0];
            String op = rows.get(i)[1];
            String mode = rows.get(i)[2];
            OperationState.updateProgress(
                    10 + 80 * i / Math.max(1, rows.size()),
                    "正在还原 " + pkg + " " + op + "…");
            Shell.Result r = Shell.exec(ctx,
                    "appops set " + pkg + " " + op + " " + mode, 20_000);
            Shell.Result verify = Shell.exec(ctx,
                    "appops get " + pkg + " " + op, 20_000);
            String out = verify.output == null ? "" : verify.output;
            boolean pass = "default".equals(mode)
                    ? !out.contains("ignore") && !out.contains("deny")
                    : out.contains(mode);
            logger.log("还原后台 " + pkg + " " + op + " → " + mode
                    + "（" + (r.completed
                    ? "退出码 " + r.exitCode : "未完成") + "）"
                    + (pass ? " 验证 ✓" : " 验证 ✗ 读回未确认"));
            if (pass) ok++;
            else fail++;
        }
        if (fail == 0) {
            Prefs.setSystemBgBackup(ctx, "");
            logger.log("后台治理：全部还原成功，备份已清除。");
        }
        OperationState.updateProgress(100,
                "后台还原完成：成功 " + ok + "，失败 " + fail);
        return new int[]{ok, fail};
    }

    static boolean hasBgBackup(Context ctx) {
        return !Prefs.getSystemBgBackup(ctx).trim().isEmpty();
    }

    // ---------- 性能概况（只读） ----------

    /** 内存/存储/后台进程概况 + 净化前后计数，不编造性能数字。 */
    static String performanceReport(Context ctx) {
        StringBuilder sb = new StringBuilder();
        ActivityManager am = (ActivityManager)
                ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo mi =
                    new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            sb.append("内存：可用 ").append(Insight.fmtBytes(mi.availMem))
                    .append(" / 共 ").append(Insight.fmtBytes(mi.totalMem));
            if (mi.lowMemory) sb.append("（低内存警告）");
            try {
                List<ActivityManager.RunningAppProcessInfo> procs =
                        am.getRunningAppProcesses();
                sb.append("\n后台进程：")
                        .append(procs == null ? "读不到"
                                : procs.size() + " 个（本机可见范围）");
            } catch (Exception e) {
                sb.append("\n后台进程：读不到");
            }
        }
        try {
            StatFs stat = new StatFs(
                    Environment.getDataDirectory().getPath());
            sb.append("\n存储：可用 ")
                    .append(Insight.fmtBytes(stat.getAvailableBytes()))
                    .append(" / 共 ")
                    .append(Insight.fmtBytes(stat.getTotalBytes()));
        } catch (Exception e) {
            sb.append("\n存储：读取失败");
        }
        sb.append("\n净化计数：累计已净化挂起 ")
                .append(Prefs.getSystemPurifyCount(ctx))
                .append(" 项，后台限制 ")
                .append(Prefs.getSystemBgRestrictCount(ctx))
                .append(" 个应用（均为读回验证成功的计数）。");
        sb.append("\n说明：挂起是把臃肿应用冻住不让它后台跑，"
                + "不删数据、随时还原；性能收益以你实际体感为准，"
                + "这里不编造百分比。");
        return sb.toString();
    }
}
