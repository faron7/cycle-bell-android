package com.cyclebell.app.ai;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机自动检查更新（仅接口版有网络能力）：
 * 每个开机周期最多查一次 GitHub；发现新版发一条静默通知（不响铃），
 * 点通知回主界面弹出更新对话框。连不上时静默失败，不打扰用户。
 */
public class BootUpdateReceiver extends BroadcastReceiver {

    private static long lastBootCheck = 0;

    @Override
    public void onReceive(Context c, Intent intent) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastBootCheck < 60_000L) return;   // 同一开机周期内只查一次
        lastBootCheck = now;

        AiUpdateBridge bridge = new AiUpdateBridge(c);
        bridge.checkForUpdate(() -> {
            String current = com.cyclebell.app.BuildConfigWrapper.versionName(c);
            if (bridge.hasUpdate()) {
                new NotificationHelper(c)
                        .showUpdateFound(c.getString(com.cyclebell.app.R.string.update_found_title,
                                bridge.latestVersion()));
            }
        });
    }
}
