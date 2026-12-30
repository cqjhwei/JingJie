package com.az.skipad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.FrameLayout;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 主界面：服务状态、开关、ColorOS 保活引导、最近跳过日志。
 * 纯编程式 View，无第三方库。
 */
public class MainActivity extends Activity {

    // 界面配色（3.9，用户指定）：大标题/折叠标题条用图标蓝，
    // 开关/勾选框/主操作按钮用橙色（蓝橙互补），次要按钮浅灰，
    // 成功绿/失败红语义色保留，正文深灰、背景白不变。
    private static final int COLOR_BLUE = 0xFF0167FA;        // 图标蓝
    private static final int COLOR_BLUE_BG = 0xFFE8F1FE;     // 折叠标题浅蓝底
    private static final int COLOR_ORANGE = 0xFFEA580C;      // 开关/主按钮橙
    private static final int COLOR_ORANGE_DARK = 0xFFC2410C; // 主按钮按下态
    private static final int COLOR_ORANGE_DISABLED = 0xFFFED7AA;
    private static final int COLOR_GRAY_BG = 0xFFEEF0F3;     // 次要按钮底
    private static final int COLOR_GRAY_PRESSED = 0xFFE2E5EA;
    private static final int COLOR_GRAY_DISABLED = 0xFFF5F6F8;
    private static final int COLOR_TEXT_DARK = 0xFF1F2937;
    private static final int COLOR_TEXT_DISABLED = 0xFF9CA3AF;

