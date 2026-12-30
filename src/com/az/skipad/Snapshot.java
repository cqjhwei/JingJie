package com.az.skipad;

import android.content.Context;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 节点树快照（v2.0 参考 GKD 的快照审查）。
 *
 * 之前规则全靠猜：按钮到底有没有文字、vid 是什么、Activity 叫什么，
 * 都不知道。快照把跳不过那一刻的完整节点树存成文本文件，用户在
 * 界面点分享发回，就能对着真实节点写精确规则。
 *
 * 文件存 getExternalFilesDir 下 snapshots/ 目录（免存储权限），
 * 文件名含包名和时间；保留最近 40 个、同包名最多 2 个，旧的自动删。
 *
 * v3.3 快照过滤：真机发现 photopicker、MT管理器、appdetail、
 * 文件管理等系统/工具包也抓快照，20 个名额被噪音占满，目标 App
 * 快照会被挤掉。系统包前缀与工具包名单不抓，已存的噪音快照在
 * 下次清理时一并删掉；另加一键打包 zip 分享全部快照，免得逐个发。
 */
final class Snapshot {

    static final String DIR_NAME = "snapshots";
    static final int MAX_FILES = 40;
    static final int MAX_PER_PACKAGE = 2;
    static final long MAX_AGE_MS = 7L * 24 * 3600 * 1000; // 快照只留 7 天，旧噪音不长期占包

    // 不抓快照的系统包前缀：系统组件没有开屏广告要适配，抓了只占名额。
    // 注意只过滤快照，不影响跳过扫描（自带浏览器等仍可跳过）。
    private static final String[] NOISE_PREFIXES = {
            "com.android.",   // photopicker、systemui、settings 等
            "com.oplus.",     // appdetail、launcher 等
            "com.coloros.",   // filemanager 等
            "com.heytap.",    // market、pictorial 等
            "com.oneplus.",
            "com.oppo.",
            "com.nearme.",
    };

    // 不抓快照的工具包（精确包名）
    private static final Set<String> NOISE_PACKAGES = new HashSet<>(Arrays.asList(
            "bin.mt.plus",              // MT管理器
            "android",                  // 打开方式选择器 ResolverActivity（包名就是 android，
                                        // com.android. 前缀匹配不到，23:34 快照包实证）
            "com.ylmf.androidclient",   // 文件管理（23:34 快照包 2 张）
            "com.ahuamiao.adcleaner"    // 肉呆去广告工具本身
    ));

    // 不抓快照的页面类型（Activity 简短类名包含子串）：选择器/文件
    // 列表/游戏/播放器/聊天/弹窗菜单都不是开屏广告页。只过滤
    // 快照，不影响跳过扫描（弹窗专属规则照常）。
    private static final String[] NOISE_ACTIVITY_PARTS = {
            "resolver", "chooser", "picker", "filelist", "document",
            "gameactivity", "videoplay", "playeractivity", "chatactivity",
            "commonpopup", "popupmenu"
    };
    private static final int MAX_SNAPSHOT_NODES = 5000; // 防节点树异常膨胀
    private static final int MAX_TEXT_LEN = 100;        // 单个 text/desc 截断长度

    private Snapshot() {
    }

