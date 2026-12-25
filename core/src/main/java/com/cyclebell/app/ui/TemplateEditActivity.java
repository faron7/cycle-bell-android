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
import com.cyclebell.app.scheduler.TodayChangeHandler;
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

        ((TextView) findViewById(R.id.tvPageTitle)).setText(
                isNew ? R.string.template_new_title : R.string.template_edit_title);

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

        MaterialButton btnResetDelete = findViewById(R.id.btnResetDelete);
        btnResetDelete.setText(isNew ? R.string.btn_reset : R.string.btn_delete);
        btnResetDelete.setTextColor(getResources().getColor(
                isNew ? android.R.color.holo_orange_dark : R.color.danger, null));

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
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnResetDelete.setOnClickListener(v -> {
            if (isNew) confirmReset();
            else deleteTemplate();
        });
    }

    private void save() {
        String name = etName.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.err_template_name_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        // 模板名称唯一：同名的其他模板不允许保存（恢复按名称覆盖依赖此约束）
        if (TemplateStore.findByName(this, name, editingId) != null) {
            Toast.makeText(this, getString(R.string.err_template_name_duplicate, name),
                    Toast.LENGTH_LONG).show();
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

        // 只与今日该事项清单的快照对照：内容有变才询问是否重置今日事项清单
        if (TodayChangeHandler.templateTodayItemsChanged(this, t)) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.confirm_template_changed_reset_today)
                    .setPositiveButton(R.string.btn_confirm, (d, w) -> doSave(t, true))
                    .setNegativeButton(R.string.btn_cancel, (d, w) -> doSave(t, false))
                    .show();
        } else {
            doSave(t, false);
        }
    }

    private void doSave(TemplateStore.Template t, boolean resetToday) {
        TodayChangeHandler.saveTemplate(this, t, resetToday);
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
            // 编辑事项名称
            h.btnEdit.setOnClickListener(v -> {
                final String old = itemNames.get(pos);
                android.widget.EditText et = new android.widget.EditText(TemplateEditActivity.this);
                et.setText(old);
                et.setSingleLine(true);
                new AlertDialog.Builder(TemplateEditActivity.this)
                        .setTitle(R.string.edit_item)
                        .setView(et)
                        .setPositiveButton(R.string.btn_confirm, (d, w) -> {
                            String nv = et.getText().toString().trim();
                            if (!nv.isEmpty() && !nv.equals(old)) {
                                itemNames.set(pos, nv);
                                notifyItemChanged(pos);
                            }
                        })
                        .setNegativeButton(R.string.btn_cancel, null)
                        .show();
            });
            // 删除（带确认）
            h.btnRemove.setOnClickListener(v -> {
                final String name = itemNames.get(pos);
                new AlertDialog.Builder(TemplateEditActivity.this)
                        .setTitle(R.string.confirm_delete_item_title)
                        .setMessage(getString(R.string.confirm_delete_item_msg, name))
                        .setPositiveButton(R.string.btn_delete, (d, w) -> {
                            itemNames.remove(pos);
                            notifyItemRemoved(pos);
                            notifyItemRangeChanged(pos, itemNames.size() - pos);
                        })
                        .setNegativeButton(R.string.btn_cancel, null)
                        .show();
            });
        }

        @Override
        public int getItemCount() {
            return itemNames.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView tv;
            android.widget.ImageButton btnEdit, btnRemove;

            VH(View v) {
                super(v);
                tv = v.findViewById(R.id.tvEditEntry);
                btnEdit = v.findViewById(R.id.btnEditEntry);
                btnRemove = v.findViewById(R.id.btnRemoveEntry);
            }
        }
    }
}
