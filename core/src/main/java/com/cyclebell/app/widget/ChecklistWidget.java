package com.cyclebell.app.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import com.cyclebell.app.R;
import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.ui.MainActivity;

import java.util.List;

/**
 * 今日待办清单桌面组件（4×5）。
 * 内容 = 今日清单里未完成的事项；全部完成或今日无清单时显示空态提示。
 * 点击组件打开 APP 主界面；APP 内清单更新后组件同步刷新。
 */
public class ChecklistWidget extends AppWidgetProvider {

    /** 刷新本应用所有组件实例（清单数据变化时调用） */
    public static void updateAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, ChecklistWidget.class));
        if (ids == null || ids.length == 0) return;
        for (int id : ids) updateView(c, m, id);
    }

    private static void updateView(Context c, AppWidgetManager m, int appWidgetId) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_checklist);

        // 点击进入 APP 主界面
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        v.setOnClickPendingIntent(R.id.widget_root,
                PendingIntent.getActivity(c, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));

        // 汇总今日清单的未完成事项
        List<ChecklistStore.CheckItem> undone = new java.util.ArrayList<>();
        int total = 0, done = 0;
        for (ChecklistStore.Checklist cl : ChecklistStore.today(c)) {
            total += cl.total();
            done += cl.doneCount();
            if (cl.items != null) {
                for (ChecklistStore.CheckItem it : cl.items) {
                    if (!it.done) undone.add(it);
                }
            }
        }

        boolean empty = undone.isEmpty();
        v.setViewVisibility(R.id.tv_widget_empty, empty ? android.view.View.VISIBLE : android.view.View.GONE);
        v.setViewVisibility(R.id.widget_items, empty ? android.view.View.GONE : android.view.View.VISIBLE);
        v.setTextViewText(R.id.tv_widget_count,
                total > 0 ? (done + "/" + total) : "");

        if (!empty) {
            // 上限 30 条，防止 RemoteViews 过大
            int n = Math.min(undone.size(), 30);
            for (int k = 0; k < n; k++) {
                RemoteViews item = new RemoteViews(c.getPackageName(), R.layout.widget_checklist_item);
                item.setTextViewText(R.id.tv_widget_item, undone.get(k).name);
                v.addView(R.id.widget_items, item);
            }
        }
        m.updateAppWidget(appWidgetId, v);
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) updateView(c, m, id);
    }

    @Override
    public void onDeleted(Context c, int[] ids) {
        super.onDeleted(c, ids);
    }
}
