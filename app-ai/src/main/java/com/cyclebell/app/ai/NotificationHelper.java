package com.cyclebell.app.ai;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import com.cyclebell.app.R;

/** 通知：开机发现新版 → 自动下载 → 下载完成提示安装 */
public class NotificationHelper {

    private static final String CHANNEL = "cyclebell_update";

    private final Context app;

    public NotificationHelper(Context c) {
        this.app = c.getApplicationContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager)
                    app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        app.getString(R.string.update_channel_name), NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
        }
    }

    /** 发现新版本（旧逻辑保留） */
    public void showUpdateFound(String text) {
        Intent open = new Intent(app, com.cyclebell.app.ui.MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(app, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(app.getString(R.string.update_notice_title))
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(pi);
        NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(2001, b.build());
    }

    /** 正在后台下载更新 */
    public void showDownloading(String ver) {
        NotificationCompat.Builder b = new NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(app.getString(R.string.update_downloading_title))
                .setContentText(app.getString(R.string.update_downloading_msg, ver))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setAutoCancel(false);
        NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(2002, b.build());
    }

    /** 下载完成，可以安装了：点击通知 → MainActivity → 弹安装对话框 */
    public void showReadyToInstall(String ver) {
        Intent open = new Intent(app, com.cyclebell.app.ui.MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(com.cyclebell.app.ui.MainActivity.EXTRA_INSTALL_UPDATE, true);
        PendingIntent pi = PendingIntent.getActivity(app, 2, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_alarm)
                .setContentTitle(app.getString(R.string.update_ready_title))
                .setContentText(app.getString(R.string.update_ready_msg, ver))
                .setAutoCancel(true)
                .setContentIntent(pi);
        NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(2003, b.build());
    }
}
