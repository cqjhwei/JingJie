package com.az.skipad;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 设置与跳过日志的存取。全部存在本地 SharedPreferences，不联网。 */
final class Prefs {

    static final String FILE = "skipad";
    static final String KEY_ENABLED = "enabled";           // 主开关
    static final String KEY_WECHAT_ALIPAY = "wechat_alipay"; // 微信/支付宝内也生效
    static final String KEY_STRONG_MODE = "strong_mode";   // 强力模式：找不到「跳过」时点右上角，v1.4 起默认开
    static final String KEY_FEEDBACK = "feedback";         // 跳过成功时提示（震动+小字），默认开
    static final String KEY_SKIP_COUNT = "skip_count";     // 累计跳过次数
    static final String KEY_LOG = "log";                   // 最近跳过日志（每行一条）
    static final String KEY_LAST_DETECT = "last_detect";   // 最近一次检测状态（包名 \t 结果 \t 时间）
    static final String KEY_STRONG_MODE_MIGRATED_V18 = "strong_mode_migrated_v18"; // 1.8 强力模式强制开一次标记
    static final String KEY_SERVICE_STARTED = "service_started"; // 服务最近启动时间
    static final String KEY_DIAGNOSTIC_LOG = "diagnostic_log"; // 最近会话诊断（每行一条）
    static final String KEY_ADB_PAIRED = "adb_paired";     // v3.0 无线调试已配对
    static final String KEY_ADB_CONNECT_PORT = "adb_connect_port"; // v4.6 上次连接成功的无线调试端口缓存
    static final String KEY_CLOCK_SECONDS = "clock_seconds"; // v4.5 状态栏时钟显示秒（期望状态，shell 写系统设置后读回验证才落盘）
    static final String KEY_AUTO_RESTORE_A11Y = "auto_restore_accessibility"; // v4.7 重启自动恢复无障碍（需主动启用）
    static final String KEY_KEEPALIVE_FGS = "keepalive_foreground"; // v4.7 前台保活服务（常驻通知，默认关）
    static final String KEY_WIZARD_AUTOSTART_DONE = "wizard_autostart_done"; // v4.7 保活向导：自启动手动确认
    static final String KEY_WIZARD_RECENTS_DONE = "wizard_recents_done"; // v4.7 保活向导：最近任务锁定手动确认
    static final String KEY_LAST_HEAL_RESULT = "last_heal_result"; // v4.8 上次无障碍自愈结果/失败原因（自检行显示）
    static final String KEY_A11Y_LAST_SEEN_MS = "a11y_last_seen_enabled_ms"; // v4.8 上次确认无障碍开启的时间（撤销检测）
    static final String KEY_CLEANUP_BACKUP = "cleanup_backup"; // v3.0 清理备份（每行一条改动前原值）
    static final String KEY_CLEANUP_LOG = "cleanup_log";   // v3.0 起配对/连接/清理共用操作日志
    static final String KEY_CLEANUP_CHECKED = "cleanup_checked"; // v3.0 清理清单勾选状态
    static final String KEY_IME_GUARD_BACKUP = "ime_guard_backup"; // v6.3 输入法守护组件禁用前备份（每行 pkg\t类名\t原状态）
    static final String KEY_SYSTEM_PURIFY_BACKUP = "system_purify_backup"; // v6.4 系统净化挂起前备份（每行 pkg\t原状态）
    static final String KEY_SYSTEM_BG_BACKUP = "system_bg_backup"; // v6.4 后台限制前备份（每行 pkg\tOP\t原模式）
    static final String KEY_SYSTEM_PURIFY_COUNT = "system_purify_count"; // v6.4 累计净化验证成功项数
    static final String KEY_SYSTEM_BG_COUNT = "system_bg_count"; // v6.4 累计后台限制验证成功应用数
    // 界面折叠区展开状态（3.4 追加）：默认收起，用户展开后重启保持
    static final String KEY_UI_DIAGNOSTIC_EXPANDED = "ui_diagnostic_expanded";
    static final String KEY_UI_SNAPSHOT_EXPANDED = "ui_snapshot_expanded";
    static final String KEY_UI_CLEANUP_EXPANDED = "ui_cleanup_list_expanded";
    static final String KEY_UI_APP_MANAGEMENT_EXPANDED = "ui_app_management_expanded";
    static final String KEY_UI_LOG_EXPANDED = "ui_operation_log_expanded"; // 执行日志折叠区（3.7）
    static final String KEY_UI_RECENT_EXPANDED = "ui_recent_records_expanded"; // 最近跳过记录折叠区（3.8）
    static final String KEY_UI_COLLAPSE_MIGRATED_V38 = "ui_collapse_migrated_v38"; // 3.8 长列表一次性收起迁移标记
    static final String KEY_DISABLED_APPS = "disabled_apps"; // 单独关掉跳过的包名集合
    static final String KEY_RECENT_APPS = "recent_apps";
    static final String KEY_UI_LAST_TAB = "ui_last_tab"; // v5.0 底部导航上次页签     // 最近检测过的包名（最新在前，每行一个）
    static final String KEY_SHORTCUT_PENDING = "shortcut_pending"; // v5.6 快捷键一次性续点标记：target|到期ms|是否已续点（target=version/developer，v5.7 长按自动连点=version7）
    static final int MAX_LOG = 20;
    static final int MAX_DIAGNOSTIC_LOG = 8;
    static final int MAX_OPERATION_LOG_LINES = 240;

