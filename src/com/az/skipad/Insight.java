package com.az.skipad;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.net.TrafficStats;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.view.Display;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.List;
import java.util.Locale;

/** v5.0 透视：实时底层监测数据采集。读不到如实标注，不编造。 */
final class Insight {

private static long prevRx = -1;
private static long prevTx = -1;
private static long prevAtMs = 0;

private Insight() {
}

static String fmtBytes(long bytes) {
if (bytes < 0) return "未知";
if (bytes < 1024) return bytes + " B";
double v = bytes;
String[] units = {"B", "KB", "MB", "GB", "TB"};
int i = 0;
while (v >= 1024 && i < units.length - 1) {
v /= 1024;
i++;
}
return String.format(Locale.US, "%.2f %s", v, units[i]);
}

private static String readFirstLine(String path) {
BufferedReader reader = null;
try {
reader = new BufferedReader(new FileReader(path));
String line = reader.readLine();
return line == null? null: line.trim();
} catch (Exception e) {
return null;
} finally {
if (reader!= null) {
try { reader.close();} catch (Exception ignored) {}
}
}
}

/** 基础实时数据（无配对可看），每秒刷新。 */
static String basicReport(Context ctx) {
StringBuilder sb = new StringBuilder();

int cores = Runtime.getRuntime().availableProcessors();
sb.append("CPU：").append(cores).append(" 核");
StringBuilder freq = new StringBuilder();
for (int i = 0; i < cores; i++) {
String raw = readFirstLine("/sys/devices/system/cpu/cpu" + i
+ "/cpufreq/scaling_cur_freq");
if (raw!= null) {
try {
long khz = Long.parseLong(raw);
if (freq.length() > 0) freq.append(" · ");
freq.append(String.format(Locale.US, "%.2fGHz", khz / 1000000.0));
} catch (Exception ignored) {}
}
}
if (freq.length() > 0) {
sb.append("\n各核频率：").append(freq);
} else {
sb.append("\n各核频率：系统未开放读取（配对后看下方底层数据）");
}

ActivityManager am = (ActivityManager) ctx.getSystemService(
Context.ACTIVITY_SERVICE);
if (am!= null) {
ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
am.getMemoryInfo(mi);
long used = mi.totalMem - mi.availMem;
sb.append("\n内存：已用 ").append(fmtBytes(used))
.append(" / 共 ").append(fmtBytes(mi.totalMem))
.append("（可用 ").append(fmtBytes(mi.availMem)).append("）");
if (mi.lowMemory) sb.append(" · 低内存警告");
}

Intent battery = ctx.registerReceiver(null,
new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
BatteryManager bm = (BatteryManager) ctx.getSystemService(
Context.BATTERY_SERVICE);
if (battery!= null) {
int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
int temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
int voltage = battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
sb.append("\n电池：");
if (level >= 0 && scale > 0) {
sb.append(Math.round(level * 100f / scale)).append("%");
} else {
sb.append("电量未知");
}
if (status == BatteryManager.BATTERY_STATUS_CHARGING) sb.append(" · 充电中");
else if (status == BatteryManager.BATTERY_STATUS_FULL) sb.append(" · 已充满");
else if (status == BatteryManager.BATTERY_STATUS_DISCHARGING) sb.append(" · 放电中");
if (temp > 0) {
sb.append(String.format(Locale.US, " · %.1f℃", temp / 10.0));
}
if (voltage > 0) {
sb.append(String.format(Locale.US, " · %.2fV", voltage / 1000.0));
}
}
if (bm!= null) {
int currentUa = bm.getIntProperty(
BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
if (currentUa!= Integer.MIN_VALUE && currentUa!= 0) {
sb.append(String.format(Locale.US, "\n电流：%.0f mA",
currentUa / 1000.0));
} else {
sb.append("\n电流：系统未开放读取");
}
int chargeCounter = bm.getIntProperty(
BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
if (chargeCounter!= Integer.MIN_VALUE && chargeCounter > 0) {
sb.append(String.format(Locale.US, " · 剩余电荷 %.0f mAh",
chargeCounter / 1000.0));
}
}

try {
StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
long total = stat.getTotalBytes();
long free = stat.getAvailableBytes();
sb.append("\n存储：已用 ").append(fmtBytes(total - free))
.append(" / 共 ").append(fmtBytes(total))
.append("（可用 ").append(fmtBytes(free)).append("）");
} catch (Exception e) {
sb.append("\n存储：读取失败");
}

long rx = TrafficStats.getTotalRxBytes();
long tx = TrafficStats.getTotalTxBytes();
long now = SystemClock.elapsedRealtime();
if (rx >= 0 && tx >= 0 && prevRx >= 0 && now > prevAtMs) {
double sec = (now - prevAtMs) / 1000.0;
long down = Math.max(0, (long) ((rx - prevRx) / sec));
long up = Math.max(0, (long) ((tx - prevTx) / sec));
sb.append("\n网速：↓ ").append(fmtBytes(down)).append("/s · ↑ ")
.append(fmtBytes(up)).append("/s");
} else {
sb.append("\n网速：采样中…");
}
if (rx >= 0) prevRx = rx;
if (tx >= 0) prevTx = tx;
prevAtMs = now;

try {
WindowManager wm = (WindowManager) ctx.getSystemService(
Context.WINDOW_SERVICE);
Display display = wm == null? null: wm.getDefaultDisplay();
if (display!= null) {
sb.append(String.format(Locale.US, "\n屏幕刷新率：%.0f Hz",
display.getRefreshRate()));
}
} catch (Exception ignored) {}

PowerManager pm = (PowerManager) ctx.getSystemService(
Context.POWER_SERVICE);
if (pm!= null && Build.VERSION.SDK_INT >= 29) {
int thermal = pm.getCurrentThermalStatus();
String[] names = {"无", "轻微", "中等", "严重", "危急", "紧急", "关机级"};
sb.append("\n温度状态：")
.append(thermal >= 0 && thermal < names.length
? names[thermal]: String.valueOf(thermal));
}
String cpuTemp = readFirstLine(
"/sys/class/thermal/thermal_zone0/temp");
if (cpuTemp!= null) {
try {
double v = Double.parseDouble(cpuTemp);
if (v > 1000) v /= 1000.0;
sb.append(String.format(Locale.US, " · 热区0 %.1f℃", v));
} catch (Exception ignored) {}
}

long upMs = SystemClock.elapsedRealtime();
long days = upMs / 86400000L;
long hours = (upMs % 86400000L) / 3600000L;
long mins = (upMs % 3600000L) / 60000L;
sb.append("\n运行时间：");
if (days > 0) sb.append(days).append(" 天 ");
sb.append(hours).append(" 小时 ").append(mins).append(" 分");
sb.append("\n系统：Android ").append(Build.VERSION.RELEASE)
.append(" · ").append(Build.MANUFACTURER)
.append(" ").append(Build.MODEL);
return sb.toString();
}

static String sensorReport(Context ctx) {
SensorManager sm = (SensorManager) ctx.getSystemService(
Context.SENSOR_SERVICE);
if (sm == null) return "传感器：读取失败";
List<Sensor> sensors = sm.getSensorList(Sensor.TYPE_ALL);
StringBuilder sb = new StringBuilder();
sb.append("传感器：共 ").append(sensors.size()).append(" 个");
int shown = 0;
for (Sensor sensor: sensors) {
if (shown >= 24) {
sb.append("\n…其余 ").append(sensors.size() - shown).append(" 个略");
break;
}
sb.append("\n· ").append(sensor.getName());
shown++;
}
return sb.toString();
}

/**
* 配对 shell 增强数据（后台线程调用）：进程/内存/温度/唤醒锁。
* 输出截断，避免界面被 dumpsys 全文淹没。
*/
static String shellReport(Context ctx) throws Exception {
StringBuilder sb = new StringBuilder();
appendSection(sb, "电池（dumpsys battery）", Shell.exec(ctx,
"dumpsys battery | grep -E 'level|temperature|voltage|"
+ "current|charge counter|status|health'", 15000));
appendSection(sb, "进程占用排行（dumpsys cpuinfo 前 18 行）",
Shell.exec(ctx, "dumpsys cpuinfo | head -18", 20000));
appendSection(sb, "内存（dumpsys meminfo 摘要）", Shell.exec(ctx,
"dumpsys meminfo | grep -E 'Total RAM|Free RAM|Used RAM|"
+ "Lost RAM|ZRAM|KSM' | head -12", 20000));
appendSection(sb, "温度（dumpsys thermalservice）", Shell.exec(ctx,
"dumpsys thermalservice | head -40", 20000));
appendSection(sb, "唤醒锁（dumpsys power 节选）", Shell.exec(ctx,
"dumpsys power | grep -iE 'wake lock|wakelock' | head -20",
20000));
return sb.toString().trim();
}

private static void appendSection(StringBuilder sb, String title,
Shell.Result result) {
if (sb.length() > 0) sb.append("\n\n");
sb.append("\n");
String out = result.output == null? "": result.output.trim();
if (out.isEmpty()) {
sb.append("（无输出，系统未开放或命令不受支持）");
} else {
if (out.length() > 3000) out = out.substring(0, 3000) + "\n…截断";
sb.append(out);
}
}
}
