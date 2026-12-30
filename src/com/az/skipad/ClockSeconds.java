package com.az.skipad;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;

/** 按用户选择恢复时钟秒数，权限以系统两处读回为准。 */
final class ClockSeconds {

    static final String SETTING = "clock_seconds";

    private static volatile boolean observerRegistered;
    private static volatile long lastObserverHealMs;

    private ClockSeconds() {
    }

    /** 是否已拿到 WRITE_SECURE_SETTINGS（单独授权）。 */
    static boolean hasDirectWritePermission(Context ctx) {
        try {
            return ctx.checkSelfPermission(
                    "android.permission.WRITE_SECURE_SETTINGS")
                    == PackageManager.PERMISSION_GRANTED
                    && ctx.getPackageManager().checkPermission("android.permission.WRITE_SECURE_SETTINGS",ctx.getPackageName())==PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** 系统当前 clock_seconds；读不到返回 -1。 */
    static int currentValue(Context ctx) {
        try {
            return Settings.Secure.getInt(
                    ctx.getContentResolver(), SETTING, 0);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * 直写 clock_seconds 并读回验证。成功（读回一致）返回 true。
     * 无权限/写入抛错/读回不一致返回 false，调用方决定退回 shell。
     */
    static boolean writeDirect(Context ctx, boolean enabled) {
        if (!hasDirectWritePermission(ctx)) return false;
        int value = enabled ? 1 : 0;
        try {
            boolean put = Settings.Secure.putInt(
                    ctx.getContentResolver(), SETTING, value);
            return put && currentValue(ctx) == value;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 校验恢复：期望状态为开、系统值不是 1 时写回。
     * source 是触发来源（开机/无障碍启动/打开主界面），只在
     * 真的发生恢复或恢复不了时记日志，不刷屏、不打扰用户。
     */
    /**
     * v6.6 秒掉落即时监听：ColorOS 可能在运行中把 clock_seconds
     * 写回 0（不只重启），旧版只能等 15 分钟周期复查/打开界面
     * 才发现。注册 Settings.Secure 内容观察者，值被改掉立刻
     * 记日志（掉秒事件）并直写恢复（恢复事件），进程活着时
     * 秒级自愈。进程被杀/自启动被禁时观察者不存在，仍靠开机
     * 广播+周期复查兜底，属 ColorOS 硬限制，不夸大。
     * 幂等：多处调用只注册一次。
     */
    static void registerObserver(final Context ctx) {
        if (observerRegistered) return;
        synchronized (ClockSeconds.class) {
            if (observerRegistered) return;
            try {
                final Context app = ctx.getApplicationContext();
                HandlerThread thread = new HandlerThread(
                        "jingjie-clock-seconds-observer");
                thread.start();
                Uri uri = Settings.Secure.getUriFor(SETTING);
                app.getContentResolver().registerContentObserver(
                        uri, false,
                        new ContentObserver(
                                new Handler(thread.getLooper())) {
                            @Override
                            public void onChange(boolean selfChange) {
                                try {
                                    if (!Prefs.isClockSecondsEnabled(app)) {
                                        return;
                                    }
                                    int value = currentValue(app);
                                    if (value == 1) return;
                                    long now = System.currentTimeMillis();
                                    if (now - lastObserverHealMs < 5_000L) {
                                        return;
                                    }
                                    lastObserverHealMs = now;
                                    Prefs.appendCleanupLog(app,
                                            "状态栏时钟显示秒：监听到 "
                                            + "clock_seconds 被改成 "
                                            + value + "（掉秒），"
                                            + "立即直写恢复…");
                                    if (writeDirect(app, true)) {
                                        Prefs.appendCleanupLog(app,
                                                "状态栏时钟显示秒："
                                                + "已即时恢复为 1 ✓。");
                                    } else {
                                        Prefs.appendCleanupLog(app,
                                                "状态栏时钟显示秒："
                                                + "即时恢复失败（无直写"
                                                + "权限或被系统拦截），"
                                                + "开机复查或打开净界会"
                                                + "再试。请在保活向导中"
                                                + "单独核验直写权限。");
                                    }
                                } catch (Exception ignored) {
                                    // 监听恢复失败等周期复查兜底
                                }
                            }
                        });
                observerRegistered = true;
            } catch (Exception ignored) {
                // 注册失败不影响其他触发点
            }
        }
    }

    static void ensureRestored(Context ctx, String source) {
        try {
            if (!Prefs.isClockSecondsEnabled(ctx)) return;
            if (currentValue(ctx) == 1) return;
            Prefs.appendCleanupLog(ctx, "状态栏时钟显示秒："
                    + source + "发现 clock_seconds="
                    + currentValue(ctx) + "（掉秒），尝试直写恢复…");
            if (writeDirect(ctx, true)) {
                Prefs.appendCleanupLog(ctx, "状态栏时钟显示秒："
                        + source + "已直写恢复为 1 ✓（无需配对）。");
            } else {
                Prefs.appendCleanupLog(ctx, "状态栏时钟显示秒："
                        + source + "发现 clock_seconds 已被重置，"
                        + "但系统未确认写入，"
                        + "请在保活向导中核验直写权限"
                        + "并检查系统是否支持。");
            }
        } catch (Exception ignored) {
            // 恢复失败不影响其他功能
        }
    }
}
