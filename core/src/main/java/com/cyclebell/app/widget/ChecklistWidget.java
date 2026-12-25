package com.cyclebell.app.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
 * 今日待办清单桌面组件。
 * 内容 = 今日清单里未完成的事项，按所属模板分组显示。
 * 现代卡片式设计：头部图标+标题+未完成计数徽章，底部分页栏（‹ 上一页 15/35 下一页 ›）。
 *
 * v0.28: 重新设计组件外观，每页 15 条，底部分页栏含上/下页 + 页码。
 * v0.34: 改为 4×3 组件，每页 14 条；翻页循环（首页点上一页跳尾页，尾页点下一页跳首页）；
 *        修复内容行数少时文字垂直居中导致下移的问题。
 */
public class ChecklistWidget extends AppWidgetProvider {

    private static final int ITEMS_PER_PAGE = 14;
    private static final String PREFS_NAME = "widget_page_prefs";
    private static final String KEY_PREFIX = "page_";
    private static final String ACTION_PREV = "com.cyclebell.app.widget.PREV_PAGE";
    private static final String ACTION_NEXT = "com.cyclebell.app.widget.NEXT_PAGE";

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

        // 按模板分组汇总今日清单的未完成事项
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
        v.setViewVisibility(R.id.widget_pager, empty ? android.view.View.GONE : android.view.View.VISIBLE);

        // 右上角徽章：未完成事项 XX 条
        v.setTextViewText(R.id.tv_widget_count,
                undoneCount > 0 ? c.getString(R.string.widget_undone_count, undoneCount) : "");

        if (!empty) {
            List<CharSequence> lines = buildLines(c);
            int totalLines = lines.size();
            int totalPages = Math.max(1, (totalLines + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE);
            int curPage = getCurrentPage(c, appWidgetId);
            if (curPage >= totalPages) curPage = totalPages - 1;
            saveCurrentPage(c, appWidgetId, curPage);

            int from = curPage * ITEMS_PER_PAGE;
            int to = Math.min(from + ITEMS_PER_PAGE, totalLines);
            int shownItems = to - from;
            SpannableStringBuilder sb = new SpannableStringBuilder();
            for (int k = from; k < to; k++) {
                if (k > from) sb.append('\n');
                sb.append(lines.get(k));
            }
            v.setTextViewText(R.id.tv_widget_items, sb);

            // 页码：当页条数/总条数
            v.setTextViewText(R.id.tv_widget_page, shownItems + "/" + totalLines);

            // 上一页按钮
            Intent prevIntent = new Intent(c, ChecklistWidget.class);
            prevIntent.setAction(ACTION_PREV);
            prevIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
            v.setOnClickPendingIntent(R.id.btn_widget_prev,
                    PendingIntent.getBroadcast(c, appWidgetId * 2, prevIntent,
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));

            // 下一页按钮
            Intent nextIntent = new Intent(c, ChecklistWidget.class);
            nextIntent.setAction(ACTION_NEXT);
            nextIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
            v.setOnClickPendingIntent(R.id.btn_widget_next,
                    PendingIntent.getBroadcast(c, appWidgetId * 2 + 1, nextIntent,
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        m.updateAppWidget(appWidgetId, v);
    }

    private static int getCurrentPage(Context c, int widgetId) {
        SharedPreferences sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getInt(KEY_PREFIX + widgetId, 0);
    }

    private static void saveCurrentPage(Context c, int widgetId, int page) {
        SharedPreferences sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putInt(KEY_PREFIX + widgetId, page).apply();
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        super.onReceive(c, intent);
        String action = intent.getAction();
        if (ACTION_PREV.equals(action) || ACTION_NEXT.equals(action)) {
            int widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
            if (widgetId < 0) return;
            SharedPreferences sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            int curPage = sp.getInt(KEY_PREFIX + widgetId, 0);
            List<CharSequence> lines = buildLines(c);
            int totalPages = Math.max(1, (lines.size() + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE);
            int newPage;
            if (ACTION_PREV.equals(action)) {
                // 循环翻页：第一页点上一页 → 跳到尾页
                newPage = (curPage == 0) ? totalPages - 1 : curPage - 1;
            } else {
                // 循环翻页：尾页点下一页 → 跳到第一页
                newPage = (curPage == totalPages - 1) ? 0 : curPage + 1;
            }
            sp.edit().putInt(KEY_PREFIX + widgetId, newPage).apply();
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            updateView(c, m, widgetId);
        }
    }

    /** 构建所有行（标题 + 事项），供翻页计算总页数 */
    private static List<CharSequence> buildLines(Context c) {
        List<CharSequence> lines = new ArrayList<>();
        Map<Long, Section> sections = new LinkedHashMap<>();
        for (ChecklistStore.Checklist cl : ChecklistStore.today(c)) {
            TemplateStore.Template t = TemplateStore.get(c, cl.templateId);
            String title = (t != null && !t.name.trim().isEmpty())
                    ? t.name : c.getString(R.string.deleted_template);
            Section s = sections.get(cl.templateId);
            if (s == null) { s = new Section(title); sections.put(cl.templateId, s); }
            if (cl.items != null) {
                for (ChecklistStore.CheckItem it : cl.items) {
                    if (!it.done) s.items.add(it.name == null ? "" : it.name);
                }
            }
        }
        int group = 0;
        for (Section s : sections.values()) {
            if (s.items.isEmpty()) continue;
            if (group > 0) { lines.add(""); }
            SpannableStringBuilder header = new SpannableStringBuilder("【" + s.title + "】");
            header.setSpan(new StyleSpan(Typeface.BOLD), 0, header.length(),
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            header.setSpan(new ForegroundColorSpan(0xFF1565C0), 0, header.length(),
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            lines.add(header);
            for (String nm : s.items) lines.add("• " + nm);
            group++;
        }
        return lines;
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) updateView(c, m, id);
    }

    @Override
    public void onDeleted(Context c, int[] ids) {
        super.onDeleted(c, ids);
        SharedPreferences sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        for (int id : ids) sp.edit().remove(KEY_PREFIX + id).apply();
    }
}
