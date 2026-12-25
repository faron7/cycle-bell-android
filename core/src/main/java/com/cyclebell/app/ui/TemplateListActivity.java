package com.cyclebell.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;

import java.util.List;

/**
 * 模板管理：模板列表（名称 / 事项数 / 关联提醒的生成时间段）。
 * 短按进入编辑，长按弹确认删除框；已生成的清单与系统日历日程保留。
 * 清单生成由提醒驱动：在提醒中选择模板后，按提醒设置的日期与时间生成。
 */
public class TemplateListActivity extends AppCompatActivity {

    private RecyclerView rv;
    private TextView empty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_template_list);
        HeaderBar.init(this, null);
        HeaderBar.initNav(this);
        HeaderBar.highlightNav(this, R.id.navTemplates);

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

            // 显示选择了该模板的提醒的生成时间段
            List<ReminderStore.Reminder> allReminders = ReminderStore.load(TemplateListActivity.this);
            List<ReminderStore.Reminder> matched = new java.util.ArrayList<>();
            for (ReminderStore.Reminder r : allReminders) {
                if (r.templateId == t.id) matched.add(r);
            }
            if (matched.isEmpty()) {
                h.tvReminders.setText(R.string.template_no_reminder);
            } else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < matched.size(); i++) {
                    if (i > 0) sb.append("、");
                    sb.append(matched.get(i).dayLabel()).append(" ").append(matched.get(i).timesLabel());
                }
                h.tvReminders.setText(sb.toString());
            }

            h.item.setOnClickListener(v -> {
                Intent i = new Intent(TemplateListActivity.this, TemplateEditActivity.class);
                i.putExtra(TemplateEditActivity.EXTRA_ID, t.id);
                startActivity(i);
            });
            h.item.setOnLongClickListener(v -> {
                TemplateDeleteGuard.show(TemplateListActivity.this, t,
                        TemplateListActivity.this::refresh);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView tvName, tvItems, tvReminders;
            View item;

            VH(View v) {
                super(v);
                item = v;
                tvName = v.findViewById(R.id.tvName);
                tvItems = v.findViewById(R.id.tvItems);
                tvReminders = v.findViewById(R.id.tvReminders);
            }
        }
    }
}
