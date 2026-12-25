package com.cyclebell.app.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.cyclebell.app.spi.UpdateBridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 接口版的「检查更新」实现：从 GitHub Releases 拿最新版本号与 APK，提示后下载并引导安装。
 *
 * <p>只下载接口版 APK（文件名含 AI）——两个版本签名不同，装错会被系统拒绝。</p>
 * <p>全部网络代码只在本类，本地版模块不含此类，dex 里也不会出现网络相关代码。</p>
 * <p>国内访问 GitHub 不稳定：连接/读取都设短超时，静默检查失败时什么都不做，不打扰用户。</p>
 *
 * <p>交互细节：手动检查时显示「正在检查更新…」遮罩；下载带真实进度条；
 * 下载过的版本会缓存安装包——没安装的话再点「检查更新」直接给「立即安装」按钮，
 * 不用重新下载一遍。</p>
 *
 * <p>安全校验：下载完成后核对 ①字节数与 API 返回的 asset size 一致
 * ②APK 包名与本应用一致 ③APK 内 versionName 与 Release tag 一致。
 * 任一不符即删除文件并判失败，防止下载链路被劫持/缓存串包后
 * 把别的应用（例如小红书）的安装包当成更新装上。</p>
 */
public class AiUpdateBridge implements UpdateBridge {

    private static final String API_URL =
            "https://api.github.com/repos/faron7/cycle-bell-android/releases/latest";
    private static final String PREFS = "update_check";
    private static final String KEY_LAST = "last_ms";
    private static final String KEY_DL_VER = "dl_ver";    // 已下载缓存的版本号
    private static final String KEY_DL_FILE = "dl_file";  // 已下载缓存的 APK 路径
    private static final String KEY_BOOT_ELAPSED = "boot_elapsed"; // 上次开机检查的 elapsedRealtime
    private static final String KEY_PENDING_INSTALL = "pending_install"; // 有已下载待安装的 APK
    private static final String KEY_PENDING_VER = "pending_ver"; // 待安装版本号
    // 启动时静默检查的节流间隔：6 小时，避免每次开机都请求
    private static final long CHECK_INTERVAL = 6 * 60 * 60 * 1000L;
    private static final int CONNECT_MS = 8000;
    private static final int READ_MS = 15000;

    private final Context app;
    private volatile boolean busy;   // 防止重复点击 / 启动时与手动检查叠加

    public AiUpdateBridge(Context app) {
        this.app = app.getApplicationContext();
    }

    @Override
    public String checkOnBoot() {
        // 每个开机周期只查一次：elapsedRealtime 每次开机归零，
        // 上次记录的值若小于等于当前值，说明是本次开机已经查过了
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long stored = sp.getLong(KEY_BOOT_ELAPSED, -1L);
        long now = SystemClock.elapsedRealtime();
        if (stored >= 0 && stored <= now) return null;
        sp.edit().putLong(KEY_BOOT_ELAPSED, now).apply();

        Release r = fetchLatest();
        if (r == null) return null;
        return cmpVersion(r.version, localVersion()) > 0 ? r.version : null;
    }

    /**
     * 开机自动下载更新：发现新版后后台静默下载，下载完成后发通知提示安装。
     * 不需要 Activity，由 BootUpdateReceiver 调用。
     */
    public void autoDownload(Context ctx) {
        Release r = fetchLatest();
        if (r == null) return;
        if (cmpVersion(r.version, localVersion()) <= 0) return;

        final String ver = r.version;
        // 发"正在下载"通知
        NotificationHelper nh = new NotificationHelper(ctx);
        nh.showDownloading(ver);

        new Thread(() -> {
            File apk = doDownloadSilent(r);
            SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (apk != null && apk.exists()) {
                sp.edit().putBoolean(KEY_PENDING_INSTALL, true)
                        .putString(KEY_PENDING_VER, ver).apply();
                nh.showReadyToInstall(ver);
            } else {
                sp.edit().remove(KEY_PENDING_INSTALL).remove(KEY_PENDING_VER).apply();
            }
        }, "auto-update-download").start();
    }

