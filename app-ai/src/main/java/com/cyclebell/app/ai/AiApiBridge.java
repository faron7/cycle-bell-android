package com.cyclebell.app.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.cyclebell.app.ai.R;
import com.cyclebell.app.spi.ApiBridge;
import com.cyclebell.app.spi.ApiLock;

/**
 * core ↔ app-ai 的桥实现：接口入口按钮、连接凭证弹窗、AI 操作遮罩。
 *
 * <p>弹窗照 calendar-alarm 的 AiApiBridge 写法：纯原生 TextView + ScrollView + FrameLayout，
 * 按钮一律用 AlertDialog 自带按钮，绝不 inflate 含 MaterialButton 的 XML——
 * Dialog 窗口主题不是 Theme.MaterialComponents，真机（EMUI/HarmonyOS）上 inflate
 * MaterialButton 会抛 IllegalArgumentException 导致点「接口服务」闪退。</p>
 */
public class AiApiBridge implements ApiBridge {

    private final Context app;
    private final ApiServer server;
    private final ApiCredentials creds;
    private Runnable onDataChanged;
    private Activity host;
    private ApiLockOverlay overlay;
    private AlertDialog dialog;
    private boolean listening = false;

    public AiApiBridge(Context c) {
        this.app = c.getApplicationContext();
        this.creds = new ApiCredentials(app);
        this.server = new ApiServer(app, () -> {
            if (onDataChanged != null) onDataChanged.run();
        });
        ApiServer.addLockListener(this::onLockChanged);
        listening = true;
    }

    /** 锁定状态变化 → 盖/撤遮罩 + 收起凭证弹窗（凭证是独立窗口，会压在遮罩上） */
    private void onLockChanged() {
        if (ApiLock.isLocked()) {
            dismissDialog();
            if (overlay == null && host != null && !host.isFinishing() && !host.isDestroyed()) {
                overlay = ApiLockOverlay.attach(host);
            }
        } else if (overlay != null) {
            overlay.detach();
            overlay = null;
        }
    }

    @Override
    public void bindEntry(Activity hostActivity, View button, Runnable onDataChanged) {
        this.host = hostActivity;
        this.onDataChanged = onDataChanged;
        if (!listening) {
            ApiServer.addLockListener(this::onLockChanged);
            listening = true;
        }
        button.setOnClickListener(v -> showCredentials());
    }

    @Override
    public void onApiButtonClicked() {
        showCredentials();
    }

    @Override
    public void onHostResume(Activity host) {
        this.host = host;
        if (!listening) {
            ApiServer.addLockListener(this::onLockChanged);
            listening = true;
        }
    }

    @Override
    public void onHostPause(Activity host) {
        dismissDialog();   // 防止窗口泄漏
    }

    @Override
    public LockOverlay attachLock(Activity host) {
        return ApiLockOverlay.attach(host);
    }

    @Override
    public boolean blockBack(Activity host) {
        return ApiLock.isLocked();
    }

    /** 连接凭证弹窗：启动服务；仅在无密钥时生成（首次或「关闭并停止服务」后） */
    private void showCredentials() {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        dismissDialog();

        server.start();
        if (!creds.hasKey()) {
            creds.generateKey();   // 首次或清密钥后：生成新密钥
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
                FrameLayout.LayoutParams.MATCH_PARENT, dp(host, 240)));

        host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.api_dialog_title)
                .setView(box)
                .setPositiveButton(R.string.api_copy_all, (d, w) -> {
                    String text = tv.getText().toString();
                    ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("cyclebell-api", text));
                        Toast.makeText(host, R.string.api_copied, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(R.string.api_regenerate_key, (d, w) -> {
                    creds.generateKey();
                    tv.setText(buildCredentialsText());
                    // 重新生成后立即复制全部凭证信息（IP/端口/密钥）
                    ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("cyclebell-api", tv.getText().toString()));
                        Toast.makeText(host, R.string.api_key_regenerated, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.api_close_stop, (d, w) -> {
                    server.stop();
                    creds.clear();   // 显式停止：清密钥，下次打开才生成新的
                    d.dismiss();
                })
                .create();
        dialog.setOnDismissListener(d -> {
            dialog = null;
            server.stop();   // 只停服务，不清密钥——下次打开复用同一密钥
            if (host != null && !host.isFinishing()) {
                host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        });
        dialog.show();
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
