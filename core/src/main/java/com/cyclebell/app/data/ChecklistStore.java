package com.cyclebell.app.data;

import android.content.Context;
import android.text.format.DateUtils;

import com.cyclebell.app.scheduler.CalendarSync;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 当日清单存储（JSON 文件）。
 *
 * 清单是「快照」：生成时把模板的事项复制一份（CheckItem{name, done}），
 * 之后模板怎么增删改都不影响已生成的清单。
 * 每个模板每天最多一份清单（dateKey = yyyyMMdd）。
 */
public class ChecklistStore {

    public static class CheckItem {
        public String name;
        public boolean done;

        public CheckItem(String name, boolean done) {
            this.name = name;
            this.done = done;
        }
    }

    public static class Checklist {
        public long id;
        public long templateId;
        public String dateKey;              // yyyyMMdd
        public List<CheckItem> items = new ArrayList<>();

        public Checklist() {}

        public int total() {
            return items == null ? 0 : items.size();
        }

        public int doneCount() {
            if (items == null) return 0;
            int n = 0;
            for (CheckItem it : items) if (it.done) n++;
            return n;
        }

        public boolean allDone() {
            return !items.isEmpty() && doneCount() == total();
        }
    }

    private static final String FILE = "checklists.json";
    private static final SimpleDateFormat KEY = new SimpleDateFormat("yyyyMMdd", Locale.CHINA);

    public static String todayKey() {
        synchronized (KEY) {
            return KEY.format(new Date());
        }
    }

