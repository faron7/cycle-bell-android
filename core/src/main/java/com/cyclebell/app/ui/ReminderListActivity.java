package com.cyclebell.app.ui;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.cyclebell.app.R;
import com.cyclebell.app.data.HolidayUtil;
import com.cyclebell.app.data.ReminderStore;

import java.util.List;

/**
 * 提醒管理：独立提醒列表，右上角「新建提醒」进入提醒编辑页。
 * 点击某条提醒 → 进入编辑页；保存/删除时自动同步系统日程与本地闹钟。
 */
public class ReminderListActivity extends AppCompatActivity {

    private RecyclerView rv;
    private TextView empty;
    private TextView tvHolidayNote;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reminder_list);
        HeaderBar.init(this, null);
        HeaderBar.initNav(this);
        HeaderBar.highlightNav(this, R.id.navReminders);

        rv = findViewById(R.id.rvReminders);
        empty = findViewById(R.id.emptyReminders);
        tvHolidayNote = findViewById(R.id.tvHolidayNote);
        tvHolidayNote.setText(getString(R.string.holiday_note, 2025, HolidayUtil.builtinUntilYear()));
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(new Adapter());

        findViewById(R.id.btnNewReminder).setOnClickListener(v ->
                startActivity(new Intent(this, ReminderEditActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        HeaderBar.onResume(this);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        HeaderBar.onPause(this);
    }

    private void refresh() {
        Adapter a = (Adapter) rv.getAdapter();
        if (a != null) a.submit(ReminderStore.load(this));
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        private List<ReminderStore.Reminder> data = new java.util.ArrayList<>();

        void submit(List<ReminderStore.Reminder> fresh) {
            data = fresh;
            empty.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
            rv.setVisibility(data.isEmpty() ? View.GONE : View.VISIBLE);
            notifyDataSetChanged();
        }

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return new VH(getLayoutInflater().inflate(R.layout.item_reminder, parent, false));
        }

        @Override
        public void onBindViewHolder(VH h, int pos) {
            ReminderStore.Reminder r = data.get(pos);
            h.tv.setText(r.summary(ReminderListActivity.this));
            h.item.setOnClickListener(v -> {
                Intent i = new Intent(ReminderListActivity.this, ReminderEditActivity.class);
                i.putExtra(ReminderEditActivity.EXTRA_ID, r.id);
                startActivity(i);
            });
            h.item.setOnLongClickListener(v -> {
                new AlertDialog.Builder(ReminderListActivity.this)
                        .setTitle(R.string.confirm_delete_reminder_title)
                        .setMessage(getString(R.string.confirm_delete_reminder_msg))
                        .setPositiveButton(R.string.btn_delete, (d, w) -> {
                            com.cyclebell.app.scheduler.ReminderScheduler.removeReminder(
                                    ReminderListActivity.this, r.id);
                            Toast.makeText(ReminderListActivity.this,
                                    R.string.deleted_success, Toast.LENGTH_SHORT).show();
                            refresh();
                        })
                        .setNegativeButton(R.string.btn_cancel, null)
                        .show();
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView tv;
            View item;

            VH(View v) {
                super(v);
                item = v;
                tv = v.findViewById(R.id.tvReminderLine);
            }
        }
    }
}
