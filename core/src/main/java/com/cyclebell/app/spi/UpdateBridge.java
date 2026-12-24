package com.cyclebell.app.spi;

import android.app.Activity;
import java.io.File;

/**
 * 「检查更新」能力桥（core 与 app-ai 之间的契约，与 {@link ApiBridge} 同一套模式）。
 *
 * <p>为什么要这一层：本地版（app-local）刻意不声明 INTERNET 权限，dex 里也不能有网络代码；
 * 所以版本检查、下载、安装引导全部放在接口版（app-ai），由它在启动时注册进来。
 * 核心模块只保留一个「入口」——关于页的按钮和启动时的静默检查，不碰任何网络 API。</p>
 *
 * <p>本地版不注册 → {@link ApiBridges#available()} 为 false，
 * 按钮退化为用浏览器打开 GitHub Releases 页（联网的是浏览器，不是本应用）。</p>
 */
public interface UpdateBridge {

    /**
     * 检查 GitHub 上的最新版本。
     *
     * @param host   宿主 Activity，用于弹窗与拉起安装界面
     * @param silent true = 启动时的静默检查（仅发现新版才提示，且有检查间隔节流）；
     *               false = 用户在关于页主动点击（无论结果都给出反馈）
     */
    void check(Activity host, boolean silent);

    /**
     * 开机后台检查（仅接口版实现）：系统每次启动查一次 GitHub，
     * 发现比当前新的接口版 APK 就返回版本号（如 "0.06"），否则返回 null。
     *
     * <p>不需要 Activity——由 app-ai 的开机接收器调用，发现新版后发通知，
     * 用户点通知回到主界面再走 {@link #check} 的完整下载安装流程。</p>
     *
     * <p>实现要求：每个开机周期最多查一次（用 elapsedRealtime 归零天然区分重启）；
     * 连不上 GitHub 时返回 null，静默失败不打扰用户。</p>
     */
    String checkOnBoot();

    /** 开机自动下载更新（仅接口版实现）：发现新版后后台静默下载，完成后发通知 */
    void autoDownload(android.content.Context ctx);

    /** 获取待安装的 APK 文件路径（有则返回，无则 null） */
    File getPendingInstallFile();

    /** 清除待安装状态 */
    void clearPendingInstall();
}
