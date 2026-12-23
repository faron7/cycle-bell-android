package com.cyclebell.app.ai;

import android.app.Application;

import com.cyclebell.app.App;
import com.cyclebell.app.spi.ApiBridges;

/**
 * 接口版 Application：启动时把接口能力（ApiServer）与更新能力注册进 core 的桥。
 * core 里所有接口相关入口都通过 ApiBridges.get() 取，基础版取到 null 按「不存在」处理。
 */
public class CycleBellAiApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        ApiBridges.register(new AiApiBridge(this));
        ApiBridges.registerUpdate(new AiUpdateBridge(this));
        // 与基础版共用启动初始化：补生成清单 + 链式闹钟 + 重排提醒 + 滚动续期系统日程
        App.init(this);
    }
}