    /**
     * 液态玻璃底：竖向渐变 + 顶部高光层 + 细描边模拟玻璃质感。
     * 不用实时模糊（无障碍 App 保性能），渐变加高光已足够像。
     */
    private Drawable glassBg(int topColor, int bottomColor,
                             int strokeColor, int radiusDp) {
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topColor, bottomColor});
        body.setShape(GradientDrawable.RECTANGLE);
        body.setCornerRadius(dp(radiusDp));
        body.setStroke(dp(1), strokeColor);
        // 顶部高光：上半截白渐变透明，像玻璃反光
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x59FFFFFF, 0x00FFFFFF});
        sheen.setShape(GradientDrawable.RECTANGLE);
        sheen.setCornerRadius(dp(radiusDp));
        LayerDrawable layers = new LayerDrawable(
                new Drawable[]{body, sheen});
        layers.setLayerInset(1, dp(1), dp(1), dp(1), dp(14));
        return layers;
    }

    /**
     * 开关轨道：开启橙色玻璃，关闭浅灰玻璃，胶囊形带高光描边。
     * 4.0 尺寸修正：Switch 的测量宽度 = 滑块固有宽 + 轨道固有宽，
     * 旧版轨道 54dp 又叠加多层 LayerDrawable 内边距，固有尺寸被撑大，
     * 真机上变成巨型胶囊。这里轨道固有宽只报滑块行程 22dp，
     * 与 22dp 滑块合计正好 44dp；绘制时轨道仍铺满 44×26dp
     * （4.1 再小一号，用户反馈按钮条条偏臃肿）。
     * 单层渐变避免 LayerDrawable 内边距再次撑大固有尺寸。
     */
    private Drawable switchTrack(boolean checked) {
        GradientDrawable track = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                checked
                        ? new int[]{0xFFFDBA74, 0xFFF97316, 0xFFEA580C}
                        : new int[]{0xFFFFFFFF, 0xFFE8ECF1, 0xFFDDE3EA});
        track.setShape(GradientDrawable.RECTANGLE);
        track.setCornerRadius(dp(13));
        track.setStroke(dp(1), checked ? 0xFFFFC59A : 0xFFC7CDD6);
        track.setSize(dp(22), dp(26));
        return track;
    }

    /** 开关滑块：22dp 白色玻璃圆，顶部高光渐变，开启时橙色描边。 */
    private Drawable switchThumb(boolean checked) {
        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFFFFFFFF, 0xFFF8FAFC, 0xFFE2E8F0});
        body.setShape(GradientDrawable.OVAL);
        body.setStroke(dp(1), checked ? COLOR_ORANGE : 0xFFC7CDD6);
        body.setSize(dp(22), dp(22));
        return body;
    }

    /**
     * 开关液态玻璃样式：换 track/thumb drawable，滑块平移动画
     * 沿用系统 Switch 自带动画，流畅且不耗性能。
     */
    private void styleSwitch(Switch sw) {
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked},
                switchTrack(true));
        track.addState(new int[]{}, switchTrack(false));
        sw.setTrackDrawable(track);
        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(new int[]{android.R.attr.state_checked},
                switchThumb(true));
        thumb.addState(new int[]{}, switchThumb(false));
        sw.setThumbDrawable(thumb);
        sw.setSwitchMinWidth(dp(44));
        sw.setSwitchPadding(dp(8));
        sw.setMinHeight(dp(38));
        sw.setPadding(0, dp(4), 0, dp(4));
    }

    /** 勾选框配色：选中橙色，未选中灰色。 */
    private void styleCheckBox(CheckBox check) {
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{-android.R.attr.state_checked}};
        check.setButtonTintList(new ColorStateList(states,
                new int[]{COLOR_ORANGE, 0xFF9CA3AF}));
    }

    private GradientDrawable roundedBg(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(10));
        d.setColor(fill);
        return d;
    }

    /**
     * 按钮配色：主操作橙色玻璃渐变白字，次要浅灰玻璃深字；
     * 带 ripple 水波纹和按下轻微缩放动效，避免满屏橙。
     */
    private void styleButton(Button b, final boolean primary) {
        b.setStateListAnimator(null);
        b.setElevation(0);
        StateListDrawable content = new StateListDrawable();
        if (primary) {
            content.addState(new int[]{-android.R.attr.state_enabled},
                    glassBg(0xFFFED7AA, 0xFFFDBA74, 0xFFFFE3C2, 10));
            content.addState(new int[]{android.R.attr.state_pressed},
                    glassBg(0xFFFB923C, 0xFFF97316, 0xFFFFD3AC, 10));
            content.addState(new int[]{},
                    glassBg(0xFFF26A0E, 0xFFDE4A05, 0xFFFFC59A, 10));
            b.setTextColor(0xFFFFFFFF);
            b.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            content.addState(new int[]{-android.R.attr.state_enabled},
                    glassBg(0xFFFAFBFC, 0xFFF5F6F8, 0xFFE5E9EF, 10));
            content.addState(new int[]{android.R.attr.state_pressed},
                    glassBg(0xFFF3F6FA, 0xFFE2E8F0, 0xFFCBD5E1, 10));
            content.addState(new int[]{},
                    glassBg(0xFFFFFFFF, 0xFFEEF0F3, 0xFFDDE3EA, 10));
            b.setTextColor(new ColorStateList(
                    new int[][]{new int[]{-android.R.attr.state_enabled},
                            new int[]{}},
                    new int[]{COLOR_TEXT_DISABLED, COLOR_TEXT_DARK}));
        }
        GradientDrawable mask = roundedBg(0xFFFFFFFF);
        b.setBackground(new RippleDrawable(
                ColorStateList.valueOf(primary ? 0x40FFFFFF : 0x220167FA),
                content, mask));
        // 按下轻微缩放，松手弹回（不拦截触摸，点击照常触发）
        b.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                float scale = primary ? 0.97f : 0.98f;
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    v.animate().scaleX(scale).scaleY(scale)
                            .setDuration(90).start();
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                        || event.getActionMasked()
                                == MotionEvent.ACTION_CANCEL) {
                    v.animate().scaleX(1f).scaleY(1f)
                            .setDuration(120).start();
                }
                return false;
            }
        });
    }

    private TextView statusText;
    // v5.0 五页导航（5.1 图标统一自绘线框，见 NavIconView）
    private LinearLayout[] pageLayouts;
    private ScrollView[] pageScrolls;
    private LinearLayout[] navItems;
    private NavIconView[] navIcons;
    private TextView[] navLabels;
    private int currentTab;
    private TextView homeStatusText;
    private TextView insightText;
    private TextView insightShellText;
    private TextView storageSummaryText;
    private LinearLayout storageListLayout;
    private TextView appRankingText;
    // v5.4 修复被挂起的应用（清理页）
    private TextView repairSummaryText;
    private LinearLayout repairListLayout;
    // v6.3 输入法守护·隐私底层（清理页）
    private TextView imeGuardSummaryText;
    private LinearLayout imeGuardListLayout;
    private TextView privacyReportText;
    private final java.util.List<ImeGuard.Comp> imeGuardComps =
            new java.util.ArrayList<>();
    private final java.util.List<CheckBox> imeGuardChecks =
            new java.util.ArrayList<>();
    // v6.4 系统净化·底层纯净（清理页）
    private TextView purifySummaryText;
    private LinearLayout purifyListLayout;
    private TextView purifyPerfText;
    private LinearLayout purifyBgListLayout;
    private final java.util.List<SystemPurify.App> purifyApps =
            new java.util.ArrayList<>();
    private final java.util.List<CheckBox> purifyChecks =
            new java.util.ArrayList<>();
    private final java.util.List<SystemPurify.BgApp> purifyBgApps =
            new java.util.ArrayList<>();
    private final java.util.List<CheckBox> purifyBgChecks =
            new java.util.ArrayList<>();
    private final java.util.List<StorageClean.Item> storageItems =
            new java.util.ArrayList<>();
    private final java.util.List<CheckBox> storageChecks =
            new java.util.ArrayList<>();
    private final Runnable insightRunnable = new Runnable() {
        @Override
        public void run() {
            if (currentTab == 3 && insightText != null) {
                insightText.setText(Insight.basicReport(MainActivity.this));
                uiHandler.postDelayed(this, 1000);
            }
        }
    };
    private volatile boolean fetching;
    private long lastCheck;
    private String transport="正在读取连接状态…";
    private Switch foregroundSwitch;

    private TextView keepAliveStatusText; // v4.6 保活自检（电池优化状态）
    private Button directGrantButton; // v4.9 无直写权限时的一步修复按钮
    private TextView detectText;
    private TextView countText;
    private LinearLayout logListLayout;
    private TextView appManagementHeader;
    private LinearLayout appManagementContent;
    private LinearLayout appManagementList;
    private boolean appManagementExpanded;
    private int appManagementCount;
    private TextView diagnosticText;
    private LinearLayout snapshotListLayout;
    // 界面折叠区（3.4 追加）：诊断 / 快照 / 清理清单，默认收起，
    // 展开状态存 Prefs，标题行带数量摘要 + ▸/▾ 指示
    private TextView diagnosticHeader;
    private LinearLayout diagnosticContent;
    private boolean diagnosticExpanded;
    private String diagnosticSummary = "最近会话 0 次";
    private TextView snapshotHeader;
    private LinearLayout snapshotContent;
    private boolean snapshotExpanded;
    private int snapshotCount;
    private TextView cleanupHeader;
    private LinearLayout cleanupContent;
    private boolean cleanupExpanded;
    private TextView cleanupStatusText;
    private TextView operationStageText;
    private ProgressBar operationProgressBar;
    private ScrollView cleanupLogScroll;
    private TextView cleanupLogText;
    private String lastDisplayedCleanupLog;
    // 执行日志折叠区（3.7）：默认收起，标题带最近一条摘要；
    // 一键打包分享按钮在折叠区外始终可见（同快照区做法）
    private TextView logHeader;
    private LinearLayout logContent;
    private boolean logExpanded;
    private String logSummary = "暂无";
    // 最近跳过记录折叠区（3.8）：默认收起，标题带累计次数
    private TextView recentHeader;
    private LinearLayout recentContent;
    private boolean recentExpanded;
    private EditText pairCodeInput;
    private Button pairButton;
    private Button connectButton;
    private Button scanButton;
    private Button cleanButton;
    private Button restoreButton;
    // 小工具（4.5）：状态栏时钟显示秒开关，程序化回滚时抑制回调
    private Switch clockSecondsSwitch;
    private boolean suppressClockSecondsCallback;
    private final java.util.Map<String, CheckBox> cleanupChecks =
            new java.util.LinkedHashMap<>();
    // 包名 → App 中文名缓存（记录/诊断/快照列表显示用，v3.3）
    private final Map<String, String> appLabelCache = new HashMap<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable operationPollRunnable = new Runnable() {
        @Override
        public void run() {
            refreshCleanupStatus();
            refreshStatus();
            uiHandler.postDelayed(this,OperationState.isBusy()?500:1800);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.ensureStrongModeForcedOnce(this);
        // 3.8 长列表存量展开状态一次性收起（快照满屏占地方），
        // 必须在读取各折叠区展开状态之前执行
        Prefs.ensureUiCollapsedOnce(this);
        final android.content.Context appCtx=getApplicationContext();
        KeepAlive.noteLaunch(appCtx);
        KeepAlive.observe(appCtx);
        ClockSeconds.registerObserver(appCtx);
        if (Prefs.isKeepAliveForeground(this)) KeepAlive.syncForegroundService(this);
        new Thread(() -> ClockSeconds.ensureRestored(appCtx,"打开主界面"),"jingjie-clock").start();


        // v5.0 界面重组：底部导航五页（首页/跳过/清理/透视/设置），
        // 原有控件按功能迁入各页，逻辑不变；root 随区段切换指向
        // 当前页容器，下方原有 root.addView 代码无需逐行改。
        pageLayouts = new LinearLayout[5];
        for (int i = 0; i < pageLayouts.length; i++) {
            pageLayouts[i] = new LinearLayout(this);
            pageLayouts[i].setOrientation(LinearLayout.VERTICAL);
            int pad = dp(18);
            pageLayouts[i].setPadding(pad, pad, pad, pad);
        }
        LinearLayout root = pageLayouts[0];

        // 4.0 标题行：LOGO 在软件名字前面，右侧上下排标题与口号。
        // 4.2 标题 LOGO 容器 40→44dp，白色主体放大铺满蓝底（见 logo_header.xml）。
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(10);
        header.setLayoutParams(headerLp);

        ImageView logo = new ImageView(this);
        int logoId = getResources().getIdentifier(
                "logo_header", "drawable", getPackageName());
        if (logoId != 0) logo.setImageResource(logoId);
        logo.setContentDescription("净界 LOGO");
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        logoLp.rightMargin = dp(12);
        logo.setLayoutParams(logoLp);
        header.addView(logo);

        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        headerText.setGravity(Gravity.CENTER_VERTICAL);
        headerText.addView(title("净界"));
        headerText.addView(subtitle("一方净界，广告勿入"));
        header.addView(headerText, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(header);
        root.addView(body("开屏广告在本机识别。日常跳过无需保持 Wi-Fi、无线调试或 Shizuku 连接。"));

        statusText = body("");
        root.addView(statusText);

        Button openAccessibility = primaryButton("打开无障碍设置");
        openAccessibility.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                        "请在无障碍设置里找到「净界」并开启");
            }
        });
        root.addView(openAccessibility);
        root.addView(small("请先在系统中开启净界无障碍，再到「设置」检查重启恢复。"));
        Button setup=button("重启恢复与权限检查");
        setup.setOnClickListener(v->selectTab(4));
        root.addView(setup);

        root.addView(section("状态总览"));
        homeStatusText = body("");
        homeStatusText.setBackground(glassBg(0xFFEFF6FF, 0xFFDBEAFE,
                0xFFBFDBFE, 10));
        homeStatusText.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(homeStatusText);
        root.addView(section("快捷入口"));
        String[][] shortcuts = {
                {"跳过设置与记录", "1"}, {"系统广告与存储清理", "2"},
                {"透视：实时底层监测", "3"}, {"保活向导与小工具", "4"}};
        for (final String[] shortcut : shortcuts) {
            Button jump = button(shortcut[0] + "  ›");
            jump.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(Integer.parseInt(shortcut[1]));
                }
            });
            root.addView(jump);
        }

        root = pageLayouts[1];
        root.addView(section("自动跳过"));

        Switch master = new Switch(this);
        styleSwitch(master);
        master.setText("启用自动跳过");
        master.setTextSize(16);
        master.setChecked(Prefs.isEnabled(this));
        master.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Prefs.get(MainActivity.this).edit()
                        .putBoolean(Prefs.KEY_ENABLED, checked).apply();
                if(!checked) KeepAlive.cancelRecovery(MainActivity.this);
            }
        });
        root.addView(master);

        Switch wechatAlipay = new Switch(this);
        styleSwitch(wechatAlipay);
        wechatAlipay.setText("微信 / 支付宝内也生效（默认关）");
        wechatAlipay.setTextSize(16);
        wechatAlipay.setChecked(Prefs.isWechatAlipayEnabled(this));
        wechatAlipay.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Prefs.get(MainActivity.this).edit()
                        .putBoolean(Prefs.KEY_WECHAT_ALIPAY, checked).apply();
            }
        });
        root.addView(wechatAlipay);

        Switch strongMode = new Switch(this);
        styleSwitch(strongMode);
        strongMode.setText("强力模式：认「广告」标签点跳过位置（酷狗这类）");
        strongMode.setTextSize(16);
        strongMode.setChecked(Prefs.isStrongModeEnabled(this));
        strongMode.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Prefs.get(MainActivity.this).edit()
                        .putBoolean(Prefs.KEY_STRONG_MODE, checked).apply();
                refreshDiagnostic();
            }
        });
        root.addView(strongMode);
        root.addView(small("有些 App 的跳过按钮是图片画的、读不到文字（如酷狗音乐、爱奇艺、"
                + "芒果TV、腾讯视频）。强力模式靠广告上的「广告」标签触发："
                + "开屏前 10 秒内看到标签才点右上角跳过位置，点位压着搜索/发布等"
                + "功能图标时不点；浏览中、进首页后一律不做坐标点击。"
                + "某个 App 若乱跳，可在下方「应用管理」单独关掉它。"
                + "1.8 首次运行会强制开一次，之后可手动关。"));

        Switch feedback = new Switch(this);
        styleSwitch(feedback);
        feedback.setText("跳过成功时提示（震动+小字）");
        feedback.setTextSize(16);
        feedback.setChecked(Prefs.isFeedbackEnabled(this));
        feedback.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Prefs.get(MainActivity.this).edit()
                        .putBoolean(Prefs.KEY_FEEDBACK, checked).apply();
            }
        });
        root.addView(feedback);
        root.addView(small("跳过成功时手机短震一下、弹小字「已拦截广告」，"
                + "当场就知道起作用了。默认开，不想要可以关。"));

        root.addView(section("快捷键"));
        Button info=button("关于本机");
        info.setOnClickListener(v->openSettings(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),"查看版本信息"));
        root.addView(info);
        Button dev=button("开发者选项");
        dev.setOnClickListener(v->openSettings(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),"请自行确认调试设置"));
        root.addView(dev);

        root = pageLayouts[1];
        root.addView(section("应用与记录"));
        // 应用管理（3.6）：最近检测过的 App 逐个开关，默认开；
        // 某 App 乱跳可一键关掉它，不影响其他 App。折叠呈现。
        appManagementExpanded = Prefs.isUiExpanded(
                this, Prefs.KEY_UI_APP_MANAGEMENT_EXPANDED);
        appManagementHeader = collapsibleHeader(18);
        appManagementHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                appManagementExpanded = !appManagementExpanded;
                Prefs.setUiExpanded(MainActivity.this,
                        Prefs.KEY_UI_APP_MANAGEMENT_EXPANDED,
                        appManagementExpanded);
                applyAppManagementExpanded();
            }
        });
        root.addView(appManagementHeader);
        appManagementContent = new LinearLayout(this);
        appManagementContent.setOrientation(LinearLayout.VERTICAL);
        appManagementContent.addView(small("最近检测过的 App，每个可单独开关是否启用跳过"
                + "（默认开）。发现某 App 乱跳就关掉它；最近记录里点一条"
                + "记录也能快捷关掉对应 App。"));
        appManagementList = new LinearLayout(this);
        appManagementList.setOrientation(LinearLayout.VERTICAL);
        appManagementContent.addView(appManagementList);
        root.addView(appManagementContent);
        applyAppManagementExpanded();

        diagnosticExpanded = Prefs.isUiExpanded(
                this, Prefs.KEY_UI_DIAGNOSTIC_EXPANDED);
        diagnosticHeader = collapsibleHeader(18);
        diagnosticHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                diagnosticExpanded = !diagnosticExpanded;
                Prefs.setUiExpanded(MainActivity.this,
                        Prefs.KEY_UI_DIAGNOSTIC_EXPANDED, diagnosticExpanded);
                applyDiagnosticExpanded();
            }
        });
        root.addView(diagnosticHeader);
        diagnosticContent = new LinearLayout(this);
        diagnosticContent.setOrientation(LinearLayout.VERTICAL);
        diagnosticText = body("");
        diagnosticText.setTextSize(13);
        diagnosticContent.addView(diagnosticText);
        diagnosticContent.addView(small("如果某个 App 还是跳不过，把这一区发回："
                + "不用截图，「清理」页的「一键打包分享日志」"
                + "已包含本诊断、执行日志和最近记录，打包发文件即可。"
                + "里面能看出服务有没有启动、强力模式开没开、广告标签/跳过候选有没有检出、实际点了几次。"));
        root.addView(diagnosticContent);
        applyDiagnosticExpanded();

        snapshotExpanded = Prefs.isUiExpanded(
                this, Prefs.KEY_UI_SNAPSHOT_EXPANDED);
        snapshotCount = Snapshot.list(this).size();
        snapshotHeader = collapsibleHeader(18);
        snapshotHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                snapshotExpanded = !snapshotExpanded;
                Prefs.setUiExpanded(MainActivity.this,
                        Prefs.KEY_UI_SNAPSHOT_EXPANDED, snapshotExpanded);
                applySnapshotExpanded();
            }
        });
        root.addView(snapshotHeader);
        // 一键打包分享不进折叠区，收起时也始终可见、找得到
        Switch snaps=new Switch(this);
        styleSwitch(snaps);
        snaps.setText("保存未跳过广告的诊断快照");
        snaps.setChecked(Prefs.saveSnapshots(this));
        snaps.setOnCheckedChangeListener((v,b)->Prefs.get(this).edit().putBoolean("snapshot_opt_in",b).apply());
        root.addView(snaps);
        root.addView(small("默认关闭。开启后只记录控件结构和少量跳过标记。旧版快照可能包含界面内容，分享前请先检查。"));
        Button shareAllSnapshots = primaryButton("一键打包分享全部快照");
        shareAllSnapshots.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareAllSnapshots();
            }
        });
        root.addView(shareAllSnapshots);
        snapshotContent = new LinearLayout(this);
        snapshotContent.setOrientation(LinearLayout.VERTICAL);
        snapshotContent.addView(small("每个应用最多保留 2 份快照，合计最多 40 份。"));
        snapshotListLayout = new LinearLayout(this);
        snapshotListLayout.setOrientation(LinearLayout.VERTICAL);
        snapshotContent.addView(snapshotListLayout);
        root.addView(snapshotContent);
        applySnapshotExpanded();

        root = pageLayouts[2];
        root.addView(section("系统广告清理（深度版）"));
        root.addView(small("借鉴开源项目「肉呆去广告」的路线：净界经无线调试配对"
                + "连接本机系统调试服务，拿到系统级权限后，一键关闭 ColorOS "
                + "系统广告开关（商店/搜索/负一屏/主题/视频/游戏/浏览器等）、"
                + "营销通知渠道，并挂起广告组件。所有改动先备份原值，"
                + "可一键还原。联网权限只连本机 127.0.0.1，不访问外网、不收集数据。"));
        cleanupStatusText = body("");
        root.addView(cleanupStatusText);

        operationStageText = body("");
        operationStageText.setTextSize(15);
        operationStageText.setTextColor(0xFF111827);
        root.addView(operationStageText);
        operationProgressBar = new ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        operationProgressBar.setMax(100);
        operationProgressBar.setProgress(0);
        operationProgressBar.setProgressTintList(
                ColorStateList.valueOf(COLOR_BLUE));
        operationProgressBar.setProgressBackgroundTintList(
                ColorStateList.valueOf(COLOR_BLUE_BG));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        progressLp.topMargin = dp(2);
        progressLp.bottomMargin = dp(8);
        operationProgressBar.setLayoutParams(progressLp);
        root.addView(operationProgressBar);

        root.addView(small("深度清理需要本机调试连接。先连 Wi-Fi，手动开启无线调试。已有配对记录请先点连接测试。首次配对时可分屏打开系统的「使用配对码配对设备」，在此输入六位码。配对与直写权限分别确认。"));
        Button openDeveloper = button("打开开发者选项设置");
        openDeveloper.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                        "首次配对请在系统中选择使用配对码配对设备");
            }
        });
        root.addView(openDeveloper);

        pairCodeInput = new EditText(this);
        pairCodeInput.setHint("本机无线调试的六位配对码");
        pairCodeInput.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pairCodeInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        pairCodeInput.setSaveEnabled(false);
        pairCodeInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        pairCodeInput.setBackgroundTintList(
                ColorStateList.valueOf(COLOR_BLUE));
        pairCodeInput.setTextSize(16);
        pairCodeInput.setMinHeight(dp(44));
        pairCodeInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.addView(pairCodeInput);

        pairButton=button("使用本机配对码");
        pairButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String code = pairCodeInput.getText().toString().trim();
                if (!code.matches("[0-9]{6}")) {
                    Toast.makeText(MainActivity.this,
                            "请先填 6 位配对码", Toast.LENGTH_SHORT).show();
                    return;
                }
                pairCodeInput.setText("");
                runCleanupTask("手动配对", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        return AdbManager.get(MainActivity.this)
                                .pairAndConnect(code, "手动配对");
                    }
                });
            }
        });
        root.addView(pairButton);

        connectButton = primaryButton("连接测试");
        connectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCleanupTask("连接测试", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        appendCleanupLog("开始连接测试…");
                        AdbManager manager = AdbManager.get(MainActivity.this);
                        boolean ok = manager.connectLocal(0, 80);
                        if (!ok) {
                            appendCleanupLog("连接未通：请确认已配对、无线调试开着。");
                            OperationState.updateStage(
                                    "连接测试失败：请确认已配对、无线调试开着");
                            return false;
                        }
                        OperationState.updateProgress(80, "正在验证 shell 身份…");
                        appendCleanupLog("正在验证 shell 身份…");
                        Shell.Result r = Shell.exec(MainActivity.this,
                                "id", 10_000);
                        boolean valid=r.ok() && r.output.contains("uid=2000");
                        String msg=valid ? (ClockSeconds.hasDirectWritePermission(MainActivity.this) ?
                                "连接已核实，已有直写权限" : "连接已核实，直写权限需在设置页单独授权") : "未核实本机 shell 身份";
                        appendCleanupLog(msg);
                        OperationState.updateProgress(100,msg);
                        return valid;
                    }
                });
            }
        });
        root.addView(connectButton);

        // 执行日志折叠框（3.7）：默认收起只显示标题行 + 最近一条摘要，
        // 点标题展开固定高度滚动查看；一键打包分享按钮不进折叠区，
        // 收起时也始终可见。日志不好截图时直接打包发文件，不用截屏。
        logExpanded = Prefs.isUiExpanded(this, Prefs.KEY_UI_LOG_EXPANDED);
        logHeader = collapsibleHeader(16);
        logHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                logExpanded = !logExpanded;
                Prefs.setUiExpanded(MainActivity.this,
                        Prefs.KEY_UI_LOG_EXPANDED, logExpanded);
                applyLogExpanded();
                if (logExpanded) scrollLogToBottom();
            }
        });
        root.addView(logHeader);
        Button shareLogs = primaryButton("一键打包分享日志（执行日志+最近记录+诊断）");
        shareLogs.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareLogs();
            }
        });
        root.addView(shareLogs);
        logContent = new LinearLayout(this);
        logContent.setOrientation(LinearLayout.VERTICAL);
        logContent.addView(small("配对 / 连接 / 扫描 / 清理 / 还原的每一步都在这里。"
                + "日志长、不好截图时，点上方按钮一键打包分享，"
                + "里面含执行日志、最近记录、诊断三份文本。"));
        cleanupLogText = body("");
        cleanupLogText.setTextSize(12);
        cleanupLogText.setTypeface(Typeface.MONOSPACE);
        // 不设可选文本：嵌套滚动里长按选字会和滚动手势打架，
        // 录屏滚动时还出现文字重叠；要发日志用一键打包分享代替复制
        cleanupLogText.setPadding(dp(10), dp(7), dp(10), dp(7));
        cleanupLogScroll = new LogScrollView(this);
        cleanupLogScroll.setBackgroundColor(0xFFF3F4F6);
        cleanupLogScroll.setFillViewport(true);
        cleanupLogScroll.addView(cleanupLogText);
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(220));
        logLp.topMargin = dp(2);
        logLp.bottomMargin = dp(8);
        cleanupLogScroll.setLayoutParams(logLp);
        logContent.addView(cleanupLogScroll);
        root.addView(logContent);
        applyLogExpanded();

        // 清理清单折叠框：默认收起只显示标题行 + 已勾数量，
        // 勾选框只是隐藏不销毁，勾选状态保留；扫描/一键清理/还原
        // 三个按钮在折叠区外，始终可见
        cleanupExpanded = Prefs.isUiExpanded(
                this, Prefs.KEY_UI_CLEANUP_EXPANDED);
        cleanupHeader = collapsibleHeader(16);
        cleanupHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cleanupExpanded = !cleanupExpanded;
                Prefs.setUiExpanded(MainActivity.this,
                        Prefs.KEY_UI_CLEANUP_EXPANDED, cleanupExpanded);
                applyCleanupExpanded();
            }
        });
        root.addView(cleanupHeader);
        cleanupContent = new LinearLayout(this);
        cleanupContent.setOrientation(LinearLayout.VERTICAL);
        cleanupContent.addView(small("勾选要执行的项，默认只勾保守项。"));
        for (final Cleanup.Item item : Cleanup.ITEMS) {
            CheckBox check = new CheckBox(this);
            styleCheckBox(check);
            check.setText(item.title);
            check.setTextSize(15);
            check.setMinHeight(dp(40));
            check.setPadding(dp(2), dp(3), dp(2), dp(3));
            check.setChecked(Prefs.isCleanupItemChecked(
                    this, item.id, item.defaultChecked));
            check.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton b, boolean checked) {
                    Prefs.setCleanupItemChecked(MainActivity.this, item.id, checked);
                    updateCleanupHeader();
                }
            });
            cleanupChecks.put(item.id, check);
            cleanupContent.addView(check);
            TextView desc = small(item.desc);
            desc.setPadding(dp(32), 0, 0, dp(3));
            cleanupContent.addView(desc);
        }
        root.addView(cleanupContent);
        applyCleanupExpanded();

        scanButton = button("扫描营销通知渠道（只看不动）");
        scanButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCleanupTask("扫描", new TaskBody() {
                    @Override
                    public boolean run() {
                        return Cleanup.scanChannels(
                                MainActivity.this, cleanupLogger()) >= 0;
                    }
                });
            }
        });
        root.addView(scanButton);

        cleanButton = primaryButton("一键清理选中项");
        cleanButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final Set<String> checked = new HashSet<>();
                for (java.util.Map.Entry<String, CheckBox> e
                        : cleanupChecks.entrySet()) {
                    if (e.getValue().isChecked()) checked.add(e.getKey());
                }
                if (checked.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "请先勾选至少一项", Toast.LENGTH_SHORT).show();
                    return;
                }
                runCleanupTask("清理", new TaskBody() {
                    @Override
                    public boolean run() {
                        return Cleanup.runClean(
                                MainActivity.this, checked, cleanupLogger());
                    }
                });
            }
        });
        root.addView(cleanButton);

        restoreButton = button("还原改动（按备份写回）");
        restoreButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCleanupTask("还原", new TaskBody() {
                    @Override
                    public boolean run() {
                        return Cleanup.runRestore(
                                MainActivity.this, cleanupLogger());
                    }
                });
            }
        });
        root.addView(restoreButton);

        // 小工具（4.5，4.6 改保活）：状态栏时钟显示秒。已单独授权
        // WRITE_SECURE_SETTINGS 时直写 clock_seconds，秒开秒关、
        // 重启自动恢复，不依赖配对；没权限才走配对 shell 通道
        // （须另行确认直写权限）。见 ClockSeconds。
        root = pageLayouts[4];
        root.addView(section("小工具"));
        clockSecondsSwitch = new Switch(this);
        styleSwitch(clockSecondsSwitch);
        clockSecondsSwitch.setText("状态栏时钟显示秒");
        clockSecondsSwitch.setTextSize(16);
        // 初始状态：期望状态开或系统当前值为 1 都显示开（系统值
        // 被重启重置时 onCreate 已尝试直写恢复，期望状态才是准绳）
        clockSecondsSwitch.setChecked(Prefs.isClockSecondsEnabled(this)
                || currentClockSecondsSetting());
        clockSecondsSwitch.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b,
                                                 boolean checked) {
                        if (suppressClockSecondsCallback) return;
                        onClockSecondsToggled(checked);
                    }
                });
        root.addView(clockSecondsSwitch);
        root.addView(small("显示秒数取决于系统支持。重启恢复需要直写权限。"));
        root.addView(section("ColorOS 保活向导"));
        root.addView(body("首次设置请先在系统中开启净界无障碍，确认下方显示已绑定，再开启重启恢复。如已有直写权限，不必重新配对。"));
        keepAliveStatusText = body("");
        root.addView(keepAliveStatusText);
        Button checks=button("查看最近一次开机记录");
        checks.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("最近一次开机记录")
                .setMessage(KeepAlive.history(this)+"\n\n当前状态\n"+KeepAlive.state(this).detail()
                +"\n\n首次解锁后立即检查，约 30 秒、90 秒复查。系统可能延迟执行。")
                .setPositiveButton("知道了",null).show());
        root.addView(checks);
        directGrantButton=primaryButton("授权并核验 WRITE_SECURE_SETTINGS");
        directGrantButton.setOnClickListener(v->new AlertDialog.Builder(this)
                .setTitle("允许净界写入系统安全设置？")
                .setMessage("这是高权限。只有你确认后，净界才通过已配对的本机 ADB 请求该权限，用于开机恢复已授权的净界服务和可选的时钟秒数。取消后仍可正常使用普通跳过。")
                .setNegativeButton("取消",null).setPositiveButton("确认授权",(d,w)->grantFromSettings()).show());
        root.addView(directGrantButton);
        root.addView(body("① 在系统无障碍中开启净界。如果你的系统提供保护服务、允许保持开启或无障碍白名单，可将净界加入。"));
        Button a11ySettings = button("打开无障碍设置");
        a11ySettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                        "请找到「净界」并开启");
            }
        });
        root.addView(a11ySettings);

        Switch autoRestore = new Switch(this);
        styleSwitch(autoRestore);
        autoRestore.setText("重启后恢复已授权的净界无障碍");
        autoRestore.setTextSize(16);
        autoRestore.setChecked(Prefs.isAutoRestoreAccessibility(this));
        autoRestore.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b,
                                                 boolean checked) {
                        if(checked && !isServiceEnabled()){
                            b.setChecked(false);
                            toast("请先在系统中开启净界无障碍，等首页显示已绑定。");
                            return;
                        }
                        Prefs.setAutoRestoreAccessibility(MainActivity.this,checked);
                        if(!checked) KeepAlive.cancelRecovery(MainActivity.this);
                        else if(!ClockSeconds.hasDirectWritePermission(MainActivity.this)) toast("请点上方的授权按钮核验权限。");
                        refreshStatus();
                    }
                });
        root.addView(autoRestore);
        root.addView(small("仅在开机后短时间内恢复净界。若需打开系统无障碍总开关，名单内其他服务也可能恢复。检测到关闭会暂停恢复。要停用净界，请先关闭本开关。"));
        root.addView(body("② 在设置中搜索「自启动」，允许净界自启动，并在应用详情的耗电管理中允许后台运行。被强行停止或禁止自启动时可能收不到开机广播。"));
        Button appDetails = button("打开应用详情（自启动 / 电池 / 受限制的设置）");
        appDetails.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                openSettings(intent, "请设置自启动、电池，并允许受限制的设置");
            }
        });
        root.addView(appDetails);
        CheckBox autostartDone = new CheckBox(this);
        styleCheckBox(autostartDone);
        autostartDone.setText("已打开自启动和完全后台（手动确认）");
        autostartDone.setTextSize(15);
        autostartDone.setChecked(Prefs.isWizardDone(
                this, Prefs.KEY_WIZARD_AUTOSTART_DONE));
        autostartDone.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b,
                                                 boolean checked) {
                        Prefs.setWizardDone(MainActivity.this,
                                Prefs.KEY_WIZARD_AUTOSTART_DONE, checked);
                    }
                });
        root.addView(autostartDone);

        root.addView(body("③ 电池不限制：点下方按钮，系统弹窗里允许净界"
                + "忽略电池优化（或在应用详情耗电管理里设为不限制）。"));
        Button battery = button("申请电池优化豁免（系统弹窗）");
        battery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent intent = new Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(intent);
                } catch (Exception e) {
                    openSettings(new Intent(
                            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                            "请把「净界」设为不优化 / 不限制");
                }
            }
        });
        root.addView(battery);

        root.addView(body("④ 最近任务锁定：打开最近任务，点「净界」卡片"
                + "顶部菜单 →「锁定」，防一键清理误杀。"));
        CheckBox recentsDone = new CheckBox(this);
        styleCheckBox(recentsDone);
        recentsDone.setText("已在最近任务锁定净界（手动确认）");
        recentsDone.setTextSize(15);
        recentsDone.setChecked(Prefs.isWizardDone(
                this, Prefs.KEY_WIZARD_RECENTS_DONE));
        recentsDone.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b,
                                                 boolean checked) {
                        Prefs.setWizardDone(MainActivity.this,
                                Prefs.KEY_WIZARD_RECENTS_DONE, checked);
                    }
                });
        root.addView(recentsDone);

        root.addView(body("⑤ 前台保活服务（可选）：常驻一条低调通知，"
                + "进程优先级更高、更不易被杀；代价是通知栏多一条。"
                + "配齐①-④后仍被杀再开。"));
        Switch foreground = new Switch(this);
        foregroundSwitch=foreground;
        styleSwitch(foreground);
        foreground.setText("前台保活服务（常驻通知，默认关）");
        foreground.setTextSize(16);
        foreground.setChecked(Prefs.isKeepAliveForeground(this));
        foreground.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b,
                                                 boolean checked) {
                        Prefs.setKeepAliveForeground(
                                MainActivity.this, checked);
                        if (checked && android.os.Build.VERSION.SDK_INT >= 33
                                && checkSelfPermission(
                                "android.permission.POST_NOTIFICATIONS")
                                != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[]{
                                    "android.permission.POST_NOTIFICATIONS"},
                                    4701);
                        }
                        KeepAlive.syncForegroundService(MainActivity.this);
                    }
                });
        root.addView(foreground);
        root.addView(small("⑥ 已授权后可以关闭无线调试。非 Root 方式启动的 Shizuku 重启后通常需要重新启动，这不代表配对已失效。净界仅检查其状态。"));
        Button shizuku=button("查看 Shizuku 管理器");
        shizuku.setOnClickListener(v->{
            Intent i=getPackageManager().getLaunchIntentForPackage(Transport.MANAGER);
            if(i==null) toast("没有找到 Shizuku。日常跳过无需安装。");
            else openSettings(i,"查看 Shizuku 运行状态");
        });
        root.addView(shizuku);
        Button wifiButton=button("查看 Wi-Fi 连接");
        wifiButton.setOnClickListener(v->openSettings(new Intent(Settings.ACTION_WIFI_SETTINGS),"检查本机 Wi-Fi 连接"));
        root.addView(wifiButton);

        root = pageLayouts[1];
        // 最近跳过记录折叠框（3.8）：默认收起只显示标题行 + 累计
        // 次数，点标题展开才看最近检测/累计/逐条记录，不占地方
        recentExpanded = Prefs.isUiExpanded(
                this, Prefs.KEY_UI_RECENT_EXPANDED);
        recentHeader = collapsibleHeader(18);
        recentHeader.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                recentExpanded = !recentExpanded;
                Prefs.setUiExpanded(MainActivity.this,
                        Prefs.KEY_UI_RECENT_EXPANDED, recentExpanded);
                applyRecentExpanded();
            }
        });
        root.addView(recentHeader);
        recentContent = new LinearLayout(this);
        recentContent.setOrientation(LinearLayout.VERTICAL);
        detectText = body("");
        recentContent.addView(detectText);
        countText = body("");
        recentContent.addView(countText);
        logListLayout = new LinearLayout(this);
        logListLayout.setOrientation(LinearLayout.VERTICAL);
        recentContent.addView(logListLayout);
        recentContent.addView(body("点任意一条记录可快捷关掉/重新打开该 App 的跳过。"
                + "哪个 App 没跳掉，把这里的包名（或没出现的 App 名字）告诉我，我来调整规则。"
                + "本记录已包含在「清理」页「一键打包分享日志」的日志包里，不用截图。"));
        root.addView(recentContent);
        applyRecentExpanded();

        buildStorageSection(pageLayouts[2]);
        buildRepairSection(pageLayouts[2]);
        buildImeGuardSection(pageLayouts[2]);
        buildSystemPurifySection(pageLayouts[2]);
        buildInsightSection(pageLayouts[3]);
        LinearLayout aboutRoot = pageLayouts[4];
        aboutRoot.addView(section("关于"));
        aboutRoot.addView(body("净界 " + appVersionName()
                + " · 一方净界，广告勿入\n"
                + "开屏广告跳过、系统广告清理、存储管理和实时透视。日志保存在本机。"));
        Button update=button("查看 GitHub 发布版本");
        update.setOnClickListener(v->openSettings(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/cqjhwei/JingJie/releases/latest")),"请在浏览器中查看更新"));
        aboutRoot.addView(update);

        // v5.0 类目折叠：能收的收起来，用时再展开。首页状态总览
        // 与透视实时数据保持展开，其余类目默认收起、状态持久化。
        transformCategories(0, new String[]{"状态总览"});
        transformCategories(1, new String[]{});
        transformCategories(2, new String[]{});
        transformCategories(3, new String[]{"透视：实时底层监测"});
        transformCategories(4,new String[]{"ColorOS 保活向导"});

        // 外壳：页容器 + 底部导航
        // 5.1 切页残影修复：五页 ScrollView 叠在同一 FrameLayout，
        // 旧版创建时全部可见、切页按序改可见性，叠加帧会露两页文字。
        // 现在创建时只留上次页签可见，其余 GONE；关掉渐隐边缘与
        // 滚动条渐隐，避免边缘/滚动条残影。
        int initialTab = Prefs.getLastTab(this);
        if (initialTab < 0 || initialTab >= pageLayouts.length) {
            initialTab = 0;
        }
        FrameLayout pageHost = new FrameLayout(this);
        pageScrolls = new ScrollView[pageLayouts.length];
        for (int i = 0; i < pageLayouts.length; i++) {
            ScrollView pageScroll = new ScrollView(this);
            pageScroll.setVerticalFadingEdgeEnabled(false);
            pageScroll.setScrollbarFadingEnabled(false);
            pageScroll.setVisibility(i == initialTab
                    ? View.VISIBLE : View.GONE);
            pageScroll.addView(pageLayouts[i]);
            pageScrolls[i] = pageScroll;
            pageHost.addView(pageScroll, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        // 5.2 锤子风导航：纯白底 + 顶部一条细分隔线，
        // 去掉玻璃渐变与大胶囊，克制精致、留白轻盈。
        GradientDrawable navBg = new GradientDrawable();
        navBg.setColor(0xFFFFFFFF);
        GradientDrawable navLine = new GradientDrawable();
        navLine.setColor(0xFFE6E8EB);
        LayerDrawable navLayers = new LayerDrawable(
                new Drawable[]{navBg, navLine});
        navLayers.setLayerGravity(1, Gravity.TOP);
        navLayers.setLayerHeight(1, Math.max(1, dp(1) / 2));
        navBar.setBackground(navLayers);
        navBar.setElevation(dp(6));
        navBar.setPadding(dp(10), dp(7), dp(10), dp(5));
        // 5.1 图标统一自绘线框；5.2 缩小瘦身（见 NavIconView）。
        String[] tabs = {"首页", "跳过", "清理", "透视", "设置"};
        navItems = new LinearLayout[tabs.length];
        navIcons = new NavIconView[tabs.length];
        navLabels = new TextView[tabs.length];
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, dp(4), 0, dp(4));
            item.setContentDescription(tabs[i]);
            NavIconView icon = new NavIconView(this, i);
            TextView label = new TextView(this);
            label.setText(tabs[i]);
            label.setGravity(Gravity.CENTER);
            label.setTextSize(11);
            label.setIncludeFontPadding(false);
            LinearLayout.LayoutParams labelLp =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = dp(2);
            item.addView(icon, new LinearLayout.LayoutParams(
                    dp(22), dp(22)));
            item.addView(label, labelLp);
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(index);
                }
            });
            navItems[i] = item;
            navIcons[i] = icon;
            navLabels[i] = label;
            LinearLayout.LayoutParams itemLp =
                    new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f);
            itemLp.leftMargin = dp(2);
            itemLp.rightMargin = dp(2);
            navBar.addView(item, itemLp);
        }
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.addView(pageHost, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        shell.addView(navBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        setContentView(shell);
        selectTab(initialTab);
    }

    /**
     * v5.0 类目折叠卡片：按 section 标题把一页切成类目组，
     * 除 keepExpanded 里的类目外，全部做成默认收起的折叠卡片
     * （蓝字标题行 + 状态摘要 + ▸/▾），展开状态持久化。
     * 类目内原有折叠区（应用管理/诊断/快照/日志/清单/记录）
     * 保留为二级折叠。
     */
    private void transformCategories(final int pageIndex,
                                     String[] keepExpanded) {
        LinearLayout page = pageLayouts[pageIndex];
        java.util.List<View> children = new java.util.ArrayList<>();
        for (int i = 0; i < page.getChildCount(); i++) {
            children.add(page.getChildAt(i));
        }
        page.removeAllViews();
        java.util.Set<String> keep = new java.util.HashSet<>(
                java.util.Arrays.asList(keepExpanded));
        String currentTitle = null;
        java.util.List<View> group = new java.util.ArrayList<>();
        for (int i = 0; i <= children.size(); i++) {
            View child = i < children.size() ? children.get(i) : null;
            boolean isSection = child != null
                    && "jingjie-section".equals(child.getTag());
            if (child == null || isSection) {
                if (currentTitle == null) {
                    for (View v : group) page.addView(v);
                } else if (keep.contains(currentTitle)) {
                    page.addView(section(currentTitle));
                    for (View v : group) page.addView(v);
                } else {
                    addCategoryCard(page, pageIndex, currentTitle, group);
                }
                group = new java.util.ArrayList<>();
                currentTitle = isSection
                        ? ((TextView) child).getText().toString() : null;
            } else {
                group.add(child);
            }
        }
    }

    private String categorySummary(String title, int itemCount) {
        if ("自动跳过".equals(title)) {
            return Prefs.isEnabled(this) ? "已启用" : "已停用";
        }
        if ("小工具".equals(title)) {
            return "状态栏秒" + (Prefs.isClockSecondsEnabled(this)
                    ? "开" : "关");
        }
        if ("系统广告清理（深度版）".equals(title)) {
            return Prefs.isAdbPaired(this) ? "有配对记录" : "暂无配对记录";
        }
        if ("修复被挂起的应用".equals(title)) {
            return "乐划锁屏等";
        }
        if ("输入法守护·隐私底层".equals(title)) {
            return "搜狗组件/权限/体检";
        }
        if ("系统净化·底层纯净".equals(title)) {
            return "体检/净化/后台治理";
        }
        if ("保活向导（配一次，重启不重配）".equals(title)
                || title.startsWith("ColorOS 保活向导")) {
            return isServiceEnabled() ? "无障碍已开" : "无障碍未开";
        }
        if ("关于".equals(title)) return "版本 " + appVersionName();
        if ("应用与记录".equals(title)) {
            return "累计跳过 " + Prefs.getSkipCount(this) + " 次";
        }
        if ("快捷键".equals(title)) {
            return isDeveloperOptionsEnabled()
                    ? "版本号 / 开发者选项已开"
                    : "版本号 / 开发者选项未开";
        }
        return itemCount + " 项";
    }

    private void addCategoryCard(LinearLayout page, final int pageIndex,
                                 final String title,
                                 java.util.List<View> group) {
        final String key = "ui_cat_" + pageIndex + "_"
                + Math.abs(title.hashCode());
        final boolean[] expanded = {Prefs.isUiExpanded(this, key)};
        final TextView header = collapsibleHeader(16);
        final LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackground(glassBg(0xFFFFFFFF, 0xFFF8FAFC,
                0xFFE2E8F0, 10));
        content.setPadding(dp(10), dp(4), dp(10), dp(8));
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        contentLp.bottomMargin = dp(8);
        content.setLayoutParams(contentLp);
        for (View v : group) content.addView(v);
        final String summary = categorySummary(title, group.size());
        Runnable apply = new Runnable() {
            @Override
            public void run() {
                header.setText(title + "（" + summary + "）"
                        + (expanded[0] ? " ▾" : " ▸"));
                header.setContentDescription(title
                        + (expanded[0] ? "已展开，点按收起"
                        : "已收起，点按展开"));
                content.setVisibility(expanded[0]
                        ? View.VISIBLE : View.GONE);
            }
        };
        header.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                expanded[0] = !expanded[0];
                Prefs.setUiExpanded(MainActivity.this, key, expanded[0]);
                // apply 在下方手动调用（Runnable 捕获 expanded 数组）
                header.setText(title + "（" + summary + "）"
                        + (expanded[0] ? " ▾" : " ▸"));
                content.setVisibility(expanded[0]
                        ? View.VISIBLE : View.GONE);
            }
        });
        apply.run();
        page.addView(header);
        page.addView(content);
    }

    /**
     * v5.1 底部导航图标：五个图标同一套自绘线性风格——
     * 24dp 画布、统一线宽、圆角端点/拐点、只描边不填充，
     * 视觉重量一致。旧版用 ⌂⏩✦◉⚙ 五个 Unicode 字符，
     * 字体渲染粗细大小不一（跳过还是橙色实心），参差不齐。
     * 首页房子 / 跳过双三角快进+竖线 / 清理四角闪光 /
     * 透视眼睛 / 设置齿轮（圆+八齿）。
     */
    private class NavIconView extends View {
        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color = 0xFF8E8E93;

        NavIconView(android.content.Context context, int kind) {
            super(context);
            this.kind = kind;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setIconColor(int color) {
            if (this.color != color) {
                this.color = color;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            float unit = Math.min(getWidth(), getHeight()) / 24f;
            // 6.0 Muse 镂空风：约 2dp 圆润粗描边（24 单位画布、22dp 视图）
            paint.setStrokeWidth(2.18f);
            paint.setColor(color);
            Path p = new Path();
            // 6.0 Muse 导航镂空风：圆润粗描边、圆角拐点、
            // 简洁几何、镂空不填充，五者视觉重量统一。
            switch (kind) {
                case 0: // 首页：圆润房子 + 拱门
                    p.moveTo(4.8f, 11.2f);
                    p.quadTo(12f, 4.2f, 19.2f, 11.2f);
                    p.moveTo(6.8f, 9.8f);
                    p.lineTo(6.8f, 17.6f);
                    p.quadTo(6.8f, 19.4f, 8.6f, 19.4f);
                    p.lineTo(15.4f, 19.4f);
                    p.quadTo(17.2f, 19.4f, 17.2f, 17.6f);
                    p.lineTo(17.2f, 9.8f);
                    p.moveTo(10.2f, 19.4f);
                    p.lineTo(10.2f, 15.8f);
                    p.quadTo(10.2f, 14f, 12f, 14f);
                    p.quadTo(13.8f, 14f, 13.8f, 15.8f);
                    p.lineTo(13.8f, 19.4f);
                    break;
                case 1: // 跳过：圆角双三角快进
                    p.moveTo(6.2f, 6.4f);
                    p.quadTo(5f, 6.4f, 5f, 8f);
                    p.lineTo(5f, 16f);
                    p.quadTo(5f, 17.6f, 6.2f, 17.6f);
                    p.lineTo(10.8f, 13.4f);
                    p.quadTo(11.8f, 12f, 10.8f, 10.6f);
                    p.close();
                    p.moveTo(13.2f, 6.4f);
                    p.quadTo(12f, 6.4f, 12f, 8f);
                    p.lineTo(12f, 16f);
                    p.quadTo(12f, 17.6f, 13.2f, 17.6f);
                    p.lineTo(17.8f, 13.4f);
                    p.quadTo(18.8f, 12f, 17.8f, 10.6f);
                    p.close();
                    break;
                case 2: // 清理：圆润四角闪光
                    p.moveTo(12f, 4.6f);
                    p.quadTo(13.4f, 9.8f, 19.4f, 12f);
                    p.quadTo(13.4f, 14.2f, 12f, 19.4f);
                    p.quadTo(10.6f, 14.2f, 4.6f, 12f);
                    p.quadTo(10.6f, 9.8f, 12f, 4.6f);
                    p.close();
                    break;
                case 3: // 透视：圆润眼睛 + 瞳孔
                    p.moveTo(3.8f, 12f);
                    p.quadTo(12f, 5.2f, 20.2f, 12f);
                    p.quadTo(12f, 18.8f, 3.8f, 12f);
                    p.close();
                    break;
                default: // 设置：圆润齿轮六齿
                    for (int i = 0; i < 6; i++) {
                        double angle = Math.PI / 3 * i
                                + Math.PI / 6;
                        float x1 = 12f + (float) (6.4f
                                * Math.cos(angle));
                        float y1 = 12f + (float) (6.4f
                                * Math.sin(angle));
                        float x2 = 12f + (float) (8.2f
                                * Math.cos(angle));
                        float y2 = 12f + (float) (8.2f
                                * Math.sin(angle));
                        p.moveTo(x1, y1);
                        p.lineTo(x2, y2);
                    }
                    break;
            }
            canvas.save();
            canvas.scale(unit, unit);
            canvas.drawPath(p, paint);
            if (kind == 3) {
                canvas.drawCircle(12f, 12f, 2.9f, paint);
            } else if (kind == 4) {
                canvas.drawCircle(12f, 12f, 6.4f, paint);
                canvas.drawCircle(12f, 12f, 2.3f, paint);
            }
            canvas.restore();
        }
    }

    /**
     * v5.1 切换页签：五页同一套选中态——选中图标+文字橙色、
     * 浅橙胶囊底，未选中灰蓝透明底（同尺寸不跳动）；
     * 新选中图标轻微缩放动效。切页先隐藏全部旧页再显示目标页，
     * 同一帧内完成，杜绝两页文字叠加残影。透视页才跑 1 秒刷新。
     */
    private void selectTab(int index) {
        boolean changed = index != currentTab;
        currentTab = index;
        Prefs.setLastTab(this, index);
        if (pageScrolls != null) {
            for (int i = 0; i < pageScrolls.length; i++) {
                if (i != index) {
                    pageScrolls[i].setVisibility(View.GONE);
                }
            }
            pageScrolls[index].setVisibility(View.VISIBLE);
            pageScrolls[index].invalidate();
        }
        if (navItems != null) {
            for (int i = 0; i < navItems.length; i++) {
                boolean active = i == index;
                // 5.3 选中态恢复 5.1 橙色液态玻璃：半透明橙渐变
                // 胶囊底 + 高光描边，橙色图标+加粗文字；
                // 图标保留 5.2 瘦身小尺寸。未选中灰蓝透明底。
                navIcons[i].setIconColor(active
                        ? COLOR_ORANGE : 0xFF8E8E93);
                navLabels[i].setTextColor(active
                        ? COLOR_ORANGE : 0xFF8E8E93);
                navLabels[i].setTypeface(active
                        ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                navItems[i].setBackground(active
                        ? glassBg(0xE6FFEDD5, 0xD9FED7AA,
                                0xFFFFC59A, 16)
                        : null);
                navItems[i].setSelected(active);
                if (active && changed) {
                    // 5.1 动效：轻微缩放 0.88→1
                    navIcons[i].animate().cancel();
                    navIcons[i].setScaleX(0.88f);
                    navIcons[i].setScaleY(0.88f);
                    navIcons[i].animate().scaleX(1f).scaleY(1f)
                            .setDuration(160).start();
                    navLabels[i].animate().cancel();
                    navLabels[i].setAlpha(0.35f);
                    navLabels[i].animate().alpha(1f)
                            .setDuration(160).start();
                }
            }
        }
        uiHandler.removeCallbacks(insightRunnable);
        if (index == 3) {
            uiHandler.post(insightRunnable);
        }
    }

    /** v5.0 透视页：实时基础数据 + 配对 shell 增强数据。 */
    private void buildInsightSection(LinearLayout root) {
        root.addView(section("透视：实时底层监测"));
        root.addView(small("每秒刷新，离开本页自动停刷省电。"
                + "读不到的数据如实标注，不编造。"));
        insightText = body("采样中…");
        insightText.setTextSize(14);
        root.addView(insightText);
        root.addView(section("传感器"));
        final TextView sensors = body(Insight.sensorReport(this));
        sensors.setTextSize(13);
        root.addView(sensors);
        root.addView(section("底层增强（需配对）"));
        insightShellText = body(Prefs.isAdbPaired(this)
                ? "点下方按钮读取进程占用、温度、唤醒锁等底层数据。"
                : "尚未配对：先到「清理」页完成无线调试配对，"
                + "连接后解锁进程占用排行、温度、唤醒锁偷电排行。");
        insightShellText.setTextSize(13);
        root.addView(insightShellText);
        Button shellButton = primaryButton("读取底层数据（进程 / 温度 / 唤醒锁）");
        shellButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Prefs.isAdbPaired(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "先到「清理」页完成配对", Toast.LENGTH_LONG).show();
                    selectTab(2);
                    return;
                }
                insightShellText.setText("正在经配对通道读取…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final String report = Insight.shellReport(
                                    MainActivity.this);
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    insightShellText.setText(report);
                                }
                            });
                        } catch (final Exception e) {
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    insightShellText.setText("读取失败："
                                            + e.getMessage()
                                            + "。请确认无线调试开着、"
                                            + "已连接（「清理」页连接测试）。");
                                }
                            });
                        }
                    }
                }, "jingjie-insight-shell").start();
            }
        });
        root.addView(shellButton);
    }

    /** v5.0 存储清理区（清理页下半部）。 */
    private void buildStorageSection(LinearLayout root) {
        root.addView(section("存储清理"));
        root.addView(small("扫描残留安装包、大文件、空文件夹、缩略图缓存；"
                + "微信/QQ 只展示占用不自动删；照片/视频/文档目录"
                + "默认排除。文件类必须勾选确认才删。"));
        storageSummaryText = body("尚未扫描。");
        root.addView(storageSummaryText);
        Button scanStorage = primaryButton("扫描垃圾");
        scanStorage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!StorageClean.hasAllFilesAccess()) {
                    Toast.makeText(MainActivity.this,
                            "先授予「所有文件访问」权限，回来再扫描",
                            Toast.LENGTH_LONG).show();
                    try {
                        Intent intent = new Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(intent);
                    } catch (Exception e) {
                        openSettings(new Intent(
                                Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                                "请允许「净界」管理所有文件");
                    }
                    return;
                }
                storageSummaryText.setText("正在扫描…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final StorageClean.ScanResult result =
                                StorageClean.scan(MainActivity.this);
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                showStorageResult(result);
                            }
                        });
                    }
                }, "jingjie-storage-scan").start();
            }
        });
        root.addView(scanStorage);
        storageListLayout = new LinearLayout(this);
        storageListLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(storageListLayout);
        Button deleteStorage = button("删除勾选项");
        deleteStorage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final java.util.List<StorageClean.Item> selected =
                        new java.util.ArrayList<>();
                long total = 0;
                for (int i = 0; i < storageChecks.size()
                        && i < storageItems.size(); i++) {
                    if (storageChecks.get(i).isChecked()) {
                        selected.add(storageItems.get(i));
                        total += storageItems.get(i).size;
                    }
                }
                if (selected.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "请先勾选要删除的项", Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("确认删除")
                        .setMessage("将删除勾选的 " + selected.size()
                                + " 项，约 " + Insight.fmtBytes(total)
                                + "。删除后不可恢复，确定吗？")
                        .setPositiveButton("删除",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        new Thread(new Runnable() {
                                            @Override
                                            public void run() {
                                                final long[] r =
                                                        StorageClean.deleteItems(
                                                                MainActivity.this,
                                                                selected);
                                                uiHandler.post(new Runnable() {
                                                    @Override
                                                    public void run() {
                                                        Toast.makeText(
                                                                MainActivity.this,
                                                                "已删除 " + r[0]
                                                                        + " 项，释放 "
                                                                        + Insight.fmtBytes(r[1]),
                                                                Toast.LENGTH_LONG).show();
                                                        storageSummaryText.setText(
                                                                "删除完成："
                                                                        + r[0] + " 项，释放 "
                                                                        + Insight.fmtBytes(r[1])
                                                                        + "。可重新扫描确认。");
                                                        storageListLayout.removeAllViews();
                                                        storageItems.clear();
                                                        storageChecks.clear();
                                                    }
                                                });
                                            }
                                        }, "jingjie-storage-delete").start();
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(deleteStorage);
        Button trimCaches = button("一键清全部应用缓存（需配对）");
        trimCaches.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Prefs.isAdbPaired(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "先完成上方无线调试配对", Toast.LENGTH_LONG).show();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("清理全部应用缓存")
                        .setMessage("经配对通道执行系统缓存清理，"
                                + "只清缓存不动应用数据。确定吗？")
                        .setPositiveButton("清理",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        runCleanupTask("清应用缓存",
                                                new TaskBody() {
                                                    @Override
                                                    public boolean run()
                                                            throws Exception {
                                                        appendCleanupLog(
                                                                "开始清理全部应用缓存…");
                                                        Shell.Result r = Shell.exec(
                                                                MainActivity.this,
                                                                "pm trim-caches 999999999999",
                                                                60000);
                                                        appendCleanupLog(r.ok()
                                                                ? "应用缓存清理完成。"
                                                                : "应用缓存清理未成功："
                                                                + r.lastLine());
                                                        OperationState.updateProgress(
                                                                100, r.ok()
                                                                        ? "应用缓存清理完成"
                                                                        : "应用缓存清理未成功");
                                                        return r.ok();
                                                    }
                                                });
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(trimCaches);
        root.addView(section("应用占用排行"));
        appRankingText = body("点下方按钮读取（需「使用情况访问」授权）。");
        appRankingText.setTextSize(13);
        root.addView(appRankingText);
        Button ranking = button("读取应用占用 / 缓存排行");
        ranking.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!StorageClean.hasUsageAccess(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "先授予「使用情况访问」，回来再读",
                            Toast.LENGTH_LONG).show();
                    openSettings(new Intent(
                                    Settings.ACTION_USAGE_ACCESS_SETTINGS),
                            "请允许「净界」查看使用情况");
                    return;
                }
                appRankingText.setText("正在统计…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String report = StorageClean
                                .appStorageRanking(MainActivity.this);
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                appRankingText.setText(report);
                            }
                        });
                    }
                }, "jingjie-app-ranking").start();
            }
        });
        root.addView(ranking);
    }

    private void showStorageResult(StorageClean.ScanResult result) {
        storageSummaryText.setText(result.summary);
        storageListLayout.removeAllViews();
        storageItems.clear();
        storageChecks.clear();
        for (StorageClean.Item item : result.items) {
            CheckBox check = new CheckBox(this);
            styleCheckBox(check);
            check.setText(item.kind + " · " + Insight.fmtBytes(item.size)
                    + "\n" + item.file.getAbsolutePath());
            check.setTextSize(13);
            check.setChecked(item.defaultChecked);
            check.setPadding(dp(2), dp(4), dp(2), dp(4));
            storageItems.add(item);
            storageChecks.add(check);
            storageListLayout.addView(check);
        }
    }

    /**
     * v5.4 修复被挂起的应用（清理页）：锁屏轮播壁纸/乐划锁屏
     * 打不开、系统提示「该应用是由 Shell 所管理」，是应用被
     * shell 挂起/禁用。扫描列出被挂起/禁用应用，逐项放行
     * （pm unsuspend + pm enable，读回验证）；乐划锁屏快捷
     * 修复置顶，扫描不到也能直接放行。只放行，不删除。
     */
    private void buildRepairSection(LinearLayout root) {
        root.addView(section("修复被挂起的应用"));
        root.addView(small("应用打不开、系统提示「该应用是由 Shell 所管理」，"
                + "多半是被其他工具经 shell 挂起/禁用了（例如乐划锁屏，"
                + "锁屏轮播壁纸就打不开）。这里经配对通道扫描并逐项放行，"
                + "只放行、不删除、不清数据。需先完成上方无线调试配对。"));
        Button fixPictorial = primaryButton("一键修复乐划锁屏（锁屏轮播壁纸）");
        fixPictorial.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmRelease(SuspendedApps.PICTORIAL_PKG,
                        "乐划锁屏 / 锁屏轮播壁纸");
            }
        });
        root.addView(fixPictorial);
        repairSummaryText = body("尚未扫描。");
        root.addView(repairSummaryText);
        Button scanRepair = button("扫描被挂起 / 禁用的应用");
        scanRepair.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                runCleanupTask("扫描挂起应用", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        appendCleanupLog("开始扫描被挂起/禁用应用…");
                        final java.util.List<SuspendedApps.Entry> entries =
                                SuspendedApps.scan(MainActivity.this,
                                        persistingLogger());
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                showRepairResult(entries);
                            }
                        });
                        return true;
                    }
                });
            }
        });
        root.addView(scanRepair);
        repairListLayout = new LinearLayout(this);
        repairListLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(repairListLayout);
    }

    /** 未配对时引导先配对，返回 false 表示已拦截。 */
    private boolean guideIfNotPaired() {
        if (Prefs.isAdbPaired(this)) return true;
        Toast.makeText(this,
                "先完成上方系统广告清理区的无线调试配对"
                        + "（清理页连接测试），再回来操作",
                Toast.LENGTH_LONG).show();
        appendCleanupLog("未配对，未执行"
                + "（请先完成无线调试配对，清理页连接测试）。");
        return false;
    }

    /** 逐行落盘的日志器（SuspendedApps 用）。 */
    private Cleanup.Logger persistingLogger() {
        return new Cleanup.Logger() {
            @Override
            public void log(String line) {
                appendCleanupLog(line);
            }
        };
    }

    private void showRepairResult(
            java.util.List<SuspendedApps.Entry> entries) {
        repairSummaryText.setText(entries.isEmpty()
                ? "扫描完成：没发现被挂起/禁用的应用。"
                        + "乐划锁屏仍打不开的话，点上方一键修复试试。"
                : "扫描完成：共 " + entries.size()
                        + " 个被挂起/禁用，逐项点「放行」恢复。");
        repairListLayout.removeAllViews();
        for (final SuspendedApps.Entry entry : entries) {
            TextView info = body(entry.label + "（" + entry.stateText()
                    + "）\n" + entry.pkg);
            info.setTextSize(14);
            repairListLayout.addView(info);
            Button release = button("放行「" + entry.label + "」");
            release.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmRelease(entry.pkg, entry.label);
                }
            });
            repairListLayout.addView(release);
        }
    }

    /** 放行前确认弹窗：说明只放行不删除。 */
    private void confirmRelease(final String pkg, final String label) {
        if (!guideIfNotPaired()) return;
        new AlertDialog.Builder(this)
                .setTitle("放行「" + label + "」")
                .setMessage("将经配对通道执行 pm unsuspend + pm enable "
                        + pkg + "，把应用从挂起/禁用状态放行恢复。"
                        + "只放行，不删除应用、不清数据。确定吗？")
                .setPositiveButton("放行",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                runCleanupTask("放行应用", new TaskBody() {
                                    @Override
                                    public boolean run() throws Exception {
                                        boolean ok = SuspendedApps.release(
                                                MainActivity.this, pkg,
                                                persistingLogger());
                                        if (ok) {
                                            uiHandler.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    repairSummaryText.setText(
                                                            "「" + label
                                                            + "」已放行，"
                                                            + "去打开试试；"
                                                            + "可重新扫描确认。");
                                                }
                                            });
                                        }
                                        return ok;
                                    }
                                });
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * v6.3 输入法守护·隐私底层（清理页，默认折叠类目）：
     * 搜狗组件清单分类勾选禁用（核心锁定、备份+读回验证+
     * 一键还原）、一键锁非打字必需权限、隐私体检（只读）。
     * 全部经配对 shell 通道，未配对明确引导不崩溃。
     */
    private void buildImeGuardSection(LinearLayout root) {
        root.addView(section("输入法守护·隐私底层"));
        root.addView(small("搜狗输入法像一家餐厅：打字是厨师，"
                + "推送/广告/统计/云同步是推销员。你已断它网，"
                + "这里把推销员请走、只留厨师：组件分类勾选禁用"
                + "（打字核心锁定不可禁，禁用前备份、读回验证、"
                + "一键还原），一键锁剪贴板/应用列表/附近设备/"
                + "后台弹出等权限，再加只读隐私体检看谁偷看偷传。"
                + "需先完成上方无线调试配对（清理页连接测试）。"));
        imeGuardSummaryText = body("尚未扫描组件。");
        root.addView(imeGuardSummaryText);
        Button scanIme = primaryButton("扫描搜狗组件清单");
        scanIme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                runCleanupTask("扫描搜狗组件", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        appendCleanupLog("开始扫描搜狗输入法组件…");
                        final ImeGuard.ScanResult result = ImeGuard.scan(
                                MainActivity.this, persistingLogger());
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                showImeGuardResult(result);
                            }
                        });
                        return !result.comps.isEmpty();
                    }
                });
            }
        });
        root.addView(scanIme);
        imeGuardListLayout = new LinearLayout(this);
        imeGuardListLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(imeGuardListLayout);
        Button disableIme = button("禁用勾选组件（先备份，读回验证）");
        disableIme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                final java.util.List<ImeGuard.Comp> selected =
                        new java.util.ArrayList<>();
                for (int i = 0; i < imeGuardChecks.size()
                        && i < imeGuardComps.size(); i++) {
                    if (imeGuardChecks.get(i).isChecked()) {
                        selected.add(imeGuardComps.get(i));
                    }
                }
                if (selected.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "请先扫描并勾选要禁用的组件",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("禁用勾选组件")
                        .setMessage("将禁用勾选的 " + selected.size()
                                + " 个搜狗组件（打字核心不在其中）。"
                                + "禁用前自动备份原状态，逐个读回验证；"
                                + "禁用后切搜狗打字验证，异常点一键还原。"
                                + "确定吗？")
                        .setPositiveButton("禁用",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        runCleanupTask("禁用搜狗组件",
                                                new TaskBody() {
                                                    @Override
                                                    public boolean run()
                                                            throws Exception {
                                                        int[] r = ImeGuard
                                                                .disableSelected(
                                                                        MainActivity.this,
                                                                        selected,
                                                                        persistingLogger());
                                                        uiHandler.post(
                                                                new Runnable() {
                                                                    @Override
                                                                    public void run() {
                                                                        imeGuardSummaryText.setText(
                                                                                "禁用完成：成功 "
                                                                                        + r[0]
                                                                                        + "，失败 "
                                                                                        + r[1]
                                                                                        + "。切搜狗打字验证；异常点一键还原，可重新扫描确认。");
                                                                    }
                                                                });
                                                        return r[1] == 0;
                                                    }
                                                });
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(disableIme);
        Button restoreIme = button("一键还原全部组件（按备份）");
        restoreIme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                if (!ImeGuard.hasBackup(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "没有备份记录，无可还原（还没禁用过）",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                runCleanupTask("还原搜狗组件", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        int[] r = ImeGuard.restoreAll(
                                MainActivity.this, persistingLogger());
                        if (r != null) {
                            final int[] result = r;
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    imeGuardSummaryText.setText(
                                            "还原完成：成功 " + result[0]
                                                    + "，失败 " + result[1]
                                                    + "。可重新扫描确认。");
                                }
                            });
                            return result[1] == 0;
                        }
                        return false;
                    }
                });
            }
        });
        root.addView(restoreIme);
        Button lockPerm = button("一键锁权限（剪贴板/应用列表/附近设备/后台弹出）");
        lockPerm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("一键锁搜狗权限")
                        .setMessage("将关闭搜狗的读取剪贴板、读取应用列表、"
                                + "附近的设备、后台弹出界面、后台运行，"
                                + "逐项读回验证，失败如实记日志。"
                                + "打字不受影响。确定吗？")
                        .setPositiveButton("锁上",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        runCleanupTask("锁搜狗权限",
                                                new TaskBody() {
                                                    @Override
                                                    public boolean run()
                                                            throws Exception {
                                                        int[] r = ImeGuard
                                                                .lockPermissions(
                                                                        MainActivity.this,
                                                                        persistingLogger());
                                                        uiHandler.post(
                                                                new Runnable() {
                                                                    @Override
                                                                    public void run() {
                                                                        imeGuardSummaryText.setText(
                                                                                "锁权限完成：成功 "
                                                                                        + r[0]
                                                                                        + "，失败 "
                                                                                        + r[1]
                                                                                        + "（失败项看执行日志手动关）。");
                                                                    }
                                                                });
                                                        return r[1] == 0;
                                                    }
                                                });
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(lockPerm);
        privacyReportText = body("隐私体检尚未运行（只读，不改设置）。");
        privacyReportText.setTextSize(13);
        root.addView(privacyReportText);
        Button privacy = button("隐私体检（谁读剪贴板 / 后台流量排行）");
        privacy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                runCleanupTask("隐私体检", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        appendCleanupLog("开始隐私体检（只读）…");
                        final String report = ImeGuard.privacyReport(
                                MainActivity.this, persistingLogger());
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                privacyReportText.setText(report);
                            }
                        });
                        return true;
                    }
                });
            }
        });
        root.addView(privacy);
        Button usageAccess = button("授予「使用情况访问」（后台流量排行需要）");
        usageAccess.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings(new Intent(
                                Settings.ACTION_USAGE_ACCESS_SETTINGS),
                        "请允许「净界」查看使用情况");
            }
        });
        root.addView(usageAccess);
    }

    /** 组件清单渲染：核心锁定不可勾，建议预勾，未知不勾。 */
    private void showImeGuardResult(ImeGuard.ScanResult result) {
        imeGuardSummaryText.setText(result.summary);
        imeGuardListLayout.removeAllViews();
        imeGuardComps.clear();
        imeGuardChecks.clear();
        for (ImeGuard.Comp comp : result.comps) {
            CheckBox check = new CheckBox(this);
            styleCheckBox(check);
            String tag;
            if (comp.category == ImeGuard.CAT_CORE) {
                tag = "🔒 打字核心·禁止禁用";
            } else if (comp.category == ImeGuard.CAT_SUGGEST) {
                tag = "建议禁用·" + comp.reason;
            } else {
                tag = "未知·默认不勾";
            }
            check.setText(tag + " · " + comp.kind + " · "
                    + comp.shortName()
                    + (comp.disabledNow ? "（当前已禁用）" : "")
                    + "\n" + comp.flat());
            check.setTextSize(13);
            check.setPadding(dp(2), dp(4), dp(2), dp(4));
            if (comp.category == ImeGuard.CAT_CORE) {
                check.setChecked(false);
                check.setEnabled(false);
            } else if (comp.category == ImeGuard.CAT_SUGGEST) {
                check.setChecked(!comp.disabledNow);
            } else {
                check.setChecked(false);
            }
            imeGuardComps.add(comp);
            imeGuardChecks.add(check);
            imeGuardListLayout.addView(check);
        }
    }

    /**
     * v6.4 系统净化·底层纯净（清理页，默认折叠类目）：
     * 系统体检分类清单（臃肿预勾/可选不勾/核心锁定）、一键净化
     * 挂起（备份+读回验证+一键还原）、后台治理（活跃排行+
     * appops 限制+还原）、营销通知渠道（复用 Cleanup）、
     * 性能概况只读。全部经配对 shell 通道，未配对引导不崩溃。
     */
    private void buildSystemPurifySection(LinearLayout root) {
        root.addView(section("系统净化·底层纯净"));
        root.addView(small("让系统底层纯净、安全、不臃肿，拒绝不必要的："
                + "先体检列清单——推广/广告/资讯/游戏中心/主题商店等"
                + "臃肿候选预勾，可选功能默认不勾，电话/短信/相机/设置/"
                + "系统界面/Google Play 服务等核心锁定不可勾，未知组件"
                + "默认不处理。净化是挂起冻结（不删数据），处理前备份、"
                + "逐项读回验证、一键还原。需先完成无线调试配对"
                + "（清理页连接测试）。"));
        purifySummaryText = body("尚未体检。先点「系统体检」只看不动，"
                + "核对清单再决定净化。");
        root.addView(purifySummaryText);
        Button scanPurify = primaryButton("系统体检（只看不动，分类列清单）");
        scanPurify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                runCleanupTask("系统体检", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        appendCleanupLog("开始系统体检（只读）…");
                        final SystemPurify.ScanResult result =
                                SystemPurify.scan(MainActivity.this,
                                        persistingLogger());
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                showPurifyResult(result);
                                purifyPerfText.setText(
                                        SystemPurify.performanceReport(
                                                MainActivity.this));
                            }
                        });
                        return !result.apps.isEmpty();
                    }
                });
            }
        });
        root.addView(scanPurify);
        purifyListLayout = new LinearLayout(this);
        purifyListLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(purifyListLayout);
        Button purify = button("一键净化勾选项（挂起冻结，先备份，读回验证）");
        purify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                final java.util.List<SystemPurify.App> selected =
                        new java.util.ArrayList<>();
                for (int i = 0; i < purifyChecks.size()
                        && i < purifyApps.size(); i++) {
                    if (purifyChecks.get(i).isChecked()) {
                        selected.add(purifyApps.get(i));
                    }
                }
                if (selected.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "请先体检并勾选要净化的应用",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder names = new StringBuilder();
                for (SystemPurify.App app : selected) {
                    if (names.length() > 0) names.append("、");
                    names.append(app.label);
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("一键净化勾选项")
                        .setMessage("将挂起冻结 " + selected.size()
                                + " 个应用：" + names
                                + "。不删数据，处理前自动备份原状态，"
                                + "逐项读回验证；净化后逐项试日常功能，"
                                + "异常点一键还原。确定吗？")
                        .setPositiveButton("净化",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        runCleanupTask("系统净化",
                                                new TaskBody() {
                                                    @Override
                                                    public boolean run()
                                                            throws Exception {
                                                        int[] r = SystemPurify
                                                                .purifySelected(
                                                                        MainActivity.this,
                                                                        selected,
                                                                        persistingLogger());
                                                        uiHandler.post(
                                                                new Runnable() {
                                                                    @Override
                                                                    public void run() {
                                                                        purifySummaryText.setText(
                                                                                "净化完成：成功 "
                                                                                        + r[0]
                                                                                        + "，失败 "
                                                                                        + r[1]
                                                                                        + "。逐项试日常功能；异常点一键还原，可重新体检确认。");
                                                                        purifyPerfText.setText(
                                                                                SystemPurify.performanceReport(
                                                                                        MainActivity.this));
                                                                    }
                                                                });
                                                        return r[1] == 0;
                                                    }
                                                });
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(purify);
        Button restorePurify = button("一键还原净化（按备份恢复）");
        restorePurify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                if (!SystemPurify.hasBackup(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "没有备份记录，无可还原（还没净化过）",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                runCleanupTask("还原系统净化", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        int[] r = SystemPurify.restoreAll(
                                MainActivity.this, persistingLogger());
                        if (r != null) {
                            final int[] result = r;
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    purifySummaryText.setText(
                                            "还原完成：成功 " + result[0]
                                                    + "，失败 " + result[1]
                                                    + "。可重新体检确认。");
                                    purifyPerfText.setText(
                                            SystemPurify.performanceReport(
                                                    MainActivity.this));
                                }
                            });
                            return result[1] == 0;
                        }
                        return false;
                    }
                });
            }
        });
        root.addView(restorePurify);
        root.addView(small("后台治理：近 7 天活跃靠前应用（标注开机自启动），"
                + "勾选后限制后台运行/后台弹出，逐项验证、可还原。"
                + "微信/QQ 等要收消息的别勾。需「使用情况访问」授权。"));
        Button scanBg = button("扫描后台活跃（近 7 天排行）");
        scanBg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCleanupTask("扫描后台活跃", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        appendCleanupLog("开始扫描后台活跃…");
                        final java.util.List<SystemPurify.BgApp> apps =
                                SystemPurify.scanBackground(
                                        MainActivity.this,
                                        persistingLogger());
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                showPurifyBgResult(apps);
                            }
                        });
                        return !apps.isEmpty();
                    }
                });
            }
        });
        root.addView(scanBg);
        purifyBgListLayout = new LinearLayout(this);
        purifyBgListLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(purifyBgListLayout);
        Button restrictBg = button("限制勾选应用后台（先备份，读回验证）");
        restrictBg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                final java.util.List<SystemPurify.BgApp> selected =
                        new java.util.ArrayList<>();
                for (int i = 0; i < purifyBgChecks.size()
                        && i < purifyBgApps.size(); i++) {
                    if (purifyBgChecks.get(i).isChecked()) {
                        selected.add(purifyBgApps.get(i));
                    }
                }
                if (selected.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            "请先扫描并勾选要限制后台的应用",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("限制勾选应用后台")
                        .setMessage("将限制 " + selected.size()
                                + " 个应用的后台运行/后台弹出，"
                                + "先备份原模式、逐项读回验证。"
                                + "被限制应用后台通知可能延迟，"
                                + "异常点还原后台限制。确定吗？")
                        .setPositiveButton("限制",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        runCleanupTask("限制后台",
                                                new TaskBody() {
                                                    @Override
                                                    public boolean run()
                                                            throws Exception {
                                                        int[] r = SystemPurify
                                                                .restrictBackground(
                                                                        MainActivity.this,
                                                                        selected,
                                                                        persistingLogger());
                                                        uiHandler.post(
                                                                new Runnable() {
                                                                    @Override
                                                                    public void run() {
                                                                        purifySummaryText.setText(
                                                                                "后台限制完成：成功 "
                                                                                        + r[0]
                                                                                        + "，失败 "
                                                                                        + r[1]
                                                                                        + "（失败项看执行日志）。");
                                                                        purifyPerfText.setText(
                                                                                SystemPurify.performanceReport(
                                                                                        MainActivity.this));
                                                                    }
                                                                });
                                                        return r[1] == 0;
                                                    }
                                                });
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(restrictBg);
        Button restoreBg = button("还原后台限制（按备份）");
        restoreBg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                if (!SystemPurify.hasBgBackup(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "没有备份记录，无可还原（还没限制过）",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                runCleanupTask("还原后台限制", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        int[] r = SystemPurify.restoreBackground(
                                MainActivity.this, persistingLogger());
                        if (r != null) {
                            final int[] result = r;
                            uiHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    purifySummaryText.setText(
                                            "后台还原完成：成功 " + result[0]
                                                    + "，失败 " + result[1]
                                                    + "。");
                                }
                            });
                            return result[1] == 0;
                        }
                        return false;
                    }
                });
            }
        });
        root.addView(restoreBg);
        Button usageAccessPurify = button(
                "授予「使用情况访问」（后台排行需要）");
        usageAccessPurify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings(new Intent(
                                Settings.ACTION_USAGE_ACCESS_SETTINGS),
                        "请允许「净界」查看使用情况");
            }
        });
        root.addView(usageAccessPurify);
        root.addView(small("营销通知渠道：复用系统广告清理的扫描/关闭逻辑"
                + "（营销/活动/推荐等渠道，服务类自动排除，备份可还原）。"
                + "关闭时会打开渠道设置页拨开关，需无障碍已开，"
                + "执行期间别锁屏别手动操作。"));
        Button scanChannelsPurify = button("扫描营销通知渠道（只看不动）");
        scanChannelsPurify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                runCleanupTask("扫描营销渠道", new TaskBody() {
                    @Override
                    public boolean run() throws Exception {
                        return Cleanup.scanChannels(
                                MainActivity.this, cleanupLogger()) >= 0;
                    }
                });
            }
        });
        root.addView(scanChannelsPurify);
        Button closeChannelsPurify = button("一键关闭营销通知渠道（备份可还原）");
        closeChannelsPurify.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!guideIfNotPaired()) return;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("关闭营销通知渠道")
                        .setMessage("将扫描并关闭名字带营销/活动/推荐等"
                                + "字样的通知渠道（服务类自动排除），"
                                + "原状态备份在系统广告清理备份里，"
                                + "可用上方「还原改动」拨回。执行时会自动"
                                + "打开渠道设置页，请勿锁屏或手动操作。"
                                + "确定吗？")
                        .setPositiveButton("关闭",
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d,
                                                        int which) {
                                        runCleanupTask("关闭营销渠道",
                                                new TaskBody() {
                                                    @Override
                                                    public boolean run()
                                                            throws Exception {
                                                        java.util.Set<String> checked =
                                                                new java.util.HashSet<>();
                                                        checked.add("marketing_channels");
                                                        return Cleanup.runClean(
                                                                MainActivity.this,
                                                                checked,
                                                                cleanupLogger());
                                                    }
                                                });
                                    }
                                })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        root.addView(closeChannelsPurify);
        purifyPerfText = body(SystemPurify.performanceReport(this));
        purifyPerfText.setTextSize(13);
        root.addView(purifyPerfText);
    }

    /** 体检清单渲染：臃肿预勾，可选不勾，核心锁定，已处理不勾。 */
    private void showPurifyResult(SystemPurify.ScanResult result) {
        purifySummaryText.setText(result.summary);
        purifyListLayout.removeAllViews();
        purifyApps.clear();
        purifyChecks.clear();
        for (SystemPurify.App app : result.apps) {
            CheckBox check = new CheckBox(this);
            styleCheckBox(check);
            String tag;
            if (app.category == SystemPurify.CAT_CORE) {
                tag = "🔒 核心必需·禁止处理";
            } else if (app.category == SystemPurify.CAT_SUGGEST) {
                tag = app.reason;
            } else {
                tag = app.reason;
            }
            check.setText(tag + " · " + app.label
                    + "（" + app.stateText() + "，"
                    + SystemPurify.fmtSize(app.sizeBytes) + "）\n"
                    + app.pkg);
            check.setTextSize(13);
            check.setPadding(dp(2), dp(4), dp(2), dp(4));
            if (app.category == SystemPurify.CAT_CORE) {
                check.setChecked(false);
                check.setEnabled(false);
            } else if (app.category == SystemPurify.CAT_SUGGEST) {
                check.setChecked(!app.alreadyHandled());
            } else {
                check.setChecked(false);
            }
            purifyApps.add(app);
            purifyChecks.add(check);
            purifyListLayout.addView(check);
        }
    }

    /** 后台活跃清单渲染：默认全不勾，用户自选。 */
    private void showPurifyBgResult(
            java.util.List<SystemPurify.BgApp> apps) {
        purifyBgListLayout.removeAllViews();
        purifyBgApps.clear();
        purifyBgChecks.clear();
        if (apps.isEmpty()) {
            purifySummaryText.setText("后台活跃扫描无结果："
                    + "可能还没授予「使用情况访问」，授权后重试。");
            return;
        }
        purifySummaryText.setText("后台活跃靠前 " + apps.size()
                + " 个，勾选要限制后台的（默认全不勾，"
                + "要收消息的别勾）。");
        for (SystemPurify.BgApp app : apps) {
            CheckBox check = new CheckBox(this);
            styleCheckBox(check);
            long minutes = app.foregroundMs / 60000L;
            check.setText(app.label
                    + (app.systemApp ? "（系统）" : "（用户应用）")
                    + (app.autostart ? " · 开机自启动" : "")
                    + " · 近7天前台 " + minutes + " 分钟\n"
                    + app.pkg);
            check.setTextSize(13);
            check.setPadding(dp(2), dp(4), dp(2), dp(4));
            check.setChecked(false);
            purifyBgApps.add(app);
            purifyBgChecks.add(check);
            purifyBgListLayout.addView(check);
        }
    }

