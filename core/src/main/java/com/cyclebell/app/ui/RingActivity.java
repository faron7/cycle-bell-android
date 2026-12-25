package com.cyclebell.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.receiver.ReminderReceiver;
import com.cyclebell.app.scheduler.ReminderScheduler;
import com.cyclebell.app.service.RingService;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 全屏提醒页：锁屏可见、点亮屏幕、常亮。
 * 显示内容 = 对应模板当日清单中的「未完成（未勾选）事项」。
 * - 确认：链式推进注册下一次触发并停止响铃
 * - 10 分钟后再提醒：贪睡临时闹钟
 */
public class RingActivity extends Activity {

    public static final String EXTRA_REMINDER_ID = "reminder_id";
    public static final String EXTRA_AT = "alarm_at";

    private ReminderStore.Reminder reminder;
    private int timeIdx = 0;
    private TextView tvRingTemplate, tvRingTime, tvRingItems, tvRingStatus;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean dismissed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        Window win = getWindow();
        win.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | android.view.WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | android.view.WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON);

        setContentView(R.layout.activity_ring);

        // ★ 锁屏响铃时程序化解除锁屏：响铃画面直接成为前台，
        //   用户无需手动上滑解锁（Android 13+ 现代 API，旧 FLAG_DISMISS_KEYGUARD 在新系统已失效）
        if (Build.VERSION.SDK_INT >= 33) {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                    @Override
                    public void onDismissSucceeded() {
                        // 锁屏已解除，响铃页保持在前台常亮
                    }

                    @Override
                    public void onDismissCancelled() {
                        // 用户取消了解锁流程：页面仍以 showWhenLocked 覆盖在锁屏之上，可手动上滑
                    }

                    @Override
                    public void onDismissError() {
                        // 解锁失败：同上，页面仍覆盖在锁屏之上
                    }
                });
            }
        }

        long reminderId = getIntent().getLongExtra(EXTRA_REMINDER_ID, -1);
        if (reminderId < 0) { finish(); return; }
        reminder = ReminderStore.get(this, reminderId);
        if (reminder == null) { finish(); return; }
        timeIdx = getIntent().getIntExtra(ReminderReceiver.EXTRA_TIME_IDX, 0);
        TemplateStore.Template t = TemplateStore.get(this, reminder.templateId);

        tvRingTemplate = findViewById(R.id.tvRingTemplate);
        tvRingTime = findViewById(R.id.tvRingTime);
        tvRingItems = findViewById(R.id.tvRingItems);
        tvRingStatus = findViewById(R.id.tvRingStatus);

        tvRingTemplate.setText(t == null || t.name.isEmpty() ? getString(R.string.app_name) : t.name);
        long at = getIntent().getLongExtra(EXTRA_AT, System.currentTimeMillis());
        SimpleDateFormat df = new SimpleDateFormat("HH:mm", Locale.CHINA);
        String timeText = df.format(at);
        tvRingTime.setText(reminder.important
                ? getString(R.string.ring_time_format, timeText) : timeText);

        // 只列出未完成事项（当日清单快照优先；未生成时退回模板事项）
        List<String> pending = new ArrayList<>();
        boolean hasChecklist = false;
        ChecklistStore.Checklist cl = ChecklistStore.todayOf(this, reminder.templateId);
        if (cl != null) {
            hasChecklist = true;
            for (ChecklistStore.CheckItem it : cl.items) {
                if (!it.done) pending.add(it.name);
            }
        } else if (t != null) {
            pending.addAll(t.items);
        }

        if (pending.isEmpty()) {
            tvRingItems.setText(hasChecklist ? R.string.ring_all_done : R.string.ring_no_checklist);
            tvRingItems.setTextColor(getColor(R.color.accent));
            tvRingStatus.setText(R.string.ring_all_done);
            tvRingStatus.setVisibility(View.VISIBLE);
        } else {
            StringBuilder sb = new StringBuilder();
            for (String s : pending) sb.append("• ").append(s).append("\n");
            tvRingItems.setText(sb.toString());
        }

        findViewById(R.id.btnDismiss).setOnClickListener(v -> onDismiss());
        findViewById(R.id.btnSnooze).setOnClickListener(v -> showSnoozeDialog());
    }

    private void onDismiss() {
        if (dismissed) return;
        dismissed = true;
        h.removeCallbacksAndMessages(null);
        // 链式推进：重排该提醒下一次触发（幂等覆盖）
        ReminderScheduler.syncReminder(this, reminder);
        stopService(new Intent(this, RingService.class));
        finish();
    }

    private void showSnoozeDialog() {
        final int[] opts = {5, 10, 15, 30, 60};
        final String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) labels[i] = opts[i] + " 分钟后再提醒";
        new AlertDialog.Builder(this)
                .setTitle("稍后再提醒")
                .setItems(labels, (d, which) -> snoozeAndFinish(opts[which]))
                .show();
    }

    private void snoozeAndFinish(int min) {
        if (dismissed) return;
        dismissed = true;
        h.removeCallbacksAndMessages(null);
        ReminderReceiver.snooze(this, reminder.id, timeIdx,
                System.currentTimeMillis() + min * 60_000L);
        stopService(new Intent(this, RingService.class));
        finish();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
