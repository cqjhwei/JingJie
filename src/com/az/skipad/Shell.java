package com.az.skipad;

import android.content.Context;

import io.github.muntashirakon.adb.AdbStream;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * shell 命令通道：经已连接的本机 adbd 以 shell 身份执行命令。
 *
 * 每条命令开一条 exec: 流，命令后附退出码标记行
 * （; echo __JINGJIE_EXIT__$?），读到标记即知命令跑完并拿到退出码。
 * libadb 在对端关流时有竞态、小命令偶尔丢输出（肉呆去广告的手机版
 * 因此改用常驻命令服务），这里用标记 + 丢输出时重试一次兜底：
 * 清理用到的命令（pm suspend、am start、dumpsys 等）重复执行无害。
 *
 * v4.9：所有 exec: 流串行化。真机日志证明旧版连接成功后在后台
 * 线程异步 pm grant 自授权，与触发连接的主命令同秒并发开流，
 * 授权流丢输出/未完成而主命令成功，导致直写权限从未授上。
 * 现在只有用户主动请求才授权，且任一时刻只开一条 shell 流。连接
 * 阶段不持流锁，避免与 AdbManager 连接锁交叉死锁。
 */
final class Shell {

    private static final String MARKER = "__JINGJIE_EXIT__";
    private static final Object EXEC_LOCK = new Object();

    static final class Result {
        final String output;   // 标准输出+错误合并（exec: 不分流）
        final int exitCode;    // -1 表示没读到退出码
        final boolean completed; // 是否读到标记（命令确实跑完）

        Result(String output, int exitCode, boolean completed) {
            this.output = output;
            this.exitCode = exitCode;
            this.completed = completed;
        }

        boolean ok() {
            return completed && exitCode == 0;
        }

        /** 输出最后一行（失败原因常在最后一行），日志用。 */
        String lastLine() {
            String s = output == null ? "" : output.trim();
            int idx = s.lastIndexOf('\n');
            return idx >= 0 ? s.substring(idx + 1).trim() : s;
        }
    }

    private Shell() {
    }

    /** 确保已连接（必要时自动重连），然后串行执行命令。 */
    static Result exec(Context context, String command, long timeoutMs)
            throws Exception {
        AdbManager manager = AdbManager.get(context);
        for (int attempt = 0; attempt < 2; attempt++) {
            // 连接/重连不持 EXEC_LOCK：用户单独请求授权
            // 时要拿 EXEC_LOCK 开 grant 流，若这里持锁等连接锁、
            // 那边持连接锁等流锁，就会交叉死锁。
            if (!manager.connected()) {
                if (!manager.connectLocal()) throw new IllegalStateException("本机 ADB 未连接");
            }
            Result result;
            synchronized (EXEC_LOCK) {
                result = execOnce(manager, command, timeoutMs);
            }
            if (result.completed || !result.output.isEmpty()
                    || attempt == 1) {
                return result;
            }
            // 疑似 libadb 关流竞态丢输出，释放流锁后重连重试一次
        }
        throw new IllegalStateException("shell 命令未执行");
    }

    // Only the foreground permission button reaches this method. Hold the stream lock
    // through propagation to avoid a second command racing the grant.
    static boolean requestDirectWrite(AdbManager m, Context c) throws InterruptedException {
        synchronized(EXEC_LOCK) {
            if (ClockSeconds.hasDirectWritePermission(c)) return true;
            try {
                Result result = execOnce(m, "pm grant --user " + android.os.Process.myUid()/100000
                        + " com.az.skipad android.permission.WRITE_SECURE_SETTINGS",8000);
                Prefs.appendCleanupLog(c,"授权命令已完成 " + result.completed + "，退出码 " + result.exitCode);
            } catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
            catch(Exception e){Prefs.appendCleanupLog(c,"未收到完整授权回执 "+e.getClass().getSimpleName());}
            boolean ok = Recovery.awaitGrant(new Recovery.Probe() {
                public boolean granted(){return ClockSeconds.hasDirectWritePermission(c);}
                public void pause(int ms) throws InterruptedException {Thread.sleep(ms);}
            });
            Prefs.appendCleanupLog(c,"直写权限连续核验"+(ok?"通过":"未确认，请检查系统授权限制"));
            return ok;
        }
    }

    private static Result execOnce(AdbManager manager, String command,
                                   long timeoutMs) throws Exception {
        final AdbStream stream = manager.openStream(
                "exec:" + command + "; echo " + MARKER + "$?");
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    InputStream in = stream.openInputStream();
                    byte[] chunk = new byte[8192];
                    int n;
                    while ((n = in.read(chunk)) >= 0) {
                        synchronized (buffer) {
                            buffer.write(chunk, 0, n);
                        }
                        if (containsMarker(buffer)) break;
                    }
                } catch (Exception ignored) {
                    // 流被关/超时关闭都走这里，按已读到的内容判定
                }
            }
        }, "jingjie-shell-reader");
        reader.setDaemon(true);
        reader.start();
        reader.join(timeoutMs);
        boolean alive = reader.isAlive();
        try {
            stream.close();
        } catch (Exception ignored) {
        }
        if (alive) reader.join(1_000);

        String text;
        synchronized (buffer) {
            text = buffer.toString("UTF-8");
        }
        int markerAt = text.lastIndexOf(MARKER);
        if (markerAt < 0) {
            return new Result(text, -1, false);
        }
        String tail = text.substring(markerAt + MARKER.length()).trim();
        int exitCode = -1;
        try {
            exitCode = Integer.parseInt(tail.split("\\s+")[0]);
        } catch (Exception ignored) {
        }
        return new Result(text.substring(0, markerAt), exitCode, exitCode >= 0);
    }

    private static boolean containsMarker(ByteArrayOutputStream buffer) {
        synchronized (buffer) {
            byte[] data = buffer.toByteArray();
            byte[] marker = MARKER.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            outer:
            for (int i = data.length - marker.length; i >= 0; i--) {
                for (int j = 0; j < marker.length; j++) {
                    if (data[i + j] != marker[j]) continue outer;
                }
                // 标记后还要有退出码数字才算完整
                int start=i+marker.length;
                for(int k=start;k<data.length;k++){
                    if(data[k]==10 || data[k]==13) return k>start;
                    if(data[k]<48 || data[k]>57)break;
                }
                return false;
            }
            return false;
        }
    }
}