private void toast(String text) {
Toast.makeText(this, text, Toast.LENGTH_LONG).show();
}

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshDiagnostic();
        refreshAppManagement();
        refreshSnapshots();
        refreshLog();
        refreshCleanupStatus();
        if(foregroundSwitch!=null) foregroundSwitch.setChecked(Prefs.isKeepAliveForeground(this));
        lastCheck=0;
        uiHandler.removeCallbacks(operationPollRunnable);
        uiHandler.postDelayed(operationPollRunnable, 500);
        if (currentTab == 3) {
            uiHandler.removeCallbacks(insightRunnable);
            uiHandler.post(insightRunnable);
        }
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(insightRunnable);
        uiHandler.removeCallbacks(operationPollRunnable);
        super.onPause();
    }

    // ---------- 系统广告清理界面辅助 ----------

    private interface TaskBody {
        boolean run() throws Exception;
    }

    private void refreshCleanupStatus() {
        if (cleanupStatusText == null) return;
        cleanupStatusText.setText(transport+"\n直写权限 "+(ClockSeconds.hasDirectWritePermission(this)?"已授予":"未授予"));
        refreshOperationUi();
        String log = Prefs.getCleanupLog(this);
        String summary = summarizeLastLogLine(log);
        if (!summary.equals(logSummary)) {
            logSummary = summary;
            updateLogHeader();
        }
        String display = log.isEmpty()
                ? "暂无日志。请按说明连接本机调试。"
                        + "配对、连接、扫描、清理、还原的每一步都会写在这里。"
                : log.trim();
        if (!display.equals(lastDisplayedCleanupLog)) {
            lastDisplayedCleanupLog = display;
            cleanupLogText.setText(display);
            // 新日志自动滚到底（仅展开状态时，收起时不抢滚动位置）
            if (logExpanded) scrollLogToBottom();
        }
    }

    /** 进度条 + 当前阶段 + 按钮禁用/进度文案，执行中与完成后都保留显示。 */
    private void refreshOperationUi() {
        if (operationProgressBar == null) return;
        boolean busy = OperationState.isBusy();
        String label = OperationState.label();
        String stage = OperationState.stage();
        int percent = OperationState.percent();
        int state = OperationState.state();
        operationProgressBar.setProgress(percent);
        String prefix;
        if (state == OperationState.STATE_RUNNING) {
            prefix = "正在执行：" + label + " · " + percent + "% · 已运行 "
                    + OperationState.elapsedSeconds() + " 秒\n";
            operationStageText.setTextColor(COLOR_BLUE);
        } else if (state == OperationState.STATE_SUCCESS) {
            prefix = "✓ " + label + "完成 · 100%\n";
            operationStageText.setTextColor(0xFF15803D);
        } else if (state == OperationState.STATE_FAILURE) {
            prefix = "✗ " + label + "失败 · 停在 " + percent + "%\n";
            operationStageText.setTextColor(0xFFB91C1C);
        } else {
            prefix = "进度：尚未执行\n";
            operationStageText.setTextColor(0xFF374151);
        }
        operationStageText.setText(prefix + stage);

        if (pairCodeInput != null) pairCodeInput.setEnabled(!busy);
        // v4.6 时钟秒开关有直写权限时不占 shell 通道，清理执行中
        // 也能拨；没权限要走配对通道时才随忙碌状态禁用。
        if (clockSecondsSwitch != null) {
            clockSecondsSwitch.setEnabled(!busy
                    || ClockSeconds.hasDirectWritePermission(this));
        }
        updateOperationButton(pairButton, "使用本机配对码",
                busy, label, "配对");
        updateOperationButton(connectButton, "连接测试",
                busy, label, "连接测试");
        updateOperationButton(scanButton, "扫描营销通知渠道（只看不动）",
                busy, label, "扫描");
        updateOperationButton(cleanButton, "一键清理选中项",
                busy, label, "清理");
        updateOperationButton(restoreButton, "还原改动（按备份写回）",
                busy, label, "还原");
    }

    private void updateOperationButton(Button button, String idleText,
                                       boolean busy, String activeLabel,
                                       String matchText) {
        if (button == null) return;
        button.setEnabled(!busy);
        if (busy && activeLabel != null && activeLabel.contains(matchText)) {
            button.setText(activeLabel + "中… " + OperationState.percent()
                    + "%（看上方进度和下方日志）");
        } else if (busy) {
            button.setText(idleText + "（" + activeLabel + "执行中）");
        } else {
            button.setText(idleText);
        }
    }

    private Cleanup.Logger cleanupLogger() {
        return new Cleanup.Logger() {
            @Override
            public void log(String line) {
                // Cleanup.log 已逐行落盘，这里只通知界面刷新，避免重复。
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshCleanupStatus();
                    }
                });
            }
        };
    }

    private void appendCleanupLog(String line) {
        Prefs.appendCleanupLog(this, line);
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                refreshCleanupStatus();
            }
        });
    }

    /**
     * 后台执行配对/连接/扫描/清理/还原：共用 OperationState
     * 防重入，进度条和日志实时可见，结束保留完成/失败状态。
     */
    private void runCleanupTask(final String name, final TaskBody task) {
        if (!OperationState.tryBegin(name)) {
            Toast.makeText(this,
                    OperationState.label() + "正在执行中，请看进度条和日志",
                    Toast.LENGTH_LONG).show();
            refreshCleanupStatus();
            return;
        }
        SkipAdService.cleanupMode = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        appendCleanupLog("—— " + name + "开始 ——");
        refreshCleanupStatus();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean success = false;
                String finalStage = "操作结束";
                try {
                    success = task.run();
                    String currentStage = OperationState.stage();
                    finalStage = success
                            || OperationState.percent() >= 100
                            || currentStage.contains("失败")
                            || currentStage.contains("未成功")
                            || currentStage.contains("中断")
                            || currentStage.contains("无障碍")
                            ? currentStage
                            : name + "未成功，详见下方日志";
                    if (success && OperationState.percent() < 100) {
                        OperationState.updateProgress(100, finalStage);
                    }
                } catch (Throwable t) {
                    String message = t.getMessage() == null
                            ? t.getClass().getSimpleName() : t.getMessage();
                    if ("手动配对".equals(name)) message=message.replaceAll("[0-9]{6}", "******");
                    appendCleanupLog(name + "失败：" + message);
                    finalStage = name + "失败：" + message;
                } finally {
                    appendCleanupLog("—— " + name
                            + (success ? "完成" : "结束（未成功）")
                            + "，用时 " + OperationState.elapsedSeconds()
                            + " 秒 ——");
                    SkipAdService.cleanupMode = false;
                    OperationState.finish(success, finalStage);
                    uiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if(isDestroyed()) return;
                            getWindow().clearFlags(
                                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                            refreshCleanupStatus();
                            lastCheck=0;refreshStatus();
                            if("直写授权".equals(name)) toast(ClockSeconds.hasDirectWritePermission(MainActivity.this)
                                    ?"直写权限已核验，请确认重启恢复开关":"授权未确认，请查看清理页执行日志");
                        }
                    });
                }
            }
        }, "jingjie-cleanup").start();
    }

    /** 系统当前 clock_seconds 值；读不到时退回本地期望状态。 */
    private boolean currentClockSecondsSetting() {
        try {
            return Settings.Secure.getInt(getContentResolver(),
                    "clock_seconds", Prefs.isClockSecondsEnabled(this) ? 1 : 0) == 1;
        } catch (Exception e) {
            return Prefs.isClockSecondsEnabled(this);
        }
    }

    /** 程序化把时钟秒开关拨回指定状态，不触发切换逻辑。 */
    private void revertClockSecondsSwitch(final boolean checked) {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (clockSecondsSwitch == null) return;
                suppressClockSecondsCallback = true;
                clockSecondsSwitch.setChecked(checked);
                suppressClockSecondsCallback = false;
            }
        });
    }

    /**
     * 状态栏时钟显示秒开关（4.5，4.6 改直写优先）：已单独授权
     * WRITE_SECURE_SETTINGS 时直接 Settings.Secure.putInt 写
     * clock_seconds 并读回验证，秒开秒关、不依赖配对；直写
     * 不可用（没权限/失败）才退回已配对的无线调试 shell 通道
     * （须另行确认直写权限）。一致才持久化；未配对/
     * 通道忙/写入或读回不一致都把开关拨回原状态并明确提示，
     * 不假装生效。
     */
    private void onClockSecondsToggled(final boolean checked) {
        final boolean previous = Prefs.isClockSecondsEnabled(this);
        if (ClockSeconds.writeDirect(this, checked)) {
            Prefs.setClockSecondsEnabled(this, checked);
            appendCleanupLog("状态栏时钟显示秒已" + (checked ? "开启" : "关闭")
                    + "（直写 clock_seconds=" + (checked ? 1 : 0)
                    + "，读回验证一致，无需配对；重启自动恢复）。"
                    + "若状态栏没立即刷新，锁屏再解锁看。");
            Toast.makeText(this, checked
                            ? "状态栏时钟秒已开启，没刷新就锁屏再解锁"
                            : "状态栏时钟秒已关闭",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!Prefs.isAdbPaired(this)) {
            revertClockSecondsSwitch(previous);
            Toast.makeText(this,
                    "还没配对：请先到「清理」页完成无线调试配对，再开这个开关",
                    Toast.LENGTH_LONG).show();
            appendCleanupLog("状态栏时钟显示秒：未配对，未执行（请先完成无线调试配对）。");
            return;
        }
        if (OperationState.isBusy()) {
            revertClockSecondsSwitch(previous);
            Toast.makeText(this,
                    OperationState.label() + "正在执行中，等它完成再拨这个开关",
                    Toast.LENGTH_LONG).show();
            return;
        }
        final int value = checked ? 1 : 0;
        runCleanupTask("状态栏时钟显示秒", new TaskBody() {
            @Override
            public boolean run() throws Exception {
                OperationState.updateProgress(20,
                        "正在经无线调试通道写入 clock_seconds=" + value + "…");
                appendCleanupLog("状态栏时钟显示秒：执行 settings put secure "
                        + "clock_seconds " + value + " …");
                Shell.Result put = Shell.exec(MainActivity.this,
                        "settings put secure clock_seconds " + value, 15_000);
                if (!put.ok()) {
                    String why = put.lastLine();
                    appendCleanupLog("状态栏时钟显示秒写入失败"
                            + (why.isEmpty() ? "（shell 通道无响应）" : "：" + why)
                            + "。请确认无线调试开着、已配对，可先点「连接测试」。");
                    OperationState.updateStage(
                            "写入失败：shell 通道不可用，请确认无线调试开着并先做连接测试");
                    revertClockSecondsSwitch(previous);
                    return false;
                }
                OperationState.updateProgress(70, "写入完成，正在读回验证…");
                Shell.Result get = Shell.exec(MainActivity.this,
                        "settings get secure clock_seconds", 15_000);
                String readBack = get.output == null ? "" : get.output.trim();
                appendCleanupLog("状态栏时钟显示秒读回验证：clock_seconds="
                        + (readBack.isEmpty() ? "（空）" : readBack)
                        + "，期望 " + value + "。");
                if (!get.completed || !String.valueOf(value).equals(readBack)) {
                    OperationState.updateStage("读回不一致（读到 "
                            + (readBack.isEmpty() ? "空" : readBack)
                            + "），未生效，开关已拨回");
                    revertClockSecondsSwitch(previous);
                    return false;
                }
                Prefs.setClockSecondsEnabled(MainActivity.this, checked);
                OperationState.updateProgress(100, checked
                        ? "已开启。重启恢复需单独授权直写权限。"
                        : "已关闭：状态栏恢复时:分；若没刷新，锁屏再解锁");
                appendCleanupLog("状态栏时钟显示秒已" + (checked ? "开启" : "关闭")
                        + "并验证一致。若状态栏没立即刷新，锁屏再解锁或重启手机；"
                        + "重启仍不显示秒可能是该 ColorOS 版本不支持此设置。");
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this, checked
                                        ? "状态栏时钟秒已开启，没刷新就锁屏再解锁"
                                        : "状态栏时钟秒已关闭",
                                Toast.LENGTH_LONG).show();
                    }
                });
                return true;
            }
        });
    }

    private void applyAppManagementExpanded() {
        if (appManagementContent != null) {
            appManagementContent.setVisibility(
                    appManagementExpanded ? View.VISIBLE : View.GONE);
        }
        updateAppManagementHeader();
    }

    private void updateAppManagementHeader() {
        if (appManagementHeader == null) return;
        int disabled = Prefs.getDisabledApps(this).size();
        appManagementHeader.setText("应用管理（最近 " + appManagementCount
                + " 个，已关 " + disabled + " 个）"
                + (appManagementExpanded ? " ▾" : " ▸"));
        appManagementHeader.setContentDescription(appManagementExpanded
                ? "应用管理已展开，点按收起" : "应用管理已收起，点按展开");
    }

    /** 最近检测过的 App 列表：合并最近记录/诊断/最近检测/已关集合。 */
    private void refreshAppManagement() {
        if (appManagementList == null) return;
        java.util.LinkedHashSet<String> apps = new java.util.LinkedHashSet<>();
        apps.addAll(Prefs.getRecentApps(this));
        for (String line : Prefs.getLog(this).split("\n")) {
            String[] parts = line.split("\t", 3);
            if (parts.length == 3 && !parts[2].startsWith("自动安装")) {
                apps.add(parts[1]);
            }
        }
        for (String line : Prefs.getDiagnosticLog(this).split("\n")) {
            String[] parts = line.split("\t", 3);
            if (parts.length >= 2) apps.add(parts[1]);
        }
        String[] detect = Prefs.getLastDetect(this).split("\t", 3);
        if (detect.length == 3) apps.add(detect[0]);
        apps.addAll(Prefs.getDisabledApps(this));
        apps.remove(getPackageName());
        appManagementCount = apps.size();
        appManagementList.removeAllViews();
        if (apps.isEmpty()) {
            appManagementList.addView(small("暂无记录。打开几个 App 后这里会列出来。"));
        }
        for (final String pkg : apps) {
            Switch sw = new Switch(this);
            styleSwitch(sw);
            sw.setText(appLabel(pkg));
            sw.setTextSize(15);
            sw.setChecked(Prefs.isAppSkipEnabled(this, pkg));
            sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton b, boolean checked) {
                    Prefs.setAppSkipEnabled(MainActivity.this, pkg, checked);
                    updateAppManagementHeader();
                    Toast.makeText(MainActivity.this,
                            appLabel(pkg) + (checked ? " 已启用跳过" : " 已关掉跳过"),
                            Toast.LENGTH_SHORT).show();
                }
            });
            appManagementList.addView(sw);
        }
        updateAppManagementHeader();
    }

    /** 最近记录快捷排除：点/长按一条记录，确认后关掉/打开该 App。 */
    private void promptToggleAppSkip(final String pkg) {
        final boolean enabled = Prefs.isAppSkipEnabled(this, pkg);
        new AlertDialog.Builder(this)
                .setTitle(appLabel(pkg))
                .setMessage(enabled
                        ? "这个 App 不再跳过？关掉后净界不会在它里面点击。"
                        : "重新启用这个 App 的跳过？")
                .setPositiveButton(enabled ? "不再跳过" : "重新启用",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                Prefs.setAppSkipEnabled(
                                        MainActivity.this, pkg, !enabled);
                                refreshAppManagement();
                                refreshLog();
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 快照列表：最近快照（时间+App 名），点一条通过系统分享发送文件。 */
    private void refreshSnapshots() {
        if (snapshotListLayout == null) return;
        Snapshot.cleanup(this); // 打开界面先清噪音/重复/过期快照
        snapshotListLayout.removeAllViews();
        List<File> files = Snapshot.list(this);
        snapshotCount = files.size();
        updateSnapshotHeader();
        if (files.isEmpty()) {
            snapshotListLayout.addView(small("暂无快照。请先开启诊断快照，"
                    + "仅在检测到符合条件的开屏广告后记录。"));
            return;
        }
        SimpleDateFormat format = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA);
        for (final File file : files) {
            String pkg = Snapshot.packageOfFile(file);
            Button b = button(format.format(new Date(file.lastModified()))
                    + "  " + appLabel(pkg) + "  · 分享");
            // 3.8 条目压缩：单行省略、减小高度和间距，展开时不占满屏
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setTextSize(13);
            b.setMinHeight(dp(38));
            b.setMinimumHeight(dp(38));
            b.setPadding(dp(12), dp(3), dp(12), dp(3));
            LinearLayout.LayoutParams blp =
                    (LinearLayout.LayoutParams) b.getLayoutParams();
            blp.topMargin = dp(2);
            blp.bottomMargin = dp(2);
            b.setLayoutParams(blp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    shareSnapshot(file);
                }
            });
            snapshotListLayout.addView(b);
        }
    }

    private void shareSnapshot(File file) {
        try {
            Uri uri = MiniFileProvider.uriForFile(file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.putExtra(Intent.EXTRA_SUBJECT, "净界快照：" + file.getName());
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "分享快照"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败，快照文件在：" + file.getAbsolutePath(),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 一键打包全部快照成 zip 分享，免得跳不过的 App 逐个发（v3.3）。 */
    private void shareAllSnapshots() {
        File zip = Snapshot.zipAll(this);
        if (zip == null) {
            Toast.makeText(this, "暂无快照可打包", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Uri uri = MiniFileProvider.uriForFile(zip);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.putExtra(Intent.EXTRA_SUBJECT, "净界快照打包：" + zip.getName());
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "分享全部快照"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败，打包文件在：" + zip.getAbsolutePath(),
                    Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 包名 → 「中文名 (包名)」显示（v3.3，记录/诊断/快照列表用）。
     * 取不到中文名（未安装/不可见）或中文名就是包名时只显示包名。
     * Manifest 里声明了 LAUNCHER queries，带桌面图标的 App 都查得到。
     */
    private String appLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return pkg == null ? "" : pkg;
        String cached = appLabelCache.get(pkg);
        if (cached != null) return cached;
        String display = pkg;
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            if (label != null) {
                String name = label.toString().trim();
                if (!name.isEmpty() && !name.equals(pkg)) {
                    display = name + " (" + pkg + ")";
                }
            }
        } catch (Exception ignored) {
            // 包不可见/已卸载：只显示包名
        }
        appLabelCache.put(pkg, display);
        return display;
    }

    // ---------- 界面折叠区（3.4 追加） ----------

    /** 可点击的折叠标题行：整行可点，高度够手指点，文字由各 update 方法填。 */
    private TextView collapsibleHeader(int textSize) {
        TextView tv = new TextView(this);
        tv.setTextSize(textSize);
        tv.setTextColor(COLOR_BLUE);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setBackground(glassBg(0xF2EFF6FF, 0xE6DBEAFE, 0xFFB9D4FB, 10));
        tv.setGravity(android.view.Gravity.CENTER_VERTICAL);
        tv.setMinHeight(dp(38));
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(4);
        tv.setLayoutParams(lp);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    private void applyDiagnosticExpanded() {
        if (diagnosticContent != null) {
            diagnosticContent.setVisibility(
                    diagnosticExpanded ? View.VISIBLE : View.GONE);
        }
        updateDiagnosticHeader();
    }

    private void updateDiagnosticHeader() {
        if (diagnosticHeader == null) return;
        diagnosticHeader.setText("诊断（截图发回，" + diagnosticSummary + "）"
                + (diagnosticExpanded ? " ▾" : " ▸"));
        diagnosticHeader.setContentDescription(diagnosticExpanded
                ? "诊断区已展开，点按收起" : "诊断区已收起，点按展开");
    }

    private void applySnapshotExpanded() {
        if (snapshotContent != null) {
            snapshotContent.setVisibility(
                    snapshotExpanded ? View.VISIBLE : View.GONE);
        }
        updateSnapshotHeader();
    }

    private void updateSnapshotHeader() {
        if (snapshotHeader == null) return;
        snapshotHeader.setText("快照（共 " + snapshotCount + " 个）"
                + (snapshotExpanded ? " ▾" : " ▸"));
        snapshotHeader.setContentDescription(snapshotExpanded
                ? "快照列表已展开，点按收起" : "快照列表已收起，点按展开");
    }

    private void applyCleanupExpanded() {
        if (cleanupContent != null) {
            cleanupContent.setVisibility(
                    cleanupExpanded ? View.VISIBLE : View.GONE);
        }
        updateCleanupHeader();
    }

    private void applyLogExpanded() {
        if (logContent != null) {
            logContent.setVisibility(logExpanded ? View.VISIBLE : View.GONE);
        }
        updateLogHeader();
    }

    private void applyRecentExpanded() {
        if (recentContent != null) {
            recentContent.setVisibility(
                    recentExpanded ? View.VISIBLE : View.GONE);
        }
        updateRecentHeader();
    }

    /** 标题行带累计跳过次数，收起时也能看到成绩。 */
    private void updateRecentHeader() {
        if (recentHeader == null) return;
        recentHeader.setText("最近跳过记录（累计 "
                + Prefs.getSkipCount(this) + " 次）"
                + (recentExpanded ? " ▾" : " ▸"));
        recentHeader.setContentDescription(recentExpanded
                ? "最近跳过记录已展开，点按收起" : "最近跳过记录已收起，点按展开");
    }

    /** 标题行带最近一条日志摘要，收起时也能看到跑到哪了。 */
    private void updateLogHeader() {
        if (logHeader == null) return;
        logHeader.setText("执行日志（最近：" + logSummary + "）"
                + (logExpanded ? " ▾" : " ▸"));
        logHeader.setContentDescription(logExpanded
                ? "执行日志已展开，点按收起" : "执行日志已收起，点按展开");
    }

    /** 从完整日志取最后一条非空行，拼成「HH:mm 摘要」给折叠标题。 */
    private static String summarizeLastLogLine(String log) {
        if (log == null || log.trim().isEmpty()) return "暂无";
        String[] lines = log.trim().split("\n");
        String last = "";
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].trim().isEmpty()) {
                last = lines[i].trim();
                break;
            }
        }
        if (last.isEmpty()) return "暂无";
        // 日志行格式「HH:mm:ss 内容」，标题只留 HH:mm + 内容前段
        String time = "";
        String rest = last;
        if (last.length() > 9 && last.charAt(2) == ':' && last.charAt(5) == ':') {
            time = last.substring(0, 5) + " ";
            rest = last.substring(9).trim();
        }
        rest = rest.replace("——", "").trim();
        if (rest.length() > 18) rest = rest.substring(0, 18) + "…";
        return time + rest;
    }

    private void scrollLogToBottom() {
        if (cleanupLogScroll == null) return;
        cleanupLogScroll.post(new Runnable() {
            @Override
            public void run() {
                cleanupLogScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    /**
     * 日志区专用 ScrollView（3.7 修滚动文字重叠）：
     * 它嵌在主界面外层 ScrollView 里，之前靠 nestedScrollingEnabled
     * 和可选文本一起抢手势，滚动时父子两层同时位移，文字重影重叠。
     * 这里手指按下时就告诉父层不要拦截，日志区自己完整接管这次
     * 触摸，滚到底/顶也不把手势还给外层，一次滑动只动一层。
     */
    private static class LogScrollView extends ScrollView {
        LogScrollView(android.content.Context context) {
            super(context);
        }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent ev) {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent ev) {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            return super.onTouchEvent(ev);
        }
    }

    /**
     * 一键打包分享日志（3.7）：执行日志 + 最近记录 + 诊断三份文本
     * 打成 zip 经系统分享发出，文件名带时间戳，免得长日志逐屏截图。
     */
    private void shareLogs() {
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                .format(new Date());
        String header = "净界日志包\n版本：" + appVersionName()
                + "\n导出时间：" + stamp + "\n----\n";
        java.util.LinkedHashMap<String, String> entries =
                new java.util.LinkedHashMap<>();
        String operationLog = Prefs.getCleanupLog(this);
        entries.put("执行日志.txt", header
                + (operationLog.trim().isEmpty() ? "暂无日志。" : operationLog.trim())
                + "\n");
        entries.put("最近记录.txt", header + recentRecordsReportText());
        entries.put("诊断.txt", header + diagnosticReportText() + "\n");
        File zip = LogExport.zipLogs(this, entries);
        if (zip == null) {
            Toast.makeText(this, "日志打包失败", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Uri uri = MiniFileProvider.uriForFile(LogExport.DIR_NAME, zip);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.putExtra(Intent.EXTRA_SUBJECT, "净界日志：" + zip.getName());
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "分享日志包"));
        } catch (Exception e) {
            Toast.makeText(this, "分享失败，日志包在：" + zip.getAbsolutePath(),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 最近记录的纯文本版（日志包用），格式与界面显示一致。 */
    private String recentRecordsReportText() {
        StringBuilder sb = new StringBuilder();
        String detect = Prefs.getLastDetect(this);
        if (detect.isEmpty()) {
            sb.append("最近检测：暂无\n");
        } else {
            String[] parts = detect.split("\t", 3);
            if (parts.length == 3) {
                sb.append("最近检测：").append(appLabel(parts[0]))
                        .append(" · ").append(parts[1])
                        .append(" · ").append(parts[2]).append('\n');
            } else {
                sb.append("最近检测：").append(detect).append('\n');
            }
        }
        sb.append("累计跳过：").append(Prefs.getSkipCount(this)).append(" 次\n");
        String log = Prefs.getLog(this);
        if (log.isEmpty()) {
            sb.append("暂无记录。\n");
        } else {
            for (String line : log.split("\n")) {
                String[] parts = line.split("\t", 3);
                if (parts.length == 3) {
                    boolean install = parts[2].startsWith("自动安装");
                    sb.append(parts[0]).append("  ").append(appLabel(parts[1]))
                            .append("  「").append(parts[2]).append("」")
                            .append(!install && !Prefs.isAppSkipEnabled(this, parts[1])
                                    ? "（已关跳过）" : "")
                            .append('\n');
                } else {
                    sb.append(line).append('\n');
                }
            }
        }
        return sb.toString();
    }

    /** 标题行摘要随勾选实时更新，收起时也能看到已勾几项。 */
    private void updateCleanupHeader() {
        if (cleanupHeader == null) return;
        int checked = 0;
        for (CheckBox check : cleanupChecks.values()) {
            if (check.isChecked()) checked++;
        }
        cleanupHeader.setText("清理清单（已勾 " + checked + " 项）"
                + (cleanupExpanded ? " ▾" : " ▸"));
        cleanupHeader.setContentDescription(cleanupExpanded
                ? "清理清单已展开，点按收起" : "清理清单已收起，点按展开");
    }

    private void grantFromSettings(){
        if(ClockSeconds.hasDirectWritePermission(this)){refreshStatus();return;}
        if(Transport.setting(this,"adb_wifi_enabled")==0){
            openSettings(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),"请手动开启无线调试，再返回授权。已有配对可先连接测试。");
            return;
        }
        if(!Prefs.isAdbPaired(this)){
            selectTab(2);
            toast("请先在清理页配对，已有记录可先连接测试。");
            return;
        }
        runCleanupTask("直写授权",()->{
            boolean ok=AdbManager.get(this).requestDirectWrite() && ClockSeconds.hasDirectWritePermission(this);
            OperationState.updateProgress(100,ok?"已核验直写权限，服务绑定单独检查":"授权未确认，请查看清理日志");
            return ok;
        });
    }
    private void refreshStatus(){
        long now=android.os.SystemClock.elapsedRealtime();
        if(!fetching && (lastCheck==0||now-lastCheck>=3300)){
            lastCheck=now;
            fetching=true;
            final android.content.Context app=getApplicationContext();
            new Thread(()->{
                try{
                    String summary=Transport.summary(app);
                    runOnUiThread(()->{if(!isDestroyed()) transport=summary;});
                } finally {fetching=false;}
            },"jingjie-status").start();
        }
        Recovery.State s=KeepAlive.state(this);
        boolean active=s.running();
        statusText.setText(active?(Prefs.isEnabled(this)?"净界已绑定 · 自动跳过已开启":"净界已绑定 · 自动跳过已暂停")
                :!s.readable?"设置暂不可读":!s.listed?"无障碍名单中未发现净界":!s.master?"无障碍总开关关闭":"名单已启用，等待系统绑定");
        statusText.setTextColor(active?0xFF15803D:0xFFB91C1C);
        String report=s.detail()+"\n"+KeepAlive.diagnostic(this);
        if(keepAliveStatusText!=null){
            keepAliveStatusText.setText(report+"\n电池优化豁免 "+(KeepAlive.isBatteryUnrestricted(this)?"已允许":"未允许")
                +" · 前台监测 "+(KeepAliveService.running?"运行中":Prefs.isKeepAliveForeground(this)?"暂未运行":"未选择")+"\n"+transport);
            directGrantButton.setVisibility(s.granted?View.GONE:View.VISIBLE);
            directGrantButton.setEnabled(!OperationState.isBusy());
        }
        if(homeStatusText!=null)homeStatusText.setText(report+"\n"+transport+"\n累计跳过 "+Prefs.getSkipCount(this)+" 次");
    }

    private void refreshDiagnostic() {
        if (diagnosticText == null) return;
        diagnosticText.setText(diagnosticReportText());
    }

    /** 诊断区纯文本（界面显示与 3.7 日志包共用同一份，避免两处格式漂移）。 */
    private String diagnosticReportText() {
        String started = Prefs.getServiceStarted(this);
        StringBuilder sb = new StringBuilder();
        sb.append("版本：").append(appVersionName()).append('\n');
        sb.append("服务最近启动：")
                .append(started.isEmpty() ? "未记录（服务尚未启动）" : started)
                .append('\n');
        sb.append("强力模式：")
                .append(Prefs.isStrongModeEnabled(this) ? "开" : "关")
                .append('\n');
        sb.append(KeepAlive.state(this).detail()).append("\n").append(KeepAlive.diagnostic(this))
                .append("\n").append(KeepAlive.history(this)).append("\n").append(transport).append("\n");
        sb.append("最近会话（最多 8 次）：");
        String diag = Prefs.getDiagnosticLog(this);
        int diagCount = diag.isEmpty() ? 0 : diag.split("\n").length;
        diagnosticSummary = "最近会话 " + diagCount + " 次"
                + " · 强力模式" + (Prefs.isStrongModeEnabled(this) ? "开" : "关");
        updateDiagnosticHeader();
        if (diag.isEmpty()) {
            sb.append("\n暂无记录。打开一个带开屏广告的 App 后再回来看。");
        } else {
            for (String line : diag.split("\n")) {
                String[] p = line.split("\t", 11);
                if (p.length == 11) {
                    // v3.6 格式：多一列点击触发路径
                    sb.append('\n').append(p[0]).append("  ").append(appLabel(p[1]))
                            .append("（").append(p[3]).append("）\n")
                            .append("页面 ").append(p[2])
                            .append(" · 首次节点 ").append("-1".equals(p[4]) ? "未扫描" : p[4])
                            .append(" · 广告标签 ").append(p[5])
                            .append(" · 跳过候选 ").append(p[6])
                            .append(" · 强力点 ").append(p[7])
                            .append(" · 盲点 ").append(p[8])
                            .append(" · ").append(p[9])
                            .append("\n点击路径：").append(p[10]);
                } else if (p.length == 10) {
                    // v2.0 格式：时间 包名 Activity 类型 节点数 标签 候选 强力 盲点 结果
                    sb.append('\n').append(p[0]).append("  ").append(appLabel(p[1]))
                            .append("（").append(p[3]).append("）\n")
                            .append("页面 ").append(p[2])
                            .append(" · 首次节点 ").append("-1".equals(p[4]) ? "未扫描" : p[4])
                            .append(" · 广告标签 ").append(p[5])
                            .append(" · 跳过候选 ").append(p[6])
                            .append(" · 强力点 ").append(p[7])
                            .append(" · 盲点 ").append(p[8])
                            .append(" · ").append(p[9]);
                } else if (p.length == 9) {
                    // v1.8 旧格式（无 Activity 字段）
                    sb.append('\n').append(p[0]).append("  ").append(appLabel(p[1]))
                            .append("（").append(p[2]).append("）\n")
                            .append("首次节点 ").append("-1".equals(p[3]) ? "未扫描" : p[3])
                            .append(" · 广告标签 ").append(p[4])
                            .append(" · 跳过候选 ").append(p[5])
                            .append(" · 强力点 ").append(p[6])
                            .append(" · 盲点 ").append(p[7])
                            .append(" · ").append(p[8]);
                } else {
                    sb.append('\n').append(line);
                }
            }
        }
        return sb.toString();
    }

    private String appVersionName() {
        try {
            String version = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            return version == null ? "5.4" : version;
        } catch (Exception e) {
            return "5.4";
        }
    }

    private void refreshLog() {
        // 最近一次检测状态：打开任何 App 后回来就能看到服务有没有在跑、
        // 检测结果是什么（已跳过 / 已点右上角 / 未找到跳过按钮）。
        String detect = Prefs.getLastDetect(this);
        if (detect.isEmpty()) {
            detectText.setText("最近检测：暂无（打开一个 App 后再回来看）");
        } else {
            String[] parts = detect.split("\t", 3);
            if (parts.length == 3) {
                detectText.setText("最近检测：" + appLabel(parts[0]) + " · " + parts[1]
                        + " · " + parts[2]);
            } else {
                detectText.setText("最近检测：" + detect);
            }
        }
        countText.setText("累计跳过：" + Prefs.getSkipCount(this) + " 次");
        updateRecentHeader();
        logListLayout.removeAllViews();
        String log = Prefs.getLog(this);
        if (log.isEmpty()) {
            logListLayout.addView(body("暂无记录。打开一个带开屏广告的 App 试试。"));
            return;
        }
        for (String line : log.split("\n")) {
            String[] parts = line.split("\t", 3);
            TextView row = body("");
            if (parts.length == 3) {
                final String pkg = parts[1];
                boolean install = parts[2].startsWith("自动安装");
                row.setText(parts[0] + "  " + appLabel(pkg)
                        + "  「" + parts[2] + "」"
                        + (!install && !Prefs.isAppSkipEnabled(this, pkg)
                        ? "（已关跳过）" : ""));
                if (!install) {
                    row.setClickable(true);
                    row.setLongClickable(true);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            promptToggleAppSkip(pkg);
                        }
                    });
                    row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override
                        public boolean onLongClick(View v) {
                            promptToggleAppSkip(pkg);
                            return true;
                        }
                    });
                }
            } else {
                row.setText(line);
            }
            logListLayout.addView(row);
        }
    }

    private boolean isServiceEnabled() {
        return KeepAlive.state(this).running();
    }

    private void openSettings(Intent intent, String hint) {
        try {
            startActivity(intent);
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "打不开这个设置页，请手动到系统设置里找", Toast.LENGTH_LONG).show();
        }
    }

    /** 开发者选项是否已开启（连点版本号 7 次后系统置位）。 */
    private boolean isDeveloperOptionsEnabled() {
        try {
            return Settings.Global.getInt(getContentResolver(),
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView title(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(24);
        tv.setTextColor(COLOR_BLUE);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(1));
        return tv;
    }

    private TextView subtitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        // 4.2 口号 14→16sp，与标题/LOGO 高度协调
        tv.setTextSize(16);
        tv.setTextColor(COLOR_ORANGE);
        tv.setLetterSpacing(0.12f);
        tv.setPadding(0, 0, 0, 0);
        return tv;
    }

    private TextView section(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(18);
        tv.setTextColor(COLOR_BLUE);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(16), 0, dp(6));
        tv.setTag("jingjie-section");
        return tv;
    }

    private TextView body(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTextColor(0xFF374151);
        tv.setLineSpacing(0, 1.25f);
        tv.setPadding(0, dp(3), 0, dp(6));
        return tv;
    }

    private TextView small(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(0xFF6B7280);
        tv.setLineSpacing(0, 1.25f);
        tv.setPadding(0, dp(2), 0, dp(6));
        return tv;
    }

    private Button button(String text) {
        return makeButton(text, false);
    }

    /** 主操作按钮：橙底白字（开始配对/连接测试/一键清理/一键打包等）。 */
    private Button primaryButton(String text) {
        return makeButton(text, true);
    }

    private Button makeButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        styleButton(b, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }
}
