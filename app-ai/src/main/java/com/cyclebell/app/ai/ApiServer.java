package com.cyclebell.app.ai;

import com.cyclebell.app.data.ChecklistStore;
import com.cyclebell.app.data.ReminderStore;
import com.cyclebell.app.data.TemplateStore;
import com.cyclebell.app.scheduler.ChecklistGenerator;
import com.cyclebell.app.scheduler.ReminderScheduler;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.cyclebell.app.spi.ApiLock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 接口版内置的本地 HTTP 服务（纯 Java Socket 手写，无第三方依赖）。
 *
 * 三重验证，缺一不可：
 *   1. 同一局域网：来源 IP 须为 RFC1918 私有地址（127.0.0.1 也放行，便于本机自测）
 *   2. 密钥：X-Api-Key 头或 ?key= 传入；连续错 8 次自动关闭会话
 *   3. 会话：用户点「接口服务」开启后持续运行，直到主动点「关闭并停止服务」；
 *      APP 退到后台、凭证弹窗收起都不影响连接，WakeLock 保活防止系统杀后台进程
 *
 * 任何一次通过校验的请求都会让界面进入「AI 操作中」锁定态（ApiLock）：
 * 盖全屏遮罩、手机端不可操作，防止人和 AI 同时写同一份数据；停止请求 60 秒后自动解锁。
 */
public class ApiServer {

    private static final int BASE_PORT = 8765;
    private static final int PORT_TRIES = 8;
    private static final int MAX_WRONG_KEY = 8;
    private static final int MAX_BODY = 128 * 1024;

    /** 写在每个应答里，提示 AI 手机端此刻已锁定 */
    private static final String LOCK_NOTE =
            "手机端界面已锁定（防止与 AI 同时修改冲突）。请把剩余操作连续做完，不要长时间反复轮询；"
                    + "停止请求 60 秒后手机端会自动恢复操作。";

    private static ApiServer INSTANCE;

    private final android.content.Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Runnable onChanged;

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private PowerManager.WakeLock wakeLock;
    private int wrongKey = 0;
    private int port = 0;

    private ApiServer(android.content.Context c) {
        this.app = c.getApplicationContext();
    }

    public static synchronized ApiServer get(android.content.Context c) {
        if (INSTANCE == null) INSTANCE = new ApiServer(c);
        return INSTANCE;
    }

    /** 数据被接口改动后回调（主线程），让界面列表即时刷新 */
    public void setOnChanged(Runnable r) {
        onChanged = r;
    }

    public boolean isRunning() {
        return running;
    }

    /** 当前端口（未启动为 0） */
    public int port() {
        return port;
    }

