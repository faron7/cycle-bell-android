package com.cyclebell.app.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 法定休息日 / 工作日判定。
 *
 * 内置国务院办公厅公布的 2025、2026、2027 年放假及调休安排：
 *  - 2025 年：国办发明电〔2024〕12 号（2024-11-12）
 *  - 2026 年：国办发明电〔2025〕7 号（2025-11-04）
 *  - 2027 年：国办发明电〔2026〕10 号（2026-11-05）
 *
 * 内置数据未覆盖的年份按「星期六、星期日休息」处理，
 * 用户可在「节假日设置」中补充自定义休息日 / 工作日。
 *
 * 判定优先级：
 *  调休上班表 > 自定义工作日 > 官方放假表 > 自定义休息日 > 周末判定
 */
public class HolidayUtil {

    private static final String FILE = "holiday_custom.json";

    /** 国务院办公厅公布的放假日期（yyyyMMdd） */
    private static final String[] HOLIDAYS_BUILTIN = {
            // ---- 2025（国办发明电〔2024〕12 号）----
            "20250101",                                                                     // 元旦
            "20250128", "20250129", "20250130", "20250131", "20250201", "20250202", "20250203", "20250204", // 春节
            "20250404", "20250405", "20250406",                                             // 清明节
            "20250501", "20250502", "20250503", "20250504", "20250505",                     // 劳动节
            "20250531", "20250601", "20250602",                                             // 端午节
            "20251001", "20251002", "20251003", "20251004", "20251005", "20251006", "20251007", "20251008", // 国庆节、中秋节
            // ---- 2026（国办发明电〔2025〕7 号）----
            "20260101", "20260102", "20260103",                                             // 元旦
            "20260215", "20260216", "20260217", "20260218", "20260219", "20260220", "20260221", "20260222", "20260223", // 春节
            "20260404", "20260405", "20260406",                                             // 清明节
            "20260501", "20260502", "20260503", "20260504", "20260505",                     // 劳动节
            "20260619", "20260620", "20260621",                                             // 端午节
            "20260925", "20260926", "20260927",                                             // 中秋节
            "20261001", "20261002", "20261003", "20261004", "20261005", "20261006", "20261007", // 国庆节
            // ---- 2027（国办发明电〔2026〕10 号）----
            "20270101", "20270102", "20270103",                                             // 元旦
            "20270205", "20270206", "20270207", "20270208", "20270209", "20270210", "20270211", "20270212", "20270213", // 春节
            "20270403", "20270404", "20270405",                                             // 清明节
            "20270501", "20270502", "20270503", "20270504", "20270505",                     // 劳动节
            "20270609",                                                                     // 端午节
            "20270915",                                                                     // 中秋节
            "20271001", "20271002", "20271003", "20271004", "20271005", "20271006", "20271007", // 国庆节
    };

    /** 国务院办公厅公布的调休上班日期（周末上班，yyyyMMdd） */
    private static final String[] WORKDAYS_BUILTIN = {
            // ---- 2025 ----
            "20250126", "20250208", // 春节前后
            "20250427",             // 劳动节前
            "20250928", "20251011", // 国庆节、中秋节前后
            // ---- 2026 ----
            "20260104",             // 元旦后
            "20260214", "20260228", // 春节前后
            "20260509",             // 劳动节后
            "20260920", "20261010", // 国庆节前后
            // ---- 2027 ----
            "20270131", "20270214", // 春节前后
            "20270508",             // 劳动节后
            "20270926", "20271009", // 国庆节前后
    };

    /** 自定义休息日（用户手动添加） */
    private static Set<String> customRestDays = null;
    /** 自定义工作日（用户手动添加，覆盖周末判定） */
    private static Set<String> customWorkDays = null;

    private static final SimpleDateFormat KEY = new SimpleDateFormat("yyyyMMdd", Locale.CHINA);

    public static String keyOf(long millis) {
        synchronized (KEY) {
            return KEY.format(new Date(millis));
        }
    }

    public static String keyOf(Calendar c) {
        synchronized (KEY) {
            return KEY.format(c.getTime());
        }
    }

    /** 该日是否为法定休息日（官方放假 / 周末且非调休上班 / 自定义休息日） */
    public static boolean isRestDay(long millis) {
        return isRestDay(keyOf(millis));
    }

    public static boolean isRestDay(String key) {
        if (contains(WORKDAYS_BUILTIN, key)) return false;
        if (customWorkDays != null && customWorkDays.contains(key)) return false;
        if (contains(HOLIDAYS_BUILTIN, key)) return true;
        if (customRestDays != null && customRestDays.contains(key)) return true;
        int dow = dayOfWeek(key);
        return dow == Calendar.SATURDAY || dow == Calendar.SUNDAY;
    }

    public static boolean isWorkDay(long millis) {
        return !isRestDay(millis);
    }

    public static boolean isWorkDay(String key) {
        return !isRestDay(key);
    }

    private static boolean contains(String[] arr, String k) {
        for (String s : arr) if (s.equals(k)) return true;
        return false;
    }

    /** 由 yyyyMMdd 反推星期（Calendar.DAY_OF_WEEK） */
    private static int dayOfWeek(String key) {
        try {
            Calendar c = Calendar.getInstance();
            c.set(Integer.parseInt(key.substring(0, 4)),
                    Integer.parseInt(key.substring(4, 6)) - 1,
                    Integer.parseInt(key.substring(6, 8)));
            return c.get(Calendar.DAY_OF_WEEK);
        } catch (Exception e) {
            return Calendar.MONDAY;
        }
    }

    // ---------------- 自定义日期（节假日设置页用） ----------------

    private static void loadCustom(Context c) {
        if (customRestDays != null) return;
        customRestDays = new HashSet<>();
        customWorkDays = new HashSet<>();
        File f = file(c);
        if (!f.exists()) return;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, r;
            while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r;
            JSONObject o = new JSONObject(new String(buf, 0, off, StandardCharsets.UTF_8));
            JSONArray rest = o.optJSONArray("restDays");
            if (rest != null) for (int i = 0; i < rest.length(); i++) customRestDays.add(rest.getString(i));
            JSONArray work = o.optJSONArray("workDays");
            if (work != null) for (int i = 0; i < work.length(); i++) customWorkDays.add(work.getString(i));
        } catch (Exception ignored) {
        }
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static void saveCustom(Context c, Set<String> rest, Set<String> work) {
        customRestDays = new HashSet<>(rest);
        customWorkDays = new HashSet<>(work);
        JSONObject o = new JSONObject();
        try {
            o.put("restDays", new JSONArray(rest));
            o.put("workDays", new JSONArray(work));
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    public static Set<String> customRestDays(Context c) {
        loadCustom(c);
        return new HashSet<>(customRestDays);
    }

    public static Set<String> customWorkDays(Context c) {
        loadCustom(c);
        return new HashSet<>(customWorkDays);
    }

    /** 内置官方安排覆盖截止年份 */
    public static int builtinUntilYear() {
        return 2027;
    }

    /** 日期的显示格式（yyyy-MM-dd） */
    public static String friendlyLabel(String key) {
        return key.substring(0, 4) + "-" + key.substring(4, 6) + "-" + key.substring(6, 8);
    }
}
