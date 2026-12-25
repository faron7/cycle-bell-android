package com.cyclebell.app.ui;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.cyclebell.app.R;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.ReminderScheduler;
import com.cyclebell.app.scheduler.TodayChangeHandler;
import com.cyclebell.app.spi.ApiBridges;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 新建 / 编辑提醒（v0.04）：
 * 提醒类型（周循环/月循环）+ 重复日期 + 节假日设置 + 最多 5 个不重复时间点（24 小时制）
 * + 选择模板 + 重要提醒。保存后自动同步系统日程与本地闹钟；编辑/删除同样同步。
 */
public class ReminderEditActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "reminder_id";
    public static final String EXTRA_TEMPLATE_ID = "template_id_preselect";

    private long editingId = -1;
    private boolean isNew = true;
    private final List<TemplateStore.Template> templates = new ArrayList<>();
    private final List<String> times = new ArrayList<>();
    private final CheckBox[] weekBoxes = new CheckBox[7];

    private RadioGroup rgType, rgWeekMode;
    private LinearLayout llDay, llWeek, llMonth, timeRows;
    private Spinner spTemplate;
    private MaterialSwitch switchImportant, switchEnabled;
    private TextView tvPageTitle;
    private Button btnResetDelete;
    private CheckBox cbWeekAll;
    private CheckBox cbMonthMid;
    private CheckBox cbMonthStart, cbMonthFirst3, cbMonthFirst5;
    private CheckBox cbMonthLast5, cbMonthLast3, cbMonthEnd;
    private CheckBox cbExcludeCompletedWeek, cbExcludeCompletedMonth;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reminder_edit);
        HeaderBar.init(this, null);
        HeaderBar.initNav(this);
        HeaderBar.highlightNav(this, R.id.navReminders);

        templates.addAll(TemplateStore.load(this));
        editingId = getIntent().getLongExtra(EXTRA_ID, -1);
        ReminderStore.Reminder existing = editingId > 0 ? ReminderStore.get(this, editingId) : null;
        isNew = (existing == null);
        if (existing == null) existing = new ReminderStore.Reminder();

        rgType = findViewById(R.id.rgType);
        rgWeekMode = findViewById(R.id.rgWeekMode);
        llDay = findViewById(R.id.llDay);
        llWeek = findViewById(R.id.llWeek);
        llMonth = findViewById(R.id.llMonth);
        cbWeekAll = findViewById(R.id.cbWeekAll);
        cbMonthMid = findViewById(R.id.cbMonthMid);
        cbMonthStart = findViewById(R.id.cbMonthStart);
        cbMonthFirst3 = findViewById(R.id.cbMonthFirst3);
        cbMonthFirst5 = findViewById(R.id.cbMonthFirst5);
        cbMonthLast5 = findViewById(R.id.cbMonthLast5);
        cbMonthLast3 = findViewById(R.id.cbMonthLast3);
        cbMonthEnd = findViewById(R.id.cbMonthEnd);
        cbExcludeCompletedWeek = findViewById(R.id.cbExcludeCompletedWeek);
        cbExcludeCompletedMonth = findViewById(R.id.cbExcludeCompletedMonth);
        timeRows = findViewById(R.id.timeRows);
        spTemplate = findViewById(R.id.spTemplate);
        switchImportant = findViewById(R.id.switchImportant);
        switchEnabled = findViewById(R.id.switchEnabled);
        tvPageTitle = findViewById(R.id.tvPageTitle);
        btnResetDelete = findViewById(R.id.btnResetDelete);

        int[] cbIds = {R.id.cbMon, R.id.cbTue, R.id.cbWed, R.id.cbThu, R.id.cbFri, R.id.cbSat, R.id.cbSun};
        for (int i = 0; i < 7; i++) weekBoxes[i] = findViewById(cbIds[i]);

        // 新建页右下角「重置」，编辑页右下角「删除」（照日历闹钟口径）
        tvPageTitle.setText(isNew ? R.string.reminder_new_title : R.string.reminder_edit_title);
        btnResetDelete.setText(isNew ? R.string.btn_reset : R.string.btn_delete);
        btnResetDelete.setTextColor(getResources().getColor(
                isNew ? android.R.color.holo_orange_dark : R.color.danger, null));

        // 模板下拉：首项为「-请选择-」占位项（不可选，仅作默认提示）
        List<String> names = new ArrayList<>();
        names.add(getString(R.string.spinner_please_select));
        for (TemplateStore.Template t : templates) {
            names.add(t.name.isEmpty() ? getString(R.string.unnamed_template) : t.name);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, names) {
            @Override
            public boolean isEnabled(int position) {
                return position > 0;
            }

            @Override
            public boolean areAllItemsEnabled() {
                return false;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spTemplate.setAdapter(adapter);

        // 回填
        rgType.check(existing.type == ReminderStore.TYPE_MONTH ? R.id.rbMonth
                : existing.type == ReminderStore.TYPE_WEEK ? R.id.rbWeek : R.id.rbDay);
        int wm = existing.weekMode;
        rgWeekMode.check(wm == ReminderStore.WEEK_REST ? R.id.rbRest
                : wm == ReminderStore.WEEK_WORK ? R.id.rbWork : R.id.rbDaily);
        // 周循环回填：全选状态 + 各星期勾选
        int wd = existing.weekdays;
        cbWeekAll.setChecked(wd == 0x7F);
        for (int i = 0; i < 7; i++) weekBoxes[i].setChecked((wd & (1 << i)) != 0);
        // 月循环回填：A组三选一（只保留第一个匹配的 bit）；C组同理
        int mm = existing.monthModes;
        boolean aSet = false, cSet = false;
        if (!aSet && (mm & (1 << ReminderStore.MONTH_START)) != 0) { cbMonthStart.setChecked(true); aSet = true; }
        if (!aSet && (mm & (1 << ReminderStore.MONTH_FIRST3)) != 0) { cbMonthFirst3.setChecked(true); aSet = true; }
        if (!aSet && (mm & (1 << ReminderStore.MONTH_FIRST5)) != 0) { cbMonthFirst5.setChecked(true); aSet = true; }
        cbMonthMid.setChecked((mm & (1 << ReminderStore.MONTH_MID)) != 0);
        if (!cSet && (mm & (1 << ReminderStore.MONTH_LAST5)) != 0) { cbMonthLast5.setChecked(true); cSet = true; }
        if (!cSet && (mm & (1 << ReminderStore.MONTH_LAST3)) != 0) { cbMonthLast3.setChecked(true); cSet = true; }
        if (!cSet && (mm & (1 << ReminderStore.MONTH_END)) != 0) { cbMonthEnd.setChecked(true); cSet = true; }
        cbExcludeCompletedWeek.setChecked(existing.excludeCompleted && existing.type == ReminderStore.TYPE_WEEK);
        cbExcludeCompletedMonth.setChecked(existing.excludeCompleted && existing.type == ReminderStore.TYPE_MONTH);
        switchImportant.setChecked(existing.important);
        switchEnabled.setChecked(existing.enabled);
        for (String t : existing.times) addTimeRow(t, false);

        long preselect = getIntent().getLongExtra(EXTRA_TEMPLATE_ID, -1);
        long targetTemplate = existing.templateId > 0 ? existing.templateId : preselect;
        int sel = 0;
        for (int i = 0; i < templates.size(); i++) {
            if (templates.get(i).id == targetTemplate) { sel = i + 1; break; }
        }
        spTemplate.setSelection(sel);

        rgType.setOnCheckedChangeListener((g, id) -> {
            // 切换类型时保留各类型自己的 excludeCompleted 勾选状态
            syncTypeVisibility();
        });

        // 周循环全选：勾选全选 → 周一至周日全选；取消全选 → 全部取消
        cbWeekAll.setOnCheckedChangeListener((v, checked) -> {
            for (CheckBox cb : weekBoxes) cb.setChecked(checked);
        });
        // 单个星期变化时同步全选框状态（全部勾选时才勾选全选）
        for (CheckBox cb : weekBoxes) {
            cb.setOnCheckedChangeListener((v, checked) -> {
                boolean all = true;
                for (CheckBox c : weekBoxes) if (!c.isChecked()) { all = false; break; }
                cbWeekAll.setChecked(all);
            });
        }

        // A组三选一：选中一个时清空同组其他两个
        cbMonthStart.setOnCheckedChangeListener((v, checked) -> {
            if (checked) { cbMonthFirst3.setChecked(false); cbMonthFirst5.setChecked(false); }
        });
        cbMonthFirst3.setOnCheckedChangeListener((v, checked) -> {
            if (checked) { cbMonthStart.setChecked(false); cbMonthFirst5.setChecked(false); }
        });
        cbMonthFirst5.setOnCheckedChangeListener((v, checked) -> {
            if (checked) { cbMonthStart.setChecked(false); cbMonthFirst3.setChecked(false); }
        });

        // C组三选一：选中一个时清空同组其他两个
        cbMonthLast5.setOnCheckedChangeListener((v, checked) -> {
            if (checked) { cbMonthLast3.setChecked(false); cbMonthEnd.setChecked(false); }
        });
        cbMonthLast3.setOnCheckedChangeListener((v, checked) -> {
            if (checked) { cbMonthLast5.setChecked(false); cbMonthEnd.setChecked(false); }
        });
        cbMonthEnd.setOnCheckedChangeListener((v, checked) -> {
            if (checked) { cbMonthLast5.setChecked(false); cbMonthLast3.setChecked(false); }
        });

        syncTypeVisibility();

        findViewById(R.id.btnAddTime).setOnClickListener(v -> pickTime(-1));
        findViewById(R.id.btnSave).setOnClickListener(v -> save());
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnResetDelete.setOnClickListener(v -> {
            if (isNew) confirmReset();
            else confirmDelete();
        });
    }

    private void syncTypeVisibility() {
        int id = rgType.getCheckedRadioButtonId();
        llDay.setVisibility(id == R.id.rbDay ? View.VISIBLE : View.GONE);
        llWeek.setVisibility(id == R.id.rbWeek ? View.VISIBLE : View.GONE);
        llMonth.setVisibility(id == R.id.rbMonth ? View.VISIBLE : View.GONE);
    }

    /** 添加或编辑一个时间点（-1=新增）；24 小时制，最多 5 个不重复 */
    private void pickTime(final int editIdx) {
        int defH = 8, defM = 0;
        if (editIdx >= 0 && editIdx < times.size()) {
            String[] p = times.get(editIdx).split(":");
            try { defH = Integer.parseInt(p[0]); defM = Integer.parseInt(p[1]); } catch (Exception ignored) { }
        }
        new TimePickerDialog(this, (view, hour, minute) -> {
            String value = String.format("%02d:%02d", hour, minute);
            if (isGenerateWindow(value)) {
                Toast.makeText(this, R.string.err_time_before_generate, Toast.LENGTH_LONG).show();
                return;
            }
            if (editIdx >= 0) {
                if (!times.get(editIdx).equals(value) && times.contains(value)) {
                    Toast.makeText(this, R.string.err_dup_time_pick, Toast.LENGTH_SHORT).show();
                    return;
                }
                times.set(editIdx, value);
                renderTimeRows();
            } else {
                addTimeRow(value, true);
            }
        }, defH, defM, true).show();   // true = 24 小时制
    }

    /** 00:00–00:09 为每日生成事项清单时段，不可设为提醒时间 */
    private static boolean isGenerateWindow(String hhmm) {
        try {
            return hhmm.startsWith("00:") && Integer.parseInt(hhmm.substring(3, 5)) < 10;
        } catch (Exception e) {
            return false;
        }
    }

    private void addTimeRow(String hhmm, boolean warn) {
        if (isGenerateWindow(hhmm)) {
            if (warn) Toast.makeText(this, R.string.err_time_before_generate, Toast.LENGTH_LONG).show();
            return;
        }
        if (times.size() >= 5) {
            if (warn) Toast.makeText(this, R.string.err_too_many_times, Toast.LENGTH_SHORT).show();
            return;
        }
        if (times.contains(hhmm)) {
            if (warn) Toast.makeText(this, getString(R.string.err_dup_time, hhmm), Toast.LENGTH_SHORT).show();
            return;
        }
        times.add(hhmm);
        renderTimeRows();
    }

    private void renderTimeRows() {
        timeRows.removeAllViews();
        Collections.sort(times);
        for (int i = 0; i < times.size(); i++) {
            final int idx = i;
            View row = getLayoutInflater().inflate(R.layout.item_time_picker_row, timeRows, false);
            TextView tv = row.findViewById(R.id.tvRowTime);
            tv.setText(times.get(idx));
            row.setOnClickListener(v -> pickTime(idx));
            ImageButton del = row.findViewById(R.id.btnRowRemove);
            del.setOnClickListener(v -> {
                times.remove(idx);
                renderTimeRows();
            });
            timeRows.addView(row);
        }
    }

    private void save() {
        if (templates.isEmpty()) {
            Toast.makeText(this, R.string.err_no_template, Toast.LENGTH_LONG).show();
            return;
        }
        if (times.isEmpty()) {
            Toast.makeText(this, R.string.err_no_time, Toast.LENGTH_SHORT).show();
            return;
        }
        if (times.size() > 5) {
            Toast.makeText(this, R.string.err_too_many_times, Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> unique = new HashSet<>(times);
        if (unique.size() != times.size()) {
            Toast.makeText(this, R.string.err_dup_time_pick, Toast.LENGTH_SHORT).show();
            return;
        }
        for (String hhmm : times) {
            if (isGenerateWindow(hhmm)) {
                Toast.makeText(this, R.string.err_time_before_generate, Toast.LENGTH_LONG).show();
                return;
            }
        }

        ReminderStore.Reminder r = new ReminderStore.Reminder();
        r.id = editingId;
        int typeId = rgType.getCheckedRadioButtonId();
        r.type = typeId == R.id.rbMonth ? ReminderStore.TYPE_MONTH
                : typeId == R.id.rbWeek ? ReminderStore.TYPE_WEEK : ReminderStore.TYPE_DAY;
        int wmId = rgWeekMode.getCheckedRadioButtonId();
        r.weekMode = wmId == R.id.rbRest ? ReminderStore.WEEK_REST
                : wmId == R.id.rbWork ? ReminderStore.WEEK_WORK : ReminderStore.WEEK_DAILY;
        int monthModes = 0;
        if (cbMonthStart.isChecked()) monthModes |= (1 << ReminderStore.MONTH_START);
        if (cbMonthFirst3.isChecked()) monthModes |= (1 << ReminderStore.MONTH_FIRST3);
        if (cbMonthFirst5.isChecked()) monthModes |= (1 << ReminderStore.MONTH_FIRST5);
        if (cbMonthMid.isChecked()) monthModes |= (1 << ReminderStore.MONTH_MID);
        if (cbMonthLast5.isChecked()) monthModes |= (1 << ReminderStore.MONTH_LAST5);
        if (cbMonthLast3.isChecked()) monthModes |= (1 << ReminderStore.MONTH_LAST3);
        if (cbMonthEnd.isChecked()) monthModes |= (1 << ReminderStore.MONTH_END);
        r.monthModes = monthModes;
        r.holidayMode = ReminderStore.HOLIDAY_NONE;   // 节假日设置已移除，法定休息日/工作日由重复日期选项控制
        int mask = 0;
        for (int i = 0; i < 7; i++) if (weekBoxes[i].isChecked()) mask |= (1 << i);
        if (r.type == ReminderStore.TYPE_WEEK && mask == 0) {
            Toast.makeText(this, R.string.err_weekdays_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        r.weekdays = mask;
        r.times = new ArrayList<>(times);
        Collections.sort(r.times);
        int pos = spTemplate.getSelectedItemPosition();
        if (pos <= 0 || pos > templates.size()) {
            Toast.makeText(this, R.string.err_select_template, Toast.LENGTH_SHORT).show();
            return;
        }
        r.templateId = templates.get(pos - 1).id;
        r.important = switchImportant.isChecked();
        r.enabled = switchEnabled.isChecked();
        r.excludeCompleted = r.type == ReminderStore.TYPE_WEEK ? cbExcludeCompletedWeek.isChecked()
                : r.type == ReminderStore.TYPE_MONTH ? cbExcludeCompletedMonth.isChecked() : false;
        // 保留已有日历事件映射，由后续保存流程决定改时间还是重建
        ReminderStore.Reminder old = ReminderStore.get(this, r.id);
        if (old != null) r.calEventMap = old.calEventMap;

        if (TodayChangeHandler.reminderTemplateChanged(old, r)) {
            // 一、改变了关联事项清单
            new AlertDialog.Builder(this)
                    .setMessage(R.string.confirm_reminder_template_changed_reset_today)
                    .setPositiveButton(R.string.btn_confirm, (d, w) -> doSave(old, r, true))
                    .setNegativeButton(R.string.btn_cancel, (d, w) -> doSave(old, r, false))
                    .show();
        } else if (TodayChangeHandler.reminderPlanChanged(old, r)
                && !TodayChangeHandler.matchesToday(r)) {
            // 二、改变了日期/时间，且今天已不再命中
            new AlertDialog.Builder(this)
                    .setMessage(R.string.confirm_reminder_absent_today_reset)
                    .setPositiveButton(R.string.btn_confirm, (d, w) -> doSave(old, r, true))
                    .setNegativeButton(R.string.btn_cancel, (d, w) -> doSave(old, r, false))
                    .show();
        } else {
            // 二、日期/时间变更后今天仍命中（含无变更、新建）：不弹窗、不改今日清单
            doSave(old, r, false);
        }
    }

    private void doSave(ReminderStore.Reminder old, ReminderStore.Reminder r, boolean resetToday) {
        TodayChangeHandler.saveReminder(this, old, r, resetToday);
        Toast.makeText(this, R.string.saved_and_synced, Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.confirm_reset_title)
                .setMessage(R.string.confirm_reset_reminder_msg)
                .setPositiveButton(R.string.btn_reset, (d, w) -> {
                    rgType.check(R.id.rbDay);
                    rgWeekMode.check(R.id.rbDaily);
                    cbWeekAll.setChecked(false);
                    for (CheckBox cb : weekBoxes) cb.setChecked(false);
                    cbMonthStart.setChecked(false);
                    cbMonthFirst3.setChecked(false);
                    cbMonthFirst5.setChecked(false);
                    cbMonthMid.setChecked(false);
                    cbMonthLast5.setChecked(false);
                    cbMonthLast3.setChecked(false);
                    cbMonthEnd.setChecked(false);
                    cbExcludeCompletedWeek.setChecked(true);
                    cbExcludeCompletedMonth.setChecked(true);
                    times.clear();
                    renderTimeRows();
                    spTemplate.setSelection(0);
                    switchImportant.setChecked(true);
                    switchEnabled.setChecked(true);
                    syncTypeVisibility();
                    Toast.makeText(this, R.string.reset_success, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.confirm_delete_reminder_title)
                .setMessage(R.string.confirm_delete_reminder_msg)
                .setPositiveButton(R.string.btn_delete, (d, w) -> {
                    ReminderScheduler.removeReminder(this, editingId);
                    setResult(RESULT_OK);
                    finish();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        HeaderBar.onResume(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        HeaderBar.onPause(this);
    }

    @Override
    public void onBackPressed() {
        if (ApiBridges.get() != null && ApiBridges.get().blockBack(this)) return;
        super.onBackPressed();
    }
}
