package com.cyclebell.app.ui;

import android.app.DatePickerDialog;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.cyclebell.app.R;
import com.cyclebell.app.data.HolidayUtil;

import java.util.Calendar;
import java.util.Set;
import java.util.TreeSet;

/**
 * 节假日设置：内置 2025–2027 国务院办公厅放假及调休安排；
 * 内置数据未覆盖的年份按周末判定，这里可手动补充自定义休息日 / 工作日（优先于内置判定）。
 */
public class SettingsActivity extends AppCompatActivity {

    private Set<String> restDays = new TreeSet<>();
    private Set<String> workDays = new TreeSet<>();
    private TextView tvRest, tvWork;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        HeaderBar.init(this, null);
        HeaderBar.initNav(this);
        HeaderBar.highlightNav(this, R.id.navReminders);

        ((TextView) findViewById(R.id.tvBuiltinNote)).setText(
                getString(R.string.holiday_builtin_note, 2025, HolidayUtil.builtinUntilYear()));
        restDays = HolidayUtil.customRestDays(this);
        workDays = HolidayUtil.customWorkDays(this);
        tvRest = findViewById(R.id.tvRestDays);
        tvWork = findViewById(R.id.tvWorkDays);

        findViewById(R.id.btnAddRest).setOnClickListener(v -> pickDate(true));
        findViewById(R.id.btnAddWork).setOnClickListener(v -> pickDate(false));
        render();
    }

    private void pickDate(final boolean isRest) {
        Calendar c = Calendar.getInstance();
        new DatePickerDialog(this, (view, y, m, d) -> {
            String key = String.format("%04d%02d%02d", y, m + 1, d);
            Set<String> target = isRest ? restDays : workDays;
            Set<String> other = isRest ? workDays : restDays;
            other.remove(key); // 同一天不能既休息又上班
            target.add(key);
            render();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void render() {
        tvRest.setText(restDays.isEmpty() ? getString(R.string.empty_days) : join(restDays));
        tvWork.setText(workDays.isEmpty() ? getString(R.string.empty_days) : join(workDays));
    }

    private String join(Set<String> set) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String k : set) {
            if (!first) sb.append("、");
            sb.append(HolidayUtil.friendlyLabel(k));
            first = false;
        }
        return sb.toString();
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
    protected void onDestroy() {
        HolidayUtil.saveCustom(this, restDays, workDays);
        super.onDestroy();
    }
}
