package com.cyclebell.app.ui;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.cyclebell.app.R;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.scheduler.ReminderScheduler;
import com.cyclebell.app.spi.ApiBridges;

import java.util.ArrayList;
import java.util.List;

/**
 * 模板编辑：画面上只有「模板名称 + 事项清单」。
 * 新建时右下角是「重置」，编辑时右下角是「删除」（照日历闹钟口径）。
 * 自动生成规则在模板列表页点击设置；提醒在提醒管理页独立新建。
 */
public class TemplateEditActivity extends AppCompatActivity {

    public static final String EXTRA_ID = "template_id";

    private long editingId = -1;
    private TemplateStore.Template original;
    private TextInputEditText etName, etNewItem;
    private RecyclerView rvItems;
    private final List<String> itemNames = new ArrayList<>();
    private ItemAdapter itemAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_template_edit);
        HeaderBar.init(this, null);
        HeaderBar.initNav(this);
        HeaderBar.highlightNav(this, R.id.navTemplates);

        editingId = getIntent().getLongExtra(EXTRA_ID, -1);
        original = editingId > 0 ? TemplateStore.get(this, editingId) : null;
        boolean isNew = (original == null);
        if (original != null) itemNames.addAll(original.items);

        etName = findViewById(R.id.etName);
        etNewItem = findViewById(R.id.etNewItem);
        if (original != null) etName.setText(original.name);
        rvItems = findViewById(R.id.rvItems);
        rvItems.setLayoutManager(new LinearLayoutManager(this));
        itemAdapter = new ItemAdapter();
        rvItems.setAdapter(itemAdapter);

        // 长按拖动排序
        ItemTouchHelper.Callback cb = new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView rv,
                                  @NonNull RecyclerView.ViewHolder vh,
                                  @NonNull RecyclerView.ViewHolder target) {
                int from = vh.getAdapterPosition();
                int to = target.getAdapterPosition();
                if (from < 0 || to < 0) return false;
                String item = itemNames.remove(from);
                itemNames.add(to, item);
                itemAdapter.notifyItemMoved(from, to);
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int dir) { }

            @Override
            public boolean isLongPressDragEnabled() { return true; }
            @Override
            public boolean isItemViewSwipeEnabled() { return false; }
        };
        new ItemTouchHelper(cb).attachToRecyclerView(rvItems);

        MaterialButton btnReset = findViewById(R.id.btnReset);
        MaterialButton btnDelete = findViewById(R.id.btnDelete);
        btnReset.setVisibility(isNew ? View.VISIBLE : View.GONE);
        btnDelete.setVisibility(isNew ? View.GONE : View.VISIBLE);

        findViewById(R.id.btnAddItem).setOnClickListener(v -> {
            String s = etNewItem.getText().toString().trim();
            if (s.isEmpty()) {
                Toast.makeText(this, R.string.err_item_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            itemNames.add(s);
            etNewItem.setText("");
            itemAdapter.notifyItemInserted(itemNames.size() - 1);
            rvItems.smoothScrollToPosition(itemNames.size() - 1);
        });

        findViewById(R.id.btnSave).setOnClickListener(v -> save());
        btnReset.setOnClickListener(v -> confirmReset());
        btnDelete.setOnClickListener(v -> deleteTemplate());
    }

    private void save() {
        String name = etName.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.err_template_name_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        TemplateStore.Template t = new TemplateStore.Template();
        t.id = editingId;
        t.name = name;
        t.items = new ArrayList<>(itemNames);
        // 保留自动生成规则与旧字段（画面上不编辑这些）
        if (original != null) {
            t.autoGenerate = original.autoGenerate;
            t.genWeekday = original.genWeekday;
            t.reminders = original.reminders;
        }

        TemplateStore.save(this, t);
        // 模板事项变更 → 刷新关联提醒的系统日程描述（未完成事项）
        ReminderScheduler.rescheduleTemplate(this, t.id);
        // 补生成（按关联提醒的日期规则）
        ChecklistGenerator.ensureTodayGenerated(this);
        Toast.makeText(this, R.string.saved_success, Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.confirm_reset_title)
                .setMessage(R.string.confirm_reset_template_msg)
                .setPositiveButton(R.string.btn_reset, (d, w) -> {
                    etName.setText("");
                    etNewItem.setText("");
                    itemNames.clear();
                    itemAdapter.notifyDataSetChanged();
                    Toast.makeText(this, R.string.reset_success, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void deleteTemplate() {
        if (editingId <= 0 || original == null) { finish(); return; }
        TemplateDeleteGuard.show(this, original, () -> {
            setResult(RESULT_OK);
            finish();
        });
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

    // ---------------- 事项适配器 ----------------

    private class ItemAdapter extends RecyclerView.Adapter<ItemAdapter.VH> {
        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return new VH(getLayoutInflater().inflate(R.layout.item_edit_entry, parent, false));
        }

        @Override
        public void onBindViewHolder(VH h, int pos) {
            h.tv.setText(itemNames.get(pos));
            h.btnRemove.setOnClickListener(v -> {
                itemNames.remove(pos);
                notifyItemRemoved(pos);
                notifyItemRangeChanged(pos, itemNames.size() - pos);
            });
        }

        @Override
        public int getItemCount() {
            return itemNames.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView tv;
            android.widget.ImageButton btnRemove;

            VH(View v) {
                super(v);
                tv = v.findViewById(R.id.tvEditEntry);
                btnRemove = v.findViewById(R.id.btnRemoveEntry);
            }
        }
    }
}
