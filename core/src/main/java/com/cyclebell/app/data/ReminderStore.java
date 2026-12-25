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
 * 独立提醒存储（v0.03 起提醒与事项清单解耦，提醒管理拥有自己的新建/编辑页）。
 *
 * 提醒规则：
 *  - 提醒类型：周循环 / 月循环
 *  - 周循环日期：每日 / 指定星期（星期一至星期日可多选）/ 法定休息日 / 工作日
 *  - 月循环日期（多选 bitmask）：每月 1 日 / 每月前 3 日 / 每月前 5 日 / 每月 15 日 / 每月最后 5 日 / 每月最后 3 日 / 每月最后 1 日
 *  - 节假日设置：不限制 / 法定休息日不提醒 / 仅法定休息日提醒
 *  - 提醒时间：最多 5 个不重复的 HH:mm（24 小时制）
 *  - 关联事项清单、重要提醒（系统日历 hwext_alert_type / agenda_info）
 *
 * 每条提醒还会持久化系统日历事件映射 calEventMap：
 * 键 = yyyyMMdd_HHmm，值 = CalendarProvider 的 eventId，
 * 勾选/取消勾选清单事项时据此精准更新对应日程的描述。
 */
public class ReminderStore {

    public static final int TYPE_DAY = 0;     // 日循环（每日/工作日/法定休息日）
    public static final int TYPE_WEEK = 1;   // 周循环（全选 + 周一至周日多选）
    public static final int TYPE_MONTH = 2;   // 月循环（7 个选项多选）

    public static final int WEEK_DAILY = 0;    // 每日
    public static final int WEEK_SELECTED = 1; // 指定星期
    public static final int WEEK_REST = 2;     // 法定休息日
    public static final int WEEK_WORK = 3;     // 工作日

    public static final int MONTH_START = 0;   // 每月 1 日（bit0）
    public static final int MONTH_FIRST3 = 1;  // 每月前 3 日（bit1）
    public static final int MONTH_FIRST5 = 2;  // 每月前 5 日（bit2）
    public static final int MONTH_MID = 3;     // 每月 15 日（bit3）
    public static final int MONTH_LAST5 = 4;   // 每月最后 5 日（bit4）
    public static final int MONTH_LAST3 = 5;   // 每月最后 3 日（bit5）
    public static final int MONTH_END = 6;     // 每月最后 1 日（bit6）

    public static final int HOLIDAY_NONE = 0;  // 不限制（按所选日期）
    public static final int HOLIDAY_WORK = 1;  // 法定休息日不提醒
    public static final int HOLIDAY_REST = 2;  // 仅法定休息日提醒

    public static final String[] WEEK_NAMES = {"星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"};

    public static class Reminder {
        public long id;
        public int type = TYPE_DAY;
        public int weekMode = WEEK_DAILY;
        public int weekdays = 0;                       // bit0=周一 .. bit6=周日
        public int monthModes = 1 << MONTH_START;       // bitmask: bit0=每月1日,bit1=前3日,bit2=前5日,bit3=15日,bit4=最后5日,bit5=最后3日,bit6=最后1日
        public int holidayMode = HOLIDAY_NONE;
        public List<String> times = new ArrayList<>(); // "HH:mm"，最多 5 个、不重复
        public long templateId;
        public boolean important = true;
        public boolean enabled = true;
        public String calEventMap = "";                // JSON: {"yyyyMMdd_HHmm": eventId}
        public long createdAt = 0;
        public boolean excludeCompleted = true;       // 月循环：已完成事项本月不再提醒

