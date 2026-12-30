package com.az.skipad;

import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
* v6.3 输入法守护·隐私底层。
*
* 背景：AZ 喜欢搜狗输入法但担心不安全，已手动禁用其移动数据
* +WLAN、限制后台运行；摄像头/麦克风/相册/日历已拒绝，但
* 读取剪贴板、读取应用列表、附近的设备、后台弹出界面仍允许。
*
* 本类做四件事，全部经已有无线调试 shell 通道、逐项读回验证、
* 失败如实记日志，绝不假报成功：
* 1. 组件清单：本机 PackageManager 枚举搜狗全部组件 +
* dumpsys package 读禁用状态，按名称关键词分类
* （打字核心禁止禁用 / 推送广告统计云同步更新建议禁用 /
* 未知默认不勾），勾选禁用前备份到 Prefs，pm disable 后
* 读回验证，一键按备份还原。绝不禁用 InputMethodService。
* 2. 一键锁权限：appops/pm revoke 关非打字必需权限，读回验证。
* 3. 隐私体检（只读）：近期读剪贴板的应用（dumpsys appops）、
* 近 7 天后台流量排行（NetworkStatsManager，需使用情况访问）。
* 4. 包名探测：以设备实际为准，含定制版变体，不写死单一包名。
*/
final class ImeGuard {

static final int CAT_CORE = 0; // 打字核心：保留，禁止禁用
static final int CAT_SUGGEST = 1; // 建议禁用：推送/广告/统计/云同步/更新
static final int CAT_UNKNOWN = 2; // 未知：默认不勾

/** 已知搜狗包名候选（探测顺序，实际以设备安装为准）。 */
private static final String[] KNOWN_PKGS = {
"com.sohu.inputmethod.sogou",
"com.sohu.inputmethod.sogouoem",
"com.sogou.inputmethod",
};

/** 打字核心关键词（小写匹配）：命中即禁止禁用。 */
private static final String[] CORE_KEYS = {
"inputmethod", "sogouime", "keyboardservice", "imeservice",
"inputservice", "candidate", "pinyin", "handwriting",
"imecore", "keyboardcore",
};

/** 建议禁用关键词 → 中文类别名。 */
private static final String[][] SUGGEST_KEYS = {
{"push", "推送"}, {"jpush", "推送"}, {"getui", "推送"},
{"advert", "广告"}, {"adservice", "广告"}, {"adsdk", "广告"},
{"splashad", "广告"}, {"promotion", "推广"},
{"recommend", "推荐"}, {"statistic", "统计"},
{"analytics", "统计"}, {"umeng", "统计"}, {"track", "统计"},
{"bugly", "崩溃上报"}, {"crash", "崩溃上报"},
{"sync", "云同步"}, {"cloud", "云服务"},
{"account", "账号"}, {"login", "登录"},
{"update", "更新"}, {"upgrade", "更新"},
{"market", "应用市场"}, {"news", "资讯"},
{"feed", "信息流"}, {"share", "分享"},
{"browser", "浏览器"}, {"search", "搜索"},
{"download", "下载"}, {"install", "安装推广"},
};

static final class Comp {
final String pkg;
final String className;
final String kind; // 服务/接收器/页面/数据提供者
final int category;
final String reason; // 分类理由（核心/推送/广告…/未知）
boolean disabledNow;

Comp(String pkg, String className, String kind, int category,
String reason, boolean disabledNow) {
this.pkg = pkg;
this.className = className;
this.kind = kind;
this.category = category;
this.reason = reason;
this.disabledNow = disabledNow;
}

String shortName() {
int dot = className.lastIndexOf('.');
return dot >= 0? className.substring(dot + 1): className;
}

String flat() {
return pkg + "/" + className;
}
}

static final class ScanResult {
final List<String> packages = new ArrayList<>();
final List<Comp> comps = new ArrayList<>();
String summary = "";
}

private ImeGuard() {
}

// ---------- 包名探测 ----------

/**
* 探测设备上实际的搜狗输入法包名（含定制版变体）：
* 已知包名 + 输入法列表里包名/名称含 sogou/搜狗 +
* 已安装应用里标签含「搜狗输入法」。去重，标准版排最前。
*/
static List<String> detectPackages(Context ctx) {
LinkedHashMap<String, Boolean> found = new LinkedHashMap<>();
PackageManager pm = ctx.getPackageManager();
for (String pkg: KNOWN_PKGS) {
if (isInstalled(pm, pkg)) found.put(pkg, Boolean.TRUE);
}
try {
InputMethodManager imm = (InputMethodManager)
ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
if (imm!= null) {
for (InputMethodInfo info: imm.getInputMethodList()) {
String pkg = info.getPackageName();
CharSequence label = info.loadLabel(pm);
if (pkg.toLowerCase().contains("sogou")
|| (label!= null
&& label.toString().contains("搜狗"))) {
found.put(pkg, Boolean.TRUE);
}
}
}
} catch (Exception ignored) {
}
try {
for (ApplicationInfo app: pm.getInstalledApplications(0)) {
if (app.packageName.toLowerCase().contains("sogou")) {
found.put(app.packageName, Boolean.TRUE);
continue;
}
CharSequence label = pm.getApplicationLabel(app);
if (label!= null
&& label.toString().contains("搜狗输入法")) {
found.put(app.packageName, Boolean.TRUE);
}
}
} catch (Exception ignored) {
}
return new ArrayList<>(found.keySet());
}

private static boolean isInstalled(PackageManager pm, String pkg) {
try {
pm.getApplicationInfo(pkg, 0);
return true;
} catch (Exception e) {
return false;
}
}

// ---------- 组件扫描与分类 ----------

/**
* 扫描搜狗全部组件：PackageManager 枚举（服务/接收器/页面/
* 数据提供者，含已禁用）+ shell dumpsys 读禁用组件集合交叉
* 核对当前状态。需已配对（dumpsys 走 shell）。
*/
static ScanResult scan(Context ctx, Cleanup.Logger logger)
throws Exception {
ScanResult result = new ScanResult();
result.packages.addAll(detectPackages(ctx));
if (result.packages.isEmpty()) {
result.summary = "没探测到搜狗输入法（已知包名、输入法列表、"
+ "应用标签三路都没找到）。装了的话把包名告诉我。";
logger.log("输入法守护：" + result.summary);
OperationState.updateProgress(100, "未探测到搜狗输入法");
return result;
}
logger.log("输入法守护：探测到搜狗包 " + result.packages);
PackageManager pm = ctx.getPackageManager();
int flags = PackageManager.GET_ACTIVITIES
| PackageManager.GET_SERVICES
| PackageManager.GET_RECEIVERS
| PackageManager.GET_PROVIDERS
| PackageManager.MATCH_DISABLED_COMPONENTS;
int total = result.packages.size();
for (int i = 0; i < total; i++) {
String pkg = result.packages.get(i);
OperationState.updateProgress(15 + 55 * i / Math.max(1, total),
"正在读取 " + pkg + " 组件清单…");
Set<String> disabledSet = readDisabledComponents(ctx, pkg, logger);
PackageInfo info;
try {
info = pm.getPackageInfo(pkg, flags);
} catch (Exception e) {
logger.log("读取 " + pkg + " 组件失败：" + e.getMessage());
continue;
}
if (info.services!= null) {
for (ServiceInfo s: info.services) {
result.comps.add(classify(pkg, s.name, "服务",
s.permission, disabledSet));
}
}
if (info.receivers!= null) {
for (ActivityInfo r: info.receivers) {
result.comps.add(classify(pkg, r.name, "接收器",
r.permission, disabledSet));
}
}
if (info.activities!= null) {
for (ActivityInfo a: info.activities) {
result.comps.add(classify(pkg, a.name, "页面",
a.permission, disabledSet));
}
}
if (info.providers!= null) {
for (ProviderInfo p: info.providers) {
result.comps.add(classify(pkg, p.name, "数据提供者",
p.readPermission, disabledSet));
}
}
}
Collections.sort(result.comps, new Comparator<Comp>() {
@Override
public int compare(Comp a, Comp b) {
if (a.category!= b.category) {
return a.category - b.category;
}
return a.className.compareTo(b.className);
}
});
int core = 0, suggest = 0, unknown = 0, disabled = 0;
for (Comp c: result.comps) {
if (c.category == CAT_CORE) core++;
else if (c.category == CAT_SUGGEST) suggest++;
else unknown++;
if (c.disabledNow) disabled++;
}
result.summary = "扫描完成：" + result.packages.size() + " 个搜狗包、"
+ result.comps.size() + " 个组件（打字核心 " + core
+ " 已锁定不可禁、建议禁用 " + suggest
+ " 已预勾、未知 " + unknown + " 默认不勾、当前已禁用 "
+ disabled + "）。勾好点「禁用勾选组件」，"
+ "禁用后切搜狗打字验证，崩了点一键还原。";
logger.log("输入法守护：" + result.summary);
OperationState.updateProgress(100, "组件扫描完成，共 "
+ result.comps.size() + " 个");
return result;
}

/** 分类：核心权限/核心关键词优先，其次建议关键词，其余未知。 */
private static Comp classify(String pkg, String className, String kind,
String permission, Set<String> disabledSet) {
boolean disabledNow = disabledSet.contains(className);
String lower = className.toLowerCase();
if (permission!= null
&& permission.contains("BIND_INPUT_METHOD")) {
return new Comp(pkg, className, kind, CAT_CORE,
"输入法核心服务", disabledNow);
}
for (String key: CORE_KEYS) {
if (lower.contains(key)) {
return new Comp(pkg, className, kind, CAT_CORE,
"打字核心", disabledNow);
}
}
for (String[] pair: SUGGEST_KEYS) {
if (lower.contains(pair[0])) {
return new Comp(pkg, className, kind, CAT_SUGGEST,
pair[1], disabledNow);
}
}
return new Comp(pkg, className, kind, CAT_UNKNOWN,
"未知", disabledNow);
}

/**
* 经 shell dumpsys package 读禁用组件集合。
* dumpsys 输出里 disabledComponents 段列出被 pm disable 的组件；
* 解析不到就返回空集并记日志（状态以读回验证为准，不猜）。
*/
private static Set<String> readDisabledComponents(
Context ctx, String pkg, Cleanup.Logger logger) {
Set<String> set = new HashSet<>();
try {
Shell.Result r = Shell.exec(ctx,
"dumpsys package " + pkg
+ " | sed -n '/disabledComponents:/,/^$/p'"
+ " | head -200",
30_000);
if (r.completed) {
for (String line: r.output.split("\n")) {
String s = line.trim();
// 形如 com.sohu.../.PushService 或完整类名
if (s.startsWith(pkg + "/")) {
String comp = s.substring(pkg.length() + 1);
if (comp.startsWith(".")) comp = pkg + comp;
set.add(comp);
} else if (s.startsWith(pkg + ".")) {
set.add(s.split("\\s+")[0]);
}
}
} else {
logger.log("读 " + pkg + " 禁用组件未完成："
+ r.lastLine() + "（状态未知，不猜）");
}
} catch (Exception e) {
logger.log("读 " + pkg + " 禁用组件失败：" + e.getMessage());
}
return set;
}

// ---------- 禁用 / 还原 ----------

/**
* 禁用勾选组件：先把原状态备份进 Prefs（同组件只记第一次），
* 再逐个 pm disable 并读回验证（dumpsys 禁用集合 +
* getComponentEnabledSetting）。核心组件直接跳过并记日志。
* 返回 [成功数, 失败数]。
*/
static int[] disableSelected(Context ctx, List<Comp> selected,
Cleanup.Logger logger) throws Exception {
int ok = 0, fail = 0;
List<Comp> targets = new ArrayList<>();
for (Comp c: selected) {
if (c.category == CAT_CORE) {
logger.log("跳过打字核心（禁止禁用）：" + c.flat());
continue;
}
if (c.disabledNow) {
logger.log("已是禁用状态，跳过：" + c.flat());
ok++;
continue;
}
targets.add(c);
}
if (targets.isEmpty()) {
OperationState.updateProgress(100, "没有需要禁用的组件");
return new int[]{ok, fail};
}
backupBeforeDisable(ctx, targets, logger);
Set<String> pkgs = new HashSet<>();
for (int i = 0; i < targets.size(); i++) {
Comp c = targets.get(i);
pkgs.add(c.pkg);
OperationState.updateProgress(
10 + 70 * i / targets.size(),
"正在禁用 " + c.shortName() + "（" + (i + 1)
+ "/" + targets.size() + "）…");
Shell.Result r = Shell.exec(ctx,
"pm disable " + c.flat(), 20_000);
logger.log("pm disable " + c.flat() + " → "
+ (r.completed
? "退出码 " + r.exitCode + "，" + r.output.trim()
: "未完成：" + r.lastLine()));
}
OperationState.updateProgress(85, "正在读回验证禁用状态…");
Map<String, Set<String>> disabledByPkg = new HashMap<>();
for (String pkg: pkgs) {
disabledByPkg.put(pkg, readDisabledComponents(ctx, pkg, logger));
}
PackageManager pm = ctx.getPackageManager();
for (Comp c: targets) {
boolean inDump = disabledByPkg.get(c.pkg).contains(c.className);
boolean localDisabled = false;
try {
int state = pm.getComponentEnabledSetting(
new ComponentName(c.pkg, c.className));
localDisabled = state
== PackageManager.COMPONENT_ENABLED_STATE_DISABLED
|| state
== PackageManager
.COMPONENT_ENABLED_STATE_DISABLED_USER;
} catch (Exception ignored) {
}
if (inDump || localDisabled) {
ok++;
c.disabledNow = true;
logger.log("禁用验证 ✓ " + c.flat()
+ (inDump? "（dumpsys 禁用集合已包含）"
: "（本机状态已禁用）"));
} else {
fail++;
logger.log("禁用验证 ✗ " + c.flat()
+ "：读回仍未禁用，如实记失败，"
+ "可重试或手动在设置里处理。");
}
}
OperationState.updateProgress(100,
"禁用完成：成功 " + ok + "，失败 " + fail);
logger.log("输入法守护禁用汇总：成功 " + ok + "，失败 " + fail
+ "。请切搜狗打字验证；异常就点一键还原。");
return new int[]{ok, fail};
}

/** 禁用前备份：每行 pkg\t类名\t原状态，同组件只记第一次。 */
private static void backupBeforeDisable(Context ctx, List<Comp> targets,
Cleanup.Logger logger) {
String existing = Prefs.getImeGuardBackup(ctx);
Set<String> recorded = new HashSet<>();
StringBuilder sb = new StringBuilder();
if (existing!= null &&!existing.trim().isEmpty()) {
sb.append(existing.trim()).append("\n");
for (String line: existing.split("\n")) {
String[] parts = line.split("\t");
if (parts.length >= 2) recorded.add(parts[0] + "/" + parts[1]);
}
}
PackageManager pm = ctx.getPackageManager();
int added = 0;
for (Comp c: targets) {
if (recorded.contains(c.flat())) continue;
int state = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
try {
state = pm.getComponentEnabledSetting(
new ComponentName(c.pkg, c.className));
} catch (Exception ignored) {
}
sb.append(c.pkg).append("\t").append(c.className)
.append("\t").append(state).append("\n");
added++;
}
Prefs.setImeGuardBackup(ctx, sb.toString());
logger.log("禁用前备份完成：新增 " + added
+ " 条原状态记录（已存 Prefs，还原按此写回）。");
}

/**
* 一键还原：按备份逐个 pm enable 并读回验证；
* 全部成功才清备份，有失败保留备份供重试。
* 返回 [成功数, 失败数]；无备份返回 null。
*/
static int[] restoreAll(Context ctx, Cleanup.Logger logger)
throws Exception {
String backup = Prefs.getImeGuardBackup(ctx);
if (backup == null || backup.trim().isEmpty()) {
logger.log("输入法守护：没有备份记录，无可还原。");
OperationState.updateProgress(100, "没有备份，无可还原");
return null;
}
List<String[]> rows = new ArrayList<>();
for (String line: backup.split("\n")) {
String[] parts = line.trim().split("\t");
if (parts.length >= 2) rows.add(parts);
}
int ok = 0, fail = 0;
Set<String> pkgs = new HashSet<>();
for (int i = 0; i < rows.size(); i++) {
String pkg = rows.get(i)[0];
String comp = rows.get(i)[1];
pkgs.add(pkg);
OperationState.updateProgress(10 + 70 * i / rows.size(),
"正在还原 " + comp + "（" + (i + 1)
+ "/" + rows.size() + "）…");
Shell.Result r = Shell.exec(ctx,
"pm enable " + pkg + "/" + comp, 20_000);
logger.log("pm enable " + pkg + "/" + comp + " → "
+ (r.completed
? "退出码 " + r.exitCode + "，" + r.output.trim()
: "未完成：" + r.lastLine()));
}
OperationState.updateProgress(85, "正在读回验证还原状态…");
Map<String, Set<String>> disabledByPkg = new HashMap<>();
for (String pkg: pkgs) {
disabledByPkg.put(pkg, readDisabledComponents(ctx, pkg, logger));
}
for (String[] row: rows) {
boolean still = disabledByPkg.get(row[0]).contains(row[1]);
if (!still) {
ok++;
logger.log("还原验证 ✓ " + row[0] + "/" + row[1]
+ "（已不在禁用集合）");
} else {
fail++;
logger.log("还原验证 ✗ " + row[0] + "/" + row[1]
+ "：仍在禁用集合，如实记失败，备份保留可重试。");
}
}
if (fail == 0) {
Prefs.setImeGuardBackup(ctx, "");
logger.log("输入法守护：全部还原成功，备份已清除。");
}
OperationState.updateProgress(100,
"还原完成：成功 " + ok + "，失败 " + fail);
return new int[]{ok, fail};
}

static boolean hasBackup(Context ctx) {
String b = Prefs.getImeGuardBackup(ctx);
return b!= null &&!b.trim().isEmpty();
}

// ---------- 一键锁权限 ----------

/** 一项锁权限动作：标签 + 执行命令 + 验证命令 + 验证通过标记。 */
private static final class LockItem {
final String label;
final String[] commands;
final String verifyCmd;
final String[] passMarks;

LockItem(String label, String[] commands, String verifyCmd,
String[] passMarks) {
this.label = label;
this.commands = commands;
this.verifyCmd = verifyCmd;
this.passMarks = passMarks;
}
}

/**
* 一键锁搜狗非打字必需权限：剪贴板/应用列表/附近设备/
* 后台弹出/后台运行。逐项执行 + 读回验证，失败如实日志。
* 返回 [成功数, 失败数]。
*/
static int[] lockPermissions(Context ctx, Cleanup.Logger logger)
throws Exception {
List<String> pkgs = detectPackages(ctx);
if (pkgs.isEmpty()) {
logger.log("一键锁权限：没探测到搜狗输入法，未执行。");
OperationState.updateProgress(100, "未探测到搜狗，未执行");
return new int[]{0, 0};
}
int ok = 0, fail = 0;
for (String pkg: pkgs) {
List<LockItem> items = lockItemsFor(pkg);
for (int i = 0; i < items.size(); i++) {
LockItem item = items.get(i);
OperationState.updateProgress(
10 + 80 * i / items.size(),
"正在锁「" + item.label + "」…");
for (String cmd: item.commands) {
Shell.Result r = Shell.exec(ctx, cmd, 20_000);
logger.log(cmd + " → " + (r.completed
? "退出码 " + r.exitCode + "，"
+ r.output.trim()
: "未完成：" + r.lastLine()));
}
Shell.Result verify = Shell.exec(ctx, item.verifyCmd, 20_000);
String out = verify.output == null? "": verify.output;
boolean pass = false;
for (String mark: item.passMarks) {
if (out.contains(mark)) {
pass = true;
break;
}
}
if (pass) {
ok++;
logger.log("锁权限验证 ✓ " + pkg + "「" + item.label
+ "」已关。");
} else {
fail++;
logger.log("锁权限验证 ✗ " + pkg + "「" + item.label
+ "」读回未确认关闭（"
+ verify.lastLine()
+ "），如实记失败；可在设置→应用→搜狗→权限"
+ "里手动关。");
}
}
}
OperationState.updateProgress(100,
"锁权限完成：成功 " + ok + "，失败 " + fail);
logger.log("一键锁权限汇总：成功 " + ok + "，失败 " + fail
+ "（失败项请按日志手动关，不假报）。");
return new int[]{ok, fail};
}

private static List<LockItem> lockItemsFor(String pkg) {
List<LockItem> items = new ArrayList<>();
items.add(new LockItem("读取剪贴板",
new String[]{"appops set " + pkg + " READ_CLIPBOARD ignore"},
"appops get " + pkg + " READ_CLIPBOARD",
new String[]{"ignore", "deny"}));
items.add(new LockItem("读取应用列表",
new String[]{"appops set " + pkg
+ " QUERY_ALL_PACKAGES ignore"},
"appops get " + pkg + " QUERY_ALL_PACKAGES",
new String[]{"ignore", "deny"}));
items.add(new LockItem("附近的设备",
new String[]{
"pm revoke " + pkg
+ " android.permission.BLUETOOTH_CONNECT",
"pm revoke " + pkg
+ " android.permission.BLUETOOTH_SCAN",
"pm revoke " + pkg
+ " android.permission.NEARBY_WIFI_DEVICES",
"appops set " + pkg + " BLUETOOTH_CONNECT ignore"},
"appops get " + pkg + " BLUETOOTH_CONNECT",
new String[]{"ignore", "deny"}));
items.add(new LockItem("后台弹出界面",
new String[]{
"appops set " + pkg + " SYSTEM_ALERT_WINDOW ignore",
"appops set " + pkg
+ " BACKGROUND_START_ACTIVITY ignore"},
"appops get " + pkg + " SYSTEM_ALERT_WINDOW",
new String[]{"ignore", "deny"}));
items.add(new LockItem("后台运行",
new String[]{
"appops set " + pkg + " RUN_IN_BACKGROUND ignore",
"appops set " + pkg
+ " RUN_ANY_IN_BACKGROUND ignore"},
"appops get " + pkg + " RUN_IN_BACKGROUND",
new String[]{"ignore", "deny"}));
return items;
}

// ---------- 隐私体检（只读） ----------

/**
* 隐私体检报告（只读不自动改）：
* 1) 近期读剪贴板的应用（shell dumpsys appops 解析，
* 读不到如实标注）；
* 2) 近 7 天后台流量排行（NetworkStatsManager，
* 需「使用情况访问」，没授权如实标注并引导）。
*/
static String privacyReport(Context ctx, Cleanup.Logger logger) {
StringBuilder sb = new StringBuilder();
sb.append("\n");
sb.append(clipboardReaders(ctx, logger));
sb.append("\n\n");
sb.append(backgroundTraffic(ctx, logger));
sb.append("\n以上只读体检，不自动改任何设置。");
return sb.toString();
}

private static String clipboardReaders(Context ctx,
Cleanup.Logger logger) {
try {
OperationState.updateProgress(30, "正在读剪贴板访问记录…");
Shell.Result r = Shell.exec(ctx,
"dumpsys appops --op READ_CLIPBOARD 2>/dev/null"
+ " | grep -E 'Package|package=|READ_CLIPBOARD|time='"
+ " | head -120",
30_000);
if (!r.completed || r.output.trim().isEmpty()) {
String msg = "读不到剪贴板访问记录（"
+ r.lastLine() + "），不编造；"
+ "可在设置→隐私→权限管理→读取剪贴板里看。";
logger.log("隐私体检：" + msg);
return msg + "\n";
}
// 解析包名行，去重并附中文名，最多列 15 个
LinkedHashMap<String, String> seen = new LinkedHashMap<>();
for (String line: r.output.split("\n")) {
String s = line.trim();
String pkg = null;
if (s.contains("package=")) {
String tail = s.substring(s.indexOf("package=") + 8);
pkg = tail.split("[\\s;]+")[0];
} else if (s.startsWith("Package ")) {
pkg = s.substring(8).split("[\\s:]+")[0];
}
if (pkg!= null && pkg.contains(".")
&&!seen.containsKey(pkg)) {
seen.put(pkg, s);
}
}
if (seen.isEmpty()) {
String msg = "dumpsys 有输出但没解析出包名，原文前几行：\n"
+ headLines(r.output, 6);
logger.log("隐私体检：剪贴板记录未解析出包名。");
return msg + "\n";
}
StringBuilder sb = new StringBuilder();
int n = 0;
for (Map.Entry<String, String> e: seen.entrySet()) {
if (n++ >= 15) break;
sb.append("· ").append(SuspendedApps.labelFor(ctx, e.getKey()))
.append("（").append(e.getKey()).append("）\n");
}
logger.log("隐私体检：剪贴板记录解析出 " + seen.size()
+ " 个应用。");
return sb.toString();
} catch (Exception e) {
String msg = "读剪贴板记录失败：" + e.getMessage()
+ "（需已配对连接）。";
logger.log("隐私体检：" + msg);
return msg + "\n";
}
}

private static String backgroundTraffic(Context ctx,
Cleanup.Logger logger) {
if (!StorageClean.hasUsageAccess(ctx)) {
String msg = "还没授予「使用情况访问」，读不到分应用流量。"
+ "点下方按钮去授权，回来再体检。";
logger.log("隐私体检：" + msg);
return msg + "\n";
}
try {
OperationState.updateProgress(65, "正在统计近 7 天流量…");
NetworkStatsManager nsm = (NetworkStatsManager)
ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
long end = System.currentTimeMillis();
long start = end - 7L * 24 * 3600 * 1000;
// uid → [总流量, 前台流量]
Map<Integer, long[]> byUid = new HashMap<>();
int[] types = {ConnectivityManager.TYPE_MOBILE,
ConnectivityManager.TYPE_WIFI};
for (int type: types) {
NetworkStats stats = nsm.querySummary(type, null, start, end);
NetworkStats.Bucket bucket = new NetworkStats.Bucket();
while (stats.hasNextBucket()) {
stats.getNextBucket(bucket);
int uid = bucket.getUid();
if (uid < 10000) continue; // 系统 uid 不排行
long bytes = bucket.getRxBytes() + bucket.getTxBytes();
long[] agg = byUid.get(uid);
if (agg == null) {
agg = new long[2];
byUid.put(uid, agg);
}
agg[0] += bytes;
if (bucket.getState()
== NetworkStats.Bucket.STATE_FOREGROUND) {
agg[1] += bytes;
}
}
stats.close();
}
List<Map.Entry<Integer, long[]>> rows =
new ArrayList<>(byUid.entrySet());
Collections.sort(rows,
new Comparator<Map.Entry<Integer, long[]>>() {
@Override
public int compare(Map.Entry<Integer, long[]> a,
Map.Entry<Integer, long[]> b) {
long bgA = a.getValue()[0] - a.getValue()[1];
long bgB = b.getValue()[0] - b.getValue()[1];
return Long.compare(bgB, bgA);
}
});
PackageManager pm = ctx.getPackageManager();
StringBuilder sb = new StringBuilder();
int n = 0;
for (Map.Entry<Integer, long[]> e: rows) {
long bg = e.getValue()[0] - e.getValue()[1];
if (bg <= 0 || n >= 15) continue;
String[] pkgs = pm.getPackagesForUid(e.getKey());
String pkg = pkgs!= null && pkgs.length > 0
? pkgs[0]: ("uid " + e.getKey());
sb.append("· ").append(SuspendedApps.labelFor(ctx, pkg))
.append("：后台 ").append(Insight.fmtBytes(bg))
.append(" / 总 ").append(Insight.fmtBytes(e.getValue()[0]))
.append("\n");
n++;
}
if (n == 0) {
sb.append("近 7 天没统计到应用后台流量。\n");
}
logger.log("隐私体检：后台流量排行完成，列出 " + n + " 个。");
OperationState.updateProgress(100, "隐私体检完成");
return sb.toString();
} catch (Exception e) {
String msg = "统计流量失败：" + e.getMessage() + "。";
logger.log("隐私体检：" + msg);
return msg + "\n";
}
}

private static String headLines(String text, int max) {
String[] lines = text.trim().split("\n");
StringBuilder sb = new StringBuilder();
for (int i = 0; i < Math.min(max, lines.length); i++) {
sb.append(lines[i].trim()).append("\n");
}
return sb.toString().trim();
}
}
