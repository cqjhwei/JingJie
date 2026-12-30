package com.az.skipad;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import android.sun.security.x509.AlgorithmId;
import android.sun.security.x509.CertificateAlgorithmId;
import android.sun.security.x509.CertificateExtensions;
import android.sun.security.x509.CertificateIssuerName;
import android.sun.security.x509.CertificateSerialNumber;
import android.sun.security.x509.CertificateSubjectName;
import android.sun.security.x509.CertificateValidity;
import android.sun.security.x509.CertificateVersion;
import android.sun.security.x509.CertificateX509Key;
import android.sun.security.x509.KeyIdentifier;
import android.sun.security.x509.PrivateKeyUsageExtension;
import android.sun.security.x509.SubjectKeyIdentifierExtension;
import android.sun.security.x509.X500Name;
import android.sun.security.x509.X509CertImpl;
import android.sun.security.x509.X509CertInfo;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.android.AdbMdns;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 系统广告清理的授权通道：App 自己通过无线调试配对、连接本机 adbd，
 * 拿到 shell 身份执行清理命令，不用装 Shizuku、不用连电脑。
 *
 * 做法参考开源项目「肉呆去广告」（rddmwmddr/android-ad-cleaner，MIT）
 * 的手机版路线，代码为本项目自写；ADB 协议实现用 libadb-android
 * （MuntashirAkon，双许可 GPL-3.0-or-later / Apache-2.0，按 Apache-2.0 使用），
 * 证书生成用 sun-security-android（同作者）。
 *
 * 配对凭据仅保存在本机，权限由用户单独确认。
 */
final class AdbManager extends AbsAdbConnectionManager {

    private static final long DISCOVERY_TIMEOUT_MS = 30_000L;
    private static final long PAIR_STAGE_TIMEOUT_MS = 25_000L;
    private static final long CONNECT_STAGE_TIMEOUT_MS = 25_000L;
    private static final long CACHED_PORT_TIMEOUT_MS = 6_000L; // v4.6 缓存端口试连超时
    private static final long PROGRESS_LOG_MS = 5_000L;

    private static volatile AdbManager instance;

    private final Context appContext;
    private final PrivateKey privateKey;
    private final Certificate certificate;
    // 提交配对码 / 建立连接的底层调用若超时，工作线程可能还在收尾；
    // 用这个标记阻止下一次尝试与它并发操作同一个连接管理器。
    private final AtomicBoolean protocolStageRunning = new AtomicBoolean(false);

