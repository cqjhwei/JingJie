package com.az.skipad;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 配对 / 连接 / 扫描 / 清理 / 还原共用的单任务状态与确定性进度。
 *
 * 用户触发的配对和清理任务必须互斥，
 * 否则可能同时操作同一个 ADB 连接。进度不是转圈动画：配对按发现端口、
 * 提交配对码、发现连接端口、连接验证等阶段推进，清理/还原按清单项数
 * 推进，扫描按连接、读取渠道、筛选整理推进。主界面轮询这里的状态，
 * 在系统广告清理区顶部显示进度条、百分比与当前阶段；任务结束后保留
 * 完成/失败状态，直到下一次任务开始。
 */
final class OperationState {

    static final int STATE_IDLE = 0;
    static final int STATE_RUNNING = 1;
    static final int STATE_SUCCESS = 2;
    static final int STATE_FAILURE = 3;

    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static volatile String label = "";
    private static volatile String stage = "尚未执行配对或清理";
    private static volatile int percent;
    private static volatile int state = STATE_IDLE;
    private static volatile long startedAtMs;

    private OperationState() {
    }

    /** 尝试开始一项操作；已有操作在跑时返回 false，不排队、不重复执行。 */
    static boolean tryBegin(String operationLabel) {
        if (!BUSY.compareAndSet(false, true)) return false;
        label = operationLabel == null ? "操作" : operationLabel;
        stage = label + "准备中…";
        percent = 0;
        state = STATE_RUNNING;
        startedAtMs = System.currentTimeMillis();
        return true;
    }

    /**
     * 更新确定性进度。百分比只进不退（同一任务内），阶段文字可随时更新；
     * 这样连接已存在、阶段快速跳过时进度条也不会倒退。
     */
    static void updateProgress(int newPercent, String newStage) {
        if (state != STATE_RUNNING) return;
        int clamped = Math.max(0, Math.min(100, newPercent));
        if (clamped > percent) percent = clamped;
        if (newStage != null && !newStage.trim().isEmpty()) {
            stage = newStage;
        }
    }

    static void updateStage(String newStage) {
        updateProgress(percent, newStage);
    }

    /** 结束任务并保留完成/失败状态供界面显示。成功时进度定格 100%。 */
    static void finish(boolean success, String finalStage) {
        if (success) percent = 100;
        state = success ? STATE_SUCCESS : STATE_FAILURE;
        if (finalStage != null && !finalStage.trim().isEmpty()) {
            stage = finalStage;
        }
        BUSY.set(false);
    }

    static boolean isBusy() {
        return BUSY.get();
    }

    static String label() {
        return label;
    }

    static String stage() {
        return stage;
    }

    static int percent() {
        return percent;
    }

    static int state() {
        return state;
    }

    static long elapsedSeconds() {
        long started = startedAtMs;
        if (started <= 0L) return 0L;
        return Math.max(0L, (System.currentTimeMillis() - started) / 1000L);
    }
}
