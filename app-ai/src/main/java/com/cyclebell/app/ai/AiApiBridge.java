package com.cyclebell.app.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.cyclebell.app.ai.R;
import com.cyclebell.app.spi.ApiBridge;
import com.cyclebell.app.spi.ApiLock;

/**
 * core ↔ app-ai 的桥实现：接口入口按钮、连接凭证弹窗、AI 操作遮罩。
 *
 * <p>照 calendar-alarm 口径：**服务生命周期与弹窗/前台彻底解耦**。
 * 点「接口服务」开启会话后，服务持续运行（APP 退到后台、弹窗收起都不停服），
 * 只有用户点「关闭并停止服务」或在遮罩上点「结束 AI 会话」才停服；
 * AI 请求进来时自动收起凭证弹窗并盖全屏遮罩，手机端不可操作，
 * 停止请求 60 秒后自动解锁。</p>
 *
 * <p>凭证弹窗纯原生 TextView + ScrollView + FrameLayout，按钮一律用 AlertDialog 自带按钮，
 * 绝不在 Dialog 里 inflate 含 MaterialButton 的 XML（EMUI/HarmonyOS 真机必崩）。</p>
 */
public class AiApiBridge implements ApiBridge {

    private final Context app;
    private final ApiServer server;
    private final ApiCredentials creds;
    private Runnable onDataChanged;
    private Activity host;
    private View entryButton;
    private ApiLockOverlay overlay;
    private AlertDialog dialog;
    private boolean listenerAdded = false;

    /** 锁定态变化：收起凭证弹窗 + 盖/撤全屏遮罩 + 同步按钮与常亮 */
    private final ApiLock.Listener lockListener = locked -> {
        if (locked) {
            dismissDialog();
            syncOverlay();
        } else {
            detachOverlay();
        }
        syncKeepScreenOn();
        syncButton();
    };

    public AiApiBridge(Context c) {
        this.app = c.getApplicationContext();
        this.creds = new ApiCredentials(app);
        this.server = ApiServer.get(app);
        addLockListener();
    }

    private void addLockListener() {
        if (listenerAdded) return;
        ApiLock.addListener(lockListener);
        listenerAdded = true;
    }

    private void removeLockListener() {
        if (!listenerAdded) return;
        ApiLock.removeListener(lockListener);
        listenerAdded = false;
    }

    @Override
    public void bindEntry(Activity hostActivity, View button, Runnable onDataChanged) {
        this.host = hostActivity;
        this.entryButton = button;
        this.onDataChanged = onDataChanged;
        server.setOnChanged(() -> {
            if (this.onDataChanged != null) this.onDataChanged.run();
        });
        addLockListener();
        button.setOnClickListener(v -> showCredentials());
        syncButton();
        syncKeepScreenOn();
    }

    @Override
    public void onApiButtonClicked() {
        showCredentials();
    }

    @Override
    public void onHostResume(Activity host) {
        this.host = host;
        server.setOnChanged(() -> {
            if (onDataChanged != null) onDataChanged.run();
        });
        addLockListener();
        syncKeepScreenOn();
        syncButton();
        syncOverlay();   // 后台期间若仍处于锁定态，回到前台立即补上遮罩
    }

    @Override
    public void onHostPause(Activity host) {
        server.setOnChanged(null);
        removeLockListener();
        dismissDialog();     // 防窗口泄漏；绝不停服
        detachOverlay();     // 防窗口泄漏；绝不停服
        if (host != null && !host.isFinishing()) {
            host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    public LockOverlay attachLock(Activity host) {
        return ApiLockOverlay.attach(host);
    }

    @Override
    public boolean blockBack(Activity host) {
        if (!ApiLock.isLocked()) return false;
        Toast.makeText(host, R.string.api_back_blocked, Toast.LENGTH_SHORT).show();
        return true;
    }

    /** AI 图标：接口会话运行中变绿，空闲时保持主题蓝 */
    private void syncButton() {
        if (!(entryButton instanceof ImageButton)) return;
        ((ImageButton) entryButton).setImageTintList(ColorStateList.valueOf(
                server.isRunning() ? 0xFF2E7D32 : 0xFF1565C0));
    }

    private void syncKeepScreenOn() {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        if (server.isRunning()) {
            host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void syncOverlay() {
        if (!ApiLock.isLocked() || overlay != null) return;
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        overlay = ApiLockOverlay.attach(host);
    }

    private void detachOverlay() {
        if (overlay != null) {
            overlay.detach();
            overlay = null;
        }
    }

    /** 连接凭证弹窗：开启（或续用）会话；收起弹窗绝不停服 */
    private void showCredentials() {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        if (ApiLock.isLocked()) {
            Toast.makeText(host, R.string.api_back_blocked, Toast.LENGTH_SHORT).show();
            return;
        }
        dismissDialog();

        if (!server.isRunning()) {
            if (!server.startSession()) {
                new AlertDialog.Builder(host)
                        .setTitle(R.string.api_no_lan_title)
                        .setMessage(R.string.api_no_lan_msg)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
                return;
            }
            if (!creds.hasKey()) creds.generateKey();   // 首次或显式停止后生成新密钥
            syncKeepScreenOn();
            syncButton();
        }

        final TextView tv = new TextView(host);
        tv.setText(buildCredentialsText());
        tv.setTextIsSelectable(true);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(12);
        tv.setTextColor(0xFF263238);
        int pad = dp(host, 14);
        tv.setPadding(pad, pad, pad, pad);

        ScrollView sc = new ScrollView(host);
        sc.addView(tv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        FrameLayout box = new FrameLayout(host);
        box.addView(sc, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(host, 260)));

        dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.api_dialog_title)
                .setView(box)
                .setPositiveButton(R.string.api_copy_all, (d, w) -> copyText(tv.getText().toString()))
                .setNeutralButton(R.string.api_regenerate_key, (d, w) -> {
                    creds.generateKey();
                    tv.setText(buildCredentialsText());
                    copyText(tv.getText().toString());
                    Toast.makeText(host, R.string.api_key_regenerated, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.api_close_stop, (d, w) -> stopSession())
                .create();
        dialog.setOnDismissListener(d -> {
            dialog = null;
            // ★ 只收起弹窗：服务继续运行、密钥继续有效，直到用户主动停止
        });
        dialog.show();
    }

    private void stopSession() {
        server.stopSession();
        creds.clear();   // 显式停止：密钥作废，下次打开生成新密钥
        syncKeepScreenOn();
        syncButton();
        Toast.makeText(host, R.string.api_session_stopped, Toast.LENGTH_SHORT).show();
    }

    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("cyclebell-api", text));
            Toast.makeText(host, R.string.api_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private String buildCredentialsText() {
        String key = creds.currentKey();   // 只读，不生成——生成由调用方控制
        String ip = ApiServer.lanIp(app);
        int port = server.port();
        return app.getString(R.string.api_guide, ip, port, key);
    }

    private static int dp(Context c, int value) {
        return (int) (value * c.getResources().getDisplayMetrics().density);
    }

    private void dismissDialog() {
        if (dialog != null) {
            try { dialog.dismiss(); } catch (Exception ignored) { }
            dialog = null;
        }
    }
}
