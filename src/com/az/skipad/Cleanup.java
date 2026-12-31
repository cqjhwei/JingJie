package com.az.skipad;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
* 系统广告清理引擎（v3.0 深度版）。
*
* 路线参考开源项目「肉呆去广告」（rddmwmddr/android-ad-cleaner，MIT）：
* ColorOS 的系统广告开关大多是各 App 内部设置，没有 settings 键可改，
* 只能打开对应设置页、认开关文字、拨掉并回读验证；广告组件靠
* pm suspend 挂起；营销通知渠道靠 dumpsys notification 扫描后逐个关。
* 肉呆用 ADB + uiautomator 读屏点开关，净界已有无障碍服务，
* 这里 shell 负责直达设置页（am start 绕过导出限制）和挂起组件，
* 无障碍负责读屏、认开关、点击、回读，代码为本项目自写。
*
* 清单条目与开关名来自肉呆仓库 PLZ110（一加 15T / ColorOS 17）
* 真机核对过的配方，浏览器段来自同族机型配方（PLZ110 测试机浏览器
* 原已停用未纳入）。每项可单独勾选，默认只勾保守项；改动前备份原值
* 到 Prefs（JSON），还原时按备份逐项写回。
*
* 安全边界：只动清单内明确的广告开关/渠道/组件；永不挂起
* com.heytap.quicksearchbox、com.coloros.assistantscreen、
* com.heytap.market 等系统核心包（同肉呆 NEVER 名单）；快应用保留
* com.nearme.instant.platform（负一屏快递卡片依赖它）。
*/
final class Cleanup {

interface Logger {
void log(String line);
}

static final class Item {
final String id;
final String title;
final String desc;
final boolean defaultChecked;

Item(String id, String title, String desc, boolean defaultChecked) {
this.id = id;
this.title = title;
this.desc = desc;
this.defaultChecked = defaultChecked;
}
}

static final Item[] ITEMS = {
new Item("suspend_ads", "挂起系统广告组件",
"挂起 com.opos.ads（OPPO 广告服务）。可还原。", true),
new Item("market_personal", "软件商店个性化推荐",
"商店 → 隐私 → 个性化推荐，关掉。", true),
new Item("market_promotions", "软件商店推广位",
"商店 → 服务管理，关掉轮播/活动/福利等推广入口。", true),
new Item("search_ads", "下拉搜索推荐与热搜",
"全局搜索设置：个性化推荐、精选资讯、热搜卡片、搜索框提示词。", true),
new Item("assistant_news", "负一屏资讯与轮播",
"负一屏热点资讯关掉、轮播推荐设为不显示。", true),
new Item("theme_ads", "主题商店广告",
"主题商店开屏广告、个性化推荐设置，关掉。", true),
new Item("video_personal", "系统视频个性化推荐",
"系统视频 App 个性化广告/内容推荐，关掉。", true),
new Item("game_personal", "游戏中心个性化推荐",
"游戏中心隐私开关里的个性化推荐，关掉。", true),
new Item("advice_news", "小布建议资讯服务",
"设置 → OPPO AI → 小布建议 → 资讯服务，关掉。", true),
new Item("browser_ads", "OPPO 浏览器广告",
"浏览器开屏/资讯列表广告、个性化推荐，关掉（浏览器被停用则跳过）。", true),
new Item("suspend_pictorial", "挂起锁屏画报",
"挂起 com.heytap.pictorial，锁屏杂志/画报不再推送。会影响锁屏壁纸轮换，默认不勾。", false),
new Item("suspend_quickapp", "挂起快应用组件",
"挂起快应用本地服务与卡片组件，广告跳快应用的入口失效。保留平台主框架，默认不勾。", false),
new Item("ad_tracking", "广告跟踪逐 App 关闭",
"设置 → 设备标识与广告 → 广告跟踪，逐个 App 关掉（列表长，耗时几分钟）。默认不勾。", false),
new Item("marketing_channels", "营销通知渠道",
"扫描全部通知渠道，关掉名字带营销/活动/推荐等字样的渠道（服务类自动排除）。建议先点「扫描」看清单再决定，默认不勾。", false),
};

// 永不挂起（挂了会坏功能，同肉呆 NEVER 名单）
private static final Set<String> NEVER_SUSPEND = new HashSet<>();
static {
NEVER_SUSPEND.add("com.heytap.quicksearchbox");
NEVER_SUSPEND.add("com.coloros.assistantscreen");
NEVER_SUSPEND.add("com.android.systemui");
NEVER_SUSPEND.add("com.heytap.market");
NEVER_SUSPEND.add("com.oplus.appdetail");
NEVER_SUSPEND.add("com.nearme.instant.platform"); // 负一屏卡片依赖
}

private final Context context;
private final Logger logger;
private final StringBuilder logBuffer = new StringBuilder();
private JSONArray backup; // 本次运行加载的备份，改动时增补，结束时落盘

private Cleanup(Context context, Logger logger) {
this.context = context.getApplicationContext();
this.logger = logger;
}

private void log(String line) {
logBuffer.append(line).append('\n');
// v3.1：逐行落盘到常驻操作日志，主界面不在前台时也不丢；
// logger 只负责通知界面刷新，不再重复追加。
Prefs.appendCleanupLog(context, line);
if (logger!= null) logger.log(line);
}

// ---------- 对外入口（后台线程调用） ----------

/** 执行清理：checkedIds 为勾选的条目 id。 */
static boolean runClean(Context context, Set<String> checkedIds, Logger logger) {
Cleanup cleanup = new Cleanup(context, logger);
return cleanup.execute(checkedIds, false);
}

/** 按备份还原全部改动。 */
static boolean runRestore(Context context, Logger logger) {
Cleanup cleanup = new Cleanup(context, logger);
return cleanup.execute(null, true);
}

/** 只扫描营销通知渠道并列出，不改动。返回候选数，-1 表示失败。 */
static int scanChannels(Context context, Logger logger) {
Cleanup cleanup = new Cleanup(context, logger);
try {
OperationState.updateProgress(0, "正在连接无线调试服务…");
cleanup.log("开始扫描营销通知渠道（只看不动）…");
List<Channel> channels = cleanup.scanMarketingChannels(true);
OperationState.updateProgress(92, "正在整理扫描结果…");
cleanup.log("扫描完成：营销通知渠道候选 " + channels.size() + " 个"
+ "（已排除服务类/已关闭/系统锁定/前台服务渠道）");
for (Channel ch: channels) {
cleanup.log("· " + ch.pkg + "「" + ch.name + "」(" + ch.id + ")");
}
if (!channels.isEmpty()) {
cleanup.log("确认无误后勾选「营销通知渠道」再点一键清理；"
+ "里面若有你想保留的，先不要勾这一项，告诉 Muse 调整判定词。");
}
OperationState.updateProgress(100, "扫描完成：候选 " + channels.size() + " 个");
return channels.size();
} catch (Exception e) {
cleanup.log("扫描失败：" + e.getMessage());
OperationState.updateStage("扫描失败：" + e.getMessage());
return -1;
}
}

private boolean execute(Set<String> checkedIds, boolean restore) {
SkipAdService service = SkipAdService.instance;
if (service == null) {
log("无障碍服务未开启：清理需要它读屏点开关，请先开启净界无障碍服务。");
OperationState.updateStage("无障碍服务未开启，无法清理");
return false;
}
loadBackup();
if (restore && backup.length() == 0) {
log("没有备份记录，无可还原的改动。");
OperationState.updateProgress(100, "没有备份记录，无可还原");
return true;
}
SkipAdService.cleanupMode = true;
boolean success = false;
try {
log(restore? "开始还原（按备份逐项写回）…": "开始清理…");
log("执行期间请勿锁屏、勿手动操作手机，净界会自动打开各设置页拨开关。");
OperationState.updateProgress(0, "正在连接无线调试服务…");
AdbManager manager = AdbManager.get(context);
if (!manager.connected()) {
log("连接本机 adbd…");
manager.connectLocal(0, 10);
} else {
OperationState.updateProgress(10, "已连接无线调试服务");
}
log("shell 通道已连接。");
if (restore) {
success = restoreAll();
} else {
int total = Math.max(1, checkedIds == null ? 0 : checkedIds.size());
int index = 0;
int failures = 0;
for (Item item: ITEMS) {
if (!checkedIds.contains(item.id)) continue;
index++;
int startPercent = 10 + (90 * (index - 1)) / total;
int endPercent = 10 + (90 * index) / total;
OperationState.updateProgress(startPercent,
"正在清理 " + index + "/" + total + "：" + item.title);
log("");
log("正在清理 " + index + "/" + total + "：" + item.title + "…");
try {
runItem(item.id, null);
OperationState.updateProgress(endPercent,
"已完成 " + index + "/" + total + "：" + item.title);
} catch (Exception e) {
failures++;
log("✗ " + item.title + "失败：" + e.getMessage());
OperationState.updateProgress(endPercent,
"已尝试 " + index + "/" + total + "：" + item.title + "（失败，见日志）");
}
}
success = failures == 0;
if (failures > 0) {
log("清理结束，其中 " + failures + " 项失败，详见上方日志。");
}
}
log(restore? "还原结束。": "清理结束。改动已备份，可随时点「还原改动」。");
OperationState.updateProgress(100,
restore? (success? "还原完成": "还原结束，仍有备份未还原")
: (success? "清理完成": "清理结束，部分项目失败"));
} catch (Exception e) {
log("✗ 执行中断：" + e.getMessage());
log("若提示未配对，请先按上方引导完成无线调试配对；"
+ "已完成的改动都有备份，可点「还原改动」写回。");
OperationState.updateStage("执行中断：" + e.getMessage());
success = false;
} finally {
// 外层任务（runCleanupTask）还在收尾时不提前关 cleanupMode，
// 否则清理页还在前台、跳过会话就抢先启动；外层 finally 会关。
// 无外层任务（OperationState 空闲）时这里负责关。
if (!OperationState.isBusy()) SkipAdService.cleanupMode = false;
saveBackup();
saveLog();
}
return success;
}

private void saveLog() {
// v3.1 起每行日志已在 log() 里逐行落盘，这里不再整段覆盖，
// 避免把配对/连接阶段的日志冲掉。
}

// ---------- 备份 ----------

private void loadBackup() {
try {
String json = Prefs.getCleanupBackup(context);
backup = json.isEmpty()? new JSONArray(): new JSONArray(json);
} catch (Exception e) {
backup = new JSONArray();
}
}

private void saveBackup() {
if (backup!= null) Prefs.setCleanupBackup(context, backup.toString());
}

/** 记录改动前原值；同一改动点已有记录则不覆盖（保住最初原值）。 */
private void recordBackup(JSONObject entry) {
String identity = identityOf(entry);
for (int i = 0; i < backup.length(); i++) {
JSONObject old = backup.optJSONObject(i);
if (old!= null && identity.equals(identityOf(old))) return;
}
backup.put(entry);
saveBackup(); // 每记一条就落盘，中途中断也不丢备份
}

private static String identityOf(JSONObject e) {
return e.optString("type") + "|" + e.optString("item") + "|"
+ e.optString("page") + "|" + e.optString("title") + "|"
+ e.optString("pkg") + "|" + e.optString("channel");
}

private JSONObject backupEntry(String type, String itemId) {
JSONObject e = new JSONObject();
try {
e.put("type", type);
e.put("item", itemId);
} catch (Exception ignored) {
}
return e;
}

// ---------- shell 基础 ----------

private Shell.Result shell(String command, long timeoutMs) throws Exception {
return Shell.exec(context, command, timeoutMs);
}

private boolean packageInstalled(String pkg) throws Exception {
Shell.Result r = shell("pm path " + pkg, 10_000);
return r.output.contains("package:");
}

private boolean packageDisabled(String pkg) throws Exception {
Shell.Result r = shell("pm list packages -d", 10_000);
return r.output.contains("package:" + pkg);
}

private boolean isSuspended(String pkg) throws Exception {
Shell.Result r = shell("dumpsys package " + pkg
+ " | grep -m1 suspended=", 15_000);
return r.output.contains("suspended=true");
}

// ---------- 无障碍读屏/点击基础 ----------

private SkipAdService service() {
return SkipAdService.instance;
}

private static void sleep(long ms) {
try {
Thread.sleep(ms);
} catch (InterruptedException e) {
Thread.currentThread().interrupt();
}
}

/** 只接受明确的目标包，切出后终止操作，超时返回 false。 */
private boolean waitForeground(String expectPkg, long timeoutMs) {
long deadline = System.currentTimeMillis() + timeoutMs;
while (System.currentTimeMillis() < deadline) {
String fg = service() == null? null: service().fgPackage();
boolean exact = expectPkg.equals(fg)
    || ("assistantscreen".equals(expectPkg) && ("com.coloros.assistantscreen".equals(fg)
        || "com.oplus.assistantscreen".equals(fg)))
    || ("settings".equals(expectPkg) && ("com.android.settings".equals(fg)
        || "com.oplus.settings".equals(fg) || "com.coloros.settings".equals(fg)));
if (exact && service()!=null && service().bindCleanup(fg)) return true;
sleep(300);
}
return false;
}

/** 遍历节点树收集全部节点（上限防爆）。 */
private List<AccessibilityNodeInfo> allNodes(AccessibilityNodeInfo root) {
List<AccessibilityNodeInfo> out = new ArrayList<>();
if (root == null) return out;
ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
stack.push(root);
while (!stack.isEmpty() && out.size() < 4000) {
AccessibilityNodeInfo node = stack.pop();
out.add(node);
for (int i = 0; i < node.getChildCount(); i++) {
AccessibilityNodeInfo child = node.getChild(i);
if (child!= null) stack.push(child);
}
}
return out;
}

private static String textOf(AccessibilityNodeInfo node) {
CharSequence t = node.getText();
if (t!= null && t.toString().trim().length() > 0) return t.toString().trim();
CharSequence d = node.getContentDescription();
return d == null? "": d.toString().trim();
}

/** 找文字精确等于 name 的可见节点（第一个）。 */
private AccessibilityNodeInfo findText(String name) {
AccessibilityNodeInfo root = service() == null? null: service().rootNode();
for (AccessibilityNodeInfo node: allNodes(root)) {
if (node.isVisibleToUser() && name.equals(textOf(node))) return node;
}
return null;
}

private boolean waitText(String name, long timeoutMs) {
long deadline = System.currentTimeMillis() + timeoutMs;
while (System.currentTimeMillis() < deadline) {
if (findText(name)!= null) return true;
sleep(300);
}
return false;
}

/**
* 点文字入口（导航行）：等它出现，找不到就下滑找（最多 scrolls 屏）。
* names 为等价文案，按顺序试。点后等页面变化一小会儿。
*/
private boolean tapText(String[] names, int scrolls) {
for (int screen = 0; screen <= scrolls; screen++) {
for (String name: names) {
AccessibilityNodeInfo node = findText(name);
if (node!= null) {
if (service()!=null && service().tapNode(node)) {
sleep(1200);
return true;
}
}
}
if (screen < scrolls) {
if (service()==null || !service().swipeUp()) break;
sleep(700);
}
}
return false;
}

private void back(int times) {
for (int i = 0; i < times; i++) {
if(service()==null || !service().pressBack()) break;
sleep(700);
}
}

/** 开关行：标题 + 开关节点 + 当前状态。 */
private static final class SwitchRow {
final String title;
final AccessibilityNodeInfo switchNode;
final boolean checked;

SwitchRow(String title, AccessibilityNodeInfo switchNode, boolean checked) {
this.title = title;
this.switchNode = switchNode;
this.checked = checked;
}
}

/**
* 读当前页全部开关行：文字节点标题精确匹配时，在其祖先行容器里找
* checkable 节点。同一标题对应不同控件时放弃。
*/
private Map<String, SwitchRow> readSwitchRows() {
Map<String, SwitchRow> rows = new LinkedHashMap<>();
Set<String> ambiguous = new HashSet<>();
AccessibilityNodeInfo root = service() == null? null: service().rootNode();
List<AccessibilityNodeInfo> nodes = allNodes(root);
// 父子关系表（AccessibilityNodeInfo.getParent 也可用，但遍历更稳）
Map<AccessibilityNodeInfo, AccessibilityNodeInfo> parent = new HashMap<>();
for (AccessibilityNodeInfo node: nodes) {
for (int i = 0; i < node.getChildCount(); i++) {
AccessibilityNodeInfo child = node.getChild(i);
if (child!= null) parent.put(child, node);
}
}
for (AccessibilityNodeInfo node: nodes) {
String title = textOf(node);
if (title.isEmpty() || ambiguous.contains(title)) continue;
if (!node.isVisibleToUser()) continue;
AccessibilityNodeInfo switchNode = findCheckable(node, parent);
if (switchNode!= null) {
SwitchRow existing=rows.get(title);
if(existing!=null && !existing.switchNode.equals(switchNode)){
    rows.remove(title);
    ambiguous.add(title);
    continue;
}
rows.put(title, new SwitchRow(title, switchNode,
switchNode.isChecked()));
}
}
return rows;
}

