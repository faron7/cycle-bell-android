package com.cyclebell.app.calendar;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * 系统日历联动：把提醒写进「系统日历」，由系统日历调度提醒。
 * APP 被杀 / 冻结时系统日历照样到点响铃——这是日历联动的核心价值。
 *
 * 踩坑沉淀（来自日历闹钟工程的真机验证）：
 * 1. 提醒方法必须 METHOD_ALERT(1)：设备只处理 METHOD_DEFAULT(0) 和 METHOD_ALERT(1)，
 *    METHOD_ALARM(4) 只是存储、到点不响。
 * 2. 华为/鸿蒙「重要提醒」开关 = Events 表私有列 hwext_alert_type（1=重要提醒）。
 *    非华为 ROM 没有这一列，insert 会抛未知列异常 → catch 后去掉该列重写。
 * 3. 时间秒/毫秒必须归零，否则部分 ROM 到点不弹。
 * 4. ExtendedProperties 只允许同步适配器写：URI 要带 caller_is_syncadapter=true + 账户。
 */
public class CalendarBridge {

    /** 日历事件标题前缀：删除时按前缀匹配兜底 */
    public static final String TAG_PREFIX = "[事不忘] ";

    /** 华为私有列是否可用：null=未探测，true=可用，false=非华为 ROM 后续不再尝试 */
    private static Boolean huaweiAlertTypeOk = null;

    /** 是否已有写日历权限 */
    public static boolean hasWritePermission(Context c) {
        return PackageManager.PERMISSION_GRANTED ==
                c.checkSelfPermission(android.Manifest.permission.WRITE_CALENDAR);
    }

