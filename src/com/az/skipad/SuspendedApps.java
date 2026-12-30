package com.az.skipad;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v5.4 修复被挂起的应用。
 *
 * 背景：用户锁屏轮播壁纸/乐划锁屏打不开，系统提示
 * 「该应用是由 Shell 所管理」——这是应用被 shell 身份
 * pm suspend 挂起（或 pm disable 禁用）后的典型表现，
 * 净界之前就存在，疑似肉呆等工具挂起 com.heytap.pictorial。
 *
 * 扫描：shell `pm list packages -d`（禁用列表）+ 本机
 * PackageManager 枚举 FLAG_SUSPENDED / enabled=false，
 * 两路合并去重。放行：shell `pm unsuspend` + `pm enable`，
 * 再读回验证（禁用列表 + 本机状态），全程记执行日志。
 * 只放行，不删除、不清数据。
 */
final class SuspendedApps {

    /** ApplicationInfo.FLAG_SUSPENDED（0x40000000），用字面量避开隐藏 API 差异。 */
    private static final int FLAG_SUSPENDED = 0x40000000;

    static final String PICTORIAL_PKG = "com.heytap.pictorial";

    /** 已知包名 → 中文名（系统组件标签常取不到或为英文）。 */
    private static final Map<String, String> KNOWN_NAMES =
            new LinkedHashMap<>();

    static {
        KNOWN_NAMES.put("com.heytap.pictorial", "乐划锁屏 / 锁屏轮播壁纸");
        KNOWN_NAMES.put("com.opos.ads", "OPPO 广告服务");
        KNOWN_NAMES.put("com.heytap.market", "软件商店");
        KNOWN_NAMES.put("com.oppo.market", "软件商店");
        KNOWN_NAMES.put("com.coloros.assistantscreen", "负一屏 / 智能助理");
        KNOWN_NAMES.put("com.heytap.browser", "OPPO 浏览器");
        KNOWN_NAMES.put("com.coloros.browser", "OPPO 浏览器");
        KNOWN_NAMES.put("com.heytap.themestore", "主题商店");
        KNOWN_NAMES.put("com.nearme.themestore", "主题商店");
        KNOWN_NAMES.put("com.oplus.games", "游戏中心");
        KNOWN_NAMES.put("com.coloros.gamespace", "游戏空间");
        KNOWN_NAMES.put("com.heytap.quicksearchbox", "下拉搜索");
        KNOWN_NAMES.put("com.coloros.quicksearchbox", "下拉搜索");
        KNOWN_NAMES.put("com.oplus.aiunit", "小布建议");
        KNOWN_NAMES.put("com.heytap.speechassist", "小布助手");
        KNOWN_NAMES.put("com.coloros.video", "系统视频");
        KNOWN_NAMES.put("com.heytap.music", "系统音乐");
        KNOWN_NAMES.put("com.coloros.gallery3d", "相册");
        KNOWN_NAMES.put("com.coloros.filemanager", "文件管理");
        KNOWN_NAMES.put("com.oplus.filemanager", "文件管理");
        KNOWN_NAMES.put("com.android.settings", "设置");
        KNOWN_NAMES.put("com.android.systemui", "系统界面");
    }

    static final class Entry {
        final String pkg;
        final String label;
        final boolean suspended;
        final boolean disabled;

        Entry(String pkg, String label, boolean suspended, boolean disabled) {
            this.pkg = pkg;
            this.label = label;
            this.suspended = suspended;
            this.disabled = disabled;
        }

        String stateText() {
            if (suspended && disabled) return "已挂起 + 已禁用";
            if (suspended) return "已挂起（Shell 管理）";
            return "已禁用";
        }
    }

    private SuspendedApps() {
    }