    /**
     * 在 node 自身/祖先行容器（上溯 4 层）的子树里找 checkable 节点。
     * 只接受容器内恰好一个 checkable 的层级：卡片里排着多个开关行时，
     * 宽容器含多个 checkable，取第一个可能点错邻居的开关，宁可不认。
     */
    private AccessibilityNodeInfo findCheckable(
            AccessibilityNodeInfo node,
            Map<AccessibilityNodeInfo, AccessibilityNodeInfo> parent) {
        AccessibilityNodeInfo container = node;
        for (int level = 0; level < 5 && container != null; level++) {
            if(container.isScrollable())return null;
            List<AccessibilityNodeInfo> found = checkablesIn(container);
            if (found.size() == 1) {
                AccessibilityNodeInfo control=found.get(0);
                if(node.equals(control))return control;
                // 同一大容器内的独立标题不能借用另一行唯一的开关。
                android.graphics.Rect title=new android.graphics.Rect(), button=new android.graphics.Rect();
                node.getBoundsInScreen(title); control.getBoundsInScreen(button);
                return !title.isEmpty() && !button.isEmpty() && title.top<button.bottom &&
                       title.bottom>button.top ? control : null;
            }
            if (found.size() > 1 && level > 0) return null;
            container = parent.get(container);
        }
        return null;
    }