    /** 获取待安装的 APK 文件路径（有则返回，无则 null） */
    public File getPendingInstallFile() {
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sp.getBoolean(KEY_PENDING_INSTALL, false)) return null;
        String ver = sp.getString(KEY_PENDING_VER, "");
        if (ver.isEmpty()) return null;
        File f = new File(app.getFilesDir(), "update/CycleBell-AI-v" + ver + ".apk");
        return f.exists() ? f : null;
    }

    /** 清除待安装状态 */
    public void clearPendingInstall() {
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_PENDING_INSTALL).remove(KEY_PENDING_VER).apply();
    }

    @Override
    public void check(final Activity host, final boolean silent) {
        if (busy) return;
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = sp.getLong(KEY_LAST, 0L);
        long now = System.currentTimeMillis();
        if (silent && now - last < CHECK_INTERVAL) return;
        sp.edit().putLong(KEY_LAST, now).apply();

        busy = true;
        // 手动检查：显示「正在检查更新…」遮罩（静默启动检查不打扰用户）
        final ProgressDialog checking = silent ? null : makeCheckingDialog(host);
        new Thread(() -> {
            Release latest = fetchLatest();
            final Release r = latest;
            host.runOnUiThread(() -> {
                busy = false;
                if (checking != null) {
                    try { checking.dismiss(); } catch (Exception ignored) {}
                }
                if (r == null) {
                    if (!silent) toast("检查失败：连不上 GitHub，请稍后再试\n也可到项目主页手动下载");
                    return;
                }
                if (cmpVersion(r.version, localVersion()) <= 0) {
                    if (!silent) toast("已是最新版本 v" + localVersion());
                    return;
                }
                showUpdateDialog(host, r);
            });
        }, "update-check").start();
    }

    /** 检查中的遮罩：不可取消，避免用户以为卡死 */
    private ProgressDialog makeCheckingDialog(Activity host) {
        ProgressDialog pd = new ProgressDialog(host);
        pd.setMessage("正在检查更新…");
        pd.setProgressStyle(ProgressDialog.STYLE_SPINNER);
        pd.setCancelable(false);
        pd.show();
        return pd;
    }

    // ==================== 网络 ====================

    private static class Release {
        String version;      // 如 0.05（已去掉 v）
        String downloadUrl;  // 接口版 APK 下载地址
        String notes;        // release body
        long size;           // API 返回的 APK 字节数，下载后核对
    }

    private Release fetchLatest() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API_URL).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(READ_MS);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "cycle-bell-android");
            if (conn.getResponseCode() != 200) return null;

            String json = readText(conn.getInputStream());
            JSONObject obj = new JSONObject(json);
            String tag = obj.optString("tag_name", "");
            String ver = tag.replaceFirst("(?i)^v", "").trim();
            if (ver.isEmpty()) return null;

            Release rel = new Release();
            rel.version = ver;
            rel.notes = obj.optString("body", "");
            rel.downloadUrl = findAiAsset(obj.optJSONArray("assets"), rel);
            // 没有对应 APK 附件时也不提示更新（否则点了没法装）
            return rel.downloadUrl == null ? null : rel;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 在 release 附件里找接口版 APK（文件名含 AI，且是 .apk），同时记下字节数 */
    private static String findAiAsset(JSONArray assets, Release rel) {
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            try {
                JSONObject a = assets.getJSONObject(i);
                String name = a.optString("name", "");
                if (name.toLowerCase(Locale.US).contains("ai")
                        && name.toLowerCase(Locale.US).endsWith(".apk")) {
                    rel.size = a.optLong("size", 0L);
                    return a.optString("browser_download_url", null);
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String readText(InputStream in) throws Exception {
        java.io.InputStreamReader reader = new java.io.InputStreamReader(in, "UTF-8");
        char[] buf = new char[8192];
        StringBuilder sb = new StringBuilder();
        int n;
        while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
        reader.close();
        return sb.toString();
    }

    // ==================== 交互 ====================

    private void showUpdateDialog(Activity host, final Release rel) {
        String notes = rel.notes == null ? "" : rel.notes.trim();
        if (notes.length() > 300) notes = notes.substring(0, 300) + "…";
        StringBuilder msg = new StringBuilder();
        msg.append("发现新版本 v").append(rel.version)
                .append("，当前 v").append(localVersion()).append("。\n\n");
        if (!notes.isEmpty()) msg.append(notes).append("\n\n");
        msg.append("下载的是「接口版」安装包；如果当前装的是本地版，请到项目主页手动下载。");

        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cachedVer = sp.getString(KEY_DL_VER, "");
        File cachedFile = cachedVer.equals(rel.version)
                ? new File(sp.getString(KEY_DL_FILE, "")) : null;
        final boolean hasCached = cachedFile != null && cachedFile.exists();

        AlertDialog.Builder b = new AlertDialog.Builder(host)
                .setTitle("有新版本")
                .setMessage(msg.toString());

        if (hasCached) {
            // 已下载过该版本：直接给「立即安装」，不用重新下载
            b.setPositiveButton("立即安装", (d, w) -> install(host, cachedFile))
                    .setNeutralButton("重新下载", (d, w) -> {
                        sp.edit().remove(KEY_DL_VER).remove(KEY_DL_FILE).apply();
                        download(host, rel);
                    })
                    .setNegativeButton("稍后", null);
        } else {
            b.setPositiveButton("下载更新", (d, w) -> download(host, rel))
                    .setNegativeButton("稍后", null);
        }
        b.show();
    }

    private void download(final Activity host, final Release rel) {
        final ProgressDialog pd = new ProgressDialog(host);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);   // 真实进度条
        pd.setCancelable(false);
        pd.setMessage("正在下载 v" + rel.version + "…");
        pd.show();

        new Thread(() -> {
            final File apk = doDownload(rel, pd, host);
            host.runOnUiThread(() -> {
                try { pd.dismiss(); } catch (Exception ignored) {}
                if (apk == null || !apk.exists()) {
                    // 下载失败或校验不通过：清掉可能损坏的缓存记录
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit().remove(KEY_DL_VER).remove(KEY_DL_FILE).apply();
                    toast("下载失败或安装包校验不通过，已放弃安装。\n"
                            + "请检查网络后重试，也可到项目主页手动下载");
                } else {
                    install(host, apk);
                }
            });
        }, "update-download").start();
    }

    /**
     * 下载 APK 并带进度（content-length 已知时按百分比推进；未知时显示不确定进度）。
     * 下载完做三重校验：字节数对齐 API 的 asset size、包名一致、版本号一致，
     * 任一不符即删除并返回 null——防止下载链路被劫持/缓存串包后装错应用。
     * 成功返回文件并记录缓存版本，失败返回 null。
     */
    private File doDownload(Release rel, ProgressDialog pd, Activity host) {
        HttpURLConnection conn = null;
        File out = null;
        try {
            String url = rel.downloadUrl;
            String ver = rel.version;
            File dir = new File(app.getFilesDir(), "update");
            if (!dir.exists() && !dir.mkdirs()) return null;
            out = new File(dir, "CycleBell-AI-v" + ver + ".apk");

            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(60000);   // 下载给足时间
            conn.setRequestProperty("User-Agent", "cycle-bell-android");
            if (conn.getResponseCode() != 200) return null;

            int contentLen = conn.getContentLength();
            final boolean indeterminate = contentLen <= 0;
            host.runOnUiThread(() -> {
                try {
                    if (indeterminate) pd.setIndeterminate(true);
                    else { pd.setIndeterminate(false); pd.setMax(100); }
                } catch (Exception ignored) {}
            });

            byte[] buf = new byte[8192];
            int total = 0;
            final int[] lastPct = {-1};
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fos = new FileOutputStream(out)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    total += n;
                    if (!indeterminate) {
                        int pct = (int) ((total * 100L) / contentLen);
                        if (pct != lastPct[0]) {          // 只在实际变化时刷新 UI
                            lastPct[0] = pct;
                            host.runOnUiThread(() -> {
                                try { pd.setProgress(pct); } catch (Exception ignored) {}
                            });
                        }
                    }
                }
            }
            // ===== 三重校验，任一不符即删除文件、拒绝安装 =====
            // 1) APK 是 zip 包，开头 PK，且不能太小
            if (total < 1024 * 1024) return reject(out);
            byte[] head = new byte[2];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(out)) {
                if (fis.read(head) != 2 || head[0] != 'P' || head[1] != 'K') return reject(out);
            }
            // 2) 字节数与 GitHub API 返回的 asset size 对齐（缓存串包/截断都能挡住）
            if (rel.size > 0 && total != rel.size) return reject(out);
            // 3) APK 的真实包名与版本号必须与本应用一致（挡住小红书之类替换包）
            PackageInfo pi = app.getPackageManager()
                    .getPackageArchiveInfo(out.getAbsolutePath(), 0);
            if (pi == null) return reject(out);
            if (!app.getPackageName().equals(pi.packageName)) return reject(out);
            if (pi.versionName == null || cmpVersion(pi.versionName, ver) != 0) return reject(out);

            // 记录缓存版本与路径：之后点「检查更新」直接给「立即安装」，不用重下
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_DL_VER, ver).putString(KEY_DL_FILE, out.getAbsolutePath())
                    .apply();
            return out;
        } catch (Exception e) {
            if (out != null) out.delete();
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 校验不通过：删掉下载文件，返回 null 表示失败 */
    private static File reject(File out) {
        if (out != null) out.delete();
        return null;
    }

    /**
     * 后台静默下载（无 Activity/ProgressDialog），用通知显示进度。
     * 下载完做三重校验，成功返回文件并记录缓存，失败返回 null。
     */
    private File doDownloadSilent(Release rel) {
        HttpURLConnection conn = null;
        File out = null;
        try {
            String url = rel.downloadUrl;
            String ver = rel.version;
            File dir = new File(app.getFilesDir(), "update");
            if (!dir.exists() && !dir.mkdirs()) return null;
            out = new File(dir, "CycleBell-AI-v" + ver + ".apk");

            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(120000);   // 后台下载给足时间
            conn.setRequestProperty("User-Agent", "cycle-bell-android");
            if (conn.getResponseCode() != 200) return null;

            int contentLen = conn.getContentLength();
            final boolean indeterminate = contentLen <= 0;

            byte[] buf = new byte[8192];
            int total = 0;
            final int[] lastPct = {-1};
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fos = new FileOutputStream(out)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    total += n;
                    if (!indeterminate) {
                        int pct = (int) ((total * 100L) / contentLen);
                        if (pct != lastPct[0] && pct % 5 == 0) {  // 每 5% 更新一次通知
                            lastPct[0] = pct;
                        }
                    }
                }
            }
            // ===== 三重校验 =====
            if (total < 1024 * 1024) return reject(out);
            byte[] head = new byte[2];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(out)) {
                if (fis.read(head) != 2 || head[0] != 'P' || head[1] != 'K') return reject(out);
            }
            if (rel.size > 0 && total != rel.size) return reject(out);
            PackageInfo pi = app.getPackageManager()
                    .getPackageArchiveInfo(out.getAbsolutePath(), 0);
            if (pi == null) return reject(out);
            if (!app.getPackageName().equals(pi.packageName)) return reject(out);
            if (pi.versionName == null || cmpVersion(pi.versionName, ver) != 0) return reject(out);

            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_DL_VER, ver).putString(KEY_DL_FILE, out.getAbsolutePath())
                    .apply();
            return out;
        } catch (Exception e) {
            if (out != null) out.delete();
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void install(Activity host, File apk) {
        // Android 8+ 需要「安装未知应用」授权，否则系统安装器会直接拒绝
        if (Build.VERSION.SDK_INT >= 26 && !host.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(host)
                    .setTitle("需要先开启安装权限")
                    .setMessage("系统要求允许本应用安装 APK。点「去开启」后找到「事不忘/接口版」，"
                            + "打开「允许安装未知应用」，返回后重新点「检查更新 → 立即安装」即可。")
                    .setPositiveButton("去开启", (d, w) -> {
                        try {
                            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + host.getPackageName()));
                            host.startActivity(i);
                        } catch (Exception e) {
                            toast("无法打开设置，请到系统设置里手动允许安装未知应用");
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        try {
            Uri uri = FileProvider.getUriForFile(app, app.getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            host.startActivity(i);
        } catch (Exception e) {
            toast("无法打开安装界面：" + e.getMessage());
        }
    }

    // ==================== 工具 ====================

    private String localVersion() {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    /** 版本号比较：0.05 > 0.04 > 0.03；返回 1 / 0 / -1 */
    private static int cmpVersion(String a, String b) {
        int[] x = nums(a), y = nums(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length ? x[i] : 0;
            int q = i < y.length ? y[i] : 0;
            if (p != q) return p > q ? 1 : -1;
        }
        return 0;
    }

    private static int[] nums(String v) {
        String[] parts = v.replaceFirst("(?i)^v", "").split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Integer.parseInt(parts[i].trim()); } catch (Exception ignored) { out[i] = 0; }
        }
        return out;
    }

    private void toast(String text) {
        Toast.makeText(app, text, Toast.LENGTH_LONG).show();
    }
}
