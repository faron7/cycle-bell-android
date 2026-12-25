package com.cyclebell.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.cyclebell.app.R;
import com.cyclebell.app.spi.ApiBridges;
import com.cyclebell.app.spi.UpdateBridge;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Locale;

/**
 * 全局头部栏辅助：每个画面 onCreate 时调用 init()，统一绑定日期、AI 按钮、关于按钮。
 */
public class HeaderBar {

    private static final String PROJECT_URL = "https://github.com/faron7/cycle-bell-android";

    /** 在 Activity onCreate 中调用：绑定头部栏按钮 + 显示日期 */
    public static void init(Activity activity, Runnable onApiAction) {
        // 日期
        TextView tvDate = activity.findViewById(R.id.tvDate);
        if (tvDate != null) {
            SimpleDateFormat df = new SimpleDateFormat(
                    activity.getString(R.string.date_pattern), Locale.CHINA);
            tvDate.setText(df.format(System.currentTimeMillis()));
        }

        // AI 接口按钮（仅接口版可见）
        View btnApi = activity.findViewById(R.id.btnApi);
        if (btnApi != null && ApiBridges.get() != null) {
            btnApi.setVisibility(View.VISIBLE);
            ApiBridges.get().bindEntry(activity, btnApi, onApiAction != null ? onApiAction : () -> { });
        }

        // 备份 / 恢复按钮
        View btnBackup = activity.findViewById(R.id.btnBackup);
        if (btnBackup != null) {
            btnBackup.setOnClickListener(v -> BackupManager.showEntry(activity));
        }

        // 关于按钮
        View btnAbout = activity.findViewById(R.id.btnAbout);
        if (btnAbout != null) {
            btnAbout.setOnClickListener(v -> showAbout(activity));
        }
    }

    /** 在 Activity onResume 中调用：更新 API 桥 host + 补遮罩 */
    public static void onResume(Activity activity) {
        if (ApiBridges.get() != null) {
            ApiBridges.get().onHostResume(activity);
        }
    }

    /** 在 Activity onPause 中调用：撤遮罩防泄漏 */
    public static void onPause(Activity activity) {
        if (ApiBridges.get() != null) {
            ApiBridges.get().onHostPause(activity);
        }
    }

    /**
     * 挂底部导航栏三个 tab 的点击跳转（每个画面 include bottom_nav 后都要调用）。
     * 今日 → MainActivity；模板 → TemplateListActivity；提醒 → ReminderListActivity。
     * 统一在这里挂监听，避免个别画面漏挂导致按钮点了没反应。
     */
    public static void initNav(Activity activity) {
        View vToday = activity.findViewById(R.id.navToday);
        if (vToday != null) {
            vToday.setOnClickListener(v -> activity.startActivity(
                    new Intent(activity, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        }
        View vTemplates = activity.findViewById(R.id.navTemplates);
        if (vTemplates != null) {
            vTemplates.setOnClickListener(v -> activity.startActivity(
                    new Intent(activity, TemplateListActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        }
        View vReminders = activity.findViewById(R.id.navReminders);
        if (vReminders != null) {
            vReminders.setOnClickListener(v -> activity.startActivity(
                    new Intent(activity, ReminderListActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        }
    }

    /** 高亮底部导航栏的当前 tab（activeId 为 R.id.navToday / navTemplates / navReminders） */
    public static void highlightNav(Activity activity, int activeId) {
        int[] ids = {R.id.navToday, R.id.navTemplates, R.id.navReminders};
        for (int id : ids) {
            Button btn = activity.findViewById(id);
            if (btn == null) continue;
            if (id == activeId) {
                btn.setBackgroundColor(activity.getResources().getColor(R.color.primary, null));
                btn.setTextColor(Color.WHITE);
                btn.setTypeface(null, android.graphics.Typeface.BOLD);
            } else {
                btn.setBackgroundColor(Color.TRANSPARENT);
                btn.setTextColor(activity.getResources().getColor(R.color.text_sub, null));
                btn.setTypeface(null, android.graphics.Typeface.NORMAL);
            }
        }
    }

    /** 关于弹窗：版本信息、项目主页、检查更新、开源许可 */
    private static void showAbout(Activity activity) {
        View box = activity.getLayoutInflater().inflate(R.layout.dialog_about, null);
        ((TextView) box.findViewById(R.id.tvAboutVer)).setText(versionText(activity));
        box.findViewById(R.id.tvAboutGithub).setOnClickListener(v -> openUrl(activity, PROJECT_URL));

        box.findViewById(R.id.btnCheckUpdate).setOnClickListener(v -> {
            UpdateBridge ub = ApiBridges.getUpdate();
            if (ub != null) ub.check(activity, false);
            else openUrl(activity, PROJECT_URL + "/releases");
        });

        box.findViewById(R.id.btnLicense).setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            try (InputStream in = activity.getResources().openRawResource(R.raw.license);
                 BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            } catch (Exception ignored) { }
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.btn_license)
                    .setMessage(sb.toString())
                    .setPositiveButton(R.string.btn_confirm, null)
                    .show();
        });

        new AlertDialog.Builder(activity)
                .setView(box)
                .setPositiveButton(R.string.btn_open_project, (d, w) -> openUrl(activity, PROJECT_URL))
                .setNegativeButton(R.string.btn_close, null)
                .show();
    }

    private static String versionText(Activity activity) {
        try {
            android.content.pm.PackageInfo pi = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0);
            return "v" + pi.versionName + "（" + pi.versionCode + "）";
        } catch (Exception e) {
            return activity.getString(R.string.version_unknown);
        }
    }

    private static void openUrl(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, activity.getString(R.string.no_browser) + "\n" + url,
                    Toast.LENGTH_LONG).show();
        }
    }
}