    private Prefs() {
    }

    static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static int getLastTab(Context ctx) {
        return get(ctx).getInt(KEY_UI_LAST_TAB, 0);
    }

    static void setLastTab(Context ctx, int tab) {
        get(ctx).edit().putInt(KEY_UI_LAST_TAB, tab).apply();
    }

    static boolean saveSnapshots(Context c){ return get(c).getBoolean("snapshot_opt_in",false); }
    static boolean isEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_ENABLED, true);
    }

    static boolean isWechatAlipayEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_WECHAT_ALIPAY, false);
    }

    static boolean isStrongModeEnabled(Context ctx) {
        // v1.4 起默认开：酷狗/爱奇艺/芒果TV/腾讯视频的跳过钮都读不到文字，
        // 只靠文字匹配跳不掉。1.8 首次运行还会强制开一次（见下），
        // 避免旧版本界面把开关存成关后一直不生效。
        return get(ctx).getBoolean(KEY_STRONG_MODE, true);
    }
    static synchronized void ensureStrongModeForcedOnce(Context ctx) {
        SharedPreferences prefs = get(ctx);
        if (prefs.getBoolean(KEY_STRONG_MODE_MIGRATED_V18, false)) return;
        prefs.edit().putBoolean(KEY_STRONG_MODE_MIGRATED_V18, true).apply();
    }

    /** 界面折叠区是否展开：默认收起（false），展开/收起状态持久化。 */
    static boolean isUiExpanded(Context ctx, String key) {
        return get(ctx).getBoolean(key, false);
    }

    static void setUiExpanded(Context ctx, String key, boolean expanded) {
        get(ctx).edit().putBoolean(key, expanded).apply();
    }

    /**
     * 3.8 迁移：长列表（快照/诊断/清理清单/应用管理/执行日志/
     * 最近记录）存量展开状态一次性全部收起。用户反馈快照列表
     * 全部展开满屏占地方；旧版本展开过一次状态就一直保持，
     * 升级后先收起，之后展开/收起仍按用户操作持久化。
     */
    static synchronized void ensureUiCollapsedOnce(Context ctx) {
        SharedPreferences prefs = get(ctx);
        if (prefs.getBoolean(KEY_UI_COLLAPSE_MIGRATED_V38, false)) return;
        prefs.edit()
                .putBoolean(KEY_UI_DIAGNOSTIC_EXPANDED, false)
                .putBoolean(KEY_UI_SNAPSHOT_EXPANDED, false)
                .putBoolean(KEY_UI_CLEANUP_EXPANDED, false)
                .putBoolean(KEY_UI_APP_MANAGEMENT_EXPANDED, false)
                .putBoolean(KEY_UI_LOG_EXPANDED, false)
                .putBoolean(KEY_UI_RECENT_EXPANDED, false)
                .putBoolean(KEY_UI_COLLAPSE_MIGRATED_V38, true)
                .commit();
    }

    /** 单个 App 是否启用跳过：默认开，用户在「应用管理」关掉后持久化。 */
    // v4.6 单独关掉跳过的包名集合缓存：scan() 每 200ms 查一次，
    // 旧版每次 getStringSet 都拷贝集合。缓存后只在开关变化时失效。
    private static volatile java.util.Set<String> disabledAppsCache;

    private static java.util.Set<String> disabledApps(Context ctx) {
        java.util.Set<String> cached = disabledAppsCache;
        if (cached == null) {
            cached = new java.util.HashSet<>(get(ctx).getStringSet(
                    KEY_DISABLED_APPS,
                    java.util.Collections.<String>emptySet()));
            disabledAppsCache = cached;
        }
        return cached;
    }

    static boolean isAppSkipEnabled(Context ctx, String pkg) {
        if (pkg == null) return false;
        return !disabledApps(ctx).contains(pkg);
    }

    static synchronized void setAppSkipEnabled(Context ctx, String pkg, boolean enabled) {
        java.util.Set<String> disabled = new java.util.HashSet<>(
                get(ctx).getStringSet(KEY_DISABLED_APPS,
                        java.util.Collections.<String>emptySet()));
        if (enabled) disabled.remove(pkg); else disabled.add(pkg);
        get(ctx).edit().putStringSet(KEY_DISABLED_APPS, disabled).apply();
        disabledAppsCache = new java.util.HashSet<>(disabled);
        recordRecentApp(ctx, pkg);
    }

    static java.util.Set<String> getDisabledApps(Context ctx) {
        return new java.util.HashSet<>(get(ctx).getStringSet(KEY_DISABLED_APPS,
                java.util.Collections.<String>emptySet()));
    }

    /** 记录最近检测过的 App（最新在前，最多 40 个），应用管理列表用。 */
    static synchronized void recordRecentApp(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        java.util.List<String> apps = getRecentApps(ctx);
        if (!apps.isEmpty() && pkg.equals(apps.get(0))) return;
        apps.remove(pkg);
        apps.add(0, pkg);
        while (apps.size() > 40) apps.remove(apps.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String app : apps) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(app);
        }
        get(ctx).edit().putString(KEY_RECENT_APPS, sb.toString()).apply();
    }

    static java.util.List<String> getRecentApps(Context ctx) {
        java.util.List<String> apps = new java.util.ArrayList<>();
        String s = get(ctx).getString(KEY_RECENT_APPS, "");
        if (s != null && !s.isEmpty()) {
            for (String line : s.split("\n")) {
                String pkg = line.trim();
                if (!pkg.isEmpty() && !apps.contains(pkg)) apps.add(pkg);
            }
        }
        return apps;
    }

    static boolean isFeedbackEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_FEEDBACK, true);
    }

    static int getSkipCount(Context ctx) {
        return get(ctx).getInt(KEY_SKIP_COUNT, 0);
    }

    /**
     * 记录一次成功跳过：累计次数 +1，并写日志（时间 \t 包名 \t 点中的文字，
     * 最新在最前，最多保留 20 条）。文字匹配和强力模式成功时都调用这里，
     * 所以计数两条路径都算。
     */
    static synchronized void addLog(Context ctx, String pkg, String text) {
        get(ctx).edit()
                .putString(KEY_LOG, prependLogEntry(ctx, pkg, text))
                .putInt(KEY_SKIP_COUNT, getSkipCount(ctx) + 1)
                .apply();
    }

    /** 把一条记录拼到日志最前（最新在最前，最多保留 MAX_LOG 条）。 */
    private static String prependLogEntry(Context ctx, String pkg, String text) {
        String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        // 日志是制表符分隔的逐行格式，文字里的 tab/换行会冲坏
        // 解析（跳过按钮文字可能带换行），入日志前压成空格。
        String safeText = text == null ? ""
                : text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
        String entry = time + "\t" + pkg + "\t" + safeText;
        String old = get(ctx).getString(KEY_LOG, "");
        StringBuilder sb = new StringBuilder(entry);
        if (old != null && !old.isEmpty()) {
            String[] lines = old.split("\n");
            int keep = Math.min(lines.length, MAX_LOG - 1);
            for (int i = 0; i < keep; i++) {
                sb.append('\n').append(lines[i]);
            }
        }
        return sb.toString();
    }

    static String getLog(Context ctx) {
        String log = get(ctx).getString(KEY_LOG, "");
        return log == null ? "" : log;
    }

    /**
     * 记录最近一次开屏检测的结果（包名 \t 结果 \t 时间），界面显示用。
     * 结果三种：「已跳过（文字）」「已点右上角（强力）」「未找到跳过按钮」。
     * 让用户能判断服务到底有没有在跑、有没有检测到——没跳掉时也能看到
     * 是服务没运行，还是运行了但没找到按钮。
     */
    static void setLastDetect(Context ctx, String pkg, String result) {
        String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        get(ctx).edit()
                .putString(KEY_LAST_DETECT, pkg + "\t" + result + "\t" + time)
                .apply();
    }

    /** 最近一次检测状态的原始串（包名 \t 结果 \t 时间），没有则空串。 */
    static String getLastDetect(Context ctx) {
        String s = get(ctx).getString(KEY_LAST_DETECT, "");
        return s == null ? "" : s;
    }

    /** 服务连接时记录最近启动时间，诊断区显示用。 */
    static void setServiceStarted(Context ctx) {
        String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
        get(ctx).edit().putString(KEY_SERVICE_STARTED, time).apply();
    }

    static String getServiceStarted(Context ctx) {
        String s = get(ctx).getString(KEY_SERVICE_STARTED, "");
        return s == null ? "" : s;
    }

    /**
     * 记录一次会话诊断（最新在最前，最多保留 8 条）。
     * 字段：会话开始时间 \t 包名 \t Activity简短类名 \t 会话类型 \t
     * 首次扫描节点数 \t 是否检出广告标签 \t 是否检出跳过候选 \t
     * 强力点击次数 \t 盲点次数 \t 结果 \t 点击触发路径（v3.6 起，
     * 如 通用·跳过文字 / 强力坐标右上 / 盲点右上 / 掌阅坐标）。
     * （v2.0 起加 Activity 字段；旧记录少一个字段，界面解析时兼容。）
     * 用户截图发回后，可直接判断卡在服务未运行、没检出标签/候选、
     * 还是点了但广告没消失；Activity 用于按页面写专属规则。
     */
    static synchronized void addDiagnostic(Context ctx, long sessionStartMs, String pkg,
                                           String activity, String sessionType,
                                           int firstNodeCount,
                                           boolean adLabelSeen, boolean skipTextSeen,
                                           int strongClicks, int blindClicks, String result,
                                           String clickPath) {
        String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date(sessionStartMs));
        String entry = time + "\t" + pkg + "\t" + activity + "\t" + sessionType
                + "\t" + firstNodeCount
                + "\t" + (adLabelSeen ? "是" : "否")
                + "\t" + (skipTextSeen ? "是" : "否")
                + "\t" + strongClicks + "\t" + blindClicks + "\t" + result
                + "\t" + (clickPath == null || clickPath.isEmpty() ? "无点击" : clickPath);
        String old = get(ctx).getString(KEY_DIAGNOSTIC_LOG, "");
        StringBuilder sb = new StringBuilder(entry);
        if (old != null && !old.isEmpty()) {
            String[] lines = old.split("\n");
            int keep = Math.min(lines.length, MAX_DIAGNOSTIC_LOG - 1);
            for (int i = 0; i < keep; i++) {
                sb.append('\n').append(lines[i]);
            }
        }
        get(ctx).edit().putString(KEY_DIAGNOSTIC_LOG, sb.toString()).apply();
    }

    static String getDiagnosticLog(Context ctx) {
        String s = get(ctx).getString(KEY_DIAGNOSTIC_LOG, "");
        return s == null ? "" : s;
    }

    // ---------- v3.0 系统广告清理 ----------

    static boolean isAdbPaired(Context ctx) {
        return get(ctx).getBoolean(KEY_ADB_PAIRED, false);
    }

    static void setAdbPaired(Context ctx, boolean paired) {
        get(ctx).edit().putBoolean(KEY_ADB_PAIRED, paired).apply();
    }

    /** v4.6 上次连接成功的无线调试端口（0=无缓存）。端口重启/
     *  重开无线调试后可能变，连接时先试缓存、失败清掉走 mDNS。 */
    static int getAdbConnectPort(Context ctx) {
        return get(ctx).getInt(KEY_ADB_CONNECT_PORT, 0);
    }

    static void setAdbConnectPort(Context ctx, int port) {
        get(ctx).edit().putInt(KEY_ADB_CONNECT_PORT, port).apply();
    }

    /** 状态栏时钟显示秒的期望状态（默认关）；4.6 起直写或 shell
     *  写入并读回验证一致后更新。 */
    static boolean isClockSecondsEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_CLOCK_SECONDS, false);
    }

    static void setClockSecondsEnabled(Context ctx, boolean enabled) {
        get(ctx).edit().putBoolean(KEY_CLOCK_SECONDS, enabled).apply();
    }

    /** v4.7 重启自动恢复无障碍（主动启用后方可恢复）。 */
    static boolean isAutoRestoreAccessibility(Context ctx) {
        return get(ctx).getBoolean(KEY_AUTO_RESTORE_A11Y, false);
    }

    static void setAutoRestoreAccessibility(Context ctx, boolean enabled) {
        get(ctx).edit().putBoolean(KEY_AUTO_RESTORE_A11Y, enabled).apply();
    }

    /** v4.8 上次无障碍自愈结果（带时间，自检行显示，方便定位失败原因）。 */
    static void setLastHealResult(Context ctx, String result) {
        String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date());
        get(ctx).edit().putString(KEY_LAST_HEAL_RESULT,
                time + " " + result).apply();
    }

    static String getLastHealResult(Context ctx) {
        String s = get(ctx).getString(KEY_LAST_HEAL_RESULT, "");
        return s == null ? "" : s;
    }

    /** v4.8 记录上次确认无障碍处于开启的时间（撤销检测用）。 */
    static void markAccessibilitySeenEnabled(Context ctx) {
        long now = System.currentTimeMillis();
        if (now - get(ctx).getLong(KEY_A11Y_LAST_SEEN_MS, 0) > 600_000L) {
            get(ctx).edit().putLong(KEY_A11Y_LAST_SEEN_MS, now).apply();
        }
    }

    static long getAccessibilityLastSeenMs(Context ctx) {
        return get(ctx).getLong(KEY_A11Y_LAST_SEEN_MS, 0);
    }

    /** v4.7 前台保活服务（默认关，常驻通知换进程优先级）。 */
    static boolean isKeepAliveForeground(Context ctx) {
        return get(ctx).getBoolean(KEY_KEEPALIVE_FGS, false);
    }

    static void setKeepAliveForeground(Context ctx, boolean enabled) {
        get(ctx).edit().putBoolean(KEY_KEEPALIVE_FGS, enabled).apply();
    }

    /** v4.7 保活向导手动确认项（系统无检测接口，用户打勾留存）。 */
    static boolean isWizardDone(Context ctx, String key) {
        return get(ctx).getBoolean(key, false);
    }

    static void setWizardDone(Context ctx, String key, boolean done) {
        get(ctx).edit().putBoolean(key, done).apply();
    }

    /**
     * 清理备份：JSON 数组字符串，每条记录改动前的原值
     * （开关原状态/组件原挂起状态/渠道原重要性），还原时写回。
     * 同一改动点只记第一次，重复清理不覆盖原值（逻辑在 Cleanup）。
     */
    static String getCleanupBackup(Context ctx) {
        String s = get(ctx).getString(KEY_CLEANUP_BACKUP, "");
        return s == null ? "" : s;
    }

    static void setCleanupBackup(Context ctx, String json) {
        get(ctx).edit().putString(KEY_CLEANUP_BACKUP, json).commit();
    }

    /** v6.3 输入法守护备份：禁用组件前原状态，还原按此写回。 */
    static String getImeGuardBackup(Context ctx) {
        String s = get(ctx).getString(KEY_IME_GUARD_BACKUP, "");
        return s == null ? "" : s;
    }

    static void setImeGuardBackup(Context ctx, String value) {
        get(ctx).edit().putString(KEY_IME_GUARD_BACKUP, value).commit();
    }

    /** v6.4 系统净化备份：挂起前原状态，还原按此写回。 */
    static String getSystemPurifyBackup(Context ctx) {
        String s = get(ctx).getString(KEY_SYSTEM_PURIFY_BACKUP, "");
        return s == null ? "" : s;
    }

    static void setSystemPurifyBackup(Context ctx, String value) {
        get(ctx).edit().putString(KEY_SYSTEM_PURIFY_BACKUP, value).commit();
    }

    /** v6.4 后台限制备份：appops 原模式，还原按此写回。 */
    static String getSystemBgBackup(Context ctx) {
        String s = get(ctx).getString(KEY_SYSTEM_BG_BACKUP, "");
        return s == null ? "" : s;
    }

    static void setSystemBgBackup(Context ctx, String value) {
        get(ctx).edit().putString(KEY_SYSTEM_BG_BACKUP, value).commit();
    }

    static int getSystemPurifyCount(Context ctx) {
        return get(ctx).getInt(KEY_SYSTEM_PURIFY_COUNT, 0);
    }

    static void addSystemPurifyCount(Context ctx, int delta) {
        if (delta <= 0) return;
        get(ctx).edit().putInt(KEY_SYSTEM_PURIFY_COUNT,
                getSystemPurifyCount(ctx) + delta).apply();
    }

    static int getSystemBgRestrictCount(Context ctx) {
        return get(ctx).getInt(KEY_SYSTEM_BG_COUNT, 0);
    }

    static void addSystemBgRestrictCount(Context ctx, int delta) {
        if (delta <= 0) return;
        get(ctx).edit().putInt(KEY_SYSTEM_BG_COUNT,
                getSystemBgRestrictCount(ctx) + delta).apply();
    }

    static void setCleanupLog(Context ctx, String log) {
        get(ctx).edit().putString(KEY_CLEANUP_LOG, log).apply();
    }

    /**
     * 追加一行配对 / 连接 / 清理操作日志并返回完整日志。
     *
     * 所有阶段都逐行落盘。用户进入系统设置时，主界面可能
     * 不在前台，用户回来后仍能在配对按钮下方的常驻日志区看到全过程。
     * 每行带时间，最多保留最近 240 行，避免日志无限膨胀。
     */
    static synchronized String appendCleanupLog(Context ctx, String line) {
        String safe = line == null ? "" : line;
        String entry;
        if (safe.trim().isEmpty()) {
            entry = "";
        } else {
            String time = new SimpleDateFormat("HH:mm:ss", Locale.CHINA)
                    .format(new Date());
            entry = time + " " + safe;
        }
        String old = getCleanupLog(ctx);
        String combined = old.isEmpty() ? entry : old + "\n" + entry;
        // v4.6 日志 IO 节流：先数换行，没超上限不 split 整份日志
        // （清理/配对时逐行追加，旧版每行都拆 240 行再拼回）。
        int lineCount = 1;
        for (int i = 0; i < combined.length(); i++) {
            if (combined.charAt(i) == '\n') lineCount++;
        }
        if (lineCount > MAX_OPERATION_LOG_LINES) {
            String[] lines = combined.split("\n", -1);
            StringBuilder sb = new StringBuilder();
            for (int i = lines.length - MAX_OPERATION_LOG_LINES;
                 i < lines.length; i++) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(lines[i]);
            }
            combined = sb.toString();
        }
        get(ctx).edit().putString(KEY_CLEANUP_LOG, combined).apply();
        return combined;
    }

    static String getCleanupLog(Context ctx) {
        String s = get(ctx).getString(KEY_CLEANUP_LOG, "");
        return s == null ? "" : s;
    }

    /** 清理清单勾选状态：itemId → 是否勾选，存成「id=1,id=0」串。 */
    static boolean isCleanupItemChecked(Context ctx, String itemId,
                                        boolean defaultChecked) {
        String s = get(ctx).getString(KEY_CLEANUP_CHECKED, "");
        if (s != null) {
            for (String part : s.split(",")) {
                String[] kv = part.split("=", 2);
                if (kv.length == 2 && kv[0].equals(itemId)) {
                    return "1".equals(kv[1]);
                }
            }
        }
        return defaultChecked;
    }

    static synchronized void setCleanupItemChecked(Context ctx, String itemId,
                                                   boolean checked) {
        String s = get(ctx).getString(KEY_CLEANUP_CHECKED, "");
        StringBuilder sb = new StringBuilder();
        boolean replaced = false;
        if (s != null && !s.isEmpty()) {
            for (String part : s.split(",")) {
                String[] kv = part.split("=", 2);
                if (kv.length == 2 && kv[0].equals(itemId)) {
                    part = itemId + "=" + (checked ? "1" : "0");
                    replaced = true;
                }
                if (sb.length() > 0) sb.append(',');
                sb.append(part);
            }
        }
        if (!replaced) {
            if (sb.length() > 0) sb.append(',');
            sb.append(itemId).append('=').append(checked ? "1" : "0");
        }
        get(ctx).edit().putString(KEY_CLEANUP_CHECKED, sb.toString()).apply();
    }
}
