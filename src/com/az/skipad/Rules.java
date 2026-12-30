package com.az.skipad;

/**
 * 跳过按钮规则表（v2.0 参考李跳跳 / GKD 的做法）。
 *
 * 李跳跳、GKD 的核心经验：跳过按钮通常是真实控件，在无障碍节点树里
 * 能按 text / desc / vid（viewIdResourceName）/ 位置匹配到，点它或它
 * 的可点击祖先即可；规则按包名 + Activity 限定，避免误伤其他页面。
 * 我们之前全靠猜文字，这次把匹配条件做成规则表：
 * 扫描时先跑当前包名的专属规则，再跑通用规则，命中任一即为候选。
 *
 * 每条规则的匹配条件（textContains / descContains / vidContains 任一
 * 命中即可，三者都为空则不命中），外加约束：
 * - maxLen：命中的 text/desc 最大长度（0=不限），防长文案误伤；
 * - maxAreaRatio：节点面积占屏幕比例上限，防点到整张广告图；
 * - topRightOnly：节点中心必须在右上区域（x>屏宽60%、y<屏高20%）；
 * - clickableOnly：节点本身必须可点击（v3.4 京东弹窗关闭钮用，
 *   同名不可点击节点不算）；
 * - cornerOnly：节点中心必须在四角区域（v3.6 全局防误点审计后
 *   通用规则统一加：跳过/关闭钮都在角落，信息流正文里的同名
 *   文字在中部，不认）；
 * - tapCenterOnly：只手势点节点中心，不点可点击父/祖先（v3.4
 *   今日头条气泡用：其父容器是整个气泡，点父容器会打开气泡
 *   内容；真正的关闭热区是与图标同位置的同级可点击节点，
 *   点图标中心正好命中它）。
 * vidContains 不分大小写（vid 统一转小写后比较）。
 * textContains/descContains 默认区分大小写；caseInsensitive=true 时
 * 转小写比较（英文 Skip 用）。
 */
final class Rules {

    static final class Rule {
        final String name;             // 规则名，日志/诊断用
        final String pkg;              // 限定包名，null=通用
        final String activityContains; // 限定 Activity 类名包含子串，null=不限
        final String textContains;     // text 包含，null=不看
        final String descContains;     // contentDescription 包含，null=不看
        final String vidContains;      // vid 包含（小写），null=不看
        final int maxLen;              // text/desc 最大长度，0=不限
        final float maxAreaRatio;      // 面积占屏幕比例上限
        final boolean topRightOnly;    // 只认右上区域
        final boolean caseInsensitive; // text/desc 不分大小写
        final boolean clickableOnly;   // 节点本身必须可点击
        final boolean tapCenterOnly;   // 只点节点中心，不点可点击父/祖先
        final boolean cornerOnly;      // 节点中心必须在四角区域（v3.6）

        Rule(String name, String pkg, String activityContains,
             String textContains, String descContains, String vidContains,
             int maxLen, float maxAreaRatio, boolean topRightOnly,
             boolean caseInsensitive, boolean clickableOnly,
             boolean tapCenterOnly, boolean cornerOnly) {
            this.name = name;
            this.pkg = pkg;
            this.activityContains = activityContains;
            this.textContains = textContains;
            this.descContains = descContains;
            this.vidContains = vidContains;
            this.maxLen = maxLen;
            this.maxAreaRatio = maxAreaRatio;
            this.topRightOnly = topRightOnly;
            this.caseInsensitive = caseInsensitive;
            this.clickableOnly = clickableOnly;
            this.tapCenterOnly = tapCenterOnly;
            this.cornerOnly = cornerOnly;
        }
    }

    // 通用规则构造简写：不限包名/Activity
    private static Rule general(String name, String text, String desc, String vid,
                                int maxLen, float maxAreaRatio, boolean topRightOnly,
                                boolean caseInsensitive) {
        // v3.6：通用规则一律 cornerOnly，面积上限在各条单独收紧
        return new Rule(name, null, null, text, desc, vid,
                maxLen, maxAreaRatio, topRightOnly, caseInsensitive,
                false, false, true);
    }

