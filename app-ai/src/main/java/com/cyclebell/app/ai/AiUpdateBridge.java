package com.cyclebell.app.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.cyclebell.app.BuildConfigWrapper;
import com.cyclebell.app.spi.UpdateBridge;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 检查更新（仅接口版有网络能力）：
 * 读 GitHub `releases/latest` 的 tag（v<版本>）与附件 APK，与本地版本比较，
 * 新版则下载到 update/ 目录、经 FileProvider 授权给系统安装器。
 */
public class AiUpdateBridge implements UpdateBridge {

    private static final String REPO = "faron7/cycle-bell-android";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final int MIN_APK_SIZE = 1024 * 1024;

    private final android.content.Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String latestVersion = null;
    private String apkUrl = null;
    private long apkSize = 0;

    public AiUpdateBridge(android.content.Context c) {
        this.app = c.getApplicationContext();
    }

    /** 是否有可用更新 */
    public boolean hasUpdate() {
        String current = BuildConfigWrapper.versionName(app);
        return latestVersion != null && !latestVersion.isEmpty() && !latestVersion.equals(current);
    }

    public String latestVersion() {
        return latestVersion == null ? "" : latestVersion;
    }

    @Override
    public void checkForUpdate(final Runnable onResult) {
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(API).openConnection();
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", "CycleBell-Updater");
                if (conn.getResponseCode() != 200) {
                    main.post(() -> onResult.run());
                    return;
                }
                String body = readAll(conn);
                JSONObject o = new JSONObject(body);
                String tag = o.optString("tag_name", "");
                latestVersion = tag.startsWith("v") ? tag.substring(1) : tag;
                apkUrl = null;
                apkSize = 0;
                if (o.has("assets")) {
                    org.json.JSONArray assets = o.getJSONArray("assets");
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name", "");
                        if (name.toLowerCase().endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            apkSize = a.optLong("size", 0);
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
                latestVersion = null;
            }
            main.post(onResult);
        }).start();
    }

    @Override
    public void showUpdateDialog(final Activity host) {
        checkForUpdate(() -> {
            String current = BuildConfigWrapper.versionName(host);
            boolean hasUpdate = latestVersion != null
                    && !latestVersion.isEmpty()
                    && !latestVersion.equals(current);
            if (!hasUpdate) {
                new AlertDialog.Builder(host)
                        .setTitle(com.cyclebell.app.R.string.check_update_title)
                        .setMessage(host.getString(com.cyclebell.app.R.string.update_latest, current))
                        .setPositiveButton(com.cyclebell.app.R.string.btn_confirm, null)
                        .show();
                return;
            }
            new AlertDialog.Builder(host)
                    .setTitle(host.getString(com.cyclebell.app.R.string.update_found_title, latestVersion))
                    .setMessage(host.getString(com.cyclebell.app.R.string.update_found_msg, current, latestVersion))
                    .setPositiveButton(com.cyclebell.app.R.string.update_confirm, (d, w) -> downloadAndInstall())
                    .setNegativeButton(com.cyclebell.app.R.string.update_later, null)
                    .show();
        });
    }

    /** 下载 APK 并拉起系统安装器 */
    private void downloadAndInstall() {
        new Thread(() -> {
            try {
                File dir = new File(app.getFilesDir(), "update");
                dir.mkdirs();
                File out = new File(dir, "CycleBell-update.apk");
                HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setRequestProperty("User-Agent", "CycleBell-Updater");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(120000);
                if (conn.getResponseCode() != 200) return;
                long total = conn.getContentLength();
                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                }
                if (out.length() < MIN_APK_SIZE) return;               // 太小，不是 APK
                if (apkSize > 0 && out.length() != apkSize) return;   // 大小与 GitHub 记录不符
                if (!startsWithPk(out)) return;                       // 文件头必须是 PK（zip/apk）

                main.post(() -> {
                    try {
                        Uri uri = androidx.core.content.FileProvider.getUriForFile(app,
                                app.getPackageName() + ".fileprovider", out);
                        Intent intent = new Intent(Intent.ACTION_VIEW)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                                && !app.getPackageManager().canRequestPackageInstalls()) {
                            Intent settings = new Intent(android.provider.Settings
                                    .ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                                    .setData(Uri.parse("package:" + app.getPackageName()))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            app.startActivity(settings);
                            return;
                        }
                        app.startActivity(intent);
                    } catch (Exception ignored) {
                    }
                });
            } catch (Exception ignored) {
            }
        }).start();
    }

    private static boolean startsWithPk(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int b1 = in.read();
            int b2 = in.read();
            return b1 == 'P' && b2 == 'K';
        } catch (Exception e) {
            return false;
        }
    }

    private static String readAll(HttpURLConnection conn) throws Exception {
        try (InputStream in = conn.getInputStream();
             java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
