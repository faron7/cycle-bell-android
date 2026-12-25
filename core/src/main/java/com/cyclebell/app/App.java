package com.cyclebell.app;

import android.app.Application;

import com.cyclebell.app.receiver.GenerateReceiver;
import com.cyclebell.app.scheduler.ChecklistGenerator;

/**
 * 应用入口：
 *  - 补生成今日清单（幂等）
 *  - 确保每日生成闹钟的链式注册存在
 * （提醒响铃完全由系统日历日程负责，APP 内不再注册提醒闹钟）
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
    }
}
