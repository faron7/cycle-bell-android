package com.cyclebell.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.CalendarSync;
import com.cyclebell.app.scheduler.ReminderScheduler;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 备份 / 恢复（纯 .txt 文本，可读、可编辑、可跨设备转发）。
 *
 * <p>备份内容包含全部事项清单（名称、事项、自动生成规则）与全部独立提醒（重复规则、时间点、
 * 关联事项清单、重要/启用状态）。文件放在应用专属外部 Documents/事不忘备份/ 下，
 * 命名「事不忘数据备份_X年X月X日第X次备份.txt」。</p>
 *
 * <p>恢复为覆盖式：事项清单按「名称」匹配覆盖，否则新建；提醒按「所选事项清单 + 提醒类型 + 重复日期」
 * 三项匹配覆盖，否则新建。恢复前有确认弹窗明确列出哪些会被覆盖。</p>
 */
public class BackupManager {

    private static final String HEADER = "# 事不忘数据备份 v1";
    private static final String DIR_NAME = "事不忘备份";
    private static final String NAME_PREFIX = "事不忘数据备份_";
    private static final String NAME_SUFFIX = "次备份.txt";

    /** 备份/恢复入口弹窗（由 HeaderBar 的按钮触发，所有画面通用） */
    public static void showEntry(Activity a) {
        View box = a.getLayoutInflater().inflate(R.layout.dialog_backup, null);
        AlertDialog dialog = new AlertDialog.Builder(a).setView(box).create();
        box.findViewById(R.id.btnDoBackup).setOnClickListener(v -> {
            dialog.dismiss();
            doBackup(a);
        });
        box.findViewById(R.id.btnDoRestore).setOnClickListener(v -> {
            dialog.dismiss();
            a.startActivity(new Intent(a, BackupRestoreActivity.class));
        });
        dialog.show();
    }

    // ---------------- 备份 ----------------

    private static void doBackup(Activity a) {
        List<TemplateStore.Template> templates = TemplateStore.load(a);
        List<ReminderStore.Reminder> reminders = ReminderStore.load(a);
        if (templates.isEmpty() && reminders.isEmpty()) {
            Toast.makeText(a, R.string.backup_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            String fileName = nextFileName(a);
            String text = buildText(a, templates, reminders);
            Uri uri = writeBackup(a, fileName, text);
            String path = new File(docDir(), fileName).getAbsolutePath();
            showResultDialog(a, path, uri);
        } catch (Exception e) {
            Toast.makeText(a, a.getString(R.string.backup_write_fail, e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 公共 Documents/事不忘备份 目录（用户与系统文件选择器都可直接访问） */
    private static File docDir() {
        return new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOCUMENTS), DIR_NAME);
    }

    /** 写入公共 Documents 目录：Android 10+ 走 MediaStore，旧版本直接写 File */
    private static Uri writeBackup(Context c, String fileName, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOCUMENTS + "/" + DIR_NAME);
            Uri uri = c.getContentResolver().insert(MediaStore.Files.getContentUri("external"), cv);
            if (uri == null) throw new java.io.IOException("MediaStore 写入失败");
            try (OutputStream out = c.getContentResolver().openOutputStream(uri)) {
                out.write(bytes);
            }
            return uri;
        }
        File dir = docDir();
        if (!dir.exists() && !dir.mkdirs()) throw new java.io.IOException("无法创建备份目录");
        File f = new File(dir, fileName);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(bytes);
        }
        return FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", f);
    }

