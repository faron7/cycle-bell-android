package com.cyclebell.app.data;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * 独立提醒存储（v0.03 起提醒与模板解耦，提醒管理拥有自己的新建/编辑页）。
 *
 * 提醒规则：
 *  - 提醒类型：周循环 / 月循环
 *  - 周循环日期：每日 / 指定星期（星期一至星期日可多选）/ 法定休息日 / 工作日
 *  - 月循环日期：每月 1 日 / 每月 15 日 / 每月最后一日
 *  - 节假日设置：不限制 / 法定休息日不提醒 / 仅法定休息日提醒
 *  - 提醒时间：最多 5 个不重复的 HH:mm（24 小时制）
 *  - 关联模板、重要提醒（系统日历 hwext_alert_type / agenda_info）
 *
 * 每条提醒还会持久化系统日历事件映射 calEventMap：
 * 键 = yyyyMMdd_HHmm，值 = CalendarProvider 的 eventId，
 * 勾选/取消勾选清单事项时据此精准更新对应日程的描述。
 */
public class ReminderStore {

    public static final int TYPE_WEEK = 0;
    public static final int TYPE_MONTH = 1;

    public static final int WEEK_DAILY = 0;    // 每日
    public static final int WEEK_SELECTED = 1; // 指定星期
    public static final int WEEK_REST = 2;     // 法定休息日
    public static final int WEEK_WORK = 3;     // 工作日

    public static final int MONTH_START = 0;   // 每月 1 日
    public static final int MONTH_MID = 1;     // 每月 15 日
    public static final int MONTH_END = 2;     // 每月最后一日

    public static final int HOLIDAY_NONE = 0;  // 不限制（按所选日期）
    public static final int HOLIDAY_WORK = 1;  // 法定休息日不提醒
    public static final int HOLIDAY_REST = 2;  // 仅法定休息日提醒

    public static final String[] WEEK_NAMES = {"星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};

    public static class Reminder {
        public long id;
        public int type = TYPE_WEEK;
        public int weekMode = WEEK_DAILY;
        public int weekdays = 0;                       // bit0=周一 .. bit6=周日
        public int monthMode = MONTH_START;
        public int holidayMode = HOLIDAY_NONE;
        public List<String> times = new ArrayList<>(); // "HH:mm"，最多 5 个、不重复
        public long templateId;
        public boolean important = true;
        public boolean enabled = true;
        public String calEventMap = "";                // JSON: {"yyyyMMdd_HHmm": eventId}
        public long createdAt = 0;

        /** 指定日期是否命中这条提醒的循环规则与节假日设置 */
        public boolean matchesDay(Calendar c, String dateKey) {
            boolean hit;
            if (type == TYPE_MONTH) {
                int day = c.get(Calendar.DAY_OF_MONTH);
                int max = c.getActualMaximum(Calendar.DAY_OF_MONTH);
                switch (monthMode) {
                    case MONTH_MID: hit = day == 15; break;
                    case MONTH_END: hit = day == max; break;
                    default: hit = day == 1; break;
                }
            } else {
                switch (weekMode) {
                    case WEEK_SELECTED: {
                        int dow = c.get(Calendar.DAY_OF_WEEK); // 1=星期日..7=星期六
                        int idx = (dow == Calendar.SUNDAY) ? 6 : dow - 2;
                        hit = (weekdays & (1 << idx)) != 0;
                        break;
                    }
                    case WEEK_REST: hit = HolidayUtil.isRestDay(dateKey); break;
                    case WEEK_WORK: hit = HolidayUtil.isWorkDay(dateKey); break;
                    default: hit = true; break;
                }
            }
            if (!hit) return false;
            switch (holidayMode) {
                case HOLIDAY_WORK: return HolidayUtil.isWorkDay(dateKey);
                case HOLIDAY_REST: return HolidayUtil.isRestDay(dateKey);
                default: return true;
            }
        }

        /** 日期规则文案 */
        public String dayLabel() {
            if (type == TYPE_MONTH) {
                switch (monthMode) {
                    case MONTH_MID: return "每月 15 日";
                    case MONTH_END: return "每月最后一日";
                    default: return "每月 1 日";
                }
            }
            switch (weekMode) {
                case WEEK_SELECTED: {
                    if (weekdays == 0) return "未选择星期";
                    if (weekdays == 0x7F) return "每日";
                    StringBuilder sb = new StringBuilder("每星期");
                    for (int i = 0; i < 7; i++) {
                        if ((weekdays & (1 << i)) != 0) {
                            if (sb.length() > 3) sb.append("、");
                            sb.append(WEEK_NAMES[i].substring(2));
                        }
                    }
                    return sb.toString();
                }
                case WEEK_REST: return "法定休息日";
                case WEEK_WORK: return "工作日";
                default: return "每日";
            }
        }

        /** 节假日设置文案 */
        public String holidayLabel() {
            switch (holidayMode) {
                case HOLIDAY_WORK: return "法定休息日不提醒";
                case HOLIDAY_REST: return "仅法定休息日提醒";
                default: return "";
            }
        }

        public String timesLabel() {
            if (times == null || times.isEmpty()) return "未设置时间";
            List<String> sorted = new ArrayList<>(times);
            Collections.sort(sorted);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < sorted.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(sorted.get(i));
            }
            return sb.toString();
        }

        public String summary(Context c) {
            TemplateStore.Template t = TemplateStore.get(c, templateId);
            String tn = t == null ? "（模板已删除）" : t.name;
            String hl = holidayLabel();
            return tn + " · " + dayLabel() + " " + timesLabel()
                    + (hl.isEmpty() ? "" : " · " + hl)
                    + (important ? " · 重要提醒" : "");
        }
    }

