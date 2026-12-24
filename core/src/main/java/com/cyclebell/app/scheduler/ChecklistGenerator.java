package com.cyclebell.app.scheduler;

import android.content.Context;

import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/**
 * 清单生成器：按「提醒」驱动生成当日清单快照。
 *
 * 规则：某条启用的提醒（已选择模板）若按提醒设置的日期（周循环：每日/指定星期/工作日/法定休息日；
 * 月循环：每月 1 日/15 日/最后一日，叠加节假日设置）命中当天，则为它关联的模板生成当天一份清单；
 * 同一模板同一天只生成一份（多个提醒命中不重复生成）。
 *
 * 触发点：
 *  1. GenerateReceiver（每天 0:05 由闹钟触发）
 *  2. App 打开时（ensureTodayGenerated，补生成）
 *  3. 开机 / 时间变化（BootReceiver 调用）
 */
public class ChecklistGenerator {

    /** 为今天生成所有该生成的清单（幂等：已生成的不重复生成） */
    public static void ensureTodayGenerated(Context c) {
        generateFor(c, Calendar.getInstance(), ChecklistStore.todayKey());
        // 清理未来日期的清单（旧 syncReminder 可能生成了未来日期的数据）
        ChecklistStore.pruneFuture(c);
        // 顺带清理过期清单（保留 30 天）
        ChecklistStore.pruneOld(c, 30);
    }

    /** 为指定日期生成（补生成历史日期用） */
    public static void generateForDate(Context c, long millis) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(millis);
        generateFor(c, cal, ChecklistStore.keyOf(millis));
    }

    private static void generateFor(Context c, Calendar cal, String dateKey) {
        if (c == null || cal == null || dateKey == null) return;
        Set<Long> handled = new HashSet<>();
        Set<Long> allCompleted = new HashSet<>(); // 模板全完成 → 跳过清单和日程
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            if (r == null || !r.enabled) continue;
            if (r.templateId <= 0) continue;
            if (!r.matchesDay(cal, dateKey)) continue;          // 按提醒的日期规则判断
            TemplateStore.Template t = TemplateStore.get(c, r.templateId);
            if (t == null) continue;
            // 清单：同模板同一天只生成一份（多个提醒命中不重复生成）
            if (handled.add(r.templateId)) {
                if (ChecklistStore.of(c, t.id, dateKey) == null) { // 该日已生成则不重复
                    // 月循环/周循环 + 已完成事项不再提醒：查同月/同周更早日期已完成的事项
                    boolean exclude = r.excludeCompleted
                            && (r.type == ReminderStore.TYPE_MONTH || r.type == ReminderStore.TYPE_WEEK);
                    if (exclude && !t.items.isEmpty()) {
                        Set<String> completed = r.type == ReminderStore.TYPE_MONTH
                                ? ChecklistStore.findCompletedItemsInMonth(c, t.id, dateKey)
                                : ChecklistStore.findCompletedItemsInWeek(c, t.id, dateKey);
                        if (completed.containsAll(t.items)) {
                            allCompleted.add(t.id); // 全部完成 → 跳过清单和日程
                        } else {
                            ChecklistStore.addSnapshotFiltered(c, t, dateKey, completed);
                        }
                    } else {
                        ChecklistStore.addSnapshot(c, t, dateKey);
                    }
                }
            }
            // v0.16: 日历事件按提醒创建（每个提醒各自一条，不依赖 handled）
            if (!allCompleted.contains(r.templateId)) {
                CalendarSync.ensureEventForDate(c, r, dateKey, cal);
            }
        }
    }
}