    private List<AccessibilityNodeInfo> checkablesIn(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        while (!stack.isEmpty() && visited < 200 && out.size() < 3) {
            AccessibilityNodeInfo node = stack.pop();
            visited++;
            if (node.isCheckable() && node.isVisibleToUser()) out.add(node);
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) stack.push(child);
            }
        }
        if(!stack.isEmpty())out.clear(); // 没有读完容器就无法确认唯一性
        return out;
    }

    /**
     * 把当前页（可下滑翻屏）里 targets 指定的开关拨到目标状态并回读验证。
     * 清理时 targets 全为 false 且 recordBackup=true（先记原值再拨）；
     * 还原时 targets 为备份原值、recordBackup=false。
     * 返回成功拨到目标状态的标题集合（含本来就是目标状态的）。
     */
    private Set<String> setSwitches(String itemId, String pageLabel,
                                    Map<String, Boolean> targets,
                                    int maxScreens, boolean recordBackup) {
        Set<String> done = new HashSet<>();
        Set<String> seen = new HashSet<>();
        for (int screen = 0; screen <= maxScreens; screen++) {
            // 本屏逐个处理：关掉一项行可能消失/上移，每拨一个都重读坐标
            boolean acted = true;
            while (acted) {
                acted = false;
                Map<String, SwitchRow> rows = readSwitchRows();
                for (Map.Entry<String, Boolean> e : targets.entrySet()) {
                    String title = e.getKey();
                    if (seen.contains(title)) continue;
                    SwitchRow row = rows.get(title);
                    if (row == null) continue;
                    seen.add(title);
                    if (row.checked == e.getValue()) {
                        done.add(title);
                        continue;
                    }
                    if (recordBackup) {
                        JSONObject entry = backupEntry("switch", itemId);
                        try {
                            entry.put("page", pageLabel);
                            entry.put("title", title);
                            entry.put("orig", row.checked);
                        } catch (Exception ignored) {
                        }
                        recordBackup(entry);
                    }
                    if (service()!=null && service().tapNode(row.switchNode)) {
                        sleep(800);
                        // 回读验证
                        SwitchRow after = readSwitchRows().get(title);
                        if (after != null && after.checked == e.getValue()) {
                            done.add(title);
                            log("  " + (e.getValue() ? "开 " : "关 ") + title);
                        } else {
                            log("  ✗ 「" + title + "」操作结果未确认，停止重试");
                        }
                    } else {
                        log("  ✗ 「" + title + "」点击失败");
                    }
                    acted = true;
                    break; // 重读本屏
                }
            }
            if (seen.size() >= targets.size()) break;
            if (screen < maxScreens) {
                if (service()==null || !service().swipeUp()) break;
                sleep(700);
            }
        }
        for (String title : targets.keySet()) {
            if (!done.contains(title)) {
                log(seen.contains(title)
                        ? "  ✗ 「" + title + "」未确认拨到目标状态"
                        : "  · 「" + title + "」本页未显示（可能已关闭或本机无此项），未操作");
            }
        }
        return done;
    }

    /** 清理模式快捷：把 titles 全部关掉并备份。 */
    private void closeSwitches(String itemId, String pageLabel,
                               String[] titles, int maxScreens) {
        Map<String, Boolean> targets = new LinkedHashMap<>();
        for (String t : titles) targets.put(t, false);
        setSwitches(itemId, pageLabel, targets, maxScreens, true);
    }

    /**
     * 整页开关全关（广告跟踪列表用）：逐屏读出全部开关行，
     * 开着的逐个关掉并备份原值。还原走 restoreTargets。
     */
    private void closeAllSwitches(String itemId, String pageLabel, int maxScreens) {
        int closed = 0;
        Set<String> attempted=new HashSet<>();
        for (int screen=0;screen<=maxScreens;screen++) {
            Map<String,SwitchRow> before=readSwitchRows();
            // 一屏只处理最初读到的开关，限制动态列表和同一开关多个别名。
            Map<String,Boolean> targets=new LinkedHashMap<>();
            Set<AccessibilityNodeInfo> controls=new HashSet<>();
            for(SwitchRow row:before.values()){
                if(!row.checked || !attempted.add(row.title) || !controls.add(row.switchNode))continue;
                targets.put(row.title,false);
            }
            closed+=setSwitches(itemId,pageLabel,targets,0,true).size();
            SkipAdService svc=service();
            if(screen>=maxScreens || svc==null || !svc.swipeUp())break;
            sleep(600);
        }
        log("  共关掉 " + closed + " 个开关");
    }

    /**
     * 经 shell 直达某 App 的设置页（oppo.intent.action.APP_SETTINGS，
     * shell 身份可拉未导出页面）。成功等到前台变成该包名返回 true。
     */
    private boolean openAppSettings(String pkg) throws Exception {
        Shell.Result r = shell("am start -f 0x10008000"
                + " -a oppo.intent.action.APP_SETTINGS -p " + pkg, 15_000);
        if (r.output.contains("Permission Denial")
                || r.output.contains("SecurityException")
                || r.output.contains("Error")) {
            log("  系统不允许直达 " + pkg + " 设置页：" + r.lastLine());
            return false;
        }
        sleep(1500);
        return waitForeground(pkg, 6_000);
    }

    // ---------- 条目实现 ----------
    // restoreTargets 非 null 时为还原模式：只拨备份里记录的开关到原值，
    // 导航路径与清理时相同。挂起/渠道类条目在 restoreAll 里单独处理。

    private void runItem(String itemId, Map<String, Map<String, Boolean>> restoreTargets)
            throws Exception {
        boolean restore = restoreTargets != null;
        switch (itemId) {
            case "suspend_ads":
                suspendPackages(itemId, new String[]{"com.opos.ads"});
                break;
            case "suspend_pictorial":
                suspendPackages(itemId, new String[]{"com.heytap.pictorial"});
                break;
            case "suspend_quickapp":
                suspendPackages(itemId, new String[]{
                        "com.oppo.instant.local.service",
                        "com.nearme.instant.card"});
                break;
            case "market_personal":
                itemMarketPersonal(restoreTargets);
                break;
            case "market_promotions":
                itemMarketPromotions(restoreTargets);
                break;
            case "search_ads":
                itemSearchAds(restoreTargets);
                break;
            case "assistant_news":
                itemAssistantNews(restoreTargets);
                break;
            case "theme_ads":
                itemThemeAds(restoreTargets);
                break;
            case "video_personal":
                itemVideoPersonal(restoreTargets);
                break;
            case "game_personal":
                itemGamePersonal(restoreTargets);
                break;
            case "advice_news":
                itemAdviceNews(restoreTargets);
                break;
            case "browser_ads":
                itemBrowserAds(restoreTargets);
                break;
            case "ad_tracking":
                itemAdTracking(restoreTargets);
                break;
            case "marketing_channels":
                if (!restore) itemMarketingChannels();
                break;
            default:
                log("  未知条目 " + itemId);
        }
    }

    /** 本页开关处理：清理时全关， 还原时按备份目标拨。 */
    private void switches(String itemId, String pageLabel, String[] titles,
                          int maxScreens,
                          Map<String, Map<String, Boolean>> restoreTargets) {
        if (restoreTargets == null) {
            closeSwitches(itemId, pageLabel, titles, maxScreens);
        } else {
            Map<String, Boolean> targets = restoreTargets.get(pageLabel);
            if (targets != null && !targets.isEmpty()) {
                setSwitches(itemId, pageLabel, targets, maxScreens, false);
            }
        }
    }

    private void suspendPackages(String itemId, String[] packages) throws Exception {
        for (String pkg : packages) {
            if (NEVER_SUSPEND.contains(pkg)) {
                log("  " + pkg + " 在永不挂起名单，跳过");
                continue;
            }
            if (!packageInstalled(pkg)) {
                log("  " + pkg + " 未安装，跳过");
                continue;
            }
            boolean was = isSuspended(pkg);
            JSONObject entry = backupEntry("suspend", itemId);
            entry.put("pkg", pkg);
            entry.put("orig", was);
            recordBackup(entry);
            if (was) {
                log("  " + pkg + " 原已挂起，保持不变");
                continue;
            }
            Shell.Result r = shell("pm suspend --user 0 " + pkg, 15_000);
            if (isSuspended(pkg)) {
                shell("am force-stop " + pkg, 10_000);
                log("  已挂起 " + pkg);
            } else {
                log("  ✗ 挂起 " + pkg + " 失败：" + r.lastLine());
            }
        }
    }

    private void itemMarketPersonal(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        if (!openAppSettings("com.heytap.market")) return;
        if (!tapText(new String[]{"隐私", "隐私授权管理"}, 4)) {
            log("  没找到商店隐私入口");
            return;
        }
        if (!tapText(new String[]{"个性化推荐"}, 4)) {
            log("  没找到个性化推荐入口");
            return;
        }
        switches("market_personal", "个性化推荐",
                new String[]{"个性化推荐"}, 2, rt);
    }

    // PLZ110 服务管理推广位名单（肉呆配方真机核对）
    private static final String[] STORE_PROMOTIONS = {
            "首页：悬浮活动图标", "首页：活动弹窗", "首页：顶部轮播卡片",
            "底部活动专区", "应用安全安全内容推荐", "游戏专区：重磅更新卡片",
            "游戏详情页：游戏活动卡片", "通过游戏助手打开领取游戏福利",
            "软件专区：福利", "软件专区：购物", "软件专区：快应用",
            "我的专区：签到按钮", "我的专区：账号会员徽章", "我的专区：应用时刻",
            "我的专区：积分商城", "我的专区：休闲一刻", "我的专区：安装有礼",
            "我的专区：福利中心", "我的专区：游戏VIP", "我的专区：金豆乐园",
            "更新&下载专区：底部弹窗推荐", "活动式详情页", "详情页：活动",
            "游戏详情页：游戏礼包", "手机管家：应用推荐", "文件管理：应用推荐",
            "游戏专区：活动集合", "详情页：限时活动", "小游戏二楼和专区", "福利专区"
    };

    private void itemMarketPromotions(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        if (!openAppSettings("com.heytap.market")) return;
        if (!tapText(new String[]{"服务管理"}, 4)) {
            log("  没找到服务管理入口");
            return;
        }
        switches("market_promotions", "服务管理", STORE_PROMOTIONS, 16, rt);
    }

    private void itemSearchAds(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        Shell.Result r = shell("am start -f 0x10008000"
                + " -a android.intent.action.VIEW -d 'gs://search/setting'", 15_000);
        sleep(1500);
        if (!waitForeground("com.heytap.quicksearchbox", 6_000)) {
            log("  没打开全局搜索设置页：" + r.lastLine());
            return;
        }
        if (tapText(new String[]{"搜索范围"}, 6)) {
            switches("search_ads", "搜索范围",
                    new String[]{"个性化推荐", "精选资讯"}, 4, rt);
            back(1);
        } else {
            log("  没找到搜索范围入口");
        }
        if (tapText(new String[]{"首页卡片管理"}, 6)) {
            switches("search_ads", "首页卡片管理",
                    new String[]{"未下载应用推荐", "应用建议小卡", "热搜应用",
                            "精选推荐", "热搜榜单", "活动皮肤", "推荐卡片"}, 8, rt);
            back(1);
        } else {
            log("  没找到首页卡片管理入口");
        }
        if (tapText(new String[]{"功能管理"}, 6)) {
            switches("search_ads", "功能管理",
                    new String[]{"搜索框提示词"}, 4, rt);
            back(1);
        } else {
            log("  没找到功能管理入口");
        }
        if (tapText(new String[]{"隐私"}, 6)) {
            switches("search_ads", "隐私",
                    new String[]{"个性化推荐"}, 4, rt);
            back(1);
        } else {
            log("  没找到隐私入口");
        }
    }

    private void itemAssistantNews(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        // 热点资讯直达设置页（肉呆配方同款组件名）
        Shell.Result r = shell("am start -f 0x10008000 -n "
                + "com.coloros.assistantscreen/"
                + "com.oplus.assistantscreen.card.infoflow.setting.activity"
                + ".InfoFlowSettingActivity", 15_000);
        sleep(1500);
        if (waitForeground("assistantscreen", 6_000)) {
            switches("assistant_news", "热点资讯",
                    new String[]{"热点资讯"}, 2, rt);
            back(1);
        } else {
            log("  热点资讯设置页没打开：" + r.lastLine());
        }
        // 轮播推荐：尝试直达推荐服务设置页，选「不显示轮播推荐」
        r = shell("am start -f 0x10008000 -n "
                + "com.coloros.assistantscreen/"
                + "com.oplus.assistantscreen.setting.recommendservice"
                + ".RecommendServiceSettingActivity", 15_000);
        sleep(1500);
        if (!waitForeground("assistantscreen", 6_000)
                || findText("不显示轮播推荐") == null) {
            log("  轮播推荐设置页没直达成功（组件名可能随版本变化），"
                    + "请手动：负一屏 → 头像 → 设置 → 推荐服务 → 不显示轮播推荐");
            return;
        }
        radioSelect("assistant_news", "轮播推荐",
                new String[]{"显示轮播推荐", "不显示轮播推荐"},
                "不显示轮播推荐", rt);
    }

    /**
     * 单选组选择：读各选项 checkable 状态，备份原选中项，点目标项并回读。
     * 还原时点回备份的原选中项。
     */
    private void radioSelect(String itemId, String pageLabel, String[] options,
                             String target,
                             Map<String, Map<String, Boolean>> rt) {
        Map<String, SwitchRow> rows = readSwitchRows();
        String current = null;
        for (String option : options) {
            SwitchRow row = rows.get(option);
            if (row != null && row.checked) current = option;
        }
        String want = target;
        if (rt != null) {
            // 还原：从备份找原选中项
            want = null;
            for (int i = 0; i < backup.length(); i++) {
                JSONObject e = backup.optJSONObject(i);
                if (e != null && "radio".equals(e.optString("type"))
                        && itemId.equals(e.optString("item"))
                        && pageLabel.equals(e.optString("page"))) {
                    want = e.optString("orig");
                }
            }
            if (want == null || want.isEmpty()) {
                log("  · " + pageLabel + " 无备份原选项，跳过还原");
                return;
            }
        } else if (current != null) {
            JSONObject entry = backupEntry("radio", itemId);
            try {
                entry.put("page", pageLabel);
                entry.put("orig", current);
            } catch (Exception ignored) {
            }
            recordBackup(entry);
        }
        if (want.equals(current)) {
            log("  · " + pageLabel + " 已是「" + want + "」，保持不变");
            return;
        }
        SwitchRow row = rows.get(want);
        AccessibilityNodeInfo node = row != null ? row.switchNode : findText(want);
        if (node != null && service()!=null && service().tapNode(node)) {
            sleep(800);
            SwitchRow after = readSwitchRows().get(want);
            log(after != null && after.checked
                    ? "  " + pageLabel + "：已选「" + want + "」"
                    : "  ✗ " + pageLabel + " 选择后回读未确认");
        } else {
            log("  ✗ " + pageLabel + " 没找到选项「" + want + "」");
        }
    }

    private void itemThemeAds(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        if (!openAppSettings("com.heytap.themestore")) return;
        if (tapText(new String[]{"服务管理"}, 4)) {
            if (tapText(new String[]{"消息与广告"}, 4)) {
                switches("theme_ads", "消息与广告",
                        new String[]{"开屏广告"}, 2, rt);
                back(1);
            } else {
                log("  没找到消息与广告入口");
            }
            back(1);
        } else {
            log("  没找到服务管理入口");
        }
        // 回到主题设置首页再进隐私（页面可能已变，重新直达更稳）
        if (!openAppSettings("com.heytap.themestore")) return;
        if (tapText(new String[]{"隐私"}, 4)) {
            switches("theme_ads", "隐私",
                    new String[]{"个性化推荐设置", "个性化推荐"}, 2, rt);
        } else {
            log("  没找到隐私入口");
        }
    }

    private void itemVideoPersonal(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        if (!packageInstalled("com.heytap.yoli")) {
            log("  系统视频未安装，跳过");
            return;
        }
        Shell.Result r = shell("am start -f 0x10008000"
                + " -a android.intent.action.VIEW -p com.heytap.yoli"
                + " -d yoli://yoli.com/mine_act_lib_yoli/settings", 15_000);
        sleep(1500);
        if (!waitForeground("com.heytap.yoli", 6_000)) {
            log("  系统视频设置页没打开：" + r.lastLine());
            return;
        }
        if (!tapText(new String[]{"个性化管理"}, 6)) {
            log("  没找到个性化管理入口");
            return;
        }
        switches("video_personal", "个性化管理",
                new String[]{"个性化广告推荐", "个性化内容推荐"}, 2, rt);
    }

    private void itemGamePersonal(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        if (!packageInstalled("com.nearme.gamecenter")) {
            log("  游戏中心未安装，跳过");
            return;
        }
        if (!openAppSettings("com.nearme.gamecenter")) return;
        if (!tapText(new String[]{"隐私开关设置"}, 6)) {
            log("  没找到隐私开关设置入口");
            return;
        }
        if (!tapText(new String[]{"个性化推荐管理"}, 4)) {
            log("  没找到个性化推荐管理入口");
            return;
        }
        switches("game_personal", "个性化推荐管理",
                new String[]{"个性化推荐"}, 2, rt);
    }

    private void itemAdviceNews(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        shell("am start -f 0x10008000 -a android.settings.SETTINGS", 15_000);
        sleep(1500);
        if (!waitForeground("com.android.settings", 6_000)) {
            log("  系统设置没打开");
            return;
        }
        if (!tapText(new String[]{"OPPO AI"}, 8)) {
            log("  设置里没找到 OPPO AI 入口");
            return;
        }
        if (!tapText(new String[]{"小布建议"}, 4)) {
            log("  没找到小布建议入口");
            return;
        }
        if (!tapText(new String[]{"资讯服务"}, 4)) {
            log("  没找到资讯服务入口");
            return;
        }
        switches("advice_news", "资讯服务",
                new String[]{"资讯服务"}, 2, rt);
    }

    private void itemBrowserAds(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        if (!packageInstalled("com.heytap.browser")) {
            log("  OPPO 浏览器未安装，跳过");
            return;
        }
        if (packageDisabled("com.heytap.browser")) {
            log("  OPPO 浏览器已被停用，跳过（不擅自启用）");
            return;
        }
        if (!openAppSettings("com.heytap.browser")) return;
        if (!tapText(new String[]{"隐私"}, 6)) {
            log("  没找到浏览器隐私入口");
            return;
        }
        if (tapText(new String[]{"广告管理"}, 4)) {
            switches("browser_ads", "广告管理",
                    new String[]{"开屏广告", "资讯列表广告"}, 2, rt);
            back(1);
        } else {
            log("  没找到广告管理入口");
        }
        if (tapText(new String[]{"个性化管理"}, 4)) {
            switches("browser_ads", "个性化管理",
                    new String[]{"个性化优惠推荐", "个性化广告推荐"}, 2, rt);
            back(1);
        } else {
            log("  没找到个性化管理入口");
        }
    }

    private void itemAdTracking(Map<String, Map<String, Boolean>> rt)
            throws Exception {
        shell("am start -f 0x10008000 -a android.settings.SETTINGS", 15_000);
        sleep(1500);
        if (!waitForeground("com.android.settings", 6_000)) {
            log("  系统设置没打开");
            return;
        }
        if (!tapText(new String[]{"隐私与安全", "隐私"}, 8)) {
            log("  设置里没找到隐私入口");
            return;
        }
        if (!tapText(new String[]{"设备标识与广告"}, 6)) {
            log("  没找到设备标识与广告入口");
            return;
        }
        if (!tapText(new String[]{"广告跟踪"}, 4)) {
            log("  没找到广告跟踪入口");
            return;
        }
        sleep(1500); // 列表加载
        if(findText("广告跟踪")==null){
            log("  未确认广告跟踪页面，已停止操作");
            return;
        }
        if (rt == null) {
            closeAllSwitches("ad_tracking", "广告跟踪", 40);
        } else {
            Map<String, Boolean> targets = rt.get("广告跟踪");
            if (targets != null && !targets.isEmpty()) {
                setSwitches("ad_tracking", "广告跟踪", targets, 40, false);
            }
        }
    }

