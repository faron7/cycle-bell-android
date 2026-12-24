package com.cyclebell.app.spi;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 「AI 操作中」锁定状态机（接口版专用）。
 *
 * 目的：AI 通过接口改模板 / 清单 / 提醒时，手机上不能再同时改同一份数据，否则两边互相覆盖。
 * 规则：
 *   · 用户点「打开接口服务」→ 会话生效（{@link #sessionStarted()}），此后 AI 请求才会上锁；
 *   · 任一通过三重校验的接口请求 → 上锁（盖全屏遮罩、手机端不可操作）；
 *   · AI 停止请求满 {@link #IDLE_UNLOCK_MS} 秒（视为做完）→ 自动解锁；
 *   · 用户在遮罩上点「结束 AI 会话」或点「关闭并停止服务」→ 立即解锁并停服务；
 *   · 接口服务停止（含密钥连续错 8 次自动关闭）→ 立即解锁。
 *
 * 状态字段在接口线程同步置位，界面刷新一律抛到主线程；界面可随时注册/注销监听器。
 */
public final class ApiLock {

    /** 界面监听：锁定状态变化时回调（主线程） */
    public interface Listener {
        void onApiLockChanged(boolean locked);
    }

    /** AI 静默多久算它做完了（毫秒） */
    public static final long IDLE_UNLOCK_MS = 60_000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile boolean locked = false;
    private static volatile boolean sessionActive = false;
    private static volatile long lastRequestElapsed = 0L;
    private static volatile String lastAction = "";
    private static volatile long lastActionAt = 0L;

    /** 静默计时：到时仍未收到新请求就解锁，否则按剩余时长重新排一次 */
    private static final Runnable IDLE_CHECK = new Runnable() {
        @Override
        public void run() {
            if (!locked) return;
            long idle = SystemClock.elapsedRealtime() - lastRequestElapsed;
            if (idle >= IDLE_UNLOCK_MS - 500L) {
                unlock("idle");
            } else {
                MAIN.postDelayed(this, Math.max(2000L, IDLE_UNLOCK_MS - idle));
            }
        }
    };

    private ApiLock() {}

    // ==================== 由接口层调用 ====================

    /** 接口会话开启 → 之后的请求才允许上锁；立刻置位，避免与首个请求竞态 */
    public static void sessionStarted() {
        sessionActive = true;
        MAIN.post(() -> sessionActive = true);
    }

    /**
     * 接口收到一次「通过全部校验」的请求：上锁并刷新「最近操作」。
     * action 允许为空（为空则只刷新静默计时，不改文案）。
     */
    public static void noteRequest(String action) {
        if (!sessionActive) return;
        lastRequestElapsed = SystemClock.elapsedRealtime();
        if (action != null && !action.isEmpty()) {
            lastAction = action;
            lastActionAt = System.currentTimeMillis();
        }
        locked = true;
        MAIN.post(() -> {
            if (!locked) return;
            MAIN.removeCallbacks(IDLE_CHECK);
            MAIN.postDelayed(IDLE_CHECK, IDLE_UNLOCK_MS);
            dispatch();
        });
    }

    /** 接口服务停止（用户点停止 / 密钥错误过多 / 重新开启会话前）→ 立即解锁 */
    public static void sessionStopped() {
        sessionActive = false;
        MAIN.post(() -> {
            sessionActive = false;
            unlock("stopped");
        });
    }

    /** 用户在遮罩上点「结束 AI 会话」→ 立即解锁（调用方负责停服务） */
    public static void forceUnlock() {
        MAIN.post(() -> unlock("manual"));
    }

    // ==================== 给界面读的状态 ====================

    public static boolean isLocked() {
        return locked;
    }

    public static String lastAction() {
        return lastAction;
    }

    public static long lastActionAt() {
        return lastActionAt;
    }

    /** 距离自动解锁还剩多少毫秒（已锁定时才有意义） */
    public static long idleRemainMs() {
        if (!locked) return 0L;
        long idle = SystemClock.elapsedRealtime() - lastRequestElapsed;
        return Math.max(0L, IDLE_UNLOCK_MS - idle);
    }

    // ==================== 监听器 ====================

    public static void addListener(Listener l) {
        if (l == null) return;
        LISTENERS.addIfAbsent(l);
        // 新界面接入时立即对齐一次当前状态（主线程回调）
        MAIN.post(() -> l.onApiLockChanged(locked));
    }

    public static void removeListener(Listener l) {
        if (l != null) LISTENERS.remove(l);
    }

    // ==================== 内部 ====================

    /** 只在主线程调用 */
    private static void unlock(String reason) {
        MAIN.removeCallbacks(IDLE_CHECK);
        boolean was = locked;
        locked = false;
        if (!"idle".equals(reason)) {
            lastAction = "";
            lastActionAt = 0L;
        }
        if (was) dispatch();
    }

    /** 只在主线程调用 */
    private static void dispatch() {
        for (Listener l : LISTENERS) {
            try {
                l.onApiLockChanged(locked);
            } catch (Exception ignored) {
            }
        }
    }
}
