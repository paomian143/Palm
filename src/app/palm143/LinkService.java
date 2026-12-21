package app.palm143;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Palm 中继连接前台服务（clean-room 自写）。
 *
 * 策略：WebSocket 优先，失败后在退避窗口（5s 起翻倍、上限 60s）内
 * 走 HTTP 长轮询回退，退避结束再重试 WS，如此循环。
 *
 * WS 客户端为自写实现（Socket/SSLSocket + HTTP Upgrade 握手 +
 * RFC6455 帧编解码：客户端帧带 mask，处理 ping/pong/close/分片）：
 *   连接 baseUrl（https->wss、http->ws）+ "/ws"，头 X-Token=phoneToken；
 *   收到文本帧命令 {id,tool,args} -> 先回 {type:"ack",id}，
 *   再串行 Engine.execute，回结果帧 {id,ok,...}；
 *   每 25s 发一帧应用层心跳 {type:"ping"}。
 *
 * Poll 回退：GET /poll 长轮询（服务端挂起约 25s），200 拿到命令后
 * 执行并 POST /result 回结果；无命令（204 等）继续轮询。
 * 所有请求带 X-Token 头。
 *
 * kill 急停时连接保持不断，只是 Engine 拒绝执行（见 Guard）。
 */
public class LinkService extends Service {

    public static volatile boolean wsActive = false;
    public static volatile boolean running = false;
    public static final String ACTION_KILL = "app.palm143.NOTIF_KILL";

    private static volatile LinkService instance;

    private static final int NOTIFICATION_ID = 14301;
    private static final String CHANNEL_ID = "palm_link";
    private static final long PING_INTERVAL_MS = 25_000L;
    private static final long BACKOFF_MIN_MS = 5_000L;
    private static final long BACKOFF_MAX_MS = 60_000L;
    private static final int MAX_FRAME_BYTES = 16 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private volatile Thread worker;
    private volatile Thread a11yWatchdog;
    private volatile Socket currentSocket;

    // ------------------------------------------------------------- 启停 API

    public static void start(Context ctx) {
        Context app = ctx.getApplicationContext();
        Intent intent = new Intent(app, LinkService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            app.startForegroundService(intent);
        } else {
            app.startService(intent);
        }
    }

    public static void stop(Context ctx) {
        running = false;
        wsActive = false;
        LinkService svc = instance;
        if (svc != null) {
            svc.shutdownWorker();
        }
        ctx.getApplicationContext().stopService(
                new Intent(ctx.getApplicationContext(), LinkService.class));
    }