        /** 指定日期是否命中这条提醒的循环规则与节假日设置 */
        public boolean matchesDay(Calendar c, String dateKey) {
            boolean hit;
            if (type == TYPE_MONTH) {
                int day = c.get(Calendar.DAY_OF_MONTH);
                int max = c.getActualMaximum(Calendar.DAY_OF_MONTH);
                if ((monthModes & (1 << MONTH_START)) != 0 && day == 1) return true;
                if ((monthModes & (1 << MONTH_FIRST3)) != 0 && day >= 1 && day <= 3) return true;
                if ((monthModes & (1 << MONTH_FIRST5)) != 0 && day >= 1 && day <= 5) return true;
                if ((monthModes & (1 << MONTH_MID)) != 0 && day == 15) return true;
                if ((monthModes & (1 << MONTH_LAST5)) != 0 && day >= max - 4 && day <= max) return true;
                if ((monthModes & (1 << MONTH_LAST3)) != 0 && day >= max - 2 && day <= max) return true;
                if ((monthModes & (1 << MONTH_END)) != 0 && day == max) return true;
                return false;
            } else if (type == TYPE_WEEK) {
                int dow = c.get(Calendar.DAY_OF_WEEK); // 1=星期日..7=星期六
                int idx = (dow == Calendar.SUNDAY) ? 6 : dow - 2;
                hit = (weekdays & (1 << idx)) != 0;
            } else {
                switch (weekMode) {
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
                StringBuilder sb = new StringBuilder("每月");
                boolean first = true;
                if ((monthModes & (1 << MONTH_START)) != 0) { sb.append(" 1 日"); first = false; }
                if ((monthModes & (1 << MONTH_FIRST3)) != 0) { if (!first) sb.append("、"); sb.append("前 3 日"); first = false; }
                if ((monthModes & (1 << MONTH_FIRST5)) != 0) { if (!first) sb.append("、"); sb.append("前 5 日"); first = false; }
                if ((monthModes & (1 << MONTH_MID)) != 0) { if (!first) sb.append("、"); sb.append("15 日"); first = false; }
                if ((monthModes & (1 << MONTH_LAST5)) != 0) { if (!first) sb.append("、"); sb.append("最后 5 日"); first = false; }
                if ((monthModes & (1 << MONTH_LAST3)) != 0) { if (!first) sb.append("、"); sb.append("最后 3 日"); first = false; }
                if ((monthModes & (1 << MONTH_END)) != 0) { if (!first) sb.append("、"); sb.append("最后 1 日"); first = false; }
                if (first) sb.append("（未选择）");
                return sb.toString();
            }
            if (type == TYPE_WEEK) {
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
            switch (weekMode) {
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
            String tn = t == null ? "（事项清单已删除）" : t.name;
            String hl = holidayLabel();
            return tn + " · " + dayLabel() + " " + timesLabel()
                    + (hl.isEmpty() ? "" : " · " + hl)
                    + (important ? " · 重要提醒" : "");
        }
    }

    private static final String FILE = "reminders.json";
    private static final String PREFS = "reminder_store_meta";
    private static final String K_MIGRATED = "migrated_from_templates_v03";
    private static final String K_MIGRATED_TYPE = "migrated_type_v025";

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static List<Reminder> load(Context c) {
        migrateIfNeeded(c);
        migrateTypeV25(c);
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
                // 向后兼容：旧 monthMode(0/1/2) → 新 monthModes bitmask
                if (o.has("monthModes")) {
                    rm.monthModes = o.optInt("monthModes", 1 << MONTH_START);
                } else {
                    int old = o.optInt("monthMode", 0);
                    rm.monthModes = (old == 1) ? (1 << MONTH_MID) : (old == 2) ? (1 << MONTH_END) : (1 << MONTH_START);
                }
                rm.holidayMode = o.optInt("holidayMode", HOLIDAY_NONE);
                rm.templateId = o.optLong("templateId", 0);
                rm.important = o.optBoolean("important", true);
                rm.enabled = o.optBoolean("enabled", true);
                rm.calEventMap = o.optString("calEventMap", "");
                rm.createdAt = o.optLong("createdAt", 0);
                rm.excludeCompleted = o.optBoolean("excludeCompleted", true);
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
                o.put("monthModes", r.monthModes);
                o.put("holidayMode", r.holidayMode);
                o.put("templateId", r.templateId);
                o.put("important", r.important);
                o.put("enabled", r.enabled);
                o.put("calEventMap", r.calEventMap == null ? "" : r.calEventMap);
                o.put("createdAt", r.createdAt);
                o.put("excludeCompleted", r.excludeCompleted);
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

    /** 删除某事项清单关联的全部提醒（事项清单删除时调用） */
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

    /** 一次性迁移 v0.02 及以前「事项清单内嵌提醒」到独立 reminders.json */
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
                if (old.weekday == 0) {
                    r.type = TYPE_DAY;
                    r.weekMode = WEEK_DAILY;
                    r.weekdays = 0x7F;
                } else {
                    r.type = TYPE_WEEK;
                    r.weekdays = (old.weekday == Calendar.SUNDAY ? (1 << 6) : (1 << (old.weekday - 2)));
                }
                r.monthModes = 1 << MONTH_START;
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

    /**
     * v0.25 类型迁移（一次性）：旧 type 0=周循环 → 0=日循环（weekMode=SELECTED 的转为 1=周循环保留星期选择）；
     * 旧 type 1=月循环 → 2=月循环。新数据 type 只取 0/1/2，迁移后不再重复执行。
     */
    private static void migrateTypeV25(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(K_MIGRATED_TYPE, false)) return;
        File f = file(c);
        if (!f.exists()) { sp.edit().putBoolean(K_MIGRATED_TYPE, true).apply(); return; }
        try {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            try (FileInputStream in = new FileInputStream(f)) {
                while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            }
            JSONArray arr = new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            JSONArray out = new JSONArray();
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                int t = o.optInt("type", 0);
                if (t == 1) {
                    o.put("type", TYPE_MONTH); changed = true;
                } else if (t == 0 && o.optInt("weekMode", 0) == WEEK_SELECTED) {
                    o.put("type", TYPE_WEEK); changed = true;
                }
                out.put(o);
            }
            if (changed) {
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(out.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {
        }
        sp.edit().putBoolean(K_MIGRATED_TYPE, true).apply();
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
