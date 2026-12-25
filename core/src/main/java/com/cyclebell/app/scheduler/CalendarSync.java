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
 * 系统日程同步（v0.16 重构）：
 *  - 每条提醒按循环规则在未来窗口内逐次展开成独立日程（而非 RRULE），
 *    这样勾选/取消勾选某天的事项时，可以只更新那一天的日程描述，
 *    保证系统日程与 APP 双提醒显示的「未完成事项」始终一致。
 *  - v0.16 起：保存提醒时不再预创建日历事件；事件改为在每日清单生成时
 *    由 ChecklistGenerator 调用 ensureEventForDate 按需创建（一天一条）。
 *  - 删除/修改提醒时按 calEventMap 精准删除旧事件，避免重复日程。
 */
public class CalendarSync {

    /** 生成某条提醒的日程描述：事项清单对应日期清单中的「未完成事项」 */
    public static String buildPendingDesc(Context c, ReminderStore.Reminder r, String dateKey) {
        ChecklistStore.Checklist cl = findChecklist(c, r.templateId, dateKey);
        TemplateStore.Template t = TemplateStore.get(c, r.templateId);
        String name = t == null ? "（事项清单已删除）" : t.name;
        StringBuilder sb = new StringBuilder();
        sb.append("「事不忘」· 事项清单：").append(name).append("\n");
        sb.append(HolidayUtil.friendlyLabel(dateKey)).append(" 未完成事项：\n");
        if (cl == null) {
            // 该日清单还没生成：按事项清单事项预览（实际到点时清单已生成，会由勾选同步改写）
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
        // 仅当映射为空（老数据丢失 ID）时按标题兜底，避免误删同事项清单其它提醒
        if (ids.isEmpty()) {
            TemplateStore.Template t = TemplateStore.get(c, r.templateId);
            if (t != null && !t.name.isEmpty()) CalendarBridge.deleteByTitle(c, t.name + " ");
        }
    }

    /**
     * 保存/编辑提醒时同步本日的日历事件：先删当日旧事件，再按新设置重建
     * （提醒时间/描述/重要标记变更后，当日日程随之更新）。
     * 未来日期的日程不动，由每日 0:00 清单生成时按需创建（ChecklistGenerator → ensureEventForDate）。
     */
    public static int syncReminder(Context c, ReminderStore.Reminder r) {
        if (r == null || !CalendarBridge.hasWritePermission(c)) return 0;
        TemplateStore.Template t = TemplateStore.get(c, r.templateId);
        if (t == null) return 0;

        Calendar cal = Calendar.getInstance();
        String dateKey = ChecklistStore.keyOf(cal.getTimeInMillis());
        // ★ 无论启用与否，先清掉本日旧事件（禁用时不再重建；启用时按新设置重建）
        deleteEventsForDate(c, r, dateKey);
        if (!r.enabled || !r.matchesDay(cal, dateKey)) return 0;
        return ensureEventForDate(c, r, dateKey, cal);
    }

    /** 删除某条提醒在指定日期的日历事件（编辑提醒时只动当日，不影响其它日期） */
    public static void deleteEventsForDate(Context c, ReminderStore.Reminder r, String dateKey) {
        if (r == null || !CalendarBridge.hasWritePermission(c)
                || r.calEventMap == null || r.calEventMap.isEmpty()) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(r.calEventMap);
            List<Long> toDelete = new ArrayList<>();
            List<String> toRemove = new ArrayList<>();
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String key = it.next();
                if (key.length() >= 9 && key.substring(0, 8).equals(dateKey) && key.charAt(8) == '_') {
                    long evId = o.optLong(key, -1);
                    if (evId > 0) toDelete.add(evId);
                    toRemove.add(key);
                }
            }
            if (!toDelete.isEmpty()) CalendarBridge.deleteEventsByIds(c, toDelete);
            for (String k : toRemove) o.remove(k);
            r.calEventMap = o.toString();
            ReminderStore.save(c, r);
        } catch (Exception ignored) {
        }
    }

    /** v0.16: App 打开 / 开机 / 每日 0:05 —— 不再预创建日历事件（事件随清单生成）。 */
    public static void syncAll(Context c) {
        // no-op: events are created per-day by ChecklistGenerator.ensureEventForDate
    }

    /**
     * v0.16: 为某条提醒在指定日期创建日历事件（每日清单生成时调用）。
     * 每个时间点创建一条事件；已存在的（calEventMap 中有记录）不重复创建。
     * 过去时间不写（日历会立刻弹）。
     */
    public static int ensureEventForDate(Context c, ReminderStore.Reminder r, String dateKey, Calendar cal) {
        if (r == null || !r.enabled || !CalendarBridge.hasWritePermission(c)) return 0;
        TemplateStore.Template t = TemplateStore.get(c, r.templateId);
        if (t == null) return 0;

        List<String> times = new ArrayList<>(r.times);
        Collections.sort(times);
        long now = System.currentTimeMillis();
        int created = 0;
        for (String hhmm : times) {
            long existingId = ReminderStore.eventIdOf(r, dateKey, hhmm);
            if (existingId > 0) continue; // 已存在，跳过

            String[] parts = hhmm.split(":");
            if (parts.length != 2) continue;
            Calendar at = (Calendar) cal.clone();
            try {
                at.set(Calendar.HOUR_OF_DAY, Integer.parseInt(parts[0]));
                at.set(Calendar.MINUTE, Integer.parseInt(parts[1]));
            } catch (Exception e) {
                continue;
            }
            long startMs = at.getTimeInMillis();
            if (startMs <= now) continue; // 过去的时间不写（日历会立刻弹）

            String title = CalendarBridge.TAG_PREFIX + t.name + " " + hhmm;
            String desc = buildPendingDesc(c, r, dateKey);
            long evId = CalendarBridge.writeEvent(c, title, desc, startMs, r.important);
            if (evId > 0) {
                ReminderStore.putEventId(c, r.id, dateKey, hhmm, evId);
                created++;
            }
        }
        return created;
    }

    /**
     * v0.16: 删除某日期的所有日历事件（重置今日待办时调用）。
     * 遍历所有提醒的 calEventMap，删除匹配 dateKey 的事件并清空映射。
     */
    public static void deleteEventsForDate(Context c, String dateKey) {
        if (!CalendarBridge.hasWritePermission(c) || dateKey == null) return;
        for (ReminderStore.Reminder r : ReminderStore.load(c)) {
            if (r.calEventMap == null || r.calEventMap.isEmpty()) continue;
            try {
                org.json.JSONObject o = new org.json.JSONObject(r.calEventMap);
                List<Long> toDelete = new ArrayList<>();
                List<String> toRemove = new ArrayList<>();
                java.util.Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String key = it.next();
                    if (key.length() >= 9 && key.substring(0, 8).equals(dateKey) && key.charAt(8) == '_') {
                        long evId = o.optLong(key, -1);
                        if (evId > 0) toDelete.add(evId);
                        toRemove.add(key);
                    }
                }
                if (!toDelete.isEmpty()) CalendarBridge.deleteEventsByIds(c, toDelete);
                for (String k : toRemove) o.remove(k);
                r.calEventMap = o.toString();
                ReminderStore.save(c, r);
            } catch (Exception ignored) {
            }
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
