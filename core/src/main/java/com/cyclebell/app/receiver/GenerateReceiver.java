package com.cyclebell.app.receiver;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.cyclebell.app.scheduler.CalendarSync;
import com.cyclebell.app.scheduler.ChecklistGenerator;

import java.util.Calendar;

/**
 * 每天 0:05 触发：生成当日清单 + 注册明天的闹钟（链式，APP 被杀也继续）。
 * 链式注册保证：哪怕 APP 长期不开，闹钟也会每天自己续上。
 */
public class GenerateReceiver extends BroadcastReceiver {

    public static final String ACTION_GENERATE = "com.cyclebell.GENERATE";

    @Override
    public void onReceive(Context c, Intent intent) {
        ChecklistGenerator.ensureTodayGenerated(c);
        CalendarSync.syncAll(c);   // 每日滚动续期系统日程窗口
        scheduleNext(c);
    }

    /** 注册明天 0:05 的生成闹钟 */
    public static void scheduleNext(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Calendar next = Calendar.getInstance();
        next.add(Calendar.DAY_OF_MONTH, 1);
        next.set(Calendar.HOUR_OF_DAY, 0);
        next.set(Calendar.MINUTE, 5);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);

        Intent i = new Intent(c, GenerateReceiver.class);
        i.setAction(ACTION_GENERATE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 777001, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (Build.VERSION.SDK_INT >= 23) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
        } else {
            am.setExact(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
        }
    }

    /** App 打开时确保链式闹钟存在（幂等） */
    public static void ensureScheduled(Context c) {
        scheduleNext(c);
    }
}