    /** 本机在局域网里的 IPv4 地址（优先 wlan/eth 的私有地址） */
    public static String lanIp(android.content.Context c) {
        try {
            Enumeration<NetworkInterface> nets = NetworkInterface.getNetworkInterfaces();
            while (nets.hasMoreElements()) {
                NetworkInterface net = nets.nextElement();
                if (net == null || !net.isUp() || net.isLoopback()) continue;
                Enumeration<InetAddress> addrs = net.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }

    /** 开启会话：绑定端口 + WakeLock 保活 + 允许 AiLock 上锁；失败返回 false */
    public synchronized boolean startSession() {
        if (running) return true;
        stopSession();
        ServerSocket ss = null;
        int bound = 0;
        try {
            for (int p = BASE_PORT; p < BASE_PORT + PORT_TRIES; p++) {
                try {
                    ServerSocket cand = new ServerSocket();
                    cand.setReuseAddress(true);
                    cand.bind(new InetSocketAddress(p), 4);
                    ss = cand;
                    bound = p;
                    break;
                } catch (IOException e) {
                    // 被占用，试下一个
                }
            }
        } catch (Exception ignored) {
        }
        if (ss == null) return false;

        serverSocket = ss;
        port = bound;
        wrongKey = 0;
        running = true;
        PowerManager pm = (PowerManager) app.getSystemService(android.content.Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CycleBell:ApiSession");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
        ApiLock.sessionStarted();
        acceptThread = new Thread(this::acceptLoop, "cyclebell-api");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return true;
    }

    /** 停止会话：关端口、释放 WakeLock、立即解除锁定 */
    public synchronized void stopSession() {
        running = false;
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (IOException ignored) { }
            serverSocket = null;
        }
        if (acceptThread != null) {
            acceptThread.interrupt();
            acceptThread = null;
        }
        if (wakeLock != null) {
            try { wakeLock.release(); } catch (Exception ignored) { }
            wakeLock = null;
        }
        wrongKey = 0;
        ApiLock.sessionStopped();
    }

    private void acceptLoop() {
        while (running) {
            ServerSocket ss = serverSocket;
            if (ss == null) break;
            try {
                final Socket sock = ss.accept();
                Thread t = new Thread(() -> {
                    try (Socket s = sock) {
                        s.setSoTimeout(15000);
                        handle(s);
                    } catch (Exception ignored) {
                    }
                }, "cyclebell-api-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException ignored) {
                if (running) { /* 单次失败继续等 */ }
            }
        }
    }

    private void handle(Socket sock) throws IOException {
        InputStream in = sock.getInputStream();
        OutputStream out = sock.getOutputStream();
        // Read headers as raw bytes until \r\n\r\n (avoid BufferedReader buffering body bytes)
        ByteArrayOutputStream headerStream = new ByteArrayOutputStream();
        while (true) {
            int b = in.read();
            if (b < 0) return;
            headerStream.write(b);
            byte[] arr = headerStream.toByteArray();
            int len = arr.length;
            if (len >= 4 && arr[len - 4] == '\r' && arr[len - 3] == '\n'
                    && arr[len - 2] == '\r' && arr[len - 1] == '\n') {
                break;
            }
        }
        String headerText = new String(headerStream.toByteArray(), StandardCharsets.UTF_8);
        String[] headerLines = headerText.split("\r\n");
        if (headerLines.length < 1) return;
        String[] parts = headerLines[0].split(" ");
        if (parts.length < 2) return;
        String method = parts[0].toUpperCase(Locale.US);
        String rawPath = parts[1];
        if ("OPTIONS".equals(method)) {
            write(out, 204, "");
            return;
        }
        if (!running) {
            write(out, 503, errJson("接口已停止，请在 APP 里重新开启接口服务"));
            return;
        }

        Map<String, String> headers = new ConcurrentHashMap<>();
        for (int i = 1; i < headerLines.length; i++) {
            int idx = headerLines[i].indexOf(':');
            if (idx > 0) headers.put(headerLines[i].substring(0, idx).trim().toLowerCase(Locale.US),
                                   headerLines[i].substring(idx + 1).trim());
        }
        // body — read from raw InputStream (no BufferedReader interference)
        byte[] body = new byte[0];
        String contentLength = headers.get("content-length");
        if (contentLength != null) {
            int n = Integer.parseInt(contentLength.trim());
            if (n > 0 && n <= MAX_BODY) {
                body = new byte[n];
                int off = 0;
                while (off < n) {
                    int r = in.read(body, off, n - off);
                    if (r < 0) break;
                    off += r;
                }
            }
        }

        String ip = sock.getInetAddress().getHostAddress();
        if (!isPrivateOrLoopback(ip)) {
            write(out, 403, errJson("仅允许局域网访问"));
            return;
        }
        String key = headers.get("x-api-key");
        if (key == null || key.isEmpty()) {
            String qs = rawPath.substring(rawPath.indexOf('?') + 1);
            for (String kv : qs.split("&")) {
                String[] pair = kv.split("=", 2);
                if (pair.length == 2 && pair[0].equals("key")) {
                    try { key = URLDecoder.decode(pair[1], "UTF-8"); } catch (Exception e) { }
                }
            }
        }
        ApiCredentials creds = new ApiCredentials(app);
        if (!creds.hasKey() || !equalsSafe(key, creds.currentKey())) {
            wrongKey++;
            boolean closed = wrongKey >= MAX_WRONG_KEY;
            if (closed) stopSession();
            write(out, 401, errJson("密钥无效或已过期"
                    + (closed ? "，错误次数过多，接口已自动关闭" : "，请重新生成连接信息")));
            return;
        }
        wrongKey = 0;

        // 三重校验全过 → 界面进入「AI 操作中」锁定态（全屏遮罩，手机端不可操作）
        ApiLock.noteRequest(describe(method, rawPath.contains("?")
                ? rawPath.substring(0, rawPath.indexOf('?')) : rawPath));
        if (onChanged != null) main.post(onChanged);

        // 路径（去 query）
        String path = rawPath.contains("?") ? rawPath.substring(0, rawPath.indexOf('?')) : rawPath;
        try {
            String resp;
            int code = 200;
            if ("GET".equals(method) && path.equals("/api/ping")) {
                resp = pingJson();
            } else if ("GET".equals(method) && path.equals("/api/doc")) {
                resp = docJson();
            } else if ("GET".equals(method) && path.equals("/api/templates")) {
                resp = templatesJson();
            } else if ("POST".equals(method) && path.equals("/api/templates")) {
                resp = saveTemplate(body, true);
            } else if ("PUT".equals(method) && path.matches("/api/templates/\\d+")) {
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                resp = saveTemplate(body, false, id);
            } else if ("DELETE".equals(method) && path.matches("/api/templates/\\d+")) {
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                if (TemplateStore.get(app, id) == null) {
                    code = 404;
                    resp = errJson("事项清单不存在：" + id);
                } else {
                    int linked = 0;
                    for (ReminderStore.Reminder r : ReminderStore.load(app)) {
                        if (r.templateId == id) linked++;
                    }
                    if (linked > 0) {
                        code = 409;
                        resp = errJson("该事项清单正被 " + linked + " 条提醒关联，无法删除；请先删除或修改关联提醒");
                    } else {
                        ReminderScheduler.removeTemplate(app, id);
                        TemplateStore.delete(app, id);
                        resp = okJson("事项清单已删除");
                    }
                }
            } else if ("GET".equals(method) && path.equals("/api/reminders")) {
                resp = remindersJson();
            } else if ("POST".equals(method) && path.equals("/api/reminders")) {
                resp = saveReminder(body, true, 0);
            } else if ("PUT".equals(method) && path.matches("/api/reminders/\\d+")) {
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                resp = saveReminder(body, false, id);
            } else if ("DELETE".equals(method) && path.matches("/api/reminders/\\d+")) {
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1));
                if (ReminderStore.get(app, id) == null) {
                    code = 404;
                    resp = errJson("提醒不存在：" + id);
                } else {
                    ReminderScheduler.removeReminder(app, id);
                    resp = okJson("提醒已删除");
                }
            } else if ("GET".equals(method) && path.equals("/api/checklists")) {
                resp = checklistsJson(parseQuery(rawPath).get("date"));
            } else if ("POST".equals(method) && path.equals("/api/checklists")) {
                resp = generateChecklist(body);
            } else if ("POST".equals(method) && path.matches("/api/checklists/\\d+/toggle")) {
                String[] seg = path.split("/");
                long clId = Long.parseLong(seg[3]);
                ChecklistStore.Checklist cl = ChecklistStore.get(app, clId);
                if (cl == null) {
                    code = 404;
                    resp = errJson("清单不存在：" + clId);
                } else {
                    JSONObject bodyObj = body.length == 0 ? new JSONObject() : new JSONObject(new String(body, StandardCharsets.UTF_8));
                    int index = bodyObj.optInt("index", -1);
                    boolean done = bodyObj.optBoolean("done", true);
                    if (cl.items == null || index < 0 || index >= cl.items.size()) {
                        code = 400;
                        resp = errJson("事项序号无效：" + index + "（有效范围 0–" + Math.max(0, (cl.items == null ? 0 : cl.items.size()) - 1) + "）");
                    } else {
                        ChecklistStore.toggleItem(app, clId, index, done);
                        resp = okJson("已更新");
                    }
                }
            } else if ("GET".equals(method) && path.equals("/api/state")) {
                resp = stateJson();
            } else {
                code = 404;
                resp = errJson("接口不存在。可用接口：GET /api/ping、GET /api/doc、GET|POST /api/templates、"
                        + "PUT|DELETE /api/templates/{id}、GET|POST /api/reminders、"
                        + "PUT|DELETE /api/reminders/{id}、GET /api/checklists?date=yyyyMMdd、"
                        + "POST /api/checklists、POST /api/checklists/{id}/toggle、GET /api/state");
            }
            write(out, code, resp);
        } catch (Exception e) {
            write(out, 500, errJson("服务器错误：" + e.getMessage()));
        }
    }

    /** 把本次请求翻成一句人话，显示在手机遮罩的「最近操作」上 */
    private static String describe(String method, String path) {
        if (path.endsWith("/ping")) return "AI 已连上，正在检测接口";
        if (path.endsWith("/doc")) return "AI 正在读取接口说明";
        String[] seg = path.split("/");
        String res = seg.length >= 3 ? seg[2] : "";
        boolean hasId = seg.length >= 4 && !seg[3].isEmpty();
        String name;
        switch (res) {
            case "templates": name = "事项清单"; break;
            case "reminders": name = "提醒"; break;
            case "checklists": name = "清单"; break;
            case "state": return "AI 正在读取今日概览";
            default: return "AI 正在调用接口";
        }
        if ("GET".equals(method)) return hasId || res.equals("checklists")
                ? "AI 正在读取" + name : "AI 正在读取" + name + "列表";
        if ("POST".equals(method)) return "AI 正在写入" + name;
        if ("PUT".equals(method)) return "AI 正在修改" + name;
        if ("DELETE".equals(method)) return "AI 正在删除" + name;
        return "AI 正在操作" + name;
    }

    private static boolean equalsSafe(String a, String b) {
        if (a == null || b == null) return false;
        int diff = a.length() ^ b.length();
        for (int i = 0; i < Math.min(a.length(), b.length()); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static boolean isPrivateOrLoopback(String ip) {
        if ("127.0.0.1".equals(ip) || "::1".equals(ip)) return true;
        if (ip.startsWith("10.") || ip.startsWith("192.168.")) return true;
        if (ip.startsWith("172.")) {
            String[] seg = ip.split("\\.");
            try {
                int second = Integer.parseInt(seg[1]);
                return second >= 16 && second <= 31;
            } catch (Exception e) {
                return false;
            }
        }
        return false;
    }

    private static Map<String, String> parseQuery(String rawPath) {
        Map<String, String> out = new ConcurrentHashMap<>();
        String qs = rawPath.contains("?") ? rawPath.substring(rawPath.indexOf('?') + 1) : "";
        for (String kv : qs.split("&")) {
            String[] pair = kv.split("=", 2);
            if (pair.length == 2) {
                try { out.put(pair[0], URLDecoder.decode(pair[1], "UTF-8")); }
                catch (Exception e) { }
            }
        }
        return out;
    }

    // ---------------- 业务 ----------------

    private String pingJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("app", "事不忘");
            o.put("version", "接口版");
        } catch (Exception e) { }
        return wrap(o);
    }

    private String docJson() {
        JSONObject o = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            arr.put("GET /api/ping —— 连通性自检");
            arr.put("GET /api/doc —— 本说明");
            arr.put("GET /api/templates —— 全部事项清单（名称/事项/自动生成）");
            arr.put("POST /api/templates —— 新建事项清单（JSON：name、items[](事项名称)；待办清单由提醒驱动生成，请在提醒中关联该事项清单）");
            arr.put("PUT /api/templates/{id} —— 更新事项清单（{id} 必须已存在；新建请用 POST）");
            arr.put("DELETE /api/templates/{id} —— 删除事项清单（仅无提醒关联时可删；已生成的清单与日历日程保留）");
            arr.put("GET|POST /api/reminders —— 全部/新建提醒");
            arr.put("PUT|DELETE /api/reminders/{id} —— 更新/删除提醒（PUT 的 {id} 必须已存在；新建请用 POST）");
            arr.put("GET /api/checklists?date=yyyyMMdd —— 某日清单（缺省=今天）");
            arr.put("POST /api/checklists —— 生成清单（JSON：templateId、date(yyyyMMdd，缺省=今天)）");
            arr.put("POST /api/checklists/{id}/toggle —— 勾选事项（JSON：index、done；会自动同步系统日程描述）");
            arr.put("GET /api/state —— 今日概览");
            o.put("endpoints", arr);
            o.put("reminders格式", "type(0=日循环,1=周循环,2=月循环)、weekMode(0=每日,2=法定休息日,3=工作日，仅日循环用)、"
                    + "weekdays(周循环用bitmask:bit0=星期一..bit6=星期日)、monthModes(月循环用bitmask:bit0=每月1日,bit1=前3日,bit2=前5日,bit3=15日,bit4=最后5日,bit5=最后3日,bit6=最后1日)、"
                    + "holidayMode(0=不限制,1=法定休息日不提醒,2=仅法定休息日提醒)、"
                    + "times[](HH:mm,时 00–23/分 00–59,不早于 00:10,最多5个不重复)、templateId、important、enabled、"
                    + "excludeCompleted(周循环=已完成事项本周不再提醒/月循环=已完成事项本月不再提醒,默认 true)");
            o.put("note", "任何增删改请求会让手机端进入「AI 操作中」锁定态（防并发写冲突），60 秒无请求自动解锁。");
        } catch (Exception e) { }
        return wrap(o);
    }