// ---------- 营销通知渠道 ----------

private static final class Channel {
final String pkg;
final String id;
final String name;
final int importance;

Channel(String pkg, String id, String name, int importance) {
this.pkg = pkg;
this.id = id;
this.name = name;
this.importance = importance;
}
}

// 营销关键词（渠道名+渠道 ID 匹配）与服务类排除词，
// 判定思路参考肉呆去广告 channel_policy，词表按本机情况精简。
private static final Pattern MARKETING_KW = Pattern.compile(
"营销|活动|推荐|推广|热点|热门|资讯|新闻|福利|优惠|特惠|精选|精彩"
+ "|运营|促销|红包|直播|种草|内容|头条|猜你|好物|权益|会员|签到|广告"
+ "|recommend|promo|market|deal|news|topstory|upsell|offer",
Pattern.CASE_INSENSITIVE);
private static final Pattern SERVICE_SKIP = Pattern.compile(
"下载|更新|安装|上传|订单|物流|快递|交易|支付|付款|账号|安全|验证"
+ "|通话|来电|消息|聊天|私信|评论|互动|提醒|闹钟|日程|天气预警"
+ "|系统|前台|后台|服务运行|播放|媒体|热点和网络共享|智能热点"
+ "|红包助手|盗窃|驾驶状态|权限建议|运营商|警告|告警|实时活动"
+ "|赛事|护眼|上层显示|提取|传输|已共享|正在进行|发送",
Pattern.CASE_INSENSITIVE);
private static final Pattern AD_NETWORK_ID = Pattern.compile(
"tencentadnet|adroi|pangle|admob|applovin|unityads|mintegral",
Pattern.CASE_INSENSITIVE);

