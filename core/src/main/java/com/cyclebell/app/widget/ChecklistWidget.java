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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 今日待办清单桌面组件（4×3）。
 * 按模板分组分页：每页属于一个模板，标题显示该模板名称，徽章显示该模板未完成数。
 * 翻页时自动切换模板，首页点上一页跳尾页，尾页点下一页跳首页（循环）。
 *
 * 每页 9 条，页码显示「起始–结束 / 共 N 条」（按当前模板计数）。
 */
public class ChecklistWidget extends AppWidgetProvider {

    private static final int ITEMS_PER_PAGE = 9;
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
        List<Section> sections = buildSections(c);
        int totalUndone = 0;
        for (Section s : sections) totalUndone += s.items.size();

        boolean empty = totalUndone == 0;
        v.setViewVisibility(R.id.tv_widget_empty, empty ? android.view.View.VISIBLE : android.view.View.GONE);
        v.setViewVisibility(R.id.tv_widget_items, empty ? android.view.View.GONE : android.view.View.VISIBLE);
        v.setViewVisibility(R.id.widget_pager, empty ? android.view.View.GONE : android.view.View.VISIBLE);

        if (!empty) {
            // 计算总页数：每个模板的未完成事项按 ITEMS_PER_PAGE 切分
            int totalPages = 0;
            for (Section s : sections) {
                totalPages += (s.items.size() + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE;
            }

            int curPage = getCurrentPage(c, appWidgetId);
            if (curPage >= totalPages) curPage = totalPages - 1;
            saveCurrentPage(c, appWidgetId, curPage);

            // 找到当前页对应的模板和偏移量
            Section curSection = null;
            int offsetInSection = 0;
            int page = 0;
            for (Section s : sections) {
                int pagesForSection = (s.items.size() + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE;
                if (page + pagesForSection > curPage) {
                    curSection = s;
                    offsetInSection = curPage - page;
                    break;
                }
                page += pagesForSection;
            }

            if (curSection != null) {
                // 标题 = 当前模板名称
                v.setTextViewText(R.id.tv_widget_title, curSection.title);

                // 徽章 = 当前模板未完成数
                v.setTextViewText(R.id.tv_widget_count,
                        c.getString(R.string.widget_undone_count, curSection.items.size()));

                // 内容 = 该模板当前页的事项
                int from = offsetInSection * ITEMS_PER_PAGE;
                int to = Math.min(from + ITEMS_PER_PAGE, curSection.items.size());
                StringBuilder sb = new StringBuilder();
                for (int k = from; k < to; k++) {
                    if (k > from) sb.append('\n');
                    sb.append("• ").append(curSection.items.get(k));
                }
                v.setTextViewText(R.id.tv_widget_items, sb);

                // 页码：起始–结束 / 共 N 条（按当前模板的未完成数计数）
                v.setTextViewText(R.id.tv_widget_page,
                        (from + 1) + "–" + to + " / 共 " + curSection.items.size() + " 条");
            }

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

    /** 按模板分组构建未完成事项列表 */
    private static List<Section> buildSections(Context c) {
        Map<Long, Section> map = new LinkedHashMap<>();
        for (ChecklistStore.Checklist cl : ChecklistStore.today(c)) {
            TemplateStore.Template t = TemplateStore.get(c, cl.templateId);
            String title = (t != null && !t.name.trim().isEmpty())
                    ? t.name : c.getString(R.string.deleted_template);
            Section s = map.get(cl.templateId);
            if (s == null) {
                s = new Section(title);
                map.put(cl.templateId, s);
            }
            if (cl.items != null) {
                for (ChecklistStore.CheckItem it : cl.items) {
                    if (!it.done) {
                        s.items.add(it.name == null ? "" : it.name);
                    }
                }
            }
        }
        return new ArrayList<>(map.values());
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
            List<Section> sections = buildSections(c);
            int totalPages = 0;
            for (Section s : sections) {
                totalPages += (s.items.size() + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE;
            }
            SharedPreferences sp = c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            int curPage = sp.getInt(KEY_PREFIX + widgetId, 0);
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