    private static final String FILE = "reminders.json";
    private static final String PREFS = "reminder_store_meta";
    private static final String K_MIGRATED = "migrated_from_templates_v03";

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static List<Reminder> load(Context c) {
        migrateIfNeeded(c);
        File f = file(c);
        List<Reminder> list = new ArrayList<>();
        if (!f.exists()) return list;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            JSONArray arr = new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Reminder rm = new Reminder();
                rm.id = o.getLong("id");
                rm.type = o.optInt("type", TYPE_WEEK);
                rm.weekMode = o.optInt("weekMode", WEEK_DAILY);
                rm.weekdays = o.optInt("weekdays", 0);
                rm.monthMode = o.optInt("monthMode", MONTH_START);
                rm.holidayMode = o.optInt("holidayMode", HOLIDAY_NONE);
                rm.templateId = o.optLong("templateId", 0);
                rm.important = o.optBoolean("important", true);
                rm.enabled = o.optBoolean("enabled", true);
                rm.calEventMap = o.optString("calEventMap", "");
                rm.createdAt = o.optLong("createdAt", 0);
                JSONArray ts = o.optJSONArray("times");
                if (ts != null) for (int k = 0; k < ts.length() && k < 5; k++) rm.times.add(ts.getString(k));
                list.add(rm);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void save(Context c, List<Reminder> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Reminder r : list) {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("type", r.type);
                o.put("weekMode", r.weekMode);
                o.put("weekdays", r.weekdays);
                o.put("monthMode", r.monthMode);
                o.put("holidayMode", r.holidayMode);
                o.put("templateId", r.templateId);
                o.put("important", r.important);
                o.put("enabled", r.enabled);
                o.put("calEventMap", r.calEventMap == null ? "" : r.calEventMap);
                o.put("createdAt", r.createdAt);
                JSONArray ts = new JSONArray();
                if (r.times != null) for (String s : r.times) ts.put(s);
                o.put("times", ts);
                arr.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static long save(Context c, Reminder r) {
        List<Reminder> list = load(c);
        if (r.id <= 0) {
            long maxId = 0;
            for (Reminder x : list) if (x.id > maxId) maxId = x.id;
            r.id = Math.max(System.currentTimeMillis(), maxId + 1);
            r.createdAt = System.currentTimeMillis();
        }
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == r.id) { list.set(i, r); found = true; break; }
        }
        if (!found) list.add(r);
        save(c, list);
        return r.id;
    }

