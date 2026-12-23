package com.cyclebell.app.ai;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.cyclebell.app.ai.R;

/**
 * 「AI 操作中」遮罩：接口版处理 AI 请求期间盖在界面上，防止人与 AI 同时写同一份数据；
 * 停止请求 60 秒后自动解锁（ApiLock.maybeUnlock 由 ApiServer 轮询）。
 */
public class ApiLockOverlay implements com.cyclebell.app.spi.ApiBridge.LockOverlay {

    private Dialog dialog;

    public static ApiLockOverlay attach(Activity host) {
        final ApiLockOverlay overlay = new ApiLockOverlay();
        overlay.dialog = new Dialog(host) {
            @Override
            protected void onCreate(Bundle savedInstanceState) {
                super.onCreate(savedInstanceState);
                requestWindowFeature(Window.FEATURE_NO_TITLE);
                setContentView(R.layout.dialog_api_lock);
                Window w = getWindow();
                if (w != null) {
                    w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                }
                TextView tv = findViewById(R.id.tvLockText);
                tv.setText(host.getString(R.string.api_lock_text));
                Button btn = findViewById(R.id.btnLockForce);
                btn.setOnClickListener(v -> {
                    com.cyclebell.app.spi.ApiLock.forceUnlock();
                    dismiss();
                });
            }

            @Override
            public void onBackPressed() {
                // 锁定期间拦返回键
            }

            @Override
            public void dismiss() {
                super.dismiss();
                overlay.dialog = null;
            }
        };
        overlay.dialog.show();
        return overlay;
    }

    public void detach() {
        if (dialog != null) {
            try { dialog.dismiss(); } catch (Exception ignored) { }
            dialog = null;
        }
    }
}