/**
* 扫描营销通知渠道：dumpsys notification --noredact 解析
* PackagePreferences 段（只取机主空间 user 0），过滤已关闭
* （importance=0）、已删除、应用通知总关、系统锁定
* （fixedImportance 且 mBlockableSystem=false）、前台服务渠道，
* 再按营销关键词判定、服务类排除。
*/
private List<Channel> scanMarketingChannels(boolean reportProgress) throws Exception {
AdbManager manager = AdbManager.get(context);
if (!manager.connected()) {
if (reportProgress) manager.connectLocal(0, 25);
else manager.connectLocal();
} else if (reportProgress) {
OperationState.updateProgress(25, "已连接无线调试服务");
}
if (reportProgress) {
OperationState.updateProgress(25, "正在读取通知渠道…");
log("正在读取全部通知渠道…");
}
Shell.Result r = shell("dumpsys notification --noredact", 60_000);
if (reportProgress) {
OperationState.updateProgress(85, "正在筛选营销渠道…");
log("通知渠道读取完成，正在筛选营销渠道…");
}
String text = r.output;
int start = text.indexOf("PackagePreferences:");
if (start < 0) start = text.indexOf("per-package config:");
if (start < 0) {
throw new IllegalStateException("读不到通知渠道状态（dumpsys 无 PackagePreferences 段）");
}
text = text.substring(start);
Pattern appSettings = Pattern.compile("^\\s*AppSettings: (\\S+)(?: \\((\\d+)\\))?");
Pattern channelLine = Pattern.compile(
"NotificationChannel\\{mId='(.*?)', mName=(.*?), mDescription=.*?"
+ "mImportance=(-?\\d+).*?mDeleted=(\\w+)");
Map<String, Channel> found = new LinkedHashMap<>();
Set<String> appOff = new HashSet<>();
Set<String> locked = new HashSet<>();
String cur = null;
boolean fixed = false;
for (String line: text.split("\n")) {
Matcher m = appSettings.matcher(line);
if (m.find()) {
String uid = m.group(2);
cur = (uid == null || Integer.parseInt(uid) < 100000)
? m.group(1): null;
fixed = line.contains("fixedImportance=true");
if (cur!= null && line.contains("importance=NONE")) {
appOff.add(cur);
}
continue;
}
m = channelLine.matcher(line);
if (m.find() && cur!= null) {
String id = m.group(1).trim();
String name = m.group(2).trim();
int importance = Integer.parseInt(m.group(3));
boolean deleted = "true".equals(m.group(4));
if (deleted || importance == 0) continue;
String key = cur + "|" + id;
if (fixed && line.contains("mBlockableSystem=false")) {
locked.add(key);
continue;
}
if (line.contains("mIsForegroundService=true")
|| line.contains("foregroundService=true")) {
continue;
}
if (!found.containsKey(key)) {
found.put(key, new Channel(cur, id, name, importance));
}
}
}
List<Channel> out = new ArrayList<>();
for (Channel ch: found.values()) {
if (appOff.contains(ch.pkg)) continue;
if (locked.contains(ch.pkg + "|" + ch.id)) continue;
boolean adNetwork = AD_NETWORK_ID.matcher(ch.id).find();
boolean marketing = MARKETING_KW.matcher(ch.name).find()
|| MARKETING_KW.matcher(ch.id).find();
boolean service = SERVICE_SKIP.matcher(ch.name).find();
if (adNetwork || (marketing &&!service)) out.add(ch);
}
return out;
}

