package com.cyclebell.app.ai;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.cyclebell.app.ai.R;
import com.cyclebell.app.spi.ApiBridge;
import com.cyclebell.app.spi.ApiLock;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AI 通过接口操作期间的界面遮罩（接口版专用，照 calendar-alarm 口径）。
 *
 * ★ 实现方式：**独立的全屏 Dialog 窗口**，不是往 DecorView 里塞 View。
 *   塞进 DecorView 时触摸会穿到下面的列表，等于没锁住；换成 Dialog 窗口后
 *   触摸由窗口自己消费，手机端才是真的点不动。
 *
 * 仅在 ApiLock 锁定态显示：AI 停止请求 60 秒后自动解锁，或用户点「结束 AI 会话」
 * 立即停服并解锁。
 */
public class ApiLockOverlay implements ApiBridge.LockOverlay, ApiLock.Listener {

    private static final long TICK_MS = 1000L;

    private final Activity host;
    private final Dialog dialog;
    private final View overlay;
    private final TextView tvAction;
    private final TextView tvTime;
    private final TextView tvHint;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ObjectAnimator pulse;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (dialog == null || !dialog.isShowing()) return;
            updateTexts();
            ui.postDelayed(this, TICK_MS);
        }
    };

    private ApiLockOverlay(Activity host, Dialog dialog, View overlay) {
        this.host = host;
        this.dialog = dialog;
        this.overlay = overlay;
        this.tvAction = overlay.findViewById(R.id.tvLockAction);
        this.tvTime = overlay.findViewById(R.id.tvLockTime);
        this.tvHint = overlay.findViewById(R.id.tvLockHint);
    }

    /** 把遮罩挂到当前界面上（全屏 Dialog 只在锁定时 show） */
    public static ApiLockOverlay attach(Activity host) {
        Dialog d = new Dialog(host, R.style.Theme_CycleBell_ApiLock);
        View v = LayoutInflater.from(host).inflate(R.layout.dialog_api_lock, null);
        d.setContentView(v, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        d.setCancelable(false);               // 返回键 / 点外部都关不掉（会话还在跑）
        d.setCanceledOnTouchOutside(false);

        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }

        ApiLockOverlay o = new ApiLockOverlay(host, d, v);
        Button btn = v.findViewById(R.id.btnLockForce);
        btn.setOnClickListener(b -> o.confirmStop());
        ApiLock.addListener(o);
        o.apply(ApiLock.isLocked());
        return o;
    }

    /** 界面销毁时务必调用，避免窗口泄漏和监听器持有已销毁的 Activity */
    @Override
    public void detach() {
        ApiLock.removeListener(this);
        ui.removeCallbacks(ticker);
        stopPulse();
        if (dialog != null) {
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onApiLockChanged(boolean locked) {
        apply(locked);
    }

    private void apply(boolean locked) {
        if (dialog == null) return;
        ui.removeCallbacks(ticker);

        if (!locked) {
            stopPulse();
            try {
                if (dialog.isShowing()) dialog.dismiss();
            } catch (Exception ignored) {
            }
            return;
        }

        if (host.isFinishing() || (Build.VERSION.SDK_INT >= 17 && host.isDestroyed())) return;

        updateTexts();
        try {
            if (!dialog.isShowing()) dialog.show();
        } catch (Exception ignored) {
        }
        overlay.post(this::updateTexts);
        startPulse();
        ui.postDelayed(ticker, TICK_MS);
    }

    private void updateTexts() {
        String act = ApiLock.lastAction();
        tvAction.setText(act == null || act.isEmpty()
                ? host.getString(R.string.api_lock_default_action) : act);

        long at = ApiLock.lastActionAt();
        tvTime.setText(at > 0
                ? new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date(at))
                        + host.getString(R.string.api_lock_time_suffix)
                : host.getString(R.string.api_lock_waiting));

        long remain = ApiLock.idleRemainMs();
        if (remain <= 0) {
            tvHint.setText(R.string.api_lock_resuming);
        } else {
            tvHint.setText(host.getString(R.string.api_lock_hint, (remain + 999) / 1000));
        }
    }

    private void startPulse() {
        if (pulse != null) return;
        View badge = overlay.findViewById(R.id.tvLockBadge);
        if (badge == null) return;
        pulse = ObjectAnimator.ofFloat(badge, View.ALPHA, 1f, 0.4f);
        pulse.setDuration(900L);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.start();
    }

    private void stopPulse() {
        if (pulse != null) {
            try { pulse.cancel(); } catch (Exception ignored) { }
            pulse = null;
        }
        View badge = overlay.findViewById(R.id.tvLockBadge);
        if (badge != null) badge.setAlpha(1f);
    }

    /** 用户主动结束会话：停服 + 立即解锁 */
    private void confirmStop() {
        new AlertDialog.Builder(host)
                .setTitle(R.string.api_stop_confirm_title)
                .setMessage(R.string.api_stop_confirm_msg)
                .setPositiveButton(R.string.api_stop_confirm_ok, (d, w) -> {
                    try { ApiServer.get(host).stopSession(); } catch (Exception ignored) { }
                    ApiLock.forceUnlock();
                    // 直接关闭遮罩 Dialog，不依赖 listener 回调（防回调链丢失）
                    ui.removeCallbacks(ticker);
                    stopPulse();
                    try { if (dialog != null && dialog.isShowing()) dialog.dismiss(); } catch (Exception ignored) { }
                    Toast.makeText(host, R.string.api_stopped_toast, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.api_stop_confirm_cancel, null)
                .show();
    }
}
