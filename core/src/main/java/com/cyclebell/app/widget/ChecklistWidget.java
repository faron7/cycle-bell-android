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
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.ui.MainActivity;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 今日待办清单桌面组件（4×5）。
 * 内容 = 今日清单里未完成的事项，按所属模板分组显示（模板名加粗蓝色标题）。
 * 全部完成或今日无清单时显示空态提示；点击组件打开 APP 主界面；
 * APP 内清单更新后组件同步刷新。
 */
public class ChecklistWidget extends AppWidgetProvider {

    private static class Section {
        final String title;
        final List<String> items = new ArrayList<>();

        Section(String title) {
            this.title = title;
        }
    }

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

        // 按模板分组汇总今日清单的未完成事项（便于区分多个模板/提醒）
        Map<Long, Section> sections = new LinkedHashMap<>();
        int total = 0, done = 0, undoneCount = 0;
        for (ChecklistStore.Checklist cl : ChecklistStore.today(c)) {
            total += cl.total();
            done += cl.doneCount();
            TemplateStore.Template t = TemplateStore.get(c, cl.templateId);
            String title = (t != null && !t.name.trim().isEmpty())
                    ? t.name : c.getString(R.string.deleted_template);
            Section s = sections.get(cl.templateId);
            if (s == null) {
                s = new Section(title);
                sections.put(cl.templateId, s);
            }
            if (cl.items != null) {
                for (ChecklistStore.CheckItem it : cl.items) {
                    if (!it.done) {
                        s.items.add(it.name == null ? "" : it.name);
                        undoneCount++;
                    }
                }
            }
        }

        boolean empty = undoneCount == 0;
        v.setViewVisibility(R.id.tv_widget_empty, empty ? android.view.View.VISIBLE : android.view.View.GONE);
        v.setViewVisibility(R.id.tv_widget_items, empty ? android.view.View.GONE : android.view.View.VISIBLE);
        v.setTextViewText(R.id.tv_widget_count,
                total > 0 ? (done + "/" + total) : "");

        if (!empty) {
            // 用单个 TextView 拼接文本（RemoteViews.addView 在部分 ROM 上重复刷新会累加条目）
            // 先按「模板标题 + 事项 + 组间空行」展开为行，再按行数上限截断
            final int maxLines = 12;
            List<CharSequence> lines = new ArrayList<>();
            List<Boolean> itemLine = new ArrayList<>();
            int group = 0;
            for (Section s : sections.values()) {
                if (s.items.isEmpty()) continue;
                if (group > 0) {
                    lines.add("");
                    itemLine.add(false);
                }
                SpannableStringBuilder header = new SpannableStringBuilder("【" + s.title + "】");
                header.setSpan(new StyleSpan(Typeface.BOLD), 0, header.length(),
                        SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
                header.setSpan(new ForegroundColorSpan(0xFF1565C0), 0, header.length(),
                        SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
                lines.add(header);
                itemLine.add(false);
                for (String nm : s.items) {
                    lines.add(nm);
                    itemLine.add(true);
                }
                group++;
            }

            boolean overflow = lines.size() > maxLines;
            int limit = overflow ? maxLines - 1 : maxLines;
            int take = Math.min(lines.size(), limit);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            int shownItems = 0;
            for (int k = 0; k < take; k++) {
                if (k > 0) sb.append('\n');
                sb.append(lines.get(k));
                if (Boolean.TRUE.equals(itemLine.get(k))) shownItems++;
            }
            int rest = undoneCount - shownItems;
            if (overflow || rest > 0) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("…还有 ").append(String.valueOf(rest)).append(" 项未完成");
            }
            v.setTextViewText(R.id.tv_widget_items, sb);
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