    // ------------------------------------------------------------ Service

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_KILL.equals(intent.getAction())) {
            // Notification emergency-stop button.
            Store.setKill(this, true);
            PalmWidget.refreshAll(this);
            // 1.2.7: 急停不断连接，服务保持，解除即恢复。
            running = true;
            try { startForegroundCompat(); } catch (Throwable ignored) {}
            try { ensureWorker(); } catch (Throwable ignored) {}
            try { ensureA11yWatchdog(); } catch (Throwable ignored) {}
            return START_STICKY;
        }
        running = true;
        // After an overlay update the system may restart this sticky
        // service before the user ever opens the app; any throw here
        // reads as a first-launch flash-crash. Never let it escape.
        try { startForegroundCompat(); } catch (Throwable ignored) {}
        try { ensureWorker(); } catch (Throwable ignored) {}
        try { ensureA11yWatchdog(); } catch (Throwable ignored) {}
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 1.2.8: 用户划掉后台卡片时服务不跟着死（stopWithTask=false
        // + 这里自恢复）。ColorOS 强杀进程时这条也救不了，靠电池
        // 白名单/锁定后台，首页有引导。
        try {
            if (Store.isServiceWanted(this)
                    && !Store.getBaseUrl(this).isEmpty()) {
                running = true;
                try { startForegroundCompat(); } catch (Throwable ignored) {}
                try { ensureWorker(); } catch (Throwable ignored) {}
                if (Store.wasA11yOn(this)
                        && PalmA11y.instance == null) {
                    new Thread(() -> Engine.ensureA11yViaShizuku(this),
                            "palm-a11y-heal").start();
                }
            }
        } catch (Throwable ignored) {}
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        wsActive = false;
        PalmWidget.refreshAll(this);
        shutdownWorker();
        Thread wd = a11yWatchdog;
        if (wd != null) wd.interrupt();
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    private void shutdownWorker() {
        Socket socket = currentSocket;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
        Thread t = worker;
        if (t != null) {
            t.interrupt();
        }
    }

    private synchronized void ensureWorker() {
        if (worker != null && worker.isAlive()) {
            return;
        }
        worker = new Thread(this::linkLoop, "palm-link");
        worker.setDaemon(true);
        worker.start();
    }

    /** 1.2.9 无障碍看门狗：连接服务活着时定期查假开故障
     *  （名单有 Palm、服务已死），发现就摘加恢复，不用等用户
     *  打开 App 手动关开。用户手动关掉时名单里没有 Palm，
     *  这里绝不擅自重开。恢复失败退避到 2 分钟再试，不刷屏
     *  改 settings。 */
    private synchronized void ensureA11yWatchdog() {
        if (a11yWatchdog != null && a11yWatchdog.isAlive()) return;
        a11yWatchdog = new Thread(() -> {
            long delayMs = 8_000L;
            while (running) {
                try { Thread.sleep(delayMs); }
                catch (InterruptedException e) { return; }
                if (!running) return;
                try {
                    if (Store.wasA11yOn(this)
                            && Engine.a11yFaulted(this)) {
                        boolean ok =
                                Engine.ensureA11yViaShizuku(this);
                        delayMs = ok ? 30_000L : 120_000L;
                    } else {
                        delayMs = 30_000L;
                    }
                } catch (Throwable ignored) {
                    delayMs = 120_000L;
                }
            }
        }, "palm-a11y-watchdog");
        a11yWatchdog.setDaemon(true);
        a11yWatchdog.start();
    }

    private void startForegroundCompat() {
        Notification notification;
        try {
            notification = buildNotification();
        } catch (Throwable t) {
            // Minimal fallback: startForeground must still be called
            // promptly or the system kills the app for not starting.
            Notification.Builder b = Build.VERSION.SDK_INT
                    >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            notification = b.setSmallIcon(
                    android.R.drawable.stat_notify_sync)
                    .setContentTitle("Palm").build();
        }
        try {
            startForeground(NOTIFICATION_ID, notification);
            return;
        } catch (Throwable ignored) {
            // Android 14+ 可能要求显式前台服务类型，依次尝试。
        }
        int[] types = {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        };
        for (int type : types) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, type);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Palm 连接",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Palm")
                .setContentText(wsActive ? "● 在线 · AI 已连接"
                        : "◐ 连接中…（离线自动重连）")
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | PendingIntent.FLAG_IMMUTABLE;
        Intent kill = new Intent(this, LinkService.class)
                .setAction(ACTION_KILL);
        builder.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_lock_power_off, "急停",
                PendingIntent.getService(this, 4, kill, piFlags)).build());
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            builder.setContentIntent(PendingIntent.getActivity(this, 0, launch, flags));
        }
        return builder.build();
    }

    /** Push current online/offline state to the resident
     *  notification and the desktop widget. */
    private void refreshStatusSurfaces() {
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && running) {
                nm.notify(NOTIFICATION_ID, buildNotification());
            }
        } catch (Throwable ignored) {}
        PalmWidget.refreshAll(this);
    }

    // -------------------------------------------------------------- 主循环

    private void linkLoop() {
        long backoffMs = BACKOFF_MIN_MS;
        while (running) {
            String baseUrl = Store.getBaseUrl(this);
            if (baseUrl.isEmpty()) {
                sleepQuietly(5_000);
                continue;
            }
            String token = Store.ensureToken(this);
            long sessionStart = System.currentTimeMillis();
            boolean connected = false;
            try {
                connected = runWsSession(baseUrl, token);
            } catch (Throwable ignored) {
                connected = false;
            } finally {
                wsActive = false;
            }
            if (!running) {
                break;
            }
            // 稳定连接过一段时间才断的，退避重置；秒断的翻倍退避。
            if (connected
                    && System.currentTimeMillis() - sessionStart >= 30_000) {
                backoffMs = BACKOFF_MIN_MS;
            }
            // 退避窗口内走 poll 回退，窗口结束重试 WS。
            pollUntil(baseUrl, token,
                    System.currentTimeMillis() + backoffMs);
            backoffMs = Math.min(BACKOFF_MAX_MS, backoffMs * 2);
        }
        wsActive = false;
    }

    // ------------------------------------------------------------ WS 会话

    /**
     * 建立一条 WS 连接并阻塞处理命令直到断开。
     *
     * @return true 表示握手成功过（哪怕之后断开）；false 表示没连上
     */
    private boolean runWsSession(String baseUrl, String token) throws Exception {
        URI uri = wsUri(baseUrl);
        boolean secure = "wss".equalsIgnoreCase(uri.getScheme());
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return false;
        }
        int port = uri.getPort() > 0 ? uri.getPort() : (secure ? 443 : 80);
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            path = "/ws";
        }

        Socket socket;
        if (secure) {
            socket = SSLSocketFactory.getDefault().createSocket();
        } else {
            socket = new Socket();
        }
        currentSocket = socket;
        Thread pingThread = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            try { socket.setSendBufferSize(256 * 1024); } catch (Throwable ignored) {}
            try { socket.setReceiveBufferSize(256 * 1024); } catch (Throwable ignored) {}
            socket.connect(new InetSocketAddress(host, port), 10_000);
            socket.setSoTimeout(90_000);
            if (socket instanceof SSLSocket) {
                ((SSLSocket) socket).startHandshake();
            }
            WsConnection ws = new WsConnection(
                    socket.getInputStream(), socket.getOutputStream());
            ws.handshake(host, port, secure, path, token);

            wsActive = true;
            refreshStatusSurfaces();
            pingThread = startPingThread(ws);
            while (running) {
                String message = ws.readTextMessage();
                if (message == null) {
                    break; // 对端 close
                }
                handleWsMessage(ws, message);
            }
            return true;
        } finally {
            wsActive = false;
            refreshStatusSurfaces();
            if (pingThread != null) {
                pingThread.interrupt();
            }
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            if (currentSocket == socket) {
                currentSocket = null;
            }
        }
    }

    private Thread startPingThread(WsConnection ws) {
        Thread t = new Thread(() -> {
            while (running && wsActive) {
                try {
                    Thread.sleep(PING_INTERVAL_MS);
                } catch (InterruptedException e) {
                    return;
                }
                if (!running || !wsActive) {
                    return;
                }
                try {
                    ws.sendText("{\"type\":\"ping\"}");
                } catch (IOException e) {
                    // 写失败说明连接已死，关 socket 让读循环退出重连。
                    Socket socket = currentSocket;
                    if (socket != null) {
                        try {
                            socket.close();
                        } catch (IOException ignored) {
                        }
                    }
                    return;
                }
            }
        }, "palm-ws-ping");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private void handleWsMessage(WsConnection ws, String message) throws Exception {
        JSONObject command;
        try {
            command = new JSONObject(message);
        } catch (Exception e) {
            return; // 非 JSON 帧忽略
        }
        String type = command.optString("type", "");
        if ("ping".equals(type)) {
            ws.sendText("{\"type\":\"pong\"}");
            return;
        }
        if ("pong".equals(type) || "ack".equals(type)) {
            return;
        }
        if (!command.has("tool")) {
            return;
        }
        // 先 ack 让中继知道已接单，再串行执行（本读循环即串行队列）。
        if (command.has("id")) {
            JSONObject ack = new JSONObject();
            ack.put("type", "ack");
            ack.put("id", command.opt("id"));
            ws.sendText(ack.toString());
        }
        JSONObject result = executeCommand(command);
        ws.sendText(result.toString());
    }

    /** 执行一条命令 {id,tool,args}，返回带 id 的结果 JSON。 */
    private JSONObject executeCommand(JSONObject command) {
        String tool = command.optString("tool", "");
        JSONObject args = command.optJSONObject("args");
        if (args == null) {
            args = new JSONObject();
        }
        JSONObject result = Engine.execute(this, tool, args);
        if (result == null) {
            result = new JSONObject();
            try {
                result.put("ok", false);
                result.put("error", "no_result");
            } catch (Exception ignored) {
            }
        }
        try {
            if (command.has("id")) {
                result.put("id", command.opt("id"));
            }
            if (!result.has("ok")) {
                result.put("ok", false);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    // ---------------------------------------------------------- Poll 回退

    /** 在 deadline 之前反复长轮询；到点返回，让主循环重试 WS。 */
    private void pollUntil(String baseUrl, String token, long deadlineMs) {
        String httpBase = httpBase(baseUrl);
        while (running && System.currentTimeMillis() < deadlineMs) {
            try {
                JSONObject command = pollOnce(httpBase, token);
                if (command != null && command.has("tool")) {
                    JSONObject result = executeCommand(command);
                    postResult(httpBase, token, result);
                }
            } catch (Throwable t) {
                // 网络错误稍等再 poll，避免热循环打爆中继。
                sleepQuietly(3_000);
            }
        }
    }

    /** GET /poll 长轮询一次；无命令返回 null。 */
    private JSONObject pollOnce(String httpBase, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(httpBase + "/poll").openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(30_000); // 服务端长轮询约 25s
            conn.setRequestProperty("X-Token", token);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != 200) {
                drainQuietly(conn);
                if (code == 204) {
                    return null;
                }
                sleepQuietly(1_000);
                return null;
            }
            String body = readFully(conn.getInputStream());
            if (body == null || body.trim().isEmpty()) {
                return null;
            }
            JSONObject json = new JSONObject(body);
            // 容错：命令可能直接是 {id,tool,args}，也可能包在 command 字段里。
            if (!json.has("tool") && json.optJSONObject("command") != null) {
                return json.optJSONObject("command");
            }
            return json;
        } finally {
            conn.disconnect();
        }
    }

    private void postResult(String httpBase, String token, JSONObject result)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(httpBase + "/result").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("X-Token", token);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = result.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                drainQuietly(conn);
            } else {
                drainQuietly(conn);
                sleepQuietly(1_000);
            }
        } finally {
            conn.disconnect();
        }
    }

    // ------------------------------------------------------------ URL 处理

    /** baseUrl -> WS URI：https->wss、http->ws，路径追加 /ws。 */
    private static URI wsUri(String baseUrl) throws Exception {
        String url = baseUrl.trim();
        String lower = url.toLowerCase(Locale.US);
        if (lower.startsWith("https://")) {
            url = "wss://" + url.substring("https://".length());
        } else if (lower.startsWith("http://")) {
            url = "ws://" + url.substring("http://".length());
        } else if (!lower.startsWith("ws://") && !lower.startsWith("wss://")) {
            url = "wss://" + url;
        }
        URI uri = new URI(url);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (!path.endsWith("/ws")) {
            path = path + "/ws";
        }
        return new URI(uri.getScheme(), uri.getUserInfo(), uri.getHost(),
                uri.getPort(), path, null, null);
    }

    /** baseUrl -> HTTP 基地址（poll 用）：wss->https、ws->http。 */
    private static String httpBase(String baseUrl) {
        String url = baseUrl.trim();
        String lower = url.toLowerCase(Locale.US);
        if (lower.startsWith("wss://")) {
            url = "https://" + url.substring("wss://".length());
        } else if (lower.startsWith("ws://")) {
            url = "http://" + url.substring("ws://".length());
        } else if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            url = "https://" + url;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    // -------------------------------------------------------------- 工具

    private static String readFully(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static void drainQuietly(HttpURLConnection conn) {
        try {
            InputStream in = conn.getErrorStream();
            if (in == null) {
                in = conn.getInputStream();
            }
            if (in != null) {
                byte[] buf = new byte[4096];
                while (in.read(buf) > 0) {
                    // 丢弃
                }
                in.close();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------- WS 帧编解码

    /**
     * 最小 RFC6455 客户端：握手、文本帧收发、mask、ping/pong/close、分片重组。
     * 写操作加锁（心跳线程与命令线程并发写同一 socket）。
     */
    private static final class WsConnection {
        private static final int OP_CONTINUATION = 0x0;
        private static final int OP_TEXT = 0x1;
        private static final int OP_BINARY = 0x2;
        private static final int OP_CLOSE = 0x8;
        private static final int OP_PING = 0x9;
        private static final int OP_PONG = 0xA;
        private static final String WS_GUID =
                "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

        private final InputStream in;
        private final OutputStream out;
        private final Object writeLock = new Object();

        WsConnection(InputStream in, OutputStream out) {
            this.in = in;
            this.out = out;
        }

        void handshake(String host, int port, boolean secure,
                       String path, String token) throws Exception {
            byte[] keyBytes = new byte[16];
            RANDOM.nextBytes(keyBytes);
            String key = Base64.encodeToString(keyBytes, Base64.NO_WRAP);
            String hostHeader = host.contains(":") ? "[" + host + "]" : host;
            int defaultPort = secure ? 443 : 80;
            if (port != defaultPort) {
                hostHeader = hostHeader + ":" + port;
            }
            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(hostHeader).append("\r\n");
            req.append("Upgrade: websocket\r\n");
            req.append("Connection: Upgrade\r\n");
            req.append("Sec-WebSocket-Key: ").append(key).append("\r\n");
            req.append("Sec-WebSocket-Version: 13\r\n");
            req.append("X-Token: ").append(token).append("\r\n");
            req.append("\r\n");
            synchronized (writeLock) {
                out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
            String headers = readHttpHeaders();
            String firstLine = headers.split("\r\n", 2)[0];
            if (!firstLine.contains(" 101")) {
                throw new IOException("ws_handshake_failed:" + firstLine);
            }
            String accept = headerValue(headers, "sec-websocket-accept");
            if (accept != null && !accept.equals(expectedAccept(key))) {
                throw new IOException("ws_handshake_bad_accept");
            }
        }

        private String readHttpHeaders() throws IOException {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            int matched = 0; // 已匹配 "\r\n\r\n" 的长度
            byte[] end = {'\r', '\n', '\r', '\n'};
            while (baos.size() < 16 * 1024) {
                int b = in.read();
                if (b < 0) {
                    throw new IOException("ws_handshake_eof");
                }
                baos.write(b);
                if (b == end[matched]) {
                    matched++;
                    if (matched == end.length) {
                        return baos.toString(StandardCharsets.US_ASCII.name());
                    }
                } else {
                    matched = (b == '\r') ? 1 : 0;
                }
            }
            throw new IOException("ws_handshake_headers_too_large");
        }

        private static String headerValue(String headers, String name) {
            for (String line : headers.split("\r\n")) {
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).trim()
                        .equalsIgnoreCase(name)) {
                    return line.substring(colon + 1).trim();
                }
            }
            return null;
        }

        private static String expectedAccept(String key) throws Exception {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest(
                    (key + WS_GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(digest, Base64.NO_WRAP);
        }

        void sendText(String text) throws IOException {
            sendFrame(OP_TEXT, text.getBytes(StandardCharsets.UTF_8));
        }

        private void sendFrame(int opcode, byte[] payload) throws IOException {
            synchronized (writeLock) {
                ByteArrayOutputStream frame = new ByteArrayOutputStream();
                frame.write(0x80 | opcode); // FIN + opcode
                int len = payload.length;
                if (len < 126) {
                    frame.write(0x80 | len); // mask bit + len
                } else if (len <= 0xFFFF) {
                    frame.write(0x80 | 126);
                    frame.write((len >> 8) & 0xFF);
                    frame.write(len & 0xFF);
                } else {
                    frame.write(0x80 | 127);
                    for (int i = 7; i >= 0; i--) {
                        frame.write((int) (((long) len >> (8 * i)) & 0xFF));
                    }
                }
                byte[] mask = new byte[4];
                RANDOM.nextBytes(mask);
                frame.write(mask);
                for (int i = 0; i < len; i++) {
                    frame.write(payload[i] ^ mask[i % 4]);
                }
                out.write(frame.toByteArray());
                out.flush();
            }
        }

        /**
         * 读一条完整文本消息（自动重组分片、回 pong、处理 close）。
         *
         * @return 文本内容；对端发 close 时返回 null
         */
        String readTextMessage() throws IOException {
            ByteArrayOutputStream assembled = null;
            while (true) {
                Frame frame = readFrame();
                switch (frame.opcode) {
                    case OP_PING:
                        sendFrame(OP_PONG, frame.payload);
                        break;
                    case OP_PONG:
                        break;
                    case OP_CLOSE:
                        try {
                            sendFrame(OP_CLOSE, new byte[0]);
                        } catch (IOException ignored) {
                        }
                        return null;
                    case OP_TEXT:
                    case OP_BINARY:
                        if (frame.fin) {
                            return new String(frame.payload, StandardCharsets.UTF_8);
                        }
                        assembled = new ByteArrayOutputStream();
                        assembled.write(frame.payload);
                        break;
                    case OP_CONTINUATION:
                        if (assembled == null) {
                            assembled = new ByteArrayOutputStream();
                        }
                        assembled.write(frame.payload);
                        if (frame.fin) {
                            return assembled.toString(StandardCharsets.UTF_8.name());
                        }
                        break;
                    default:
                        break;
                }
                if (assembled != null && assembled.size() > MAX_FRAME_BYTES) {
                    throw new IOException("ws_message_too_large");
                }
            }
        }

        private Frame readFrame() throws IOException {
            int b0 = readByte();
            int b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7F;
            if (len == 126) {
                len = ((long) readByte() << 8) | readByte();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) {
                    len = (len << 8) | readByte();
                }
            }
            if (len < 0 || len > MAX_FRAME_BYTES) {
                throw new IOException("ws_frame_too_large:" + len);
            }
            byte[] mask = null;
            if (masked) {
                mask = readFully(4);
            }
            byte[] payload = readFully((int) len);
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
            }
            return new Frame(fin, opcode, payload);
        }

        private int readByte() throws IOException {
            int b = in.read();
            if (b < 0) {
                throw new IOException("ws_eof");
            }
            return b;
        }

        private byte[] readFully(int count) throws IOException {
            byte[] buf = new byte[count];
            int offset = 0;
            while (offset < count) {
                int n = in.read(buf, offset, count - offset);
                if (n < 0) {
                    throw new IOException("ws_eof");
                }
                offset += n;
            }
            return buf;
        }

        private static final class Frame {
            final boolean fin;
            final int opcode;
            final byte[] payload;

            Frame(boolean fin, int opcode, byte[] payload) {
                this.fin = fin;
                this.opcode = opcode;
                this.payload = payload;
            }
        }
    }
}