    public static String keyOf(long millis) {
        synchronized (KEY) {
            return KEY.format(new Date(millis));
        }
    }

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static List<Checklist> load(Context c) {
        File f = file(c);
        List<Checklist> list = new ArrayList<>();
        if (!f.exists()) return list;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            JSONArray arr = new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Checklist cl = new Checklist();
                cl.id = o.getLong("id");
                cl.templateId = o.getLong("templateId");
                cl.dateKey = o.optString("dateKey", "");
                JSONArray items = o.optJSONArray("items");
                if (items != null) for (int k = 0; k < items.length(); k++) {
                    JSONObject io = items.getJSONObject(k);
                    cl.items.add(new CheckItem(io.optString("name", ""), io.optBoolean("done", false)));
                }
                list.add(cl);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void save(Context c, List<Checklist> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Checklist cl : list) {
                JSONObject o = new JSONObject();
                o.put("id", cl.id);
                o.put("templateId", cl.templateId);
                o.put("dateKey", cl.dateKey);
                JSONArray items = new JSONArray();
                if (cl.items != null) for (CheckItem it : cl.items) {
                    JSONObject io = new JSONObject();
                    io.put("name", it.name == null ? "" : it.name);
                    io.put("done", it.done);
                    items.put(io);
                }
                o.put("items", items);
                arr.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    /** 新增一份清单（快照模板事项）；返回清单 ID */
    public static long addSnapshot(Context c, TemplateStore.Template t, String dateKey) {
        Checklist cl = new Checklist();
        cl.templateId = t.id;
        cl.dateKey = dateKey;
        for (String name : t.items) cl.items.add(new CheckItem(name, false));
        List<Checklist> list = load(c);
        // 同模板同日只保留一份：覆盖旧清单（重新生成 = 新快照）
        list.removeIf(x -> x.templateId == t.id && dateKey.equals(x.dateKey));
        long maxId = 0;
        for (Checklist x : list) if (x.id > maxId) maxId = x.id;
        cl.id = Math.max(System.currentTimeMillis(), maxId + 1);
        list.add(cl);
        save(c, list);
        // 新快照生成 → 同步系统日程的未完成事项描述
        CalendarSync.updateForChecklist(c, cl);
        // 桌面组件同步刷新
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
        return cl.id;
    }

    /** 查同月更早日期已完成的的事项名（月循环 excludeCompleted 用） */
    public static Set<String> findCompletedItemsInMonth(Context c, long templateId, String dateKey) {
        String yearMonth = dateKey.substring(0, 6); // yyyyMM
        Set<String> completed = new HashSet<>();
        for (Checklist cl : load(c)) {
            if (cl.templateId != templateId) continue;
            if (cl.dateKey == null || cl.dateKey.length() < 6) continue;
            if (!cl.dateKey.startsWith(yearMonth)) continue;
            if (cl.dateKey.compareTo(dateKey) >= 0) continue; // 只取更早日期
            for (CheckItem it : cl.items) {
                if (it.done && it.name != null && !it.name.isEmpty()) {
                    completed.add(it.name);
                }
            }
        }
        return completed;
    }

    /** 查同一周（周一至周日）更早日期已完成的事项名（周循环 excludeCompleted 用） */
    public static Set<String> findCompletedItemsInWeek(Context c, long templateId, String dateKey) {
        long target = keyToMillis(dateKey);
        if (target < 0) return new HashSet<>();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(target);
        int dow = cal.get(Calendar.DAY_OF_WEEK); // 1=周日..7=周六
        int back = (dow - Calendar.MONDAY + 7) % 7; // 回到本周周一
        cal.add(Calendar.DAY_OF_MONTH, -back);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long weekStart = cal.getTimeInMillis();
        long weekEnd = weekStart + 7 * 24L * 3600 * 1000;
        Set<String> completed = new HashSet<>();
        for (Checklist cl : load(c)) {
            if (cl.templateId != templateId) continue;
            long ms = keyToMillis(cl.dateKey);
            if (ms < 0 || ms < weekStart || ms >= weekEnd) continue;
            if (ms >= target) continue; // 只取本周更早日期
            for (CheckItem it : cl.items) {
                if (it.done && it.name != null && !it.name.isEmpty()) {
                    completed.add(it.name);
                }
            }
        }
        return completed;
    }

    private static long keyToMillis(String dateKey) {
        if (dateKey == null || dateKey.length() != 8) return -1;
        try {
            return new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).parse(dateKey).getTime();
        } catch (Exception e) {
            return -1;
        }
    }

    /** 按排除集生成清单（排除已完成的事项）；返回清单 ID */
    public static long addSnapshotFiltered(Context c, TemplateStore.Template t, String dateKey, Set<String> excludeNames) {
        Checklist cl = new Checklist();
        cl.templateId = t.id;
        cl.dateKey = dateKey;
        for (String name : t.items) {
            if (excludeNames == null || !excludeNames.contains(name)) {
                cl.items.add(new CheckItem(name, false));
            }
        }
        List<Checklist> list = load(c);
        list.removeIf(x -> x.templateId == t.id && dateKey.equals(x.dateKey));
        long maxId = 0;
        for (Checklist x : list) if (x.id > maxId) maxId = x.id;
        cl.id = Math.max(System.currentTimeMillis(), maxId + 1);
        list.add(cl);
        save(c, list);
        CalendarSync.updateForChecklist(c, cl);
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
        return cl.id;
    }

    public static Checklist get(Context c, long id) {
        for (Checklist cl : load(c)) if (cl.id == id) return cl;
        return null;
    }

    /** 今天的清单列表（按模板生成顺序） */
    public static List<Checklist> today(Context c) {
        String today = todayKey();
        List<Checklist> out = new ArrayList<>();
        for (Checklist cl : load(c)) if (today.equals(cl.dateKey)) out.add(cl);
        return out;
    }

    public static Checklist todayOf(Context c, long templateId) {
        return of(c, templateId, todayKey());
    }

    /** 删除某事项清单在今日的快照（局部重置用） */
    public static void deleteTodayOf(Context c, long templateId) {
        String today = todayKey();
        List<Checklist> list = load(c);
        list.removeIf(cl -> templateId == cl.templateId && today.equals(cl.dateKey));
        save(c, list);
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    /** 删除今日全部清单（重置今日待办用）；日历事件不删不改时间，仅由调用方在清单重建后刷新描述 */
    public static void deleteToday(Context c) {
        String today = todayKey();
        List<Checklist> list = load(c);
        list.removeIf(cl -> today.equals(cl.dateKey));
        save(c, list);
        // 桌面组件同步刷新
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    /** 某模板某日期的清单（dateKey = yyyyMMdd） */
    public static Checklist of(Context c, long templateId, String dateKey) {
        if (dateKey == null) return null;
        for (Checklist cl : load(c)) {
            if (cl.templateId == templateId && dateKey.equals(cl.dateKey)) return cl;
        }
        return null;
    }

    /** 勾选 / 取消勾选一项 */
    public static void toggleItem(Context c, long checklistId, int index, boolean done) {
        Checklist cl = get(c, checklistId);
        if (cl == null || cl.items == null || index < 0 || index >= cl.items.size()) return;
        cl.items.get(index).done = done;
        List<Checklist> list = load(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == checklistId) { list.set(i, cl); break; }
        }
        save(c, list);
        // ★ 勾选变化 → 同步更新系统日程描述，保证双提醒显示的未完成事项正确
        CalendarSync.updateForChecklist(c, cl);
        // 桌面组件同步刷新
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    public static void delete(Context c, long id) {
        List<Checklist> list = load(c);
        list.removeIf(cl -> cl.id == id);
        save(c, list);
        // 桌面组件同步刷新
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    /** 删除某模板的全部清单（模板删除时调用） */
    public static void deleteTemplateChecklists(Context c, long templateId) {
        List<Checklist> list = load(c);
        list.removeIf(cl -> cl.templateId == templateId);
        save(c, list);
        // 桌面组件同步刷新
        com.cyclebell.app.widget.ChecklistWidget.updateAll(c);
    }

    /** 清理 N 天前的清单（保留最近 keepDays 天） */
    public static void pruneOld(Context c, int keepDays) {
        List<Checklist> list = load(c);
        long cutoff = System.currentTimeMillis() - keepDays * (long) DateUtils.DAY_IN_MILLIS;
        // 用 dateKey 直接比较（yyyyMMdd 字符串比较即时间先后）
        String cutoffKey = keyOf(cutoff);
        List<Checklist> kept = new ArrayList<>();
        for (Checklist cl : list) {
            if (cl.dateKey.compareTo(cutoffKey) >= 0) kept.add(cl);
        }
        save(c, kept);
    }

    /** 清理未来日期的清单（旧 syncReminder 可能生成了未来日期的数据） */
    public static void pruneFuture(Context c) {
        List<Checklist> list = load(c);
        String today = todayKey();
        List<Checklist> kept = new ArrayList<>();
        for (Checklist cl : list) {
            if (cl.dateKey.compareTo(today) <= 0) kept.add(cl);
        }
        save(c, kept);
    }
}