    /** 当天第 N 次备份：扫描同一天的备份文件取最大序号 + 1 */
    private static String nextFileName(Context c) {
        Calendar cal = Calendar.getInstance();
        String day = cal.get(Calendar.YEAR) + "年"
                + (cal.get(Calendar.MONTH) + 1) + "月"
                + cal.get(Calendar.DAY_OF_MONTH) + "日第";
        String prefix = NAME_PREFIX + day;
        int seq = 1;
        java.util.Set<String> names = new java.util.HashSet<>();
        if (Build.VERSION.SDK_INT >= 29) {
            String[] proj = {MediaStore.MediaColumns.DISPLAY_NAME};
            String sel = MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
            String[] args = {Environment.DIRECTORY_DOCUMENTS + "/" + DIR_NAME + "%"};
            try (Cursor cur = c.getContentResolver().query(
                    MediaStore.Files.getContentUri("external"), proj, sel, args, null)) {
                if (cur != null) while (cur.moveToNext()) {
                    String n = cur.getString(0);
                    if (n != null) names.add(n);
                }
            } catch (Exception ignored) { }
        }
        File[] files = docDir().listFiles();
        if (files != null) for (File f : files) names.add(f.getName());
        for (String n : names) {
            if (n.startsWith(prefix) && n.endsWith(NAME_SUFFIX)) {
                String mid = n.substring(prefix.length(), n.length() - NAME_SUFFIX.length());
                try {
                    seq = Math.max(seq, Integer.parseInt(mid) + 1);
                } catch (Exception ignored) { }
            }
        }
        return prefix + seq + NAME_SUFFIX;
    }

    private static String buildText(Context c,
                                    List<TemplateStore.Template> templates,
                                    List<ReminderStore.Reminder> reminders) {
        StringBuilder sb = new StringBuilder();
        sb.append(HEADER).append('\n');
        sb.append("# 备份时间：").append(
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date())).append('\n');
        sb.append("# 事项清单数：").append(templates.size())
                .append("  提醒数：").append(reminders.size()).append('\n');
        sb.append("# 恢复时请保持 [TEMPLATE] / [REMINDER] 段落结构不变\n\n");

        Map<Long, String> tNames = new HashMap<>();
        for (TemplateStore.Template t : templates) {
            tNames.put(t.id, t.name);
            sb.append("[TEMPLATE]\n");
            sb.append("id=").append(t.id).append('\n');
            sb.append("name=").append(safe(t.name)).append('\n');
            sb.append("genWeekday=").append(t.genWeekday).append('\n');
            sb.append("autoGenerate=").append(t.autoGenerate).append('\n');
            if (t.items != null) {
                for (String item : t.items) sb.append("item=").append(safe(item)).append('\n');
            }
            sb.append("[/TEMPLATE]\n\n");
        }

