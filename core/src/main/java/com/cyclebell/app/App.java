package com.cyclebell.app;

import android.app.Application;

import com.cyclebell.app.receiver.GenerateReceiver;
import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.scheduler.ReminderScheduler;

/**
 * 应用入口：
 *  - 补生成今日清单（幂等）
 *  - 确保每日生成闹钟的链式注册存在
 *  - 全量重注册提醒（App 被杀后闹钟丢失，重启进程即恢复）
 */
public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        init(this);
    }

    /** 供两个版本的 Application 共用（接口版有自己的 Application 类） */
    public static void init(android.content.Context c) {
        ChecklistGenerator.ensureTodayGenerated(c);
        GenerateReceiver.ensureScheduled(c);
        ReminderScheduler.rescheduleAll(c);
    }
}
