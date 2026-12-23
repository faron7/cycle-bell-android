package com.cyclebell.app.scheduler;

import android.content.Context;

import com.cyclebell.app.calendar.CalendarBridge;
import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.HolidayUtil;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * 系统日程同步（v0.03）：
 *  - 每条提醒按循环规则在未来窗口内逐次展开成独立日程（而非 RRULE），
 *    这样勾选/取消勾选某天的事项时，可以只更新那一天的日程描述，
 *    保证系统日程与 APP 双提醒显示的「未完成事项」始终一致。
 *  - 每周窗口 30 天，每月窗口 62 天；App 打开 / 开机 / 每日 0:05 会滚动续期。
 *  - 删除/修改提醒时按 calEventMap 精准删除旧事件，避免重复日程。
 */
public class CalendarSync {

    private static final int WEEKLY_DAYS = 30;
    private static final int MONTHLY_DAYS = 62;

    /** 生成某条提醒的日程描述：模板对应日期清单中的「未完成事项」 */
    public static String buildPendingDesc(Context c, ReminderStore.Reminder r, String dateKey) {
        ChecklistStore.Checklist cl = findChecklist(c, r.templateId, dateKey);
        TemplateStore.Template t = TemplateStore.get(c, r.templateId);
        String name = t == null ? "（模板已删除）" : t.name;
        StringBuilder sb = new StringBuilder();
        sb.append("「事不忘」· 模板：").append(name).append("\n");
        sb.append(HolidayUtil.friendlyLabel(dateKey)).append(" 未完成事项：\n");
        if (cl == null) {
            // 该日清单还没生成：按模板事项预览（实际到点时清单已生成，会由勾选同步改写）
            if (t != null && t.items != null && !t.items.isEmpty()) {
                for (String s : t.items) sb.append("· ").append(s).append("\n");
            } else {
                sb.append("（暂无事项）\n");
            }
        } else {
            int pending = 0;
            for (ChecklistStore.CheckItem it : cl.items) {
                if (!it.done) {
                    sb.append("· ").append(it.name).append("\n");
                    pending++;
                }
            }
            if (pending == 0) sb.append("（当日事项已全部完成）\n");
        }
        sb.append("提醒时间：").append(r.timesLabel()).append(r.important ? " · 重要提醒" : "");
        return sb.toString();
    }

    private static ChecklistStore.Checklist findChecklist(Context c, long templateId, String dateKey) {
        for (ChecklistStore.Checklist cl : ChecklistStore.load(c)) {
            if (cl.templateId == templateId && dateKey.equals(cl.dateKey)) return cl;
        }
        return null;
    }

    /** 删除一条提醒的全部系统日程（ID 优先，标题前缀兜底） */
    public static void deleteReminderEvents(Context c, ReminderStore.Reminder r) {
        if (r == null) return;
        List<Long> ids = ReminderStore.allEventIds(r);
        CalendarBridge.deleteEventsByIds(c, ids);
        ReminderStore.clearEventMap(c, r.id);
        // 仅当映射为空（老数据丢失 ID）时按标题兜底，避免误删同模板其它提醒
        if (ids.isEmpty()) {
            TemplateStore.Template t = TemplateStore.get(c, r.templateId);
            if (t != null && !t.name.isEmpty()) CalendarBridge.deleteByTitle(c, t.name + " ");
        }
    }

    /**
     * 重建一条提醒在未来窗口内的系统日程，返回写入数量。
     * 先删旧再写新，保证修改/删除后日程同步。
     */
    public static int syncReminder(Context c, ReminderStore.Reminder r) {
        if (r == null) return 0;
        // 先清掉旧事件（按 ID，不影响同模板其它提醒）
        CalendarBridge.deleteEventsByIds(c, ReminderStore.allEventIds(r));
        ReminderStore.clearEventMap(c, r.id);
        if (!r.enabled || !CalendarBridge.hasWritePermission(c)) return 0;

        TemplateStore.Template t = TemplateStore.get(c, r.templateId);
        if (t == null) return 0;

        int days = (r.type == ReminderStore.TYPE_MONTH) ? MONTHLY_DAYS : WEEKLY_DAYS;
        long now = System.currentTimeMillis();
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(now);
        base.set(Calendar.HOUR_OF_DAY, 0);
        base.set(Calendar.MINUTE, 0);
        base.set(Calendar.SECOND, 0);
        base.set(Calendar.MILLISECOND, 0);

        List<String> times = r.times;
        Collections.sort(times);
        int written = 0;
        for (int d = 0; d <= days; d++) {
            Calendar day = (Calendar) base.clone();
            day.add(Calendar.DAY_OF_MONTH, d);
            String dateKey = ChecklistStore.keyOf(day.getTimeInMillis());
            if (!r.matchesDay(day, dateKey)) continue;
            for (String hhmm : times) {
                String[] parts = hhmm.split(":");
                if (parts.length != 2) continue;
                Calendar at = (Calendar) day.clone();
                at.set(Calendar.HOUR_OF_DAY, Integer.parseInt(parts[0]));
                at.set(Calendar.MINUTE, Integer.parseInt(parts[1]));
                long startMs = at.getTimeInMillis();
                if (startMs <= now) continue; // 过去的时间不写（日历会立刻弹）

                String title = CalendarBridge.TAG_PREFIX + t.name + " " + hhmm;
                String desc = buildPendingDesc(c, r, dateKey);
                long evId = CalendarBridge.writeEvent(c, title, desc, startMs, r.important);
                if (evId > 0) {
                    ReminderStore.putEventId(c, r.id, dateKey, hhmm, evId);
                    written++;
                }
            }
        }
        return written;
    }

    /** App 打开 / 开机 / 每日 0:05 滚动续期：重建所有启用提醒的日程 */
    public static void syncAll(Context c) {
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            syncReminder(c, r);
        }
    }

    /**
     * 勾选/取消勾选后：更新该日期对应日程的描述（只改描述，不删提醒、不改时间）。
     * 系统日历弹出时显示的就是最新的「未完成事项」。
     */
    public static void updateForChecklist(Context c, ChecklistStore.Checklist cl) {
        if (cl == null || !CalendarBridge.hasWritePermission(c)) return;
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            if (r.templateId != cl.templateId) continue;
            if (r.calEventMap == null || r.calEventMap.isEmpty()) continue;
            String freshDesc = null;
            for (String hhmm : r.times) {
                long evId = ReminderStore.eventIdOf(r, cl.dateKey, hhmm);
                if (evId <= 0) continue;
                if (freshDesc == null) freshDesc = buildPendingDesc(c, r, cl.dateKey);
                CalendarBridge.updateDescription(c, evId, freshDesc);
            }
        }
    }
}