private void itemMarketingChannels() throws Exception {
List<Channel> channels = scanMarketingChannels(false);
log(" 扫描到营销通知渠道 " + channels.size() + " 个，逐个关闭…");
int closed = 0;
for (Channel ch: channels) {
JSONObject entry = backupEntry("channel", "marketing_channels");
entry.put("pkg", ch.pkg);
entry.put("channel", ch.id);
entry.put("title", ch.name);
entry.put("orig", ch.importance);
recordBackup(entry);
if (setChannelEnabled(ch, false)) {
closed++;
log(" 关 " + ch.pkg + "「" + ch.name + "」");
} else {
log(" ✗ " + ch.pkg + "「" + ch.name + "」未确认关闭");
}
}
log(" 营销渠道共关掉 " + closed + "/" + channels.size() + " 个");
}

/**
* 打开渠道通知设置页拨总开关。页面开关识别保守策略：
* 先确认渠道名，再精确识别唯一的通知开关。
*/
private boolean setChannelEnabled(Channel ch, boolean targetOn) {
Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
intent.putExtra(Settings.EXTRA_APP_PACKAGE, ch.pkg);
intent.putExtra(Settings.EXTRA_CHANNEL_ID, ch.id);
intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
try {
context.startActivity(intent);
} catch (Exception e) {
log(" 打不开渠道设置页：" + e.getMessage());
return false;
}
sleep(1500);
if (!waitForeground("settings", 6_000)) {
log(" 没有确认通知设置页，已停止操作");
return false;
}
if(ch.name==null || ch.name.trim().isEmpty() || findText(ch.name)==null){
    log(" 未确认目标渠道名称，已停止操作");
    return false;
}
Map<String, SwitchRow> rows = readSwitchRows();
SwitchRow target = null;
for (SwitchRow row: rows.values()) {
    if(ch.name.equals(row.title) || "允许通知".equals(row.title) || "显示通知".equals(row.title)){
        if(target!=null && !target.switchNode.equals(row.switchNode)){
            log(" 多个通知开关，未操作");
            return false;
        }
        target=row;
    }
}
if (target == null) {
log(" 渠道页开关无法唯一确认（读到 " + rows.size() + " 个开关行），不乱点");
back(1);
return false;
}
boolean ok = target.checked == targetOn;
if (!ok && service()!=null && service().tapNode(target.switchNode)) {
sleep(800);
SwitchRow row = readSwitchRows().get(target.title);
ok = row!=null && row.checked==targetOn && findText(ch.name)!=null;
}
back(1);
return ok;
}