    public static Reminder get(Context c, long id) {
        for (Reminder r : load(c)) if (r.id == id) return r;
        return null;
    }

    public static void delete(Context c, long id) {
        List<Reminder> list = load(c);
        list.removeIf(r -> r.id == id);
        save(c, list);
    }

    /** 删除某模板关联的全部提醒（模板删除时调用） */
    public static List<Reminder> deleteForTemplate(Context c, long templateId) {
        List<Reminder> all = load(c);
        List<Reminder> removed = new ArrayList<>();
        List<Reminder> kept = new ArrayList<>();
        for (Reminder r : all) {
            if (r.templateId == templateId) removed.add(r);
            else kept.add(r);
        }
        save(c, kept);
        return removed;
    }

    /** 一次性迁移 v0.02 及以前「模板内嵌提醒」到独立 reminders.json */
    private static void migrateIfNeeded(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(K_MIGRATED, false)) return;
        sp.edit().putBoolean(K_MIGRATED, true).apply();
        if (file(c).exists()) return;

        List<Reminder> out = new ArrayList<>();
        long nextId = System.currentTimeMillis();
        for (TemplateStore.Template t : TemplateStore.load(c)) {
            if (t.reminders == null) continue;
            for (TemplateStore.Reminder old : t.reminders) {
                Reminder r = new Reminder();
                r.id = nextId++;
                r.type = TYPE_WEEK;
                r.weekMode = (old.weekday == 0) ? WEEK_DAILY : WEEK_SELECTED;
                r.weekdays = (old.weekday == 0) ? 0x7F
                        : (old.weekday == Calendar.SUNDAY ? (1 << 6) : (1 << (old.weekday - 2)));
                r.monthMode = MONTH_START;
                r.times.add(String.format("%02d:%02d", old.hour, old.minute));
                r.templateId = t.id;
                r.enabled = old.enabled;
                r.important = true;
                r.createdAt = System.currentTimeMillis();
                out.add(r);
            }
        }
        save(c, out);
    }

    /** 从 calEventMap 取出某日期某时间对应的日历事件 ID */
    public static long eventIdOf(Reminder r, String dateKey, String hhmm) {
        if (r == null || r.calEventMap == null || r.calEventMap.isEmpty()) return -1;
        try {
            JSONObject o = new JSONObject(r.calEventMap);
            return o.optLong(dateKey + "_" + hhmm, -1);
        } catch (Exception e) {
            return -1;
        }
    }

    /** 写回一条日历事件映射 */
    public static void putEventId(Context c, long reminderId, String dateKey, String hhmm, long eventId) {
        Reminder r = get(c, reminderId);
        if (r == null) return;
        try {
            JSONObject o = (r.calEventMap == null || r.calEventMap.isEmpty())
                    ? new JSONObject() : new JSONObject(r.calEventMap);
            o.put(dateKey + "_" + hhmm, eventId);
            r.calEventMap = o.toString();
            save(c, r);
        } catch (Exception ignored) {
        }
    }

    /** 取出某条提醒的全部 eventId（用于删除/重建） */
    public static List<Long> allEventIds(Reminder r) {
        List<Long> out = new ArrayList<>();
        if (r == null || r.calEventMap == null || r.calEventMap.isEmpty()) return out;
        try {
            JSONObject o = new JSONObject(r.calEventMap);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                long id = o.optLong(it.next(), -1);
                if (id > 0) out.add(id);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 清空映射（日历事件已删除时调用） */
    public static void clearEventMap(Context c, long reminderId) {
        Reminder r = get(c, reminderId);
        if (r == null) return;
        r.calEventMap = "";
        save(c, r);
    }
}