        for (ReminderStore.Reminder r : reminders) {
            sb.append("[REMINDER]\n");
            sb.append("id=").append(r.id).append('\n');
            sb.append("type=").append(r.type).append('\n');
            sb.append("weekMode=").append(r.weekMode).append('\n');
            sb.append("weekdays=").append(r.weekdays).append('\n');
            sb.append("monthModes=").append(r.monthModes).append('\n');
            sb.append("holidayMode=").append(r.holidayMode).append('\n');
            sb.append("templateId=").append(r.templateId).append('\n');
            sb.append("templateName=").append(safe(tNames.get(r.templateId))).append('\n');
            sb.append("important=").append(r.important).append('\n');
            sb.append("enabled=").append(r.enabled).append('\n');
            sb.append("excludeCompleted=").append(r.excludeCompleted).append('\n');
            sb.append("times=").append(joinTimes(r.times)).append('\n');
            sb.append("[/REMINDER]\n\n");
        }
        return sb.toString();
    }

    private static String safe(String s) {
        return s == null ? "" : s.replace("\r", " ").replace("\n", " ");
    }

    private static String joinTimes(List<String> times) {
        if (times == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String t : times) {
            if (sb.length() > 0) sb.append('|');
            sb.append(safe(t));
        }
        return sb.toString();
    }

    /** 备份成功弹窗：显示路径 + 复制路径 / 转发 / 关闭 */
    private static void showResultDialog(Activity a, String path, Uri uri) {
        View box = a.getLayoutInflater().inflate(R.layout.dialog_backup_result, null);
        ((TextView) box.findViewById(R.id.tvBackupPath)).setText(path);
        AlertDialog dialog = new AlertDialog.Builder(a).setView(box).create();

        box.findViewById(R.id.btnCopyPath).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("backup_path", path));
                Toast.makeText(a, R.string.backup_copied, Toast.LENGTH_SHORT).show();
            }
        });
        box.findViewById(R.id.btnShareBackup).setOnClickListener(v -> {
            try {
                String name = new File(path).getName();
                Intent send = new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_SUBJECT, name)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                a.startActivity(Intent.createChooser(send, a.getString(R.string.backup_share)));
            } catch (Exception e) {
                Toast.makeText(a, R.string.backup_no_app, Toast.LENGTH_SHORT).show();
            }
        });
        box.findViewById(R.id.btnCloseBackup).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    // ---------------- 恢复 ----------------

    /** 由 BackupRestoreActivity 拿到文件选择器结果后调用 */
    public static void handleRestoreUri(Activity a, Uri uri) {
        if (uri == null) { a.finish(); return; }
        String text;
        try (InputStream in = a.getContentResolver().openInputStream(uri);
             BufferedReader br = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            text = sb.toString();
        } catch (Exception e) {
            Toast.makeText(a, a.getString(R.string.backup_read_fail, e.getMessage()),
                    Toast.LENGTH_LONG).show();
            a.finish();
            return;
        }
        BackupData data = parse(text);
        if (data == null || (data.templates.isEmpty() && data.reminders.isEmpty())) {
            Toast.makeText(a, R.string.backup_parse_fail, Toast.LENGTH_LONG).show();
            a.finish();
            return;
        }
        showRestoreConfirm(a, data);
    }

    public static class BackupData {
        public List<TemplateStore.Template> templates = new ArrayList<>();
        public List<ReminderStore.Reminder> reminders = new ArrayList<>();
        public Map<Long, String> templateNames = new HashMap<>();
    }

    private static BackupData parse(String text) {
        BackupData data = new BackupData();
        if (text == null || text.trim().isEmpty()) return null;
        String block = null;
        TemplateStore.Template curT = null;
        ReminderStore.Reminder curR = null;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.equals("[TEMPLATE]")) {
                block = "T"; curT = new TemplateStore.Template(); curR = null; continue;
            }
            if (line.equals("[/TEMPLATE]")) {
                if (curT != null) {
                    data.templates.add(curT);
                    data.templateNames.put(curT.id, curT.name);
                }
                block = null; curT = null; continue;
            }
            if (line.equals("[REMINDER]")) {
                block = "R"; curR = new ReminderStore.Reminder(); curT = null; continue;
            }
            if (line.equals("[/REMINDER]")) {
                if (curR != null) data.reminders.add(curR);
                block = null; curR = null; continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            if ("T".equals(block) && curT != null) {
                switch (k) {
                    case "id": curT.id = parseLong(v, 0); break;
                    case "name": curT.name = v; break;
                    case "genWeekday": curT.genWeekday = parseInt(v, Calendar.MONDAY); break;
                    case "autoGenerate": curT.autoGenerate = !"false".equals(v); break;
                    case "item": curT.items.add(v); break;
                }
            } else if ("R".equals(block) && curR != null) {
                switch (k) {
                    case "id": curR.id = parseLong(v, 0); break;
                    case "type": curR.type = parseInt(v, ReminderStore.TYPE_DAY); break;
                    case "weekMode": curR.weekMode = parseInt(v, ReminderStore.WEEK_DAILY); break;
                    case "weekdays": curR.weekdays = parseInt(v, 0); break;
                    case "monthModes": curR.monthModes = parseInt(v, 1); break;
                    case "holidayMode": curR.holidayMode = parseInt(v, ReminderStore.HOLIDAY_NONE); break;
                    case "templateId": curR.templateId = parseLong(v, 0); break;
                    case "templateName": data.templateNames.put(curR.templateId, v); break;
                    case "important": curR.important = !"false".equals(v); break;
                    case "enabled": curR.enabled = !"false".equals(v); break;
                    case "excludeCompleted": curR.excludeCompleted = !"false".equals(v); break;
                    case "times":
                        curR.times.clear();
                        if (!v.isEmpty()) {
                            for (String t : v.split("\\|")) {
                                if (!t.trim().isEmpty() && curR.times.size() < 5) curR.times.add(t.trim());
                            }
                        }
                        break;
                }
            }
        }
        return data;
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (Exception e) { return def; }
    }

    /** 事项清单匹配键：名称 */
    private static String tKey(String name) {
        return name == null ? "" : name.trim();
    }

    /** 提醒匹配键：所选事项清单 + 提醒类型 + 重复日期 */
    private static String rKey(String templateName, ReminderStore.Reminder r) {
        String dateRule;
        if (r.type == ReminderStore.TYPE_MONTH) dateRule = "M" + r.monthModes;
        else if (r.type == ReminderStore.TYPE_WEEK) dateRule = "W" + r.weekdays;
        else dateRule = "D" + r.weekMode;
        return tKey(templateName) + "\u0001" + r.type + "\u0001" + dateRule;
    }

    private static String rLabel(String templateName, ReminderStore.Reminder r) {
        return tKey(templateName) + " · " + r.dayLabel() + " " + r.timesLabel();
    }

    /** 计算覆盖清单并弹恢复确认 */
    private static void showRestoreConfirm(Activity a, BackupData data) {
        List<TemplateStore.Template> curTemplates = TemplateStore.load(a);
        List<ReminderStore.Reminder> curReminders = ReminderStore.load(a);

        Map<String, TemplateStore.Template> curTByName = new HashMap<>();
        Map<Long, String> curTNameById = new HashMap<>();
        for (TemplateStore.Template t : curTemplates) {
            curTByName.put(tKey(t.name), t);
            curTNameById.put(t.id, t.name);
        }

        // 1. 事项清单覆盖计划：同名覆盖，否则新建
        List<TemplateStore.Template> finalTemplates = new ArrayList<>();
        Map<Long, Long> idMap = new HashMap<>(); // 备份事项清单 id -> 当前事项清单 id
        // 备份内部同名去重（保留最后一条），保证事项清单名全局唯一
        Map<String, TemplateStore.Template> uniqueBackup = new java.util.LinkedHashMap<>();
        for (TemplateStore.Template bt : data.templates) uniqueBackup.put(tKey(bt.name), bt);
        StringBuilder report = new StringBuilder();
        int tOver = 0, tNew = 0;
        for (TemplateStore.Template bt : uniqueBackup.values()) {
            String key = tKey(bt.name);
            TemplateStore.Template existing = curTByName.get(key);
            TemplateStore.Template merged = new TemplateStore.Template();
            if (existing != null) {
                merged.id = existing.id;
                idMap.put(bt.id, existing.id);
                tOver++;
                report.append("• ").append(a.getString(R.string.restore_template_overwrite, key)).append('\n');
            } else {
                long maxId = 0;
                for (TemplateStore.Template x : finalTemplates) if (x.id > maxId) maxId = x.id;
                for (TemplateStore.Template x : curTemplates) if (x.id > maxId) maxId = x.id;
                merged.id = Math.max(System.currentTimeMillis(), maxId + 1);
                idMap.put(bt.id, merged.id);
                tNew++;
                report.append("• ").append(a.getString(R.string.restore_template_new, key)).append('\n');
            }
            merged.name = bt.name;
            merged.items = new ArrayList<>(bt.items);
            merged.autoGenerate = bt.autoGenerate;
            merged.genWeekday = bt.genWeekday;
            // 内嵌提醒为旧版遗留字段，保持现状不覆盖
            merged.reminders = existing != null ? existing.reminders : new ArrayList<>();
            finalTemplates.add(merged);
        }
        // 保留备份中未涉及的现有事项清单
        Map<Long, Boolean> involved = new HashMap<>();
        for (TemplateStore.Template t : finalTemplates) involved.put(t.id, true);
        for (TemplateStore.Template t : curTemplates) {
            if (!involved.containsKey(t.id)) finalTemplates.add(t);
        }

        // 2. 提醒覆盖计划：事项清单 + 类型 + 重复日期
        Map<String, ReminderStore.Reminder> curRByKey = new HashMap<>();
        for (ReminderStore.Reminder r : curReminders) {
            curRByKey.put(rKey(curTNameById.get(r.templateId), r), r);
        }
        List<ReminderStore.Reminder> finalReminders = new ArrayList<>();
        int rOver = 0, rNew = 0;
        long maxRId = 0;
        for (ReminderStore.Reminder x : curReminders) if (x.id > maxRId) maxRId = x.id;
        for (ReminderStore.Reminder br : data.reminders) {
            String tName = data.templateNames.containsKey(br.templateId)
                    ? data.templateNames.get(br.templateId)
                    : curTNameById.get(idMap.get(br.templateId));
            String key = rKey(tName, br);
            ReminderStore.Reminder existing = curRByKey.get(key);
            ReminderStore.Reminder merged = new ReminderStore.Reminder();
            if (existing != null) {
                merged.id = existing.id;
                merged.createdAt = existing.createdAt;
                rOver++;
                report.append("• ").append(a.getString(R.string.restore_reminder_overwrite,
                        rLabel(tName, br))).append('\n');
            } else {
                merged.id = Math.max(System.currentTimeMillis(), ++maxRId);
                merged.createdAt = System.currentTimeMillis();
                rNew++;
                report.append("• ").append(a.getString(R.string.restore_reminder_new,
                        rLabel(tName, br))).append('\n');
            }
            merged.type = br.type;
            merged.weekMode = br.weekMode;
            merged.weekdays = br.weekdays;
            merged.monthModes = br.monthModes;
            merged.holidayMode = br.holidayMode;
            merged.times = new ArrayList<>(br.times);
            merged.templateId = idMap.containsKey(br.templateId)
                    ? idMap.get(br.templateId) : br.templateId;
            merged.important = br.important;
            merged.enabled = br.enabled;
            merged.excludeCompleted = br.excludeCompleted;
            merged.calEventMap = ""; // 覆盖后重新生成日历事件映射
            finalReminders.add(merged);
        }
        Map<Long, Boolean> rInvolved = new HashMap<>();
        for (ReminderStore.Reminder r : finalReminders) rInvolved.put(r.id, true);
        for (ReminderStore.Reminder r : curReminders) {
            if (!rInvolved.containsKey(r.id)) finalReminders.add(r);
        }

        // 3. 确认弹窗
        TextView tv = new TextView(a);
        tv.setText(a.getString(R.string.restore_confirm_intro) + "\n" + report.toString());
        tv.setTextColor(a.getResources().getColor(R.color.text_main, null));
        tv.setTextSize(14);
        tv.setPadding(8, 4, 8, 4);
        android.widget.ScrollView scroll = new android.widget.ScrollView(a);
        scroll.addView(tv);
        int maxH = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.55);
        int width = a.getResources().getDisplayMetrics().widthPixels - 120;
        tv.measure(View.MeasureSpec.makeMeasureSpec(Math.max(200, width), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.UNSPECIFIED);
        int h = Math.min(Math.max(tv.getMeasuredHeight(), 60), maxH);
        LinearLayout wrap = new LinearLayout(a);
        wrap.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, h));

        final int fo = tOver, fn = tNew, ro = rOver, rn = rNew;
        new AlertDialog.Builder(a)
                .setTitle(R.string.restore_confirm_title)
                .setView(wrap)
                .setPositiveButton(R.string.btn_confirm, (d, w) -> {
                    // 清掉旧提醒的闹钟与系统日历事件，避免覆盖后残留
                    for (ReminderStore.Reminder r : curReminders) {
                        ReminderScheduler.cancel(a, r.id);
                        CalendarSync.deleteReminderEvents(a, r);
                    }
                    TemplateStore.save(a, finalTemplates);
                    ReminderStore.save(a, finalReminders);
                    ReminderScheduler.rescheduleAll(a);
                    Toast.makeText(a, a.getString(R.string.restore_done,
                            fo, fn, ro, rn), Toast.LENGTH_LONG).show();
                    a.finish();
                })
                .setNegativeButton(R.string.btn_cancel, (d, w) -> a.finish())
                .setOnCancelListener(d -> a.finish())
                .show();
    }
}
