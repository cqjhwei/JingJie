package com.az.skipad;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 日志一键打包分享（v3.7）。
 *
 * 用户反馈执行日志不好截图：内容长、要滚动截好几张，录屏滚动时
 * 文字还有重叠。改成和快照一样一键打包：把执行日志（配对/连接/
 * 扫描/清理/还原）、最近跳过记录、诊断会话三份文本打成一个 zip，
 * 经系统分享发出，文件名带时间戳。分享走 MiniFileProvider，
 * 文件放在外部专属目录 logs/ 下（免存储权限），旧日志包自动清理，
 * 只留最近几个。
 */
final class LogExport {

    static final String DIR_NAME = "logs";
    private static final int MAX_ZIPS = 5;

    private LogExport() {
    }

    /** 日志包目录：优先外部专属目录，不可用时用内部目录（同快照）。 */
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
     * 把三份日志文本打成 zip，返回 zip 文件；失败返回 null。
     * entries 为文件名 → 文本内容，按传入顺序写入。
     */
    static File zipLogs(Context ctx, LinkedHashMap<String, String> entries) {
        // 带毫秒：同秒连点两次打包不覆盖上一个还在分享的 zip
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.CHINA)
                .format(new Date());
        File zip = new File(dir(ctx), "净界日志_" + stamp + ".zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                String content = e.getValue() == null ? "" : e.getValue();
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        } catch (Exception ex) {
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
            return null;
        }
        cleanupOldZips(ctx, zip);
        return zip;
    }

    /** 只保留最近 MAX_ZIPS 个日志包，刚生成的这个不删。 */
    private static void cleanupOldZips(Context ctx, File keep) {
        File[] files = dir(ctx).listFiles();
        if (files == null) return;
        java.util.List<File> zips = new java.util.ArrayList<>();
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".zip")) zips.add(f);
        }
        zips.sort(new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        for (int i = MAX_ZIPS; i < zips.size(); i++) {
            File f = zips.get(i);
            if (!f.equals(keep)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }
}
