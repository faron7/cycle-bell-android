package com.cyclebell.app.scheduler;

import android.content.Context;

import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * 保存「事项清单 / 提醒」时，只与今日清单对照并按需局部重置。
 *
 * 口径：
 *  - 今日清单按事项清单（templateId）存一份快照，日历事件按提醒 + 日期 + 时间点存一条。
 *  - 事项清单保存：仅当今日已有该清单快照且事项条目发生变化时，询问是否重置今日事项清单；
 *    确认后只重建该清单的今日快照并刷新关联提醒的日历标题/备注，不改日历时间、不动其它清单。
 *  - 提醒保存（换了事项清单）：询问是否重置今日事项清单；确认后删除旧清单的今日快照
 *    （若今日已无其它提醒关联旧清单），并按新清单生成今日快照。
 *  - 提醒保存（只改日期/时间）：今天仍命中 → 不弹窗、不改今日清单，只改日历对应时间；
 *    今天不再命中 → 询问是否重置今日事项清单，确认后删除今日该提醒对应的事项清单。
 */
public class TodayChangeHandler {

    /** 今日该事项清单的快照是否存在、且事项条目与编辑后的内容不同（只看条目，不看完成状态） */
    public static boolean templateTodayItemsChanged(Context c, TemplateStore.Template t) {
        if (c == null || t == null || t.id <= 0) return false;
        ChecklistStore.Checklist cl = ChecklistStore.of(c, t.id, ChecklistStore.todayKey());
        if (cl == null) return false;
        List<String> snapshot = new ArrayList<>();
        for (ChecklistStore.CheckItem it : cl.items) {
            snapshot.add(it.name == null ? "" : it.name);
        }
        List<String> edited = t.items == null ? Collections.emptyList() : t.items;
        return !snapshot.equals(edited);
    }

    /** 事项清单保存落盘（resetToday=true 时只重建该清单的今日快照） */
    public static void saveTemplate(Context c, TemplateStore.Template t, boolean resetToday) {
        TemplateStore.save(c, t);
        // 只重排关联提醒的闹钟，不删当日日历事件（避免改时间）
        ReminderScheduler.rescheduleTemplateAlarmsOnly(c, t.id);
        String today = ChecklistStore.todayKey();
        if (resetToday) {
            ChecklistStore.deleteTodayOf(c, t.id);
            ChecklistGenerator.ensureTodayGenerated(c);
        }
        // 同步日历标题与备注（不改时间；含名称变更、未重置的情况）
        CalendarSync.refreshEventsForTemplate(c, t.id, today);
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    /** 提醒是否换了关联的事项清单 */
    public static boolean reminderTemplateChanged(ReminderStore.Reminder old, ReminderStore.Reminder r) {
        return old != null && r != null && old.templateId != r.templateId;
    }

    /** 提醒的计划（日期规则/时间点/启用/排除已完成）是否有变化 */
    public static boolean reminderPlanChanged(ReminderStore.Reminder old, ReminderStore.Reminder r) {
        if (old == null || r == null) return false;
        if (old.type != r.type || old.weekMode != r.weekMode || old.weekdays != r.weekdays
                || old.monthModes != r.monthModes || old.holidayMode != r.holidayMode
                || old.enabled != r.enabled || old.excludeCompleted != r.excludeCompleted) return true;
        List<String> a = old.times == null ? Collections.emptyList() : new ArrayList<>(old.times);
        List<String> b = r.times == null ? Collections.emptyList() : new ArrayList<>(r.times);
        Collections.sort(a);
        Collections.sort(b);
        return !a.equals(b);
    }

    /** 该提醒在今天的日期规则下是否仍命中 */
    public static boolean matchesToday(ReminderStore.Reminder r) {
        if (r == null || !r.enabled) return false;
        return r.matchesDay(Calendar.getInstance(), ChecklistStore.todayKey());
    }

    /** 提醒保存落盘（resetToday 仅在确认重置时为 true） */
    public static void saveReminder(Context c, ReminderStore.Reminder old,
                                    ReminderStore.Reminder r, boolean resetToday) {
        if (old == null) {
            ReminderStore.save(c, r);
            ReminderScheduler.syncReminder(c, r);
            ChecklistGenerator.ensureTodayGenerated(c);
            return;
        }
        String today = ChecklistStore.todayKey();
        Calendar cal = Calendar.getInstance();
        boolean sameTemplate = (old.templateId == r.templateId);
        boolean stillToday = matchesToday(r);

        ReminderStore.save(c, r);

        if (!sameTemplate) {
            // 换了事项清单：当日日历按新提醒重建 + 重排闹钟
            ReminderScheduler.syncReminder(c, r);
            if (resetToday) {
                if (!hasOtherActiveReminderForTemplate(c, old.templateId, r.id, cal, today)) {
                    ChecklistStore.deleteTodayOf(c, old.templateId);
                }
                ChecklistStore.deleteTodayOf(c, r.templateId);
                ChecklistGenerator.ensureTodayGenerated(c);
            }
        } else if (stillToday) {
            // 今天仍命中：不改今日清单、只改日历对应时间 + 重排闹钟
            ReminderScheduler.rescheduleOne(c, r);
            if (old.important != r.important) {
                // 重要提醒标记变化需重建当日事件才能生效
                CalendarSync.syncReminder(c, r);
            } else {
                CalendarSync.updateReminderEventsForToday(c, old, r, today, cal);
            }
        } else {
            // 今天不再命中：清除当日旧日历事件；确认后删除今日该提醒对应的事项清单
            ReminderScheduler.rescheduleOne(c, r);
            CalendarSync.syncReminder(c, r);
            if (resetToday && !hasOtherActiveReminderForTemplate(c, old.templateId, r.id, cal, today)) {
                ChecklistStore.deleteTodayOf(c, old.templateId);
            }
        }
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    /** 今日是否还有其它启用的提醒命中该事项清单 */
    private static boolean hasOtherActiveReminderForTemplate(Context c, long templateId,
                                                             long excludeId, Calendar cal, String dateKey) {
        for (ReminderStore.Reminder other : ReminderStore.load(c)) {
            if (other.id == excludeId || other.templateId != templateId || !other.enabled) continue;
            if (other.matchesDay(cal, dateKey)) return true;
        }
        return false;
    }
}
