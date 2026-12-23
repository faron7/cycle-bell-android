package com.cyclebell.app.ui;

import android.app.AlertDialog;
import android.content.DialogInterface;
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
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.scheduler.ReminderScheduler;

import java.util.List;

/**
 * 模板管理：模板列表（名称 / 事项数 / 自动生成规则 / 提醒数）。
 * 新建 / 编辑 / 删除（删除连带清除已生成清单与日历事件）。
 */
public class TemplateListActivity extends AppCompatActivity {

    private RecyclerView rv;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_template_list);

        rv = findViewById(R.id.rvTemplates);
        empty = findViewById(R.id.emptyTemplates);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(new Adapter());

        findViewById(R.id.btnNew).setOnClickListener(v ->
                startActivity(new Intent(this, TemplateEditActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        Adapter a = (Adapter) rv.getAdapter();
        if (a != null) a.submit(TemplateStore.load(this));
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        private List<TemplateStore.Template> data = new java.util.ArrayList<>();

        void submit(List<TemplateStore.Template> fresh) {
            data = fresh;
            empty.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
            rv.setVisibility(data.isEmpty() ? View.GONE : View.VISIBLE);
            notifyDataSetChanged();
        }

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return new VH(getLayoutInflater().inflate(R.layout.item_template, parent, false));
        }

        @Override
        public void onBindViewHolder(VH h, int pos) {
            TemplateStore.Template t = data.get(pos);
            String name = t.name.isEmpty() ? getString(R.string.unnamed_template) : t.name;
            h.tvName.setText(name);
            h.tvItems.setText(getString(R.string.template_items, t.items.size()));
            h.tvAuto.setText(getString(R.string.template_auto,
                    TemplateStore.weekLabel(TemplateListActivity.this, t.genWeekday)));
            int remCount = 0;
            for (ReminderStore.Reminder r : ReminderStore.load(TemplateListActivity.this)) {
                if (r.templateId == t.id) remCount++;
            }
            h.tvReminders.setText(remCount > 0
                    ? getString(R.string.template_reminders, remCount)
                    : getString(R.string.template_no_reminder));

            h.item.setOnClickListener(v -> {
                Intent i = new Intent(TemplateListActivity.this, TemplateEditActivity.class);
                i.putExtra(TemplateEditActivity.EXTRA_ID, t.id);
                startActivity(i);
            });
            h.tvAuto.setOnClickListener(v -> pickAutoGenerate(t));
            h.btnDelete.setOnClickListener(v -> confirmDelete(t));
        }

        /** 设置每周自动生成清单的星期：自动生成是强制的，只能修改星期，不能关闭 */
        private void pickAutoGenerate(final TemplateStore.Template t) {
            final String[] options = {
                    "每" + getString(R.string.week_mon), "每" + getString(R.string.week_tue),
                    "每" + getString(R.string.week_wed), "每" + getString(R.string.week_thu),
                    "每" + getString(R.string.week_fri), "每" + getString(R.string.week_sat),
                    "每" + getString(R.string.week_sun)
            };
            final int[] dows = {java.util.Calendar.MONDAY, java.util.Calendar.TUESDAY,
                    java.util.Calendar.WEDNESDAY, java.util.Calendar.THURSDAY,
                    java.util.Calendar.FRIDAY, java.util.Calendar.SATURDAY,
                    java.util.Calendar.SUNDAY};
            int checked = t.genWeekday - java.util.Calendar.MONDAY;
            if (checked < 0 || checked > 6) checked = 0;
            String name = t.name.isEmpty() ? getString(R.string.unnamed_template) : t.name;
            new AlertDialog.Builder(TemplateListActivity.this)
                    .setTitle(getString(R.string.pick_auto_title, name))
                    .setSingleChoiceItems(options, checked, (d, which) -> {
                        t.autoGenerate = true;
                        t.genWeekday = dows[which];
                        TemplateStore.save(TemplateListActivity.this, t);
                        ChecklistGenerator.ensureTodayGenerated(TemplateListActivity.this);
                        d.dismiss();
                        Toast.makeText(TemplateListActivity.this, R.string.auto_save_success,
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    })
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
        }

        private void confirmDelete(final TemplateStore.Template t) {
            String name = t.name.isEmpty() ? getString(R.string.unnamed_template) : t.name;
            new AlertDialog.Builder(TemplateListActivity.this)
                    .setTitle(R.string.confirm_delete_template_title)
                    .setMessage(getString(R.string.confirm_delete_template_msg, name))
                    .setPositiveButton(R.string.btn_delete, (DialogInterface d, int w) -> {
                        ReminderScheduler.removeTemplate(TemplateListActivity.this, t.id);
                        TemplateStore.delete(TemplateListActivity.this, t.id);
                        Toast.makeText(TemplateListActivity.this, R.string.deleted_success,
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    })
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView tvName, tvItems, tvAuto, tvReminders;
            View item;
            android.widget.ImageButton btnDelete;

            VH(View v) {
                super(v);
                item = v;
                tvName = v.findViewById(R.id.tvName);
                tvItems = v.findViewById(R.id.tvItems);
                tvAuto = v.findViewById(R.id.tvAuto);
                tvReminders = v.findViewById(R.id.tvReminders);
                btnDelete = v.findViewById(R.id.btnDelete);
            }
        }
    }
}
