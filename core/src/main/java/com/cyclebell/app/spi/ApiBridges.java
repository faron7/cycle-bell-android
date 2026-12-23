package com.cyclebell.app.spi;

/**
 * 接口版能力注册表：接口版 Application 启动时 register()，core 通过 get() 取。
 * 基础版不注册 → get() 返回 null，所有接口入口按「不存在」处理。
 */
public final class ApiBridges {

    private static ApiBridge api;
    private static UpdateBridge update;

    private ApiBridges() {}

    public static void register(ApiBridge bridge) {
        api = bridge;
    }

    public static ApiBridge get() {
        return api;
    }

    public static void registerUpdate(UpdateBridge bridge) {
        update = bridge;
    }

    public static UpdateBridge getUpdate() {
        return update;
    }
}
