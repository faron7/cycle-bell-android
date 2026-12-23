package com.cyclebell.app.scheduler;

import android.content.Context;

import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.TemplateStore;

import java.util.Calendar;
import java.util.List;

/**
 * 清单生成器：每周自动生成的模板，在指定星期几 0 点生成当日清单快照。
 *
 * 双保险触发点：
 *  1. GenerateReceiver（每天 0:05 由闹钟触发）
 *  2. App 打开时（ensureTodayGenerated）
 *  3. 开机 / 时间变化（BootReceiver 调用）
 */
public class ChecklistGenerator {

    /** 为今天生成所有该生成的清单（幂等：已生成的不重复生成） */
    public static void ensureTodayGenerated(Context c) {
        String todayKey = ChecklistStore.todayKey();
        Calendar now = Calendar.getInstance();
        int dow = now.get(Calendar.DAY_OF_WEEK);
        for (TemplateStore.Template t : TemplateStore.load(c)) {
            if (!t.autoGenerate) continue;
            if (t.genWeekday != dow) continue;
            if (ChecklistStore.todayOf(c, t.id) != null) continue; // 今天已生成
            ChecklistStore.addSnapshot(c, t, todayKey);
        }
        // 顺带清理过期清单（保留 30 天）
        ChecklistStore.pruneOld(c, 30);
    }

    /** 为指定日期生成（补生成历史日期用） */
    public static void generateForDate(Context c, long millis) {
        String key = ChecklistStore.keyOf(millis);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(millis);
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        for (TemplateStore.Template t : TemplateStore.load(c)) {
            if (!t.autoGenerate) continue;
            if (t.genWeekday != dow) continue;
            if (ChecklistStore.todayOf(c, t.id) != null) continue;
            ChecklistStore.addSnapshot(c, t, key);
        }
    }
}