    static String labelFor(Context ctx, String pkg) {
        String known = KNOWN_NAMES.get(pkg);
        if (known != null) return known;
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (label != null && label.length() > 0
                    && !pkg.equals(label.toString())) {
                return label.toString();
            }
        } catch (Exception ignored) {
        }
        return pkg;
    }

    /**
     * 扫描被挂起/禁用应用。需已配对连接（shell 读禁用列表）；
     * 本机枚举补挂起状态。返回条目列表，乐划锁屏排最前。
     */
    static List<Entry> scan(Context ctx, Cleanup.Logger logger)
            throws Exception {
        Map<String, boolean[]> found = new LinkedHashMap<>();
        // [0]=suspended [1]=disabled

        OperationState.updateProgress(20, "正在读取禁用应用列表…");
        Shell.Result disabled = Shell.exec(ctx,
                "pm list packages -d", 20_000);
        if (disabled.completed) {
            for (String line : disabled.output.split("\n")) {
                String pkg = parsePackageLine(line);
                if (pkg != null) {
                    boolean[] state = found.get(pkg);
                    if (state == null) {
                        state = new boolean[2];
                        found.put(pkg, state);
                    }
                    state[1] = true;
                }
            }
            logger.log("禁用列表读取完成，共 " + found.size() + " 个。");
        } else {
            logger.log("禁用列表读取未完成（" + disabled.lastLine()
                    + "），改用本机枚举。");
        }

        OperationState.updateProgress(55, "正在枚举挂起状态…");
        try {
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo info : apps) {
                boolean suspended = (info.flags & FLAG_SUSPENDED) != 0;
                boolean dis = !info.enabled;
                if (!suspended && !dis) continue;
                boolean[] state = found.get(info.packageName);
                if (state == null) {
                    state = new boolean[2];
                    found.put(info.packageName, state);
                }
                if (suspended) state[0] = true;
                if (dis) state[1] = true;
            }
        } catch (Exception e) {
            logger.log("本机枚举挂起状态失败：" + e.getMessage());
        }

        // dumpsys 交叉核对乐划锁屏（用户报障项，单独确认）
        OperationState.updateProgress(80, "正在核对乐划锁屏状态…");
        try {
            Shell.Result dump = Shell.exec(ctx,
                    "dumpsys package " + PICTORIAL_PKG
                            + " | grep -i -E 'suspended|enabled=' | head -5",
                    20_000);
            if (dump.completed && !dump.output.trim().isEmpty()) {
                logger.log("乐划锁屏 dumpsys 状态："
                        + dump.output.trim().replace("\n", " / "));
                if (dump.output.toLowerCase().contains("suspended=true")
                        || dump.output.contains("suspended: true")) {
                    boolean[] state = found.get(PICTORIAL_PKG);
                    if (state == null) {
                        state = new boolean[2];
                        found.put(PICTORIAL_PKG, state);
                    }
                    state[0] = true;
                }
            }
        } catch (Exception ignored) {
        }

        List<Entry> entries = new ArrayList<>();
        for (Map.Entry<String, boolean[]> e : found.entrySet()) {
            if (ctx.getPackageName().equals(e.getKey())) continue;
            entries.add(new Entry(e.getKey(), labelFor(ctx, e.getKey()),
                    e.getValue()[0], e.getValue()[1]));
        }
        // 乐划锁屏置顶，其余按中文名排
        java.util.Collections.sort(entries,
                new java.util.Comparator<Entry>() {
                    @Override
                    public int compare(Entry a, Entry b) {
                        boolean aP = PICTORIAL_PKG.equals(a.pkg);
                        boolean bP = PICTORIAL_PKG.equals(b.pkg);
                        if (aP != bP) return aP ? -1 : 1;
                        return a.label.compareTo(b.label);
                    }
                });
        logger.log("扫描完成：被挂起/禁用应用 " + entries.size() + " 个。");
        OperationState.updateProgress(100,
                "扫描完成，共 " + entries.size() + " 个");
        return entries;
    }

    /**
     * 放行一个应用：pm unsuspend + pm enable，读回验证。
     * 返回是否确认放行成功（本机状态已恢复且不在禁用列表）。
     */
    static boolean release(Context ctx, String pkg, Cleanup.Logger logger)
            throws Exception {
        String label = labelFor(ctx, pkg);
        logger.log("放行「" + label + "」(" + pkg + ")：执行 pm unsuspend…");
        OperationState.updateProgress(30, "正在放行 " + label + "…");
        Shell.Result unsuspend = Shell.exec(ctx,
                "pm unsuspend " + pkg, 20_000);
        logger.log("pm unsuspend " + pkg + " → "
                + (unsuspend.completed
                        ? "退出码 " + unsuspend.exitCode + "，"
                                + unsuspend.output.trim()
                        : "未完成：" + unsuspend.lastLine()));

        OperationState.updateProgress(60, "正在启用 " + label + "…");
        Shell.Result enable = Shell.exec(ctx,
                "pm enable " + pkg, 20_000);
        logger.log("pm enable " + pkg + " → "
                + (enable.completed
                        ? "退出码 " + enable.exitCode + "，"
                                + enable.output.trim()
                        : "未完成：" + enable.lastLine()));

        OperationState.updateProgress(85, "正在读回验证 " + label + "…");
        boolean stillDisabled = false;
        Shell.Result disabled = Shell.exec(ctx,
                "pm list packages -d", 20_000);
        if (disabled.completed) {
            for (String line : disabled.output.split("\n")) {
                if (pkg.equals(parsePackageLine(line))) {
                    stillDisabled = true;
                    break;
                }
            }
        }
        boolean localOk = false;
        String localState = "读不到本机状态";
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            boolean suspended = (info.flags & FLAG_SUSPENDED) != 0;
            localOk = info.enabled && !suspended;
            localState = "enabled=" + info.enabled
                    + "，suspended=" + suspended;
        } catch (Exception e) {
            localState = "本机查询失败：" + e.getMessage();
        }
        boolean ok = !stillDisabled && localOk;
        logger.log("放行验证「" + label + "」：" + localState
                + "，禁用列表" + (stillDisabled ? "仍包含" : "已不包含")
                + " → " + (ok ? "放行成功" : "尚未确认放行"));
        OperationState.updateProgress(100, ok
                ? label + " 已放行"
                : label + " 放行未确认，详见日志");
        return ok;
    }

    private static String parsePackageLine(String line) {
        if (line == null) return null;
        String s = line.trim();
        if (!s.startsWith("package:")) return null;
        String pkg = s.substring("package:".length()).trim();
        // 行尾可能带 uid 等附加信息，只取包名部分
        int space = pkg.indexOf(' ');
        if (space > 0) pkg = pkg.substring(0, space);
        return pkg.isEmpty() ? null : pkg;
    }
}