    private AdbManager(Context context) throws Exception {
        appContext = context.getApplicationContext();
        setApi(Build.VERSION.SDK_INT);
        setTimeout(15, TimeUnit.SECONDS);
        File dir = new File(appContext.getFilesDir(), "adb");
        File keyFile = new File(dir, "key.pk8");
        File certFile = new File(dir, "cert.der");
        if(keyFile.exists()!=certFile.exists()) throw new IllegalStateException("配对记录不完整，已保留原文件。请检查备份。");
        if (keyFile.isFile() && certFile.isFile()) {
            privateKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(readAll(keyFile)));
            FileInputStream in = new FileInputStream(certFile);
            try {
                certificate = CertificateFactory.getInstance("X.509")
                        .generateCertificate(in);
            } finally {
                in.close();
            }
        } else {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048, new SecureRandom());
            KeyPair pair = gen.generateKeyPair();
            privateKey = pair.getPrivate();
            certificate = selfSigned(pair);
            if (!dir.exists()) dir.mkdirs();
            writeAll(keyFile, privateKey.getEncoded());
            writeAll(certFile, certificate.getEncoded());
        }
    }

    static AdbManager get(Context context) throws Exception {
        AdbManager local = instance;
        if (local == null) {
            synchronized (AdbManager.class) {
                local = instance;
                if (local == null) {
                    local = new AdbManager(context);
                    instance = local;
                }
            }
        }
        return local;
    }

    @Override
    protected PrivateKey getPrivateKey() {
        return privateKey;
    }

    @Override
    protected Certificate getCertificate() {
        return certificate;
    }

    @Override
    protected String getDeviceName() {
        return "净界";
    }

    /** 自签证书（libadb 示例同款写法）：CN=净界，有效期 100 年。 */
    private static Certificate selfSigned(KeyPair pair) throws Exception {
        String algorithm = "SHA512withRSA";
        Date notBefore = new Date();
        Date notAfter = new Date(System.currentTimeMillis()
                + 100L * 365 * 24 * 3600 * 1000);
        X500Name name = new X500Name("CN=JingJie");
        CertificateExtensions extensions = new CertificateExtensions();
        extensions.set("SubjectKeyIdentifier",
                new SubjectKeyIdentifierExtension(
                        new KeyIdentifier(pair.getPublic()).getIdentifier()));
        extensions.set("PrivateKeyUsage",
                new PrivateKeyUsageExtension(notBefore, notAfter));
        X509CertInfo info = new X509CertInfo();
        info.set("version", new CertificateVersion(2));
        info.set("serialNumber", new CertificateSerialNumber(
                new SecureRandom().nextInt() & Integer.MAX_VALUE));
        info.set("algorithmID",
                new CertificateAlgorithmId(AlgorithmId.get(algorithm)));
        info.set("subject", new CertificateSubjectName(name));
        info.set("key", new CertificateX509Key(pair.getPublic()));
        info.set("validity", new CertificateValidity(notBefore, notAfter));
        info.set("issuer", new CertificateIssuerName(name));
        info.set("extensions", extensions);
        X509CertImpl cert = new X509CertImpl(info);
        cert.sign(pair.getPrivate(), algorithm);
        return cert;
    }

    private static byte[] readAll(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[(int) file.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return buf;
        } finally {
            in.close();
        }
    }

    private static void writeAll(File file, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(data);
        } finally {
            out.close();
        }
    }

    // ---------- 状态 ----------

    /** 开发者选项开着吗。 */
    static boolean developerOn(Context context) {
        return Settings.Global.getInt(context.getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
    }

    /** 无线调试开着吗（adb_wifi_enabled）。 */
    static boolean wirelessOn(Context context) {
        return Settings.Global.getInt(context.getContentResolver(),
                "adb_wifi_enabled", 0) == 1;
    }

    boolean connected() {
        try {
            return isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 主界面轮询状态用：不为了查状态而在 UI 线程生成密钥。 */
    static boolean connectedIfInitialized() {
        AdbManager local = instance;
        return local != null && local.connected();
    }

    private void log(String line) {
        Prefs.appendCleanupLog(appContext, line);
    }

    /**
     * 配对/连接前记录 TLS provider，方便定位配对失败。libadb 优先用
     * 打包的 org.conscrypt（v3.2 起内置 conscrypt-android 2.5.3，
     * 肉呆手机版同款组合），找不到才退回平台 Conscrypt；平台
     * com.android.org.conscrypt.Conscrypt 在一加 15T / ColorOS 上没有
     * exportKeyingMaterial(SSLSocket, …)，v3.1 就是这样配对失败的。
     */
    private void logTlsProvider() {
        try {
            Class<?> conscrypt = Class.forName("org.conscrypt.Conscrypt");
            Object version = conscrypt.getMethod("version").invoke(null);
            boolean available = Boolean.TRUE.equals(
                    conscrypt.getMethod("isAvailable").invoke(null));
            log("TLS provider：内置 Conscrypt " + version
                    + "（可用：" + (available ? "是" : "否") + "）。");
        } catch (Throwable t) {
            log("TLS provider：未找到内置 Conscrypt，将退回平台 TLS，"
                    + "配对可能失败（" + t.getClass().getSimpleName()
                    + "：" + t.getMessage() + "）。");
        }
    }

    private void ensureProtocolStageIdle() {
        if (protocolStageRunning.get()) {
            throw new IllegalStateException(
                    "上一配对/连接阶段仍在结束，请等几秒再试");
        }
    }

    // ---------- mDNS 发现 ----------

    /**
     * 经 mDNS 找无线调试的服务端口（配对 _adb-tls-pairing._tcp /
     * 连接 _adb-tls-connect._tcp）。同一 Wi-Fi 下别人的手机也在广播，
     * 只认本机网卡地址。固定最多等 30 秒，每 5 秒写一条进度日志，
     * 找不到返回 -1，绝不无声干等。
     */
    private int discover(String serviceType, String label, String waitHint) {
        OperationState.updateStage("正在发现" + label + "端口…");
        log("开始发现" + label + "端口（mDNS，最多等 30 秒）…");
        final AtomicInteger port = new AtomicInteger(-1);
        final CountDownLatch found = new CountDownLatch(1);
        final Set<String> local = localAddresses();
        AdbMdns mdns = new AdbMdns(appContext, serviceType,
                new AdbMdns.OnAdbDaemonDiscoveredListener() {
                    @Override
                    public void onPortChanged(InetAddress host, int p) {
                        String addr = host == null ? null : host.getHostAddress();
                        if (addr != null && p > 0
                                && (host.isLoopbackAddress() || local.contains(addr))) {
                            if (port.compareAndSet(-1, p)) {
                                found.countDown();
                            }
                        }
                    }
                });
        long started = android.os.SystemClock.elapsedRealtime();
        mdns.start();
        try {
            while (port.get() <= 0) {
                long elapsed = android.os.SystemClock.elapsedRealtime() - started;
                long remaining = DISCOVERY_TIMEOUT_MS - elapsed;
                if (remaining <= 0) break;
                boolean hit = found.await(
                        Math.min(PROGRESS_LOG_MS, remaining),
                        TimeUnit.MILLISECONDS);
                if (hit || port.get() > 0) break;
                elapsed = android.os.SystemClock.elapsedRealtime() - started;
                if (elapsed < DISCOVERY_TIMEOUT_MS) {
                    long seconds = Math.max(1L, elapsed / 1000L);
                    OperationState.updateStage("正在发现" + label
                            + "端口…已等 " + seconds + " 秒");
                    log("仍在发现" + label + "端口…已等 " + seconds
                            + " 秒。" + waitHint);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log("发现" + label + "端口被中断。");
        } finally {
            mdns.stop();
        }
        int result = port.get();
        if (result > 0) {
            log("已发现" + label + "端口：" + result + "。");
        } else {
            log("发现" + label + "端口超时（30 秒）。");
        }
        return result;
    }

    private static Set<String> localAddresses() {
        Set<String> out = new HashSet<>();
        try {
            Enumeration<NetworkInterface> ifaces =
                    NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                Enumeration<InetAddress> addrs =
                        ifaces.nextElement().getInetAddresses();
                while (addrs.hasMoreElements()) {
                    String addr = addrs.nextElement().getHostAddress();
                    if (addr != null) out.add(addr);
                }
            }
        } catch (Exception ignored) {
            // 拿不到本机地址就不过滤（discover 里 local 为空时全收）
        }
        return out;
    }

    /** 本机端口有没有人在听（mDNS 会留旧配对端口一会儿，连过去会被拒）。 */
    static boolean portAlive(int port) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 500);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- 配对与连接 ----------

    /**
     * 带阶段超时的底层配对/连接调用。libadb 的 pair/connect 本身没有
     * 超时参数，这里放工作线程里等，每 5 秒打进度日志；超过阶段时限
     * 明确报错。若底层线程还在收尾，protocolStageRunning 会阻止下一次
     * 尝试与它并发操作同一个连接管理器。
     */
    private boolean runProtocolStage(final String label, long timeoutMs,
                                     final Callable<Boolean> call)
            throws Exception {
        if (!protocolStageRunning.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "上一配对/连接阶段仍在结束，请等几秒再试");
        }
        ExecutorService executor = Executors.newSingleThreadExecutor(
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "jingjie-adb-stage");
                        t.setDaemon(true);
                        return t;
                    }
                });
        Future<Boolean> future = executor.submit(new Callable<Boolean>() {
            @Override
            public Boolean call() throws Exception {
                try {
                    return call.call();
                } finally {
                    protocolStageRunning.set(false);
                }
            }
        });
        long started = android.os.SystemClock.elapsedRealtime();
        try {
            while (true) {
                long elapsed = android.os.SystemClock.elapsedRealtime() - started;
                long remaining = timeoutMs - elapsed;
                if (remaining <= 0) {
                    String message = label + "超时（"
                            + (timeoutMs / 1000L) + " 秒）";
                    log(message + "：系统调试服务没有及时响应，"
                            + "请确认 Wi-Fi 与无线调试仍开着，稍后再试。");
                    throw new TimeoutException(message);
                }
                try {
                    Boolean result = future.get(
                            Math.min(PROGRESS_LOG_MS, remaining),
                            TimeUnit.MILLISECONDS);
                    return result != null && result.booleanValue();
                } catch (TimeoutException e) {
                    elapsed = android.os.SystemClock.elapsedRealtime() - started;
                    if (elapsed < timeoutMs) {
                        long seconds = Math.max(1L, elapsed / 1000L);
                        OperationState.updateStage(label + "…已等 "
                                + seconds + " 秒");
                        log(label + "进行中…已等 " + seconds + " 秒。");
                    }
                }
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException(String.valueOf(cause));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(label + "被中断");
        } finally {
            executor.shutdown();
        }
    }

    /**
     * 配对：找配对端口（用户须正停在「使用配对码配对设备」对话框），
     * 用 6 位配对码完成配对。progressStart/progressEnd 是本阶段在
     * 整个任务进度条中占的百分比区间：发现端口占前半，提交配对码占后半。
     */
    synchronized boolean pairWithCode(final String code,
                                      int progressStart, int progressEnd)
            throws Exception {
        ensureProtocolStageIdle();
        if (code == null || !code.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("配对码不是 6 位数字");
        }
        int midpoint = progressStart + Math.max(0, progressEnd - progressStart) / 2;
        OperationState.updateProgress(progressStart, "正在发现配对端口…");
        log("准备配对：已拿到 6 位配对码（日志不记录具体数字）。");
        logTlsProvider();
        int port = discover(AdbMdns.SERVICE_TYPE_TLS_PAIRING, "配对",
                "请停留在配对码对话框不要切走，并确认手机连着 Wi-Fi。");
        if (port <= 0) {
            throw new IllegalStateException(
                    "30 秒内没找到配对端口。可能原因：配对码对话框已关闭、"
                            + "无线调试未开、手机未连 Wi-Fi。请重新打开"
                            + "「使用配对码配对设备」并停留在对话框，"
                            + "请分屏手动填写配对码");
        }
        OperationState.updateProgress(midpoint, "正在提交配对码…");
        log("正在向本机配对服务提交配对码…");
        final int pairPort = port;
        boolean ok = runProtocolStage("提交配对码", PAIR_STAGE_TIMEOUT_MS,
                new Callable<Boolean>() {
                    @Override
                    public Boolean call() throws Exception {
                        return pair("127.0.0.1", pairPort, code);
                    }
                });
        if (ok) {
            Prefs.setAdbPaired(appContext, true);
            OperationState.updateProgress(progressEnd, "配对成功");
            log("配对成功。");
        } else {
            log("配对失败：配对服务返回失败，配对码可能已过期或输错。"
                    + "请重新打开配对对话框拿新码。");
        }
        return ok;
    }

    synchronized boolean pairWithCode(String code) throws Exception {
        return pairWithCode(code, 0, 100);
    }

    synchronized boolean connectLocal(int progressStart, int progressEnd)
            throws Exception {
        ensureProtocolStageIdle();
        if (connected()) {
            OperationState.updateProgress(progressEnd, "已连接本机无线调试服务");
            log("已连接本机无线调试服务。");
            return true;
        }
        OperationState.updateProgress(progressStart, "正在准备连接无线调试…");
        if (Transport.setting(appContext,"adb_wifi_enabled")==0)
            throw new IllegalStateException("请手动打开无线调试。开机恢复无障碍无需开启无线调试。");
        // v4.6 端口缓存：上次连接成功的端口先试连（本机端口没变
        // 时省掉 mDNS 发现等待，找端口曾等 20 秒）。试连失败/
        // 超时清缓存再走 mDNS；本机死端口通常立即拒绝连接，
        // 不会拖住后面的发现。缓存端口被别的服务占用而挂住时
        // 6 秒超时且阶段线程可能未结束，此时如实报错请稍后重试
        // （缓存已清，下次直接走发现）。
        int cachedPort = Prefs.getAdbConnectPort(appContext);
        if (cachedPort > 0) {
            OperationState.updateProgress(progressStart,
                    "正在试连上次的连接端口…");
            log("先试连上次连接成功的端口 " + cachedPort
                    + "（省找端口等待）…");
            logTlsProvider();
            final int tryPort = cachedPort;
            Boolean cachedOk = null;
            try {
                cachedOk = runProtocolStage("试连缓存端口",
                        CACHED_PORT_TIMEOUT_MS, new Callable<Boolean>() {
                            @Override
                            public Boolean call() throws Exception {
                                return connect("127.0.0.1", tryPort);
                            }
                        });
            } catch (Exception e) {
                log("缓存端口试连未成（" + e.getClass().getSimpleName()
                        + "），清除缓存改走端口发现。");
            }
            if (Boolean.TRUE.equals(cachedOk)) {
                return onConnected(cachedPort, progressEnd);
            }
            Prefs.setAdbConnectPort(appContext, 0);
            if (protocolStageRunning.get()) {
                throw new IllegalStateException(
                        "缓存端口无响应且连接阶段仍在结束，缓存已清除，"
                                + "请等几秒再点连接测试（下次走端口发现）");
            }
        }
        int midpoint = progressStart + Math.max(0, progressEnd - progressStart) / 2;
        OperationState.updateProgress(progressStart, "正在发现连接端口…");
        int port = discover(AdbMdns.SERVICE_TYPE_TLS_CONNECT, "连接",
                "请确认手机连着 Wi-Fi、无线调试已打开。");
        if (port <= 0) {
            throw new IllegalStateException(
                    "30 秒内没找到无线调试连接端口。可能原因：手机未连 Wi-Fi、"
                            + "无线调试未开，或系统调试服务还没起来。"
                            + "请确认后重试");
        }
        OperationState.updateProgress(midpoint, "正在连接无线调试服务…");
        logTlsProvider();
        log("正在连接本机无线调试服务（端口 " + port + "）…");
        final int connectPort = port;
        boolean ok = runProtocolStage("连接无线调试服务",
                CONNECT_STAGE_TIMEOUT_MS, new Callable<Boolean>() {
                    @Override
                    public Boolean call() throws Exception {
                        return connect("127.0.0.1", connectPort);
                    }
                });
        if (ok) {
            return onConnected(connectPort, progressEnd);
        } else {
            log("连接失败：无线调试服务返回失败，可能尚未配对，"
                    + "或配对关系已被系统清除。请重新配对。");
        }
        return ok;
    }

    private boolean onConnected(int port, int progressEnd) {
        Prefs.setAdbPaired(appContext, true);
        Prefs.setAdbConnectPort(appContext, port);
        OperationState.updateProgress(progressEnd, "连接成功");
        log("连接成功。");
        return true;
    }

    /** 内部重连用：不改变当前任务的百分比，只更新阶段文字。 */
    synchronized boolean connectLocal() throws Exception {
        int current = OperationState.percent();
        return connectLocal(current, current);
    }

    /**
     * 配对并连接验证，进度四阶段：发现配对端口 → 提交配对码 →
     * 发现连接端口 → 连接验证。仅由用户手动发起。
     */
    synchronized boolean pairAndConnect(String code, String source)
            throws Exception {
        log(source + "开始：先配对，再连接验证。");
        OperationState.updateProgress(0, "正在发现配对端口…");
        if (!pairWithCode(code, 0, 50)) {
            throw new IllegalStateException(
                    "配对失败，配对码可能已过期。请重新打开配对对话框拿新码");
        }
        OperationState.updateProgress(50, "配对成功，正在发现连接端口…");
        log("配对完成，正在连接验证…");
        if (!connectLocal(50, 100)) {
            throw new IllegalStateException(
                    "配对成功但连接验证失败，请确认无线调试开着、"
                            + "手机连着 Wi-Fi，回到净界点「连接测试」");
        }
        String state=ClockSeconds.hasDirectWritePermission(appContext) ? "连接成功，已有直写权限" : "已连接，直写权限需在设置页单独授权";
        OperationState.updateProgress(100,state);
        log(state);
        return true;
    }

    synchronized boolean requestDirectWrite() throws Exception {
        if(ClockSeconds.hasDirectWritePermission(appContext)) return true;
        if(!connectLocal(0,75))return false;
        OperationState.updateProgress(80,"正在核验系统授权");
        return Shell.requestDirectWrite(this,appContext);
    }
}
