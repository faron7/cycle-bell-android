package com.cyclebell.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Button;
import android.widget.Toast;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.ReminderScheduler;

import java.util.ArrayList;
import java.util.List;

/**
 * 模板删除确认：模板已被任何提醒引用时不可删除（弹窗说明），
 * 未被引用时长按条目弹出确认框；确认后仅删除模板本身，
 * 已生成的清单与系统日历日程保留不动。
 */
public final class TemplateDeleteGuard {

    private TemplateDeleteGuard() {}

    public static void show(final Activity ctx, final TemplateStore.Template t, final Runnable afterDeleted) {
        if (ctx == null || t == null) return;
        String name = t.name.isEmpty() ? ctx.getString(R.string.unnamed_template) : t.name;

        List<String> linked = new ArrayList<>();
        for (ReminderStore.Reminder r : ReminderStore.load(ctx)) {
            if (r.templateId == t.id) linked.add(r.dayLabel() + " " + r.timesLabel());
        }

        if (!linked.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < linked.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(linked.get(i));
            }
            AlertDialog dlg = new AlertDialog.Builder(ctx)
                    .setTitle(R.string.confirm_delete_template_in_use_title)
                    .setMessage(ctx.getString(R.string.confirm_delete_template_in_use_msg, name, sb.toString()))
                    .setPositiveButton(R.string.btn_delete, null)
                    .setNegativeButton(R.string.btn_cancel, null)
                    .create();
            dlg.setOnShowListener(dialog -> {
                Button btn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
                btn.setEnabled(false);
                btn.setTextColor(ctx.getColor(R.color.disabled_text));
            });
            dlg.show();
            return;
        }

        new AlertDialog.Builder(ctx)
                .setTitle(R.string.confirm_delete_template_title)
                .setMessage(ctx.getString(R.string.confirm_delete_template_msg, name))
                .setPositiveButton(R.string.btn_delete, (d, w) -> {
                    ReminderScheduler.removeTemplate(ctx, t.id);
                    TemplateStore.delete(ctx, t.id);
                    Toast.makeText(ctx, R.string.deleted_success, Toast.LENGTH_SHORT).show();
                    if (afterDeleted != null) afterDeleted.run();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }
}
