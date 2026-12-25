package com.cyclebell.app.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.cyclebell.app.scheduler.ChecklistGenerator;

/**
 * 开机 / 时间变化 / 装新包：补生成当日清单 + 重注册每日生成闹钟。
 * （系统日历事件由系统日历持久化，重启后照样到点提醒）
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context c, Intent intent) {
        ChecklistGenerator.ensureTodayGenerated(c);
        GenerateReceiver.ensureScheduled(c);
    }
}
