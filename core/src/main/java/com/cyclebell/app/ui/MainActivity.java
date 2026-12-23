package com.cyclebell.app.ui;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.spi.ApiBridges;
import com.cyclebell.app.spi.UpdateBridge;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 主界面：今日清单（首页）。
 * 事项 = 事项名称 + 对勾选框；勾选表示当日已完成。
 * 底部三个入口：今日 / 模板管理 / 提醒管理；右上角「关于」含版本信息与检查更新。
 */
public class MainActivity extends AppCompatActivity {

    private static final String PROJECT_URL = "https://github.com/faron7/cycle-bell-android";

    private RecyclerView rv;
    private LinearLayout emptyView;
    private TextView tvDate, tvProgress;
    private ChecklistAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvDate = findViewById(R.id.tvDate);
        tvProgress = findViewById(R.id.tvProgress);
        rv = findViewById(R.id.rvChecklists);
        emptyView = findViewById(R.id.emptyView);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ChecklistAdapter();
        rv.setAdapter(adapter);

        findViewById(R.id.btnAbout).setOnClickListener(v -> showAbout());
        findViewById(R.id.btnGoTemplates).setOnClickListener(v ->
                startActivity(new Intent(this, TemplateListActivity.class)));
        findViewById(R.id.tabTemplates).setOnClickListener(v ->
                startActivity(new Intent(this, TemplateListActivity.class)));
        findViewById(R.id.tabReminders).setOnClickListener(v ->
                startActivity(new Intent(this, ReminderListActivity.class)));

        // 通知权限（Android 13+）：首次进 App 申请，不授予也能用，只是没通知
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        // 接口版入口：core 只负责显示/隐藏，接线交给 app-ai 的桥（基础版 get()=null → 隐藏）
        Button btnApi = findViewById(R.id.btnApi);
        View badge = findViewById(R.id.tvApiBadge);
        if (ApiBridges.get() != null) {
            btnApi.setVisibility(View.VISIBLE);
            badge.setVisibility(View.VISIBLE);
            ApiBridges.get().bindEntry(this, btnApi, badge, this::refresh);
            btnApi.setOnClickListener(v -> ApiBridges.get().onApiButtonClicked());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ChecklistGenerator.ensureTodayGenerated(this);
        if (ApiBridges.get() != null) ApiBridges.get().onHostResume(this);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (ApiBridges.get() != null) ApiBridges.get().onHostPause(this);
    }

    @Override
    public void onBackPressed() {
        if (ApiBridges.get() != null && ApiBridges.get().blockBack(this)) return;
        super.onBackPressed();
    }

    private void refresh() {
        SimpleDateFormat df = new SimpleDateFormat(getString(R.string.date_pattern), Locale.CHINA);
        tvDate.setText(df.format(System.currentTimeMillis()));

        List<ChecklistStore.Checklist> list = ChecklistStore.today(this);
        int total = 0, done = 0;
        for (ChecklistStore.Checklist cl : list) {
            total += cl.total();
            done += cl.doneCount();
        }
        tvProgress.setText(total == 0
                ? getString(R.string.progress_empty)
                : getString(R.string.progress_format, done, total));
        adapter.submit(list);
        emptyView.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        rv.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** 右上角「关于」：版本信息、作者、项目主页、联系方式、检查更新、开源许可 */
    private void showAbout() {
        View box = getLayoutInflater().inflate(R.layout.dialog_about, null);
        ((TextView) box.findViewById(R.id.tvAboutVer)).setText(versionText());
        box.findViewById(R.id.tvAboutGithub).setOnClickListener(v -> openUrl(PROJECT_URL));

        box.findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> {
            UpdateBridge ub = ApiBridges.getUpdate();
            if (ub != null) ub.showUpdateDialog(this);
            else openUrl(PROJECT_URL + "/releases");
        });

        box.findViewById(R.id.btnLicense).setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            try (InputStream in = getResources().openRawResource(R.raw.license);
                 BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            } catch (Exception ignored) {
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.btn_license)
                    .setMessage(sb.toString())
                    .setPositiveButton(R.string.btn_confirm, null)
                    .show();
        });

        new AlertDialog.Builder(this)
                .setView(box)
                .setPositiveButton(R.string.btn_open_project, (d, w) -> openUrl(PROJECT_URL))
                .setNegativeButton(R.string.btn_close, null)
                .show();
    }

    private String versionText() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "v" + pi.versionName + "（" + pi.versionCode + "）";
        } catch (Exception e) {
            return getString(R.string.version_unknown);
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.no_browser) + "\n" + url, Toast.LENGTH_LONG).show();
        }
    }

    /** 今日清单卡片适配器：模板名 + 事项勾选行 */
    private class ChecklistAdapter extends RecyclerView.Adapter<ChecklistAdapter.VH> {

        private List<ChecklistStore.Checklist> data = new java.util.ArrayList<>();

        void submit(List<ChecklistStore.Checklist> fresh) {
            data = fresh;
            notifyDataSetChanged();
        }

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int viewType) {
            return new VH(getLayoutInflater().inflate(R.layout.item_checklist, parent, false));
        }

        @Override
        public void onBindViewHolder(VH h, int pos) {
            final ChecklistStore.Checklist cl = data.get(pos);
            TemplateStore.Template t = TemplateStore.get(MainActivity.this, cl.templateId);
            h.tvName.setText(t != null && !t.name.isEmpty() ? t.name : getString(R.string.deleted_template));
            h.tvCount.setText(getString(R.string.checklist_count_format, cl.doneCount(), cl.total()));

            h.items.removeAllViews();
            for (int i = 0; i < cl.items.size(); i++) {
                final int idx = i;
                ChecklistStore.CheckItem it = cl.items.get(i);
                CheckBox cb = new CheckBox(MainActivity.this);
                cb.setText(it.name);
                cb.setChecked(it.done);
                cb.setTextColor(getColor(it.done ? R.color.text_sub : R.color.text_main));
                cb.setPaintFlags(cb.getPaintFlags() | (it.done
                        ? android.graphics.Paint.STRIKE_THRU_TEXT_FLAG : 0));
                cb.setTextSize(15);
                cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    // 防止绑定时的 setChecked 触发回调误写
                    ChecklistStore.toggleItem(MainActivity.this, cl.id, idx, isChecked);
                    refresh();
                });
                h.items.addView(cb);
            }
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        class VH extends RecyclerView.ViewHolder {
            TextView tvName, tvCount;
            LinearLayout items;

            VH(View v) {
                super(v);
                tvName = v.findViewById(R.id.tvTemplateName);
                tvCount = v.findViewById(R.id.tvCount);
                items = v.findViewById(R.id.itemsContainer);
            }
        }
    }
}
