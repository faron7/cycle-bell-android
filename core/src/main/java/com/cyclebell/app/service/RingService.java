package com.cyclebell.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;

/**
 * 响铃前台服务：常驻通知（点击拉起全屏页）+ 默认提醒铃声 + 循环振动。
 * 通知内容取该模板当日清单的未完成事项。RingActivity 点「确认」后 stopSelf。
 */
public class RingService extends Service {

    public static final String EXTRA_TEMPLATE_ID = "template_id";
    public static final String EXTRA_REMINDER_IDX = "reminder_idx";
    public static final String EXTRA_REMINDER_ID = "reminder_id";

    private static final String CHANNEL_ID = "cyclebell_reminder";
    private static final int NOTIF_ID = 1001;

    private Ringtone ringtone;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean ringing = false;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        // 持有 WakeLock 保证 CPU 不睡，息屏后 RingActivity 不会被回收
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cyclebell:ring");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        long reminderId = intent != null ? intent.getLongExtra(EXTRA_REMINDER_ID, -1) : -1;
        long templateId = intent != null ? intent.getLongExtra(EXTRA_TEMPLATE_ID, -1) : -1;
        if (reminderId < 0 && templateId < 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        ringing = true;
        startForeground(NOTIF_ID, buildNotification(reminderId, templateId),
                Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);

        // 持有 WakeLock 保 CPU
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(15 * 60 * 1000L);

        // 前台服务就绪后拉起全屏页（绕过后台启动限制）
        openRingScreen(reminderId, templateId);
        // 部分系统会拦截第一次后台启动，隔 1s / 3s 再兜底重试（SINGLE_TOP，重复拉起无害）
        handler.postDelayed(() -> { if (ringing) openRingScreen(reminderId, templateId); }, 1000);
        handler.postDelayed(() -> { if (ringing) openRingScreen(reminderId, templateId); }, 3000);

        playRing();
        startVibrate();
        return START_STICKY;
    }

    /** 拉起全屏响铃页（前台服务启动 Activity 是允许的）；失败由通知 fullScreenIntent 兜底 */
    private void openRingScreen(long reminderId, long templateId) {
        try {
            Intent show = new Intent(this, com.cyclebell.app.ui.RingActivity.class);
            show.putExtra(EXTRA_REMINDER_ID, reminderId);
            show.putExtra(EXTRA_TEMPLATE_ID, templateId);
            show.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(show);
        } catch (Exception ignored) {
            // 万一被拦，还有通知的 fullScreenIntent 兜底
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.ring_channel_name), NotificationManager.IMPORTANCE_MAX);
                ch.setDescription(getString(R.string.ring_channel_desc));
                ch.enableVibration(true);
                ch.setBypassDnd(true);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(long reminderId, long templateId) {
        Intent open = new Intent(this, com.cyclebell.app.ui.RingActivity.class);
        open.putExtra(EXTRA_REMINDER_ID, reminderId);
        open.putExtra(EXTRA_TEMPLATE_ID, templateId);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 300001, open,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);

        TemplateStore.Template t = TemplateStore.get(this, templateId);
        String title = (t == null || t.name.isEmpty()) ? getString(R.string.ring_notif_title) : t.name;
        StringBuilder pending = new StringBuilder();
        ChecklistStore.Checklist cl = ChecklistStore.todayOf(this, templateId);
        if (cl != null) {
            for (ChecklistStore.CheckItem it : cl.items) {
                if (!it.done) {
                    if (pending.length() > 0) pending.append("、");
                    pending.append(it.name);
                }
            }
        } else if (t != null && t.items != null) {
            pending.append(String.join("、", t.items));
        }
        String text = pending.length() == 0
                ? getString(R.string.ring_all_done)
                : getString(R.string.ring_pending_prefix, pending.toString());

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setAutoCancel(false)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build();
    }

    /** 播放系统默认提醒铃声（不自动循环，Ringtone 一直响到 stop） */
    private void playRing() {
        try {
            android.net.Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            ringtone = RingtoneManager.getRingtone(getApplicationContext(), uri);
            if (ringtone != null) {
                ringtone.setStreamType(AudioManager.STREAM_ALARM);
                ringtone.play();
            }
        } catch (Exception ignored) {
        }
    }

    private void startVibrate() {
        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            long[] pattern = {0, 800, 400, 800, 400};
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0)); // 循环
            } else {
                vibrator.vibrate(pattern, 0);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        ringing = false;
        handler.removeCallbacksAndMessages(null);
        if (ringtone != null) {
            try { ringtone.stop(); } catch (Exception ignored) { }
            ringtone = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) { }
            vibrator = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
