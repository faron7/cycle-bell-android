package com.cyclebell.app.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.scheduler.ReminderScheduler;

/**
 * 开机 / 时间变化 / 装新包：补生成当日清单 + 全量重注册提醒。
 * （AlarmManager 的闹钟在重启后全部丢失，必须重注册；系统日历事件仍在，照样兜底响铃）
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        ChecklistGenerator.ensureTodayGenerated(c);
        ReminderScheduler.rescheduleAll(c);
        GenerateReceiver.ensureScheduled(c);
    }
}
