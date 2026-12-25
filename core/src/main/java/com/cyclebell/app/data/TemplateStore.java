package com.cyclebell.app.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * 模板存储（JSON 文件）。
 *
 * 模板 = 一天要做的事项清单模板（事项名，可无限项）+ 自动生成规则 + 提醒列表（最多 5 个）。
 * 生成的当日清单是「快照」：生成时把模板的事项复制一份，之后模板怎么改都不影响已生成的清单。
 *
 * 提醒规则（Reminder）：
 *  - weekday：Calendar.DAY_OF_WEEK（1=周日…7=周六），0 = 每天
 *  - freq：0=每天提醒；1=除法定休息日（工作日才提醒）；2=仅法定休息日（休息日才提醒）
 */
public class TemplateStore {

    public static class Reminder {
        public int hour = 8;        // 0-23
        public int minute = 0;      // 0-59
        public int weekday = 0;     // 0=每天；1..7 = Calendar.DAY_OF_WEEK
        public int freq = 0;        // 0 每天 / 1 除法定休息日 / 2 仅法定休息日
        public boolean enabled = true;
        public long calEventId = 0; // 运行时：系统日历兜底事件 ID（持久化以便删除）

        public Reminder() {}

        public Reminder(int hour, int minute, int weekday, int freq) {
            this.hour = hour;
            this.minute = minute;
            this.weekday = weekday;
            this.freq = freq;
        }

        public String label(Context c) {
            return freqLabel(freq) + " · " + weekLabel(c, weekday) + " " +
                    String.format("%02d:%02d", hour, minute);
        }

        public String shortLabel(Context c) {
            return weekLabel(c, weekday) + " " + String.format("%02d:%02d", hour, minute);
        }
    }

    public static String freqLabel(int freq) {
        switch (freq) {
            case 1: return "工作日";
            case 2: return "法定休息日";
            default: return "每日";
        }
    }

    public static String weekLabel(Context c, int weekday) {
        if (weekday == 0) return "每日";
        String[] names = {"", "星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
        return names[weekday];
    }

    /** 模板 */
    public static class Template {
        public long id;
        public String name = "";
        public List<String> items = new ArrayList<>();        // 事项名（无限项）
        public boolean autoGenerate = true;                  // 自动生成清单（强制开启，不可关闭）
        public int genWeekday = Calendar.MONDAY;             // 自动生成清单的星期（Calendar.DAY_OF_WEEK）
        public List<Reminder> reminders = new ArrayList<>(); // 最多 5 个

        public Template() {}

        public int reminderCount() {
            return reminders == null ? 0 : reminders.size();
        }
    }

    private static final String FILE = "templates.json";

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static List<Template> load(Context c) {
        File f = file(c);
        List<Template> list = new ArrayList<>();
        if (!f.exists()) return list;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            JSONArray arr = new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Template t = new Template();
                t.id = o.getLong("id");
                t.name = o.optString("name", "");
                JSONArray items = o.optJSONArray("items");
                if (items != null) for (int k = 0; k < items.length(); k++) t.items.add(items.getString(k));
                t.autoGenerate = true; // 强制自动生成，兼容旧数据里曾关闭的记录
                t.genWeekday = o.optInt("genWeekday", Calendar.MONDAY);
                JSONArray rems = o.optJSONArray("reminders");
                if (rems != null) for (int k = 0; k < rems.length(); k++) {
                    JSONObject ro = rems.getJSONObject(k);
                    Reminder rm = new Reminder();
                    rm.hour = ro.optInt("hour", 8);
                    rm.minute = ro.optInt("minute", 0);
                    rm.weekday = ro.optInt("weekday", 0);
                    rm.freq = ro.optInt("freq", 0);
                    rm.enabled = ro.optBoolean("enabled", true);
                    rm.calEventId = ro.optLong("calEventId", 0);
                    t.reminders.add(rm);
                }
                list.add(t);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void save(Context c, List<Template> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Template t : list) {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("name", t.name == null ? "" : t.name);
                JSONArray items = new JSONArray();
                if (t.items != null) for (String s : t.items) items.put(s == null ? "" : s);
                o.put("items", items);
                o.put("autoGenerate", t.autoGenerate);
                o.put("genWeekday", t.genWeekday);
                JSONArray rems = new JSONArray();
                if (t.reminders != null) for (Reminder r : t.reminders) {
                    JSONObject ro = new JSONObject();
                    ro.put("hour", r.hour);
                    ro.put("minute", r.minute);
                    ro.put("weekday", r.weekday);
                    ro.put("freq", r.freq);
                    ro.put("enabled", r.enabled);
                    ro.put("calEventId", r.calEventId);
                    rems.put(ro);
                }
                o.put("reminders", rems);
                arr.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static long save(Context c, Template t) {
        // 名称唯一兜底：同名不同 id 的模板拒绝写入（恢复按名称覆盖依赖此约束）
        if (findByName(c, t == null ? "" : t.name, t == null ? 0 : t.id) != null) return -1;
        List<Template> list = load(c);
        if (t.id <= 0) {
            long maxId = 0;
            for (Template x : list) if (x.id > maxId) maxId = x.id;
            t.id = Math.max(System.currentTimeMillis(), maxId + 1);
        }
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == t.id) { list.set(i, t); found = true; break; }
        }
        if (!found) list.add(t);
        save(c, list);
        return t.id;
    }

    public static Template get(Context c, long id) {
        for (Template t : load(c)) if (t.id == id) return t;
        return null;
    }

    /** 按名称查模板（excludeId > 0 时排除自身，用于编辑页同名校验） */
    public static Template findByName(Context c, String name, long excludeId) {
        if (name == null) return null;
        String key = name.trim();
        for (Template t : load(c)) {
            if (t.id != excludeId && key.equals(t.name == null ? "" : t.name.trim())) return t;
        }
        return null;
    }

    public static void delete(Context c, long id) {
        List<Template> list = load(c);
        list.removeIf(t -> t.id == id);
        save(c, list);
    }

    /** 扁平化：所有模板的全部提醒（提醒管理页用） */
    public static List<ReminderRef> allReminders(Context c) {
        List<ReminderRef> out = new ArrayList<>();
        for (Template t : load(c)) {
            if (t.reminders == null) continue;
            for (Reminder r : t.reminders) out.add(new ReminderRef(t.id, t.name, r));
        }
        return out;
    }

    public static class ReminderRef {
        public long templateId;
        public String templateName;
        public Reminder reminder;

        public ReminderRef(long templateId, String templateName, Reminder reminder) {
            this.templateId = templateId;
            this.templateName = templateName;
            this.reminder = reminder;
        }
    }
}
