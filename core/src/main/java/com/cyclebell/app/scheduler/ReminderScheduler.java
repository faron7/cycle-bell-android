package com.cyclebell.app.scheduler;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.receiver.ReminderReceiver;
import com.cyclebell.app.ui.RingActivity;

import java.util.Calendar;
import java.util.List;

/**
 * 提醒调度（v0.03）：独立提醒 + 每提醒最多 5 个不重复时间点。
 *  - 主闹钟 setAlarmClock（系统级，不受 Doze 限制）
 *  - 备闹钟 setExactAndAllowWhileIdle（国产 ROM 兜底）
 *  - 系统日历由 CalendarSync 按循环规则展开成独立日程（含未完成事项描述）
 *  - 到点确认后链式注册下一次触发
 */
public class ReminderScheduler {

    public static final String ACTION_BACKUP = "com.cyclebell.FIRE_BACKUP";

    /** 精确闹钟权限（Android 12+） */
    public static boolean canExact(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        }
        return true;
    }

    public static void openExactSettings(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(android.net.Uri.parse("package:" + c.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        }
    }

    /** 计算某条提醒、某个时间点（HH:mm）从 now 起下一次触发时间 */
    public static long nextFireTime(ReminderStore.Reminder r, String hhmm, long now) {
        if (r == null || hhmm == null || !hhmm.contains(":")) return Long.MAX_VALUE;
        String[] p = hhmm.split(":");
        int hour, minute;
        try {
            hour = Integer.parseInt(p[0]);
            minute = Integer.parseInt(p[1]);
        } catch (Exception e) {
            return Long.MAX_VALUE;
        }
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(now);
        base.set(Calendar.HOUR_OF_DAY, 0);
        base.set(Calendar.MINUTE, 0);
        base.set(Calendar.SECOND, 0);
        base.set(Calendar.MILLISECOND, 0);

        int maxDays = (r.type == ReminderStore.TYPE_MONTH) ? 62 : 30;
        for (int d = 0; d <= maxDays; d++) {
            Calendar day = (Calendar) base.clone();
            day.add(Calendar.DAY_OF_MONTH, d);
            String dateKey = ChecklistStore.keyOf(day.getTimeInMillis());
            if (!r.matchesDay(day, dateKey)) continue;
            Calendar at = (Calendar) day.clone();
            at.set(Calendar.HOUR_OF_DAY, hour);
            at.set(Calendar.MINUTE, minute);
            long ms = at.getTimeInMillis();
            if (ms > now) return ms;
        }
        return Long.MAX_VALUE;
    }

    private static PendingIntent receiverIntent(Context c, long reminderId, int timeIdx, String action) {
        Intent i = new Intent(c, ReminderReceiver.class);
        i.setAction(action);
        i.putExtra(ReminderReceiver.EXTRA_REMINDER_ID, reminderId);
        i.putExtra(ReminderReceiver.EXTRA_TIME_IDX, timeIdx);
        int base = (int) ((reminderId % 1000000) * 10 + timeIdx) + 100000;
        int reqCode = ReminderReceiver.ACTION_FIRE.equals(action) ? base : base + 5000000;
        return PendingIntent.getBroadcast(c, reqCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 取消某条提醒全部时间点的闹钟 */
    public static void cancel(Context c, long reminderId) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int idx = 0; idx < 5; idx++) {
            am.cancel(receiverIntent(c, reminderId, idx, ReminderReceiver.ACTION_FIRE));
            am.cancel(receiverIntent(c, reminderId, idx, ACTION_BACKUP));
        }
    }

    /** 注册某条提醒某一个时间点的下一次触发（主 + 备双保险） */
    private static void scheduleOne(Context c, ReminderStore.Reminder r, int timeIdx) {
        if (!canExact(c)) return;
        String hhmm = r.times.get(timeIdx);
        long at = nextFireTime(r, hhmm, System.currentTimeMillis());
        if (at == Long.MAX_VALUE) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        PendingIntent main = receiverIntent(c, r.id, timeIdx, ReminderReceiver.ACTION_FIRE);
        Intent show = new Intent(c, RingActivity.class);
        show.putExtra(RingActivity.EXTRA_REMINDER_ID, r.id);
        show.putExtra(ReminderReceiver.EXTRA_TIME_IDX, timeIdx);
        show.putExtra(RingActivity.EXTRA_AT, at);
        show.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int showCode = (int) ((r.id % 1000000) * 10 + timeIdx) + 2000000;
        PendingIntent showPi = PendingIntent.getActivity(c, showCode, show,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showPi), main);

        PendingIntent backup = receiverIntent(c, r.id, timeIdx, ACTION_BACKUP);
        if (Build.VERSION.SDK_INT >= 23) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, backup);
        } else {
            am.setExact(AlarmManager.RTC_WAKEUP, at, backup);
        }
    }

    /** 只重排某条提醒的闹钟，不触碰系统日历（时间仅变更时用） */
    public static void rescheduleOne(Context c, ReminderStore.Reminder r) {
        if (r == null) return;
        cancel(c, r.id);
        if (r.enabled) {
            for (int i = 0; i < r.times.size() && i < 5; i++) {
                scheduleOne(c, r, i);
            }
        }
    }

    /** 只重排某事项清单关联提醒的闹钟，不触碰系统日历 */
    public static void rescheduleTemplateAlarmsOnly(Context c, long templateId) {
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            if (r.templateId == templateId) rescheduleOne(c, r);
        }
    }

    /** 保存/编辑/启用状态变化后：重排闹钟 + 同步系统日历（先删旧再写新） */
    public static void syncReminder(Context c, ReminderStore.Reminder r) {
        if (r == null) return;
        rescheduleOne(c, r);
        CalendarSync.syncReminder(c, r);
    }

    /** 删除一条提醒：取消闹钟 + 清系统日历 */
    public static void removeReminder(Context c, long reminderId) {
        ReminderStore.Reminder r = ReminderStore.get(c, reminderId);
        cancel(c, reminderId);
        if (r != null) CalendarSync.deleteReminderEvents(c, r);
        ReminderStore.delete(c, reminderId);
    }

    /**
     * 删除模板：仅删除模板本身。
     * 已生成的清单与系统日历日程保留不动（同步删除是删除提醒时该干的活）。
     */
    public static void removeTemplate(Context c, long templateId) {
        TemplateStore.delete(c, templateId);
    }

    /** 模板编辑/保存后：重排该模板关联的提醒 */
    public static void rescheduleTemplate(Context c, long templateId) {
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            if (r.templateId == templateId) syncReminder(c, r);
        }
    }

    /** 全量重注册：开机 / 时间变化 / App 启动 */
    public static void rescheduleAll(Context c) {
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            cancel(c, r.id);
            if (r.enabled && canExact(c)) {
                for (int i = 0; i < r.times.size() && i < 5; i++) {
                    scheduleOne(c, r, i);
                }
            }
        }
        CalendarSync.syncAll(c);
    }
}
