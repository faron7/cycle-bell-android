package com.cyclebell.app.spi;

/**
 * 检查更新能力桥（core 与 app-ai 之间的契约）。
 * 基础版无网络能力：getUpdate() 返回 null，界面「检查更新」按钮降级跳浏览器。
 */
public interface UpdateBridge {

    /** 是否已有可用更新（异步查 GitHub releases/latest） */
    void checkForUpdate(Runnable onResult);

    /** 手动触发检查并弹窗展示结果 */
    void showUpdateDialog(android.app.Activity host);
}