// ---------- 还原 ----------

/**
* 按备份还原：挂起组件 unsuspend、渠道拨回开、开关类条目按原
* 导航路径拨回原值、单选点回原选项。成功还原的备份条目移除，
* 失败的保留以便重试。
*/
private boolean restoreAll() throws Exception {
// 开关类：按 item → page → title→orig 分组
Map<String, Map<String, Map<String, Boolean>>> switchTargets =
new LinkedHashMap<>();
List<JSONObject> suspendEntries = new ArrayList<>();
List<JSONObject> channelEntries = new ArrayList<>();
Set<String> radioItems = new HashSet<>();
for (int i = 0; i < backup.length(); i++) {
JSONObject e = backup.optJSONObject(i);
if (e == null) continue;
String type = e.optString("type");
if ("switch".equals(type)) {
String item = e.optString("item");
String page = e.optString("page");
Map<String, Map<String, Boolean>> byPage = switchTargets.get(item);
if (byPage == null) { byPage = new LinkedHashMap<>(); switchTargets.put(item, byPage); }
Map<String, Boolean> byTitle = byPage.get(page);
if (byTitle == null) { byTitle = new LinkedHashMap<>(); byPage.put(page, byTitle); }
byTitle.put(e.optString("title"), e.optBoolean("orig"));
} else if ("suspend".equals(type)) {
suspendEntries.add(e);
} else if ("channel".equals(type)) {
channelEntries.add(e);
} else if ("radio".equals(type)) {
radioItems.add(e.optString("item"));
}
}

Set<String> restoredIdentities = new HashSet<>();
Set<String> uiItems = new HashSet<>(switchTargets.keySet());
uiItems.addAll(radioItems);
int restoreTotal = suspendEntries.size() + channelEntries.size() + uiItems.size();
int restoreDone = 0;
if (restoreTotal == 0) {
OperationState.updateProgress(100, "没有可识别的备份条目");
}

for (JSONObject e: suspendEntries) {
String pkg = e.optString("pkg");
OperationState.updateProgress(
10 + (90 * restoreDone) / Math.max(1, restoreTotal),
"正在还原 " + (restoreDone + 1) + "/" + restoreTotal + "：解除挂起 " + pkg);
log("正在还原 " + (restoreDone + 1) + "/" + restoreTotal + "：解除挂起 " + pkg + "…");
boolean wasSuspended = e.optBoolean("orig");
try {
if (wasSuspended) {
log("· " + pkg + " 原本就是挂起状态，保持不变");
restoredIdentities.add(identityOf(e));
} else if (!isSuspended(pkg)) {
log("· " + pkg + " 当前未挂起，无需还原");
restoredIdentities.add(identityOf(e));
} else {
Shell.Result r = shell("pm unsuspend --user 0 " + pkg, 15_000);
if (!isSuspended(pkg)) {
log("已解除挂起 " + pkg);
restoredIdentities.add(identityOf(e));
} else {
log("✗ 解除挂起 " + pkg + " 失败：" + r.lastLine());
}
}
} catch (Exception ex) {
log("✗ 还原 " + pkg + " 失败：" + ex.getMessage());
}
restoreDone++;
OperationState.updateProgress(
10 + (90 * restoreDone) / Math.max(1, restoreTotal),
"已还原 " + restoreDone + "/" + restoreTotal + "：解除挂起 " + pkg);
}

for (JSONObject e: channelEntries) {
Channel ch = new Channel(e.optString("pkg"), e.optString("channel"),
e.optString("title"), e.optInt("orig"));
OperationState.updateProgress(
10 + (90 * restoreDone) / Math.max(1, restoreTotal),
"正在还原 " + (restoreDone + 1) + "/" + restoreTotal + "：渠道「" + ch.name + "」");
if (ch.importance <= 0) {
restoredIdentities.add(identityOf(e));
} else {
log("正在还原 " + (restoreDone + 1) + "/" + restoreTotal
+ "：渠道 " + ch.pkg + "「" + ch.name + "」…");
if (setChannelEnabled(ch, true)) {
log(" 已重新打开");
restoredIdentities.add(identityOf(e));
} else {
log(" ✗ 未确认打开，备份保留可重试");
}
}
restoreDone++;
OperationState.updateProgress(
10 + (90 * restoreDone) / Math.max(1, restoreTotal),
"已还原 " + restoreDone + "/" + restoreTotal + "：渠道「" + ch.name + "」");
}

// 开关/单选类条目：按原导航路径重放
for (Item item: ITEMS) {
if (!uiItems.contains(item.id)) continue;
OperationState.updateProgress(
10 + (90 * restoreDone) / Math.max(1, restoreTotal),
"正在还原 " + (restoreDone + 1) + "/" + restoreTotal + "：" + item.title);
log("");
log("正在还原 " + (restoreDone + 1) + "/" + restoreTotal + "：" + item.title + "…");
try {
runItem(item.id, switchTargets.getOrDefault(item.id,
new LinkedHashMap<>()));
// 该条目开关备份视为已处理（逐项结果已在日志里）
for (int i = 0; i < backup.length(); i++) {
JSONObject e = backup.optJSONObject(i);
if (e!= null && item.id.equals(e.optString("item"))
&& ("switch".equals(e.optString("type"))
|| "radio".equals(e.optString("type")))) {
restoredIdentities.add(identityOf(e));
}
}
} catch (Exception ex) {
log("✗ 还原 " + item.title + " 失败：" + ex.getMessage()
+ "（备份保留可重试）");
}
restoreDone++;
OperationState.updateProgress(
10 + (90 * restoreDone) / Math.max(1, restoreTotal),
"已还原 " + restoreDone + "/" + restoreTotal + "：" + item.title);
}

// 移除已还原条目，保留失败的
JSONArray remaining = new JSONArray();
for (int i = 0; i < backup.length(); i++) {
JSONObject e = backup.optJSONObject(i);
if (e!= null &&!restoredIdentities.contains(identityOf(e))) {
remaining.put(e);
}
}
backup = remaining;
saveBackup();
log(remaining.length() == 0
? "全部备份已还原并清除。"
: "还有 " + remaining.length() + " 条备份未还原成功，保留可再次点还原。");
OperationState.updateProgress(100, remaining.length() == 0
? "还原完成" : "还原结束，仍有备份未还原");
return remaining.length() == 0;
}
}
