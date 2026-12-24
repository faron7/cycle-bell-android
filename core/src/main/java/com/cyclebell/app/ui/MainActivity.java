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
import com.cyclebell.app.calendar.CalendarBridge;
import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.CalendarSync;
import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.spi.ApiBridges;
import com.cyclebell.app.spi.UpdateBridge;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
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
    /** 通知点击时携带此 extra，表示有待安装的更新 APK */
    public static final String EXTRA_INSTALL_UPDATE = "extra_install_update";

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
        findViewById(R.id.btnTodayAction).setOnClickListener(v -> showGenerateResetDialog());
        findViewById(R.id.navTemplates).setOnClickListener(v ->
                startActivity(new Intent(this, TemplateListActivity.class)));
        findViewById(R.id.navReminders).setOnClickListener(v ->
                startActivity(new Intent(this, ReminderListActivity.class)));
        // 高亮当前 tab
        HeaderBar.highlightNav(this, R.id.navToday);

        // 通知权限（Android 13+）+ 日历读写权限（同步系统日程）：首次进 App 申请
        List<String> perms = new ArrayList<>();
        perms.add(android.Manifest.permission.READ_CALENDAR);
        perms.add(android.Manifest.permission.WRITE_CALENDAR);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            perms.add(android.Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(perms.toArray(new String[0]), 1);

        // 接口版入口：core 只负责显示/隐藏，接线交给 app-ai 的桥（基础版 get()=null → 隐藏）
        View btnApi = findViewById(R.id.btnApi);
        if (ApiBridges.get() != null) {
            btnApi.setVisibility(View.VISIBLE);
            ApiBridges.get().bindEntry(this, btnApi, this::refresh);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ChecklistGenerator.ensureTodayGenerated(this);
        HeaderBar.onResume(this);
        refresh();
        // 检查是否有待安装的更新（通知点击或开机自动下载完成）
        checkPendingInstall();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (CalendarBridge.hasWritePermission(this)) CalendarSync.syncAll(this);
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

    private void refresh() {
        SimpleDateFormat df = new SimpleDateFormat(getString(R.string.date_pattern), Locale.CHINA);
        tvDate.setText(df.format(System.currentTimeMillis()));
        // 桌面组件同步刷新（今日清单内容变化后组件内容同步更新）
        com.cyclebell.app.widget.ChecklistWidget.updateAll(this);

        List<ChecklistStore.Checklist> list = ChecklistStore.today(this);
        // 生成/重置按钮文案：今日无清单 → 生成；有清单 → 重置
        ((Button) findViewById(R.id.btnTodayAction)).setText(list.isEmpty()
                ? getString(R.string.btn_gen_today)
                : getString(R.string.btn_reset_today));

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

    /**
     * 顶部「生成 / 重置今日待办清单」：今日清单未生成 → 生成；已生成 → 重置（删除后重建，已完成事项取消勾选）。
     * 仍按提醒中设置的日期规则生成；若未生成则弹出具体原因，随后同步系统日历日程。
     */
    private void showGenerateResetDialog() {
        boolean hasToday = !ChecklistStore.today(this).isEmpty();
        new AlertDialog.Builder(this)
                .setTitle(hasToday ? R.string.btn_reset_today : R.string.btn_gen_today)
                .setMessage(hasToday ? R.string.confirm_reset_today : R.string.confirm_gen_today)
                .setPositiveButton(R.string.btn_confirm, (d, w) -> {
                    if (hasToday) ChecklistStore.deleteToday(this);
                    ChecklistGenerator.ensureTodayGenerated(this); // 按提醒日期规则生成
                    CalendarSync.syncAll(this);                    // 同步系统日历日程
                    refresh();

                    List<ChecklistStore.Checklist> after = ChecklistStore.today(this);
                    if (after.isEmpty()) showNotGeneratedReason();
                    else Toast.makeText(this, hasToday ? R.string.toast_reset : R.string.toast_generated,
                            Toast.LENGTH_SHORT).show();
                    if (!CalendarBridge.hasWritePermission(this)) {
                        Toast.makeText(this, R.string.toast_calendar_perm, Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    /** 未生成今日清单时，告诉用户具体原因（无启用提醒 / 今日不符合提醒日期规则） */
    private void showNotGeneratedReason() {
        java.util.Set<String> labels = new java.util.LinkedHashSet<>();
        for (ReminderStore.Reminder r : ReminderStore.load(this)) {
            if (!r.enabled || r.templateId <= 0) continue;
            if (TemplateStore.get(this, r.templateId) == null) continue;
            labels.add(r.dayLabel());
        }
        String msg = labels.isEmpty()
                ? getString(R.string.msg_no_reminder)
                : getString(R.string.msg_date_not_match, join(labels, "、"));
        new AlertDialog.Builder(this)
                .setTitle(R.string.title_gen_failed)
                .setMessage(msg)
                .setPositiveButton(R.string.btn_confirm, null)
                .show();
    }

    private static String join(java.util.Set<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    /** 检查是否有待安装的更新 APK，有则弹出安装对话框 */
    private void checkPendingInstall() {
        UpdateBridge ub = ApiBridges.getUpdate();
        if (ub == null) return;
        // 优先从通知 intent 获取，否则从 SharedPreferences 读取待安装状态
        boolean fromNotification = getIntent().getBooleanExtra(EXTRA_INSTALL_UPDATE, false);
        java.io.File apk = ub.getPendingInstallFile();
        if (!fromNotification && apk == null) return;
        if (apk == null || !apk.exists()) {
            ub.clearPendingInstall();
            return;
        }
        // 弹出安装对话框
        new AlertDialog.Builder(this)
                .setTitle(R.string.update_ready_title)
                .setMessage(R.string.update_ready_install_msg)
                .setPositiveButton(R.string.update_confirm, (d, w) -> {
                    ub.clearPendingInstall();
                    installUpdate(apk);
                })
                .setNegativeButton(R.string.update_later, (d, w) -> {
                    ub.clearPendingInstall();
                })
                .setOnDismissListener(d -> {
                    // 清除通知 intent 的 extra，避免重复弹出
                    getIntent().removeExtra(EXTRA_INSTALL_UPDATE);
                })
                .show();
    }

    /** 安装更新 APK */
    private void installUpdate(java.io.File apk) {
        if (android.os.Build.VERSION.SDK_INT >= 26
                && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要先开启安装权限")
                    .setMessage("系统要求允许本应用安装 APK。点「去开启」后找到「事不忘/接口版」，"
                            + "打开「允许安装未知应用」，返回后重新点「检查更新 → 立即安装」即可。")
                    .setPositiveButton("去开启", (d, w) -> {
                        try {
                            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    android.net.Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception e) {
                            Toast.makeText(this, "无法打开设置，请到系统设置里手动允许安装未知应用",
                                    Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton(R.string.btn_close, null)
                    .show();
            return;
        }
        try {
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开安装界面：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 右上角「关于」：版本信息、作者、项目主页、联系方式、检查更新、开源许可 */
    private void showAbout() {
        View box = getLayoutInflater().inflate(R.layout.dialog_about, null);
        ((TextView) box.findViewById(R.id.tvAboutVer)).setText(versionText());
        box.findViewById(R.id.tvAboutGithub).setOnClickListener(v -> openUrl(PROJECT_URL));

        box.findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> {
            UpdateBridge ub = ApiBridges.getUpdate();
            if (ub != null) ub.check(this, false);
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
