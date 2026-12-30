package com.az.skipad;

import android.app.AppOpsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.os.storage.StorageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * v5.0 存储清理：垃圾扫描与删除。
 * 安全原则：只列清单、用户勾选确认才删；系统目录与个人
 * 照片/视频/文档目录默认排除；微信/QQ 只展示大小不删。
 */
final class StorageClean {

    static final class Item {
        final File file;
        final String kind;      // 类别：残留安装包/大文件/空文件夹/缩略图缓存
        final long size;
        final boolean defaultChecked;
        final boolean deletable;

        Item(File file, String kind, long size,
             boolean defaultChecked, boolean deletable) {
            this.file = file;
            this.kind = kind;
            this.size = size;
            this.defaultChecked = defaultChecked;
            this.deletable = deletable;
        }
    }

    static final class ScanResult {
        final List<Item> items = new ArrayList<>();
        String summary = "";
        boolean permissionDenied;
    }

    private StorageClean() {
    }

    static boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return true; // 旧系统走运行时权限，扫描失败会如实提示
    }

    static boolean hasUsageAccess(Context ctx) {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(
                    Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isProtectedPath(String path) {
        String p = path.toLowerCase(Locale.US);
        return p.contains("/dcim/") || p.endsWith("/dcim")
                || p.contains("/pictures/") || p.endsWith("/pictures")
                || p.contains("/movies/") || p.endsWith("/movies")
                || p.contains("/documents/") || p.endsWith("/documents")
                || p.contains("/music/") || p.endsWith("/music")
                || p.contains("/android/data/")
                || p.contains("/android/obb/");
    }

    private static long dirSize(File dir, int depth) {
        if (depth > 6) return 0;
        long total = 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        for (File child : children) {
            if (child.isDirectory()) total += dirSize(child, depth + 1);
            else total += child.length();
            if (total > 20L * 1024 * 1024 * 1024) break;
        }
        return total;
    }

    /** 扫描垃圾（后台线程调用）。 */
    static ScanResult scan(Context ctx) {
        ScanResult result = new ScanResult();
        File root = Environment.getExternalStorageDirectory();
        if (root == null || !root.canRead()) {
            result.permissionDenied = true;
            result.summary = "读不到内部存储：请先授予「所有文件访问」权限。";
            return result;
        }
        long started = System.currentTimeMillis();
        List<Item> found = new ArrayList<>();
        walk(root, 0, found, started);

        // 微信 / QQ 缓存只展示大小，不进可删清单
        StringBuilder chat = new StringBuilder();
        String[][] chatDirs = {
                {"微信", "Android/data/com.tencent.mm"},
                {"微信(旧目录)", "Tencent/MicroMsg"},
                {"QQ", "Android/data/com.tencent.mobileqq"},
                {"QQ文件", "Tencent/QQfile_recv"},
        };
        for (String[] entry : chatDirs) {
            File dir = new File(root, entry[1]);
            if (dir.exists()) {
                long size = dirSize(dir, 0);
                if (size > 0) {
                    if (chat.length() > 0) chat.append(" · ");
                    chat.append(entry[0]).append(" ")
                            .append(Insight.fmtBytes(size));
                }
            }
        }
        File download = new File(root, "Download");
        long downloadSize = download.exists() ? dirSize(download, 0) : 0;

        Collections.sort(found, new Comparator<Item>() {
            @Override
            public int compare(Item a, Item b) {
                return Long.compare(b.size, a.size);
            }
        });
        long total = 0;
        for (Item item : found) {
            if (result.items.size() < 200) result.items.add(item);
            total += item.size;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("扫描完成：可清理候选 ").append(found.size())
                .append(" 项，合计约 ").append(Insight.fmtBytes(total));
        if (found.size() > result.items.size()) {
            sb.append("（清单只显示最大的 ").append(result.items.size())
                    .append(" 项）");
        }
        sb.append("\n下载目录：").append(Insight.fmtBytes(downloadSize));
        if (chat.length() > 0) {
            sb.append("\n聊天应用占用（只展示，不自动删）：").append(chat);
        }
        sb.append("\n勾选后点「删除勾选项」才会删；照片/视频/文档目录"
                + "已默认排除。");
        result.summary = sb.toString();
        return result;
    }

    private static void walk(File dir, int depth, List<Item> found,
                             long started) {
        if (depth > 5) return;
        if (System.currentTimeMillis() - started > 60000) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        if (children.length == 0 && depth > 0
                && !isProtectedPath(dir.getAbsolutePath())) {
            found.add(new Item(dir, "空文件夹", 0, true, true));
            return;
        }
        for (File child : children) {
            String name = child.getName();
            String path = child.getAbsolutePath();
            if (child.isDirectory()) {
                if (name.equals(".thumbnails")) {
                    long size = dirSize(child, 0);
                    if (size > 0) {
                        found.add(new Item(child, "缩略图缓存", size,
                                true, true));
                    }
                    continue;
                }
                // Android/data、Android/obb 不深入（应用私有数据）
                if (path.contains("/Android/data")
                        || path.contains("/Android/obb")) {
                    continue;
                }
                walk(child, depth + 1, found, started);
            } else {
                long size = child.length();
                String lower = name.toLowerCase(Locale.US);
                if (lower.endsWith(".apk") && !isProtectedPath(path)) {
                    found.add(new Item(child, "残留安装包", size,
                            false, true));
                } else if (size > 100L * 1024 * 1024
                        && !isProtectedPath(path)) {
                    found.add(new Item(child, "大文件", size,
                            false, true));
                }
            }
        }
    }

    /** 删除勾选项，返回 [成功数, 释放字节]，逐项记日志。 */
    static long[] deleteItems(Context ctx, List<Item> items) {
        long ok = 0;
        long freed = 0;
        for (Item item : items) {
            if (!item.deletable) continue;
            if (isProtectedPath(item.file.getAbsolutePath())
                    && !"缩略图缓存".equals(item.kind)) {
                Prefs.appendCleanupLog(ctx, "存储清理：跳过受保护路径 "
                        + item.file.getAbsolutePath());
                continue;
            }
            boolean deleted = deleteRecursive(item.file);
            if (deleted) {
                ok++;
                freed += item.size;
            }
            Prefs.appendCleanupLog(ctx, "存储清理："
                    + (deleted ? "已删除 " : "删除失败 ")
                    + item.kind + " " + item.file.getAbsolutePath()
                    + "（" + Insight.fmtBytes(item.size) + "）");
        }
        return new long[]{ok, freed};
    }

    private static boolean deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        return file.delete() || !file.exists();
    }

    /** 应用占用/缓存排行（需使用情况访问授权，后台线程调用）。 */
    static String appStorageRanking(Context ctx) {
        if (!hasUsageAccess(ctx)) {
            return "未授予「使用情况访问」：点下方按钮授权后，"
                    + "这里显示各应用占用与缓存排行。";
        }
        try {
            StorageStatsManager manager = (StorageStatsManager)
                    ctx.getSystemService(Context.STORAGE_STATS_SERVICE);
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            final List<String[]> rows = new ArrayList<>();
            for (ApplicationInfo app : apps) {
                try {
                    UUID uuid = StorageManager.UUID_DEFAULT;
                    if (Build.VERSION.SDK_INT >= 26 && app.storageUuid != null) {
                        uuid = app.storageUuid;
                    }
                    StorageStats stats = manager.queryStatsForPackage(
                            uuid, app.packageName, Process.myUserHandle());
                    long cache = stats.getCacheBytes();
                    long data = stats.getDataBytes();
                    long code = stats.getAppBytes();
                    if (cache + data + code < 1024 * 1024) continue;
                    CharSequence label = pm.getApplicationLabel(app);
                    rows.add(new String[]{
                            label == null ? app.packageName : label.toString(),
                            String.valueOf(cache + data + code),
                            String.valueOf(cache),
                            String.valueOf(data),
                            String.valueOf(code)});
                } catch (Exception ignored) { }
            }
            Collections.sort(rows, new Comparator<String[]>() {
                @Override
                public int compare(String[] a, String[] b) {
                    return Long.compare(Long.parseLong(b[1]),
                            Long.parseLong(a[1]));
                }
            });
            StringBuilder sb = new StringBuilder();
            sb.append("应用占用排行（总占用 · 缓存 · 数据 · 本体）：");
            int shown = 0;
            for (String[] row : rows) {
                if (shown >= 20) break;
                sb.append("\n").append(shown + 1).append(". ").append(row[0])
                        .append("：").append(Insight.fmtBytes(
                                Long.parseLong(row[1])))
                        .append(" · 缓存 ").append(Insight.fmtBytes(
                                Long.parseLong(row[2])))
                        .append(" · 数据 ").append(Insight.fmtBytes(
                                Long.parseLong(row[3])))
                        .append(" · 本体 ").append(Insight.fmtBytes(
                                Long.parseLong(row[4])));
                shown++;
            }
            if (shown == 0) sb.append("\n（暂无数据）");
            return sb.toString();
        } catch (Exception e) {
            return "应用占用读取失败：" + e.getMessage();
        }
    }
}