    private String templatesJson() {
        JSONArray arr = new JSONArray();
        for (TemplateStore.Template t : TemplateStore.load(app)) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("name", t.name);
                JSONArray items = new JSONArray();
                if (t.items != null) for (String s : t.items) items.put(s);
                o.put("items", items);
                o.put("autoGenerate", t.autoGenerate);
                o.put("genWeekday", t.genWeekday);
                arr.put(o);
            } catch (Exception e) { }
        }
        return wrap(new JSONObject() {{
            try { put("templates", arr); } catch (Exception e) { }
        }});
    }

    /** 新建 / 更新事项清单；保存后重注册提醒（时间/周几/频率变了要重排） */
    private String saveTemplate(byte[] body, boolean create) {
        return saveTemplate(body, create, 0);
    }

    private String saveTemplate(byte[] body, boolean create, long id) {
        try {
            JSONObject o = new JSONObject(new String(body, StandardCharsets.UTF_8));
            TemplateStore.Template t = new TemplateStore.Template();
            if (!create) {
                if (TemplateStore.get(app, id) == null) return errJson("事项清单不存在：" + id);
                t.id = id;
            }
            t.name = o.optString("name", "").trim();
            if (t.name.isEmpty()) return errJson("事项清单名称不能为空");
            JSONArray items = o.optJSONArray("items");
            t.items = new ArrayList<>();
            if (items != null) for (int i = 0; i < items.length(); i++) t.items.add(items.getString(i));
            t.autoGenerate = true; // 自动生成强制开启
            t.genWeekday = o.optInt("genWeekday", 1);
            if (TemplateStore.save(app, t) <= 0) return errJson("事项清单名称已存在：" + t.name);
            ReminderScheduler.rescheduleTemplate(app, t.id);
            ChecklistGenerator.ensureTodayGenerated(app); // 按关联提醒的日期规则补生成
            return okJson((create ? "已新建事项清单「" : "已更新事项清单「") + t.name + "」");
        } catch (Exception e) {
            return errJson("事项清单数据格式错误：" + e.getMessage());
        }
    }

    private String remindersJson() {
        JSONArray arr = new JSONArray();
        for (ReminderStore.Reminder r : ReminderStore.load(app)) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("type", r.type);
                o.put("weekMode", r.weekMode);
                o.put("weekdays", r.weekdays);
                o.put("monthModes", r.monthModes);
                o.put("holidayMode", r.holidayMode);
                o.put("templateId", r.templateId);
                o.put("important", r.important);
                o.put("enabled", r.enabled);
                JSONArray ts = new JSONArray();
                if (r.times != null) for (String t : r.times) ts.put(t);
                o.put("times", ts);
                arr.put(o);
            } catch (Exception ignored) { }
        }
        return wrap(new JSONObject() {{
            try { put("reminders", arr); } catch (Exception e) { }
        }});
    }

    /** 新建 / 更新独立提醒；保存后自动同步闹钟与系统日程 */
    private String saveReminder(byte[] body, boolean create, long id) {
        try {
            JSONObject o = new JSONObject(new String(body, StandardCharsets.UTF_8));
            if (!create && ReminderStore.get(app, id) == null) {
                return errJson("提醒不存在：" + id);
            }
            ReminderStore.Reminder r = new ReminderStore.Reminder();
            r.id = create ? 0 : id;
            r.type = o.optInt("type", ReminderStore.TYPE_DAY);
            if (r.type < ReminderStore.TYPE_DAY || r.type > ReminderStore.TYPE_MONTH) {
                return errJson("提醒类型无效：" + r.type + "（0=日循环，1=周循环，2=月循环）");
            }
            r.weekMode = o.optInt("weekMode", ReminderStore.WEEK_DAILY);
            r.weekdays = o.optInt("weekdays", 0);
            if (o.has("monthModes")) r.monthModes = o.optInt("monthModes", 1 << ReminderStore.MONTH_START); else { int old = o.optInt("monthMode", 0); r.monthModes = (old == 1) ? (1 << ReminderStore.MONTH_MID) : (old == 2) ? (1 << ReminderStore.MONTH_END) : (1 << ReminderStore.MONTH_START); };
            r.holidayMode = o.optInt("holidayMode", ReminderStore.HOLIDAY_NONE);
            r.templateId = o.optLong("templateId", 0);
            r.important = o.optBoolean("important", true);
            r.enabled = o.optBoolean("enabled", true);
            JSONArray ts = o.optJSONArray("times");
            java.util.Set<String> seen = new java.util.HashSet<>();
            if (ts != null) for (int i = 0; i < ts.length() && r.times.size() < 5; i++) {
                String t = ts.getString(i);
                if (!isValidHhmm(t)) {
                    return errJson("提醒时间无效：" + t + "（应为 HH:mm，时 00–23、分 00–59）");
                }
                if (isGenerateWindow(t)) {
                    return errJson("00:00–00:09 为生成当日事项清单时段，提醒时间请设置在 00:10 及以后");
                }
                if (seen.add(t)) r.times.add(t);
            }
            if ((r.weekMode == ReminderStore.WEEK_REST && r.holidayMode == ReminderStore.HOLIDAY_WORK)
                    || (r.weekMode == ReminderStore.WEEK_WORK && r.holidayMode == ReminderStore.HOLIDAY_REST)) {
                return errJson("重复日期与节假日设置冲突，请调整后再保存");
            }
            if (r.times.isEmpty()) return errJson("请至少填写一个提醒时间点（HH:mm）");
            if (r.type == ReminderStore.TYPE_WEEK && r.weekdays == 0) {
                return errJson("周循环至少选择一个星期（周一至周日）");
            }
            if (TemplateStore.get(app, r.templateId) == null) return errJson("事项清单不存在：" + r.templateId);
            ReminderStore.Reminder old = ReminderStore.get(app, r.id);
            if (old != null) r.calEventMap = old.calEventMap;
            ReminderStore.save(app, r);
            ReminderScheduler.syncReminder(app, r);
            return okJson((create ? "已新建提醒（已同步日程）" : "已更新提醒（已同步日程）"));
        } catch (Exception e) {
            return errJson("提醒数据格式错误：" + e.getMessage());
        }
    }

    /** 校验 HH:mm 格式且小时 00–23、分钟 00–59 */
    private static boolean isValidHhmm(String t) {
        if (t == null || !t.matches("\\d{2}:\\d{2}")) return false;
        int h = Integer.parseInt(t.substring(0, 2));
        int m = Integer.parseInt(t.substring(3, 5));
        return h >= 0 && h <= 23 && m >= 0 && m <= 59;
    }

    /** 00:00–00:09 为每日生成事项清单时段，不可设为提醒时间 */
    private static boolean isGenerateWindow(String t) {
        int h = Integer.parseInt(t.substring(0, 2));
        int m = Integer.parseInt(t.substring(3, 5));
        return h == 0 && m < 10;
    }

    private String checklistsJson(String date) {
        String key = (date == null || date.isEmpty()) ? ChecklistStore.todayKey() : date;
        JSONArray arr = new JSONArray();
        for (ChecklistStore.Checklist cl : ChecklistStore.load(app)) {
            if (!key.equals(cl.dateKey)) continue;
            try {
                JSONObject o = new JSONObject();
                o.put("id", cl.id);
                o.put("templateId", cl.templateId);
                o.put("date", cl.dateKey);
                JSONArray items = new JSONArray();
                for (ChecklistStore.CheckItem it : cl.items) {
                    JSONObject io = new JSONObject();
                    io.put("name", it.name);
                    io.put("done", it.done);
                    items.put(io);
                }
                o.put("items", items);
                o.put("doneCount", cl.doneCount());
                o.put("total", cl.total());
                arr.put(o);
            } catch (Exception e) { }
        }
        return wrap(new JSONObject() {{
            try { put("date", key); put("checklists", arr); } catch (Exception e) { }
        }});
    }

    /** 为指定事项清单生成指定日期清单（快照） */
    private String generateChecklist(byte[] body) {
        try {
            JSONObject o = new JSONObject(new String(body, StandardCharsets.UTF_8));
            long templateId = o.optLong("templateId", -1);
            String date = o.optString("date", ChecklistStore.todayKey());
            TemplateStore.Template t = TemplateStore.get(app, templateId);
            if (t == null) return errJson("事项清单不存在：" + templateId);
            ChecklistStore.addSnapshot(app, t, date);
            return okJson("已生成 " + date + " 的清单（" + t.items.size() + " 项）");
        } catch (Exception e) {
            return errJson("清单数据格式错误：" + e.getMessage());
        }
    }

    private String stateJson() {
        JSONObject o = new JSONObject();
        try {
            JSONArray list = new JSONArray();
            int total = 0, done = 0;
            for (ChecklistStore.Checklist cl : ChecklistStore.today(app)) {
                JSONObject one = new JSONObject();
                one.put("id", cl.id);
                one.put("templateId", cl.templateId);
                one.put("done", cl.doneCount());
                one.put("total", cl.total());
                list.put(one);
                total += cl.total();
                done += cl.doneCount();
            }
            o.put("today", list);
            o.put("done", done);
            o.put("total", total);
        } catch (Exception e) { }
        return wrap(o);
    }

    // ---------------- HTTP ----------------

    private static String wrap(JSONObject o) {
        try {
            o.put("locked", ApiLock.isLocked());
            o.put("uiLocked", ApiLock.isLocked());
            o.put("lockNote", LOCK_NOTE);
        } catch (Exception ignored) {
        }
        return "{\"ok\":true,\"data\":" + o.toString() + "}";
    }

    private static String okJson(String msg) {
        try {
            return "{\"ok\":true,\"message\":\"" + escape(msg) + "\"}";
        } catch (Exception e) {
            return "{\"ok\":true}";
        }
    }

    private static String errJson(String msg) {
        try {
            return "{\"ok\":false,\"error\":\"" + escape(msg) + "\"}";
        } catch (Exception e) {
            return "{\"ok\":false}";
        }
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    private static void write(OutputStream out, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + code + " OK\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
