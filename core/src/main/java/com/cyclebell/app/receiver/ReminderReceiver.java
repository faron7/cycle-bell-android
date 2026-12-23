package com.cyclebell.app.receiver;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.service.RingService;

/**
 * 到点触发：双保险（主闹钟 ACTION_FIRE / 备闹钟 ACTION_BACKUP）任一到达即执行。
 * 1) 启动响铃前台服务（通知 + 铃声 + 振动）
 * 2) 主动拉起全屏提醒页（系统 show intent 未拉起时的兜底）
 */
public class ReminderReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.cyclebell.FIRE";
    public static final String ACTION_BACKUP = "com.cyclebell.FIRE_BACKUP";

    public static final String EXTRA_REMINDER_ID = "reminder_id";
    public static final String EXTRA_TIME_IDX = "time_idx";
    public static final String EXTRA_TEMPLATE_ID = "template_id";

    @Override
    public void onReceive(Context c, Intent intent) {
        long reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1);
        if (reminderId < 0) return;
        ReminderStore.Reminder r = ReminderStore.get(c, reminderId);
        if (r == null || !r.enabled) return;
        int timeIdx = intent.getIntExtra(EXTRA_TIME_IDX, 0);

        Intent svc = new Intent(c, RingService.class);
        svc.putExtra(EXTRA_REMINDER_ID, reminderId);
        svc.putExtra(EXTRA_TEMPLATE_ID, r.templateId);
        svc.putExtra(EXTRA_TIME_IDX, timeIdx);
        if (Build.VERSION.SDK_INT >= 26) {
            c.startForegroundService(svc);
        } else {
            c.startService(svc);
        }

        Intent show = new Intent(c, com.cyclebell.app.ui.RingActivity.class);
        show.putExtra(EXTRA_REMINDER_ID, reminderId);
        show.putExtra(EXTRA_TEMPLATE_ID, r.templateId);
        show.putExtra(EXTRA_TIME_IDX, timeIdx);
        show.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            c.startActivity(show);
        } catch (Exception ignored) {
        }
    }

    /** 贪睡：N 分钟后用同一提醒再响一次（临时闹钟，不改动提醒规则） */
    public static void snooze(Context c, long reminderId, int timeIdx, long atMs) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(c, ReminderReceiver.class);
        i.setAction(ACTION_FIRE);
        i.putExtra(EXTRA_REMINDER_ID, reminderId);
        i.putExtra(EXTRA_TIME_IDX, timeIdx);
        int code = (int) ((reminderId % 1000000) * 10 + timeIdx) + 6000000;
        PendingIntent pi = PendingIntent.getBroadcast(c, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (Build.VERSION.SDK_INT >= 23) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
        } else {
            am.setExact(AlarmManager.RTC_WAKEUP, atMs, pi);
        }
    }
}
