package com.cyclebell.app.spi;

import java.util.ArrayList;
import java.util.List;

/**
 * 「AI 操作中」锁定状态：接口版处理 AI 请求期间，界面进入锁定态——
 * 手机上盖一层遮罩、不能点也不能改，防止人和 AI 同时写同一份数据；
 * 停止请求 60 秒后自动解锁。
 */
public final class ApiLock {

    public interface Listener {
        void onLockChanged(boolean locked);
    }

    private static boolean locked = false;
    private static long lastRequestMs = 0;
    private static final List<Listener> listeners = new ArrayList<>();

    private ApiLock() {}

    public static boolean isLocked() {
        return locked;
    }

    /** 接口版每次处理请求时调用：置锁定 + 刷新静默计时 */
    public static void touchRequest() {
        locked = true;
        lastRequestMs = System.currentTimeMillis();
        notifyChanged();
    }

    /** 60 秒无请求 → 自动解锁（由接口版的定时器轮询调用） */
    public static void maybeUnlock() {
        if (locked && System.currentTimeMillis() - lastRequestMs > 60_000L) {
            locked = false;
            notifyChanged();
        }
    }

    public static void forceUnlock() {
        locked = false;
        notifyChanged();
    }

    public static void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public static void removeListener(Listener l) {
        listeners.remove(l);
    }

    private static void notifyChanged() {
        for (Listener l : new ArrayList<>(listeners)) l.onLockChanged(locked);
    }
}