    static final Rule[] RULES = {
            // ---------------- 专属规则 ----------------
            // 2026-12-13 真机数据：爱奇艺/优酷/腾讯视频/芒果TV/酷狗/
            // 菜鸟/中国移动/懂车帝靠通用规则已反复跳过成功。
            // 2026-12-13 晚用户发回 8 个目标 App 的快照，诊断结论：
            // 没有一个抓到开屏广告页，全部是热启动/应用内页面——
            // 开屏广告只在冷启动出现，打开已在后台的 App 抓到的是
            // 当前页。逐个状态：
            //   京东     com.jingdong.app.mall —— 已写弹窗规则（下方）：
            //            快照是首页通知权限弹窗，关闭钮在底部中央，
            //            通用右上「关闭」规则够不着。
            //   今日头条 com.ss.android.article.news —— 已写气泡规则
            //            （下方）：快照是商城气泡+豆包聊天页。
            //   掌阅     com.chaozh.iReaderFree —— 已写坐标规则
            //            （SkipAdService，非本表）：WelcomeActivity
            //            只有 2 个节点，跳过圆圈在左下、右上是
            //            「立即进入」，绝不能点右上。
            //   微博     com.sina.weibo —— 待冷启动重抓（快照是发布菜单弹窗）
            //   小红书   com.xingin.xhs —— 待冷启动重抓（快照是搜索页）
            //   抖音     com.ss.android.ugc.aweme —— 待冷启动重抓（快照是搜索页）
            //   闲鱼     com.taobao.idlefish —— 待冷启动重抓（快照是主页）
            //   拼多多   com.xunmeng.pinduoduo —— 待冷启动重抓（快照是拍照搜索页）
            // 重抓指引已写进界面快照区：先从最近任务划掉 App 再打开。
            // 京东通知权限弹窗关闭钮：MainFrameActivity，desc 恰为
            // 「关闭」（contains+maxLen=2）、本身可点击、小面积
            // （快照 bounds=[561,1987][654,2080]，约屏 0.3%），
            // 位置在底部中央不限右上。通用右上关闭规则够不着它。
            new Rule("京东·弹窗关闭", "com.jingdong.app.mall",
                    "MainFrameActivity", null, "关闭", null,
                    2, 0.06f, false, false, true, false, false),
            // 今日头条商城气泡关闭图标：desc 含「关闭气泡」，节点
            // 本身不可点击（快照 ImageView bounds=[986,2329]
            // [1025,2368]）；其可点击父容器是整个气泡，点父容器
            // 会打开气泡内容，故 tapCenterOnly 手势点图标中心，
            // 命中同位置的同级可点击关闭热区（TextView
            // bounds=[967,2309][1045,2387]）。
            new Rule("头条·关闭气泡", "com.ss.android.article.news",
                    null, null, "关闭气泡", null,
                    12, 0.06f, false, false, false, true, false),

            // ---------------- 通用规则 ----------------
            // v3.6 全局误点审计（宁可漏跳，不可误点）：通用规则在
            // 非广告页面命中的可能逐条评估后统一收紧——面积上限
            // 25%→6%（vid 类 10%）、一律四角区域；且 SkipAdService
            // 只在开屏期判定成立时才允许通用规则点击（见 scan 的
            // splashContext 门控），浏览/信息流中通用规则不触发。
            // 专属规则（京东弹窗/头条气泡）有包名+Activity/精确
            // desc 限定，保留在判定外可触发。
            // text/desc 含「跳过」且长度 ≤12（跳过 / 跳过 3s / 3 跳过 / 跳过广告…）
            general("通用·跳过文字", "跳过", null, null, 12, 0.06f, false, false),
            general("通用·跳过描述", null, "跳过", null, 12, 0.06f, false, false),
            // desc 含「关闭广告」
            general("通用·关闭广告描述", null, "关闭广告", null, 12, 0.06f, false, false),
            // 英文 Skip（不分大小写，长度 ≤10）
            general("通用·Skip文字", "skip", null, null, 10, 0.06f, false, true),
            general("通用·Skip描述", null, "skip", null, 10, 0.06f, false, true),
            // vid 含 skip / count_down / countdown：按钮没文字时靠 id 认
            general("通用·vid-skip", null, null, "skip", 0, 0.10f, false, false),
            general("通用·vid-count_down", null, null, "count_down", 0, 0.10f, false, false),
            general("通用·vid-countdown", null, null, "countdown", 0, 0.10f, false, false),
            // 右上区域恰为「关闭」（爱奇艺型）：contains + maxLen=2 等价于恰为
            general("通用·右上关闭文字", "关闭", null, null, 2, 0.06f, true, false),
            general("通用·右上关闭描述", null, "关闭", null, 2, 0.06f, true, false),
            // vid 含 close 且在右上区域、面积 < 屏幕 6%（小关闭钮）
            general("通用·vid-close", null, null, "close", 0, 0.06f, true, false),
    };

    // v4.6 规则预筛：通用规则与按包名分组的专属规则在类加载时
    // 分好，扫描时每个节点只跑「本包专属 + 通用」，不再两遍
    // 全表逐条判包名。规则内容与顺序与 RULES 完全一致。
    static final java.util.List<Rule> GENERIC_RULES =
            new java.util.ArrayList<>();
    private static final java.util.Map<String, java.util.List<Rule>>
            SPECIFIC_RULES = new java.util.HashMap<>();

    static {
        for (Rule rule : RULES) {
            if (rule.pkg == null) {
                GENERIC_RULES.add(rule);
            } else {
                java.util.List<Rule> list = SPECIFIC_RULES.get(rule.pkg);
                if (list == null) {
                    list = new java.util.ArrayList<>();
                    SPECIFIC_RULES.put(rule.pkg, list);
                }
                list.add(rule);
            }
        }
    }

    /** 某包名的专属规则（无则空表，勿修改返回的表）。 */
    static java.util.List<Rule> specificFor(String pkg) {
        java.util.List<Rule> list = pkg == null ? null
                : SPECIFIC_RULES.get(pkg);
        return list == null
                ? java.util.Collections.<Rule>emptyList() : list;
    }

    private Rules() {
    }
}