    /** 找一个可写日历 ID：优先本地日历（local@local），否则取第一个可写日历；-1 = 没有可写日历 */
    public static int findWritableCalendarId(Context c) {
        ContentResolver cr = c.getContentResolver();
        String[] proj = {
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                CalendarContract.Calendars.ACCOUNT_TYPE
        };
        String sel = CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + " >= ?";
        String[] args = {String.valueOf(CalendarContract.Calendars.CAL_ACCESS_OWNER)};
        int fallback = -1;
        try (Cursor cur = cr.query(CalendarContract.Calendars.CONTENT_URI, proj, sel, args, null)) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    int id = cur.getInt(0);
                    String type = cur.getString(2);
                    if (type != null && type.equalsIgnoreCase("local")) return id;
                    if (fallback < 0) fallback = id;
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    /**
     * 写一条日历事件（开始时间往后 30 分钟，到点准时提醒）。
     * 返回事件 ID；失败返回 -1。调用方负责保存 eventId 以便删除。
     */
    public static long writeEvent(Context c, String title, String desc, long startMs) {
        return writeEvent(c, title, desc, startMs, true);
    }

    /**
     * 写一条日历事件，可指定「重要提醒」（照日历闹钟真机验证口径）。
     * important=true → hwext_alert_type=1 + agenda_info {"need_alarm":true}；
     * important=false → 普通提醒。非华为 ROM 无私有列时自动去掉重试。
     */
    public static long writeEvent(Context c, String title, String desc, long startMs, boolean important) {
        if (!hasWritePermission(c) || TextUtils.isEmpty(title)) return -1;
        int calId = findWritableCalendarId(c);
        if (calId < 0) return -1;

        ContentResolver cr = c.getContentResolver();
        // 时间秒/毫秒归零（部分 ROM 不归零到点不弹）
        long start = (startMs / 60000L) * 60000L;
        long end = start + 30 * 60000L;

        ContentValues ev = new ContentValues();
        ev.put(CalendarContract.Events.CALENDAR_ID, calId);
        ev.put(CalendarContract.Events.TITLE, title);
        ev.put(CalendarContract.Events.DESCRIPTION, desc == null ? "" : desc);
        ev.put(CalendarContract.Events.DTSTART, start);
        ev.put(CalendarContract.Events.DTEND, end);
        ev.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
        ev.put(CalendarContract.Events.ALL_DAY, 0);
        ev.put(CalendarContract.Events.HAS_ALARM, 1);
        // 华为/鸿蒙「重要提醒」私有列；非华为 ROM 探测到不支持后后续跳过，避免每条都抛异常
        if (!Boolean.FALSE.equals(huaweiAlertTypeOk)) {
            ev.put("hwext_alert_type", important ? 1 : 0);
        }

        String[] acc = calendarAccount(cr, calId);
        try {
            Uri uri = cr.insert(CalendarContract.Events.CONTENT_URI, ev);
            if (uri == null) return -1;
            long eventId = Long.parseLong(uri.getLastPathSegment());
            huaweiAlertTypeOk = true;
            insertImportantFlag(cr, eventId, important, acc);
            insertReminder(cr, eventId);
            return eventId;
        } catch (Exception e) {
            if (ev.containsKey("hwext_alert_type")) {
                huaweiAlertTypeOk = false;   // 非华为 ROM，记住结果
                ev.remove("hwext_alert_type");
                try {
                    Uri uri = cr.insert(CalendarContract.Events.CONTENT_URI, ev);
                    if (uri == null) return -1;
                    long eventId = Long.parseLong(uri.getLastPathSegment());
                    insertImportantFlag(cr, eventId, important, acc);
                    insertReminder(cr, eventId);
                    return eventId;
                } catch (Exception ignored) {
                    return -1;
                }
            }
            return -1;
        }
    }

    /** 查日历所属账户，ExtendedProperties 写入需要声明同步适配器身份 */
    private static String[] calendarAccount(ContentResolver cr, int calId) {
        try (Cursor cur = cr.query(CalendarContract.Calendars.CONTENT_URI,
                new String[]{CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE},
                CalendarContract.Calendars._ID + "=?", new String[]{String.valueOf(calId)}, null)) {
            if (cur != null && cur.moveToFirst()) {
                String n = cur.getString(0);
                String t = cur.getString(1);
                return new String[]{n == null ? "" : n, t == null ? "" : t};
            }
        } catch (Exception ignored) {
        }
        return new String[]{"", ""};
    }

    /** 写入「重要提醒」标记（华为/鸿蒙日历：agenda_info need_alarm） */
    private static void insertImportantFlag(ContentResolver cr, long eventId, boolean important, String[] acc) {
        String value = important ? "{\"need_alarm\":true}" : "{\"need_alarm\":false}";
        try {
            Uri uri = CalendarContract.ExtendedProperties.CONTENT_URI.buildUpon()
                    .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                    .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, acc == null ? "" : acc[0])
                    .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, acc == null ? "" : acc[1])
                    .build();
            ContentValues ext = new ContentValues();
            ext.put(CalendarContract.ExtendedProperties.EVENT_ID, eventId);
            ext.put(CalendarContract.ExtendedProperties.NAME, "agenda_info");
            ext.put(CalendarContract.ExtendedProperties.VALUE, value);
            if (cr.insert(uri, ext) != null) return;
        } catch (Exception ignored) {
        }
        try {
            ContentValues ext = new ContentValues();
            ext.put(CalendarContract.ExtendedProperties.EVENT_ID, eventId);
            ext.put(CalendarContract.ExtendedProperties.NAME, "agenda_info");
            ext.put(CalendarContract.ExtendedProperties.VALUE, value);
            cr.insert(CalendarContract.ExtendedProperties.CONTENT_URI, ext);
        } catch (Exception ignored) {
        }
    }

    /** 只更新日程描述（勾选事项后同步未完成情况，不动提醒时间与重要提醒标记） */
    public static boolean updateDescription(Context c, long eventId, String desc) {
        if (!hasWritePermission(c) || eventId <= 0) return false;
        try {
            ContentValues v = new ContentValues();
            v.put(CalendarContract.Events.DESCRIPTION, desc == null ? "" : desc);
            Uri uri = CalendarContract.Events.CONTENT_URI.buildUpon()
                    .appendPath(String.valueOf(eventId)).build();
            return c.getContentResolver().update(uri, v, null, null) > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 只更新日程标题与描述（不改时间，不动重要提醒标记） */
    public static boolean updateTitleAndDesc(Context c, long eventId, String title, String desc) {
        if (!hasWritePermission(c) || eventId <= 0) return false;
        try {
            ContentValues v = new ContentValues();
            if (title != null) v.put(CalendarContract.Events.TITLE, title);
            v.put(CalendarContract.Events.DESCRIPTION, desc == null ? "" : desc);
            Uri uri = CalendarContract.Events.CONTENT_URI.buildUpon()
                    .appendPath(String.valueOf(eventId)).build();
            return c.getContentResolver().update(uri, v, null, null) > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 只更新日程的时间与内容（保留事件 ID 与重要提醒标记，不删除旧日程） */
    public static boolean updateEvent(Context c, long eventId, String title, String desc, long startMs) {
        if (!hasWritePermission(c) || eventId <= 0) return false;
        try {
            long start = (startMs / 60000L) * 60000L;
            ContentValues v = new ContentValues();
            if (title != null) v.put(CalendarContract.Events.TITLE, title);
            v.put(CalendarContract.Events.DESCRIPTION, desc == null ? "" : desc);
            v.put(CalendarContract.Events.DTSTART, start);
            v.put(CalendarContract.Events.DTEND, start + 30 * 60000L);
            Uri uri = CalendarContract.Events.CONTENT_URI.buildUpon()
                    .appendPath(String.valueOf(eventId)).build();
            return c.getContentResolver().update(uri, v, null, null) > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 按 ID 列表批量删除事件 */
    public static void deleteEventsByIds(Context c, List<Long> ids) {
        if (ids == null) return;
        for (Long id : ids) {
            if (id != null && id > 0) deleteEvent(c, id);
        }
    }

    /** 写入到点提醒（准时）：方法必须 METHOD_ALERT(1) */
    private static void insertReminder(ContentResolver cr, long eventId) {
        try {
            ContentValues rem = new ContentValues();
            rem.put(CalendarContract.Reminders.EVENT_ID, eventId);
            rem.put(CalendarContract.Reminders.MINUTES, 0); // 准时
            rem.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
            Uri r1 = cr.insert(CalendarContract.Reminders.CONTENT_URI, rem);
            if (r1 != null) return;
            // 兜底：换 METHOD_DEFAULT
            rem.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_DEFAULT);
            cr.insert(CalendarContract.Reminders.CONTENT_URI, rem);
        } catch (Exception ignored) {
            // 最终兜底：原始 URI（部分 ROM authority 不同）
            try {
                ContentValues rem = new ContentValues();
                rem.put("event_id", eventId);
                rem.put("minutes", 0);
                rem.put("method", 1);
                cr.insert(Uri.parse("content://com.android.calendar/reminders"), rem);
            } catch (Exception ignored2) {
            }
        }
    }

    /** 按 eventId 删除事件 */
    public static void deleteEvent(Context c, long eventId) {
        if (!hasWritePermission(c)) return;
        try {
            c.getContentResolver().delete(
                    CalendarContract.Events.CONTENT_URI.buildUpon()
                            .appendPath(String.valueOf(eventId)).build(), null, null);
        } catch (Exception ignored) {
        }
    }

    /** 按标题前缀删除（兜底：eventId 丢失时保证日历一定清干净） */
    public static int deleteByTitle(Context c, String title) {
        if (!hasWritePermission(c) || title == null) return 0;
        ContentResolver cr = c.getContentResolver();
        String[] proj = {CalendarContract.Events._ID};
        String sel = CalendarContract.Events.TITLE + " LIKE ?";
        String[] args = {TAG_PREFIX + title + "%"};
        List<Long> ids = new ArrayList<>();
        try (Cursor cur = cr.query(CalendarContract.Events.CONTENT_URI, proj, sel, args, null)) {
            if (cur != null) {
                while (cur.moveToNext()) ids.add(cur.getLong(0));
            }
        } catch (Exception ignored) {
        }
        for (long id : ids) deleteEvent(c, id);
        return ids.size();
    }

    /** 批量删除（逗号分隔的 eventId） */
    public static void deleteEvents(Context c, String idsCsv) {
        if (!hasWritePermission(c) || TextUtils.isEmpty(idsCsv)) return;
        for (String s : idsCsv.split(",")) {
            try {
                deleteEvent(c, Long.parseLong(s.trim()));
            } catch (Exception ignored) {
            }
        }
    }
}