    /** 快照目录：优先外部专属目录（用户能在文件管理器里找到），不可用时用内部目录。 */
    static File dir(Context ctx) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) base = ctx.getFilesDir();
        File dir = new File(base, DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * 抓取当前窗口节点树快照并存文件。成功返回文件，失败返回 null。
     * 格式：文件头（包名/Activity/时间/屏幕/节点数）+ 缩进节点树，
     * 每行含类名、vid、text、desc、clickable、visible、bounds、depth。
     */
    static File capture(Context ctx, AccessibilityNodeInfo root, String pkg, String activity) {
        if (!Prefs.saveSnapshots(ctx) || root==null || isNoisePackage(pkg) || isNoiseActivity(activity)
                || !pkg.matches("[a-zA-Z0-9_.]+")) return null;
        final boolean installer=false;
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.CHINA)
                    .format(new Date());
            String timeText = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                    .format(new Date());
            StringBuilder body = new StringBuilder();
            int[] nodeCount = {0};
            dumpNode(root, 0, body, nodeCount);

            StringBuilder sb = new StringBuilder();
            sb.append("净界节点树快照\n");
            if (installer) sb.append("类型：安装器快照（installer）\n");
            sb.append("包名：").append(pkg).append('\n');
            sb.append("Activity：").append(activity == null ? "未知" : activity).append('\n');
            sb.append("时间：").append(timeText).append('\n');
            sb.append("屏幕：").append(dm.widthPixels).append('x').append(dm.heightPixels)
                    .append('\n');
            sb.append("节点数：").append(nodeCount[0]).append('\n');
            // 内容指纹（节点树正文哈希）：同包同内容只留一张，
            // 跨会话重复抓到同一页（掌阅 2 节点、酷狗弹窗、QQ
            // 小游戏在 23:34 包里都是成对重复）不再占名额。
            sb.append("内容指纹：").append(body.toString().hashCode()).append('\n');
            sb.append("----\n");
            sb.append(body);

            if (hasSameContent(ctx, pkg, installer, body.toString())) {
                cleanup(ctx);
                return null; // 同内容已有快照，不重复存
            }
            File file = new File(dir(ctx),
                    (installer ? "installer_" : "") + pkg + "_" + stamp + ".txt");
            try (OutputStreamWriter writer = new OutputStreamWriter(
                    new FileOutputStream(file), StandardCharsets.UTF_8)) {
                writer.write(sb.toString());
            }
            cleanup(ctx);
            return file;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 深度优先遍历，缩进文本格式输出节点。迭代实现（显式栈）：
     * Compose 等深层节点树递归 dump 有栈溢出风险，迭代无此问题。
     */
    private static void dumpNode(AccessibilityNodeInfo root, int rootDepth,
                                 StringBuilder sb, int[] nodeCount) {
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        if (root == null) return;
        stack.push(root);
        depths.push(rootDepth);
        while (!stack.isEmpty() && nodeCount[0] < MAX_SNAPSHOT_NODES) {
            AccessibilityNodeInfo node = stack.pop();
            int depth = depths.pop();
            nodeCount[0]++;
            if(node.isPassword() || node.isEditable() || (android.os.Build.VERSION.SDK_INT>=34
                    && node.isAccessibilityDataSensitive())) continue;
            for (int i = 0; i < Math.min(depth,36); i++) sb.append("  ");
            sb.append(shortClassName(node.getClassName()));
            String vid = node.getViewIdResourceName();
            if (vid != null && vid.matches("[a-zA-Z0-9_.]+:id/[a-zA-Z_][a-zA-Z0-9_]{0,70}")) sb.append(" vid=").append(vid);
            String text = truncate(node.getText());
            if (text != null) sb.append(" text=\"").append(text).append('"');
            String desc = truncate(node.getContentDescription());
            if (desc != null) sb.append(" desc=\"").append(desc).append('"');
            if (node.isClickable()) sb.append(" clickable");
            if (node.isCheckable()) {
                sb.append(node.isChecked() ? " checkable checked"
                        : " checkable unchecked");
            }
            if (!node.isEnabled()) sb.append(" disabled");
            sb.append(node.isVisibleToUser() ? " visible" : " invisible");
            Rect rect = new Rect();
            node.getBoundsInScreen(rect);
            sb.append(" bounds=[").append(rect.left).append(',').append(rect.top)
                    .append("][").append(rect.right).append(',').append(rect.bottom).append(']');
            sb.append(" depth=").append(depth).append('\n');
            for (int i = node.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    stack.push(child);
                    depths.push(depth + 1);
                }
            }
        }
    }

    /** 已有同包名同内容（节点树正文相同）的快照时返回 true。 */
    private static boolean hasSameContent(Context ctx, String pkg,
                                          boolean installer, String body) {
        int hash = body.hashCode();
        for (File file : list(ctx)) {
            if (file.getName().startsWith("installer_") != installer) continue;
            if (!pkg.equals(packageOfFile(file))) continue;
            Integer old = contentHashOf(file);
            if (old != null && old == hash) return true;
        }
        return false;
    }

    /**
     * 快照文件的内容指纹：优先读文件头「内容指纹」行；旧文件
     * 没有该行时读正文（---- 之后）现算。读失败返回 null。
     */
    private static Integer contentHashOf(File file) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            boolean inBody = false;
            StringBuilder body = new StringBuilder();
            while ((line = reader.readLine()) != null) {
                if (!inBody) {
                    if (line.startsWith("内容指纹：")) {
                        try {
                            return Integer.parseInt(
                                    line.substring("内容指纹：".length()).trim());
                        } catch (NumberFormatException e) {
                            return null;
                        }
                    }
                    if ("----".equals(line)) inBody = true;
                } else {
                    body.append(line).append('\n');
                }
            }
            return inBody ? body.toString().hashCode() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String shortClassName(CharSequence className) {
        if (className == null) return "?";
        String s = className.toString();
        int dot = s.lastIndexOf('.');
        return dot >= 0 ? s.substring(dot + 1) : s;
    }

    static String truncate(CharSequence text) {
        if (text==null || text.length()>18) return null;
        String v=text.toString().trim();
        if(v.matches("跳过(广告)?([ ]*[0-9]{1,2}[秒sS]?)?")) return "跳过";
        return "广告".equals(v)||"关闭".equals(v) ? v : null;
    }

    /** 该包名是否属于不抓快照的系统/工具包噪音。 */
    static boolean isNoisePackage(String pkg) {
        if (pkg == null) return true;
        if (NOISE_PACKAGES.contains(pkg)) return true;
        for (String prefix : NOISE_PREFIXES) {
            if (pkg.startsWith(prefix)) return true;
        }
        return false;
    }

    /** 该 Activity 是否属于不抓快照的页面类型（选择器/文件/游戏等）。 */
    static boolean isNoiseActivity(String activity) {
        if (activity == null) return false;
        String simple = activity;
        int dot = simple.lastIndexOf('.');
        if (dot >= 0) simple = simple.substring(dot + 1);
        simple = simple.toLowerCase(Locale.ROOT);
        for (String part : NOISE_ACTIVITY_PARTS) {
            if (simple.contains(part)) return true;
        }
        return false;
    }

    /** 快照文件名 → 包名（去掉 _yyyyMMdd_HHmmss[_SSS].txt 后缀）。 */
    static String packageOfFile(File file) {
        String name = file.getName();
        if (name.startsWith("installer_")) {
            name = name.substring("installer_".length());
        }
        if (name.endsWith(".txt")) name = name.substring(0, name.length() - 4);
        // 文件名格式：包名_yyyyMMdd_HHmmss[_SSS]，包名本身可能含
        // 下划线，只剥尾部纯数字段（日期 8 位/时间 6 位/毫秒 3 位，
        // 最多剥 3 段且至少剥掉日期+时间两段才认）
        String result = name;
        int stripped = 0;
        while (stripped < 3) {
            int at = result.lastIndexOf('_');
            if (at <= 0) break;
            String tail = result.substring(at + 1);
            if (!isDigits(tail)
                    || !(tail.length() == 8 || tail.length() == 6
                    || tail.length() == 3)) {
                break;
            }
            result = result.substring(0, at);
            stripped++;
        }
        return stripped >= 2 ? result : name;
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** 最近快照文件列表，最新在前。 */
    static List<File> list(Context ctx) {
        File[] files = dir(ctx).listFiles();
        List<File> result = new ArrayList<>();
        if (files == null) return result;
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".txt")) result.add(f);
        }
        result.sort(new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        return result;
    }

    /**
     * 把全部快照打成一个 zip 放在快照目录，返回 zip 文件；没有快照
     * 或失败返回 null。旧 zip 先删掉，避免越积越多。
     */
    static File zipAll(Context ctx) {
        cleanup(ctx); // 打包前先清噪音/重复/过期，包里不带历史垃圾
        List<File> files = list(ctx);
        if (files.isEmpty()) return null;
        File dir = dir(ctx);
        // 不再删光旧 zip：上一次分享的 zip 接收方可能还没读完；
        // 只保留最近 3 个（cleanup 里另有 1 小时过期清理）。
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.CHINA)
                .format(new Date());
        File zip = new File(dir, "净界快照_" + stamp + ".zip");
        byte[] buffer = new byte[8192];
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (File file : files) {
                out.putNextEntry(new ZipEntry(file.getName()));
                try (FileInputStream in = new FileInputStream(file)) {
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                    }
                }
                out.closeEntry();
            }
            pruneZips(ctx, 3);
            return zip;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
            return null;
        }
    }

    /** 只保留最新 keep 个快照 zip。 */
    private static void pruneZips(Context ctx, int keep) {
        File[] all = dir(ctx).listFiles();
        if (all == null) return;
        List<File> zips = new ArrayList<>();
        for (File f : all) {
            if (f.isFile() && f.getName().endsWith(".zip")) zips.add(f);
        }
        zips.sort(new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        for (int i = keep; i < zips.size(); i++) {
            //noinspection ResultOfMethodCallIgnored
            zips.get(i).delete();
        }
    }

    /**
     * 快照保留策略：噪音包快照直接删；同包同内容只留最新一张；
     * 超过 7 天删；同包名只留最新 MAX_PER_PACKAGE 个；总数留
     * 最新 MAX_FILES 个。
     * 打包分享的 zip 超过 1 小时才删，免得刚分享出去文件就没了。
     */
    static void cleanup(Context ctx) {
        List<File> files = list(ctx); // 最新在前
        Map<String, Integer> perPackage = new HashMap<>();
        Set<String> seenContent = new HashSet<>();
        long cutoff = System.currentTimeMillis() - MAX_AGE_MS;
        int kept = 0;
        for (File file : files) {
            String pkg = packageOfFile(file);
            int count = perPackage.containsKey(pkg) ? perPackage.get(pkg) : 0;
            // installer_ 快照是自动安装卡住时故意存的，不按噪音删，
            // 但仍受同包名/总数/过期上限约束
            boolean installer = file.getName().startsWith("installer_");
            Integer hash = contentHashOf(file);
            String contentKey = hash == null ? null
                    : (installer ? "installer|" : "") + pkg + "|" + hash;
            boolean duplicate = contentKey != null
                    && seenContent.contains(contentKey);
            if ((!installer && isNoisePackage(pkg))
                    || file.lastModified() < cutoff
                    || duplicate
                    || count >= MAX_PER_PACKAGE || kept >= MAX_FILES) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            } else {
                if (contentKey != null) seenContent.add(contentKey);
                perPackage.put(pkg, count + 1);
                kept++;
            }
        }
        File[] all = dir(ctx).listFiles();
        if (all != null) {
            long zipCutoff = System.currentTimeMillis() - 3_600_000L;
            for (File f : all) {
                if (f.isFile() && f.getName().endsWith(".zip")
                        && f.lastModified() < zipCutoff) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }
}
