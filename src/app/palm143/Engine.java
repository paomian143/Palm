package app.palm143;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Palm 工具分发引擎（clean-room 自写）。
 *
 * {@link #execute} 是唯一入口：先过 {@link Guard#approve}（kill 时一律拒绝），
 * 再按工具名分发，所有返回都带 ok 字段。batch/macro 外层先整体审批一次
 * （批准产生 24h 信任），内层每一步再逐条 Guard + kill 检查，出错即停；
 * 破坏性步骤不受信任覆盖，仍逐次弹审批。
 *
 * audio.* / screen.* 转发给同包 Media.handle(String, JSONObject)
 * （内录/录屏分段，由 Media 实现，本类不关心细节）。
 *
 * shell 优先走 Shizuku：反射调用
 *   rikka.shizuku.Shizuku.getBinder()
 *   moe.shizuku.server.IShizukuService$Stub.asInterface(binder).newProcess(...)
 * 失败（未装/未授权/未运行）回退 Runtime.exec（应用自身权限）。
 * 用反射是为了 Shizuku jar 缺失时本类仍可加载。
 */
public final class Engine {

    public static final String VERSION = "1.2.9";

    private static final int MAX_FILE_READ_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SHELL_OUTPUT_CHARS = 64 * 1024;
    private static final AtomicInteger NOTIFY_SEQ = new AtomicInteger(1000);

    private Engine() {
    }

    // ------------------------------------------------------------------ 入口

    public static JSONObject execute(Context ctx, String tool, JSONObject args) {
        if (args == null) {
            args = new JSONObject();
        }
        if (tool == null || tool.isEmpty()) {
            return fail("unknown_tool");
        }
        Context app = ctx.getApplicationContext();
        if (Store.isKill(app)) {
            return fail("killed");
        }
        if (!Guard.approve(app, tool, args)) {
            return fail(Store.isKill(app) ? "killed" : "denied");
        }
        return dispatch(app, tool, args);
    }

    /** 已通过外层审批后的实际分发；batch/macro 内层步骤也走这里逐条审批。 */
    private static JSONObject dispatch(Context app, String tool, JSONObject args) {
        try {
            switch (tool) {
                case "ping": {
                    JSONObject r = ok();
                    r.put("pong", true);
                    r.put("ts", System.currentTimeMillis());
                    return r;
                }
                case "status":
                    return status(app);
                case "speed": {
                    JSONObject r = ok();
                    r.put("speed", Speed.describe());
                    return r;
                }
                case "speed.prompt": {
                    JSONObject r = ok();
                    r.put("prompt", Speed.PROMPT);
                    r.put("field", Speed.FIELD);
                    return r;
                }
                case "sleep": {
                    long ms = clamp(args.optLong("ms", 0), 0, 120_000);
                    Thread.sleep(ms);
                    JSONObject r = ok();
                    r.put("slept_ms", ms);
                    return r;
                }
                case "batch":
                    return batch(app, args);
                case "macro":
                    return macro(app, args);
                case "notify":
                    return notify(app, args);
                case "voice.next": {
                    // Drain one floating-ball voice note (user spoke
                    // / typed it on purpose for the AI to pick up).
                    JSONObject note = Store.popVoiceNote(app);
                    JSONObject r = ok();
                    if (note == null) {
                        r.put("empty", true);
                        r.put("remaining", 0);
                    } else {
                        r.put("text", note.optString("text"));
                        r.put("ts", note.optLong("ts"));
                        r.put("remaining", note.optInt("remaining"));
                    }
                    return r;
                }
                case "voice.count": {
                    JSONObject r = ok();
                    r.put("count", Store.voiceNoteCount(app));
                    return r;
                }
                case "shell":
                    return shell(app, args);
                case "shell.check":
                    return shellCheck();
                default:
                    break;
            }
            if (tool.startsWith("a11y.")) {
                return a11y(app, tool, args);
            }
            if (tool.startsWith("files.")) {
                return files(tool, args);
            }
            if (tool.startsWith("audio.") || tool.startsWith("screen.")) {
                JSONObject r = Media.handle(app, tool, args);
                if (r == null) {
                    return fail("media_no_result");
                }
                if (!r.has("ok")) {
                    r.put("ok", true);
                }
                return r;
            }
            return fail("unknown_tool");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fail("interrupted");
        } catch (Exception e) {
            String msg = e.getMessage();
            return fail("error:" + (msg == null ? e.getClass().getSimpleName() : msg));
        }
    }

    private static JSONObject status(Context app) throws Exception {
        JSONObject r = ok();
        r.put("app", "Palm");
        r.put("version", VERSION);
        r.put("a11y", PalmA11y.instance != null);
        r.put("kill", Store.isKill(app));
        r.put("ws_active", LinkService.wsActive);
        r.put("shizuku", shizukuAlive());
        r.put("trust_until", Store.getTrustUntil(app));
        r.put("voice_notes", Store.voiceNoteCount(app));
        r.put("float_ball", Store.isFloatOn(app));
        r.put("device_id", Store.getDeviceId(app));
        r.put("speed", Speed.describe());
        return r;
    }

    // ------------------------------------------------------------------ a11y

    private static JSONObject a11y(Context app, String tool, JSONObject args)
            throws Exception {
        PalmA11y svc = PalmA11y.instance;
        if (svc == null) {
            return fail("a11y_off");
        }
        switch (tool) {
            case "a11y.tree": {
                // 1.2.6 默认极速：不传参 = compact 增量。since_hash
                // 没传时用服务端上次发出的 hash，屏幕没变只回
                // unchanged；full:true / compact:false 强制全量。
                boolean compact = Speed.treeCompact(args);
                String since = Speed.treeSince(args,
                        PalmA11y.lastTreeHash());
                JSONObject tree = (compact && !since.isEmpty())
                        ? svc.treeSince(since) : svc.tree(compact);
                if (tree.has("error")) {
                    return fail(tree.optString("error"));
                }
                JSONObject r = ok();
                if (compact) {
                    if (tree.optBoolean("unchanged", false)) {
                        r.put("unchanged", true);
                    } else {
                        r.put("lines", tree.optJSONArray("lines"));
                    }
                    r.put("hash", tree.optString("hash"));
                    r.put("count", tree.optInt("count"));
                    r.put("next_hints", PalmA11y.nextHints());
                } else {
                    r.put("tree", tree);
                }
                return r;
            }
            case "a11y.see":
                return see(svc, args);
            case "a11y.tap":
                return tap(svc, args);
            case "a11y.swipe": {
                String before = PalmA11y.lastTreeHash();
                boolean done;
                if (args.has("dir")) {
                    float[] v = dirVector(args.optString("dir", "up"));
                    done = svc.swipe(v[0], v[1], v[2], v[3],
                            args.optLong("ms", args.optLong("duration_ms", 300)));
                } else if (args.has("x1")) {
                    done = svc.swipePx(
                            (float) args.optDouble("x1"), (float) args.optDouble("y1"),
                            (float) args.optDouble("x2"), (float) args.optDouble("y2"),
                            args.optLong("ms", args.optLong("duration_ms", 300)));
                } else {
                    done = svc.swipe(
                            (float) args.optDouble("fx1", 0.5),
                            (float) args.optDouble("fy1", 0.7),
                            (float) args.optDouble("fx2", 0.5),
                            (float) args.optDouble("fy2", 0.3),
                            args.optLong("ms", args.optLong("duration_ms", 300)));
                }
                return done ? withPrefetch(svc, args, before, 300)
                        : fail("swipe_failed");
            }
            case "a11y.scroll": {
                // scroll down = 内容向下滚 = 手指上滑；其余方向同理取反。
                String dir = args.optString("dir", "down").toLowerCase();
                String finger;
                switch (dir) {
                    case "up": finger = "down"; break;
                    case "left": finger = "right"; break;
                    case "right": finger = "left"; break;
                    case "down":
                    default: finger = "up"; break;
                }
                float[] v = dirVector(finger);
                String before = PalmA11y.lastTreeHash();
                boolean done = svc.swipe(v[0], v[1], v[2], v[3],
                        args.optLong("ms", 300));
                return done ? withPrefetch(svc, args, before, 300)
                        : fail("scroll_failed");
            }
            case "a11y.pinch": {
                String before = PalmA11y.lastTreeHash();
                boolean done = svc.pinch(
                        (float) args.optDouble("scale", 1.5),
                        (float) args.optDouble("fx", 0.5),
                        (float) args.optDouble("fy", 0.5));
                return done ? withPrefetch(svc, args, before, 300)
                        : fail("pinch_failed");
            }
            case "a11y.two_finger_swipe": {
                String before = PalmA11y.lastTreeHash();
                boolean done = svc.twoFingerSwipe(args.optString("dir", "up"));
                return done ? withPrefetch(svc, args, before, 300)
                        : fail("two_finger_swipe_failed");
            }
            case "a11y.type": {
                String text = args.optString("text", "");
                String before = PalmA11y.lastTreeHash();
                return svc.type(text)
                        ? withPrefetch(svc, args, before, 200)
                        : fail("type_failed");
            }
            case "a11y.back": {
                String before = PalmA11y.lastTreeHash();
                return svc.back()
                        ? withPrefetch(svc, args, before, 450)
                        : fail("back_failed");
            }
            case "a11y.home": {
                String before = PalmA11y.lastTreeHash();
                return svc.home()
                        ? withPrefetch(svc, args, before, 450)
                        : fail("home_failed");
            }
            case "a11y.launch": {
                String pkg = args.optString("package",
                        args.optString("pkg", ""));
                if (pkg.isEmpty()) {
                    return fail("missing_package");
                }
                String before = PalmA11y.lastTreeHash();
                return svc.launch(pkg)
                        ? withPrefetch(svc, args, before, 900)
                        : fail("launch_failed");
            }
            case "a11y.wait": {
                String text = args.optString("text", "");
                long timeout = clamp(args.optLong("timeout_ms", 5000), 0, 60_000);
                boolean found = svc.waitText(text, timeout);
                JSONObject r = new JSONObject();
                r.put("ok", found);
                r.put("found", found);
                if (!found) {
                    r.put("error", "timeout");
                } else {
                    r.put("next_hints", PalmA11y.nextHints());
                }
                return r;
            }
            default:
                return fail("unknown_tool");
        }
    }

    private static JSONObject see(PalmA11y svc, JSONObject args) throws Exception {
        Bitmap shot = svc.screenshot();
        if (shot == null) {
            return fail("screenshot_failed");
        }
        try {
            // 1.2.6 默认 fast 档（540/q55）；fast:false 回 720/q70。
            boolean fast = Speed.fast(args);
            int maxWidth = Speed.seeMaxWidth(args);
            int quality = Speed.seeQuality(args);
            Bitmap scaled = shot;
            if (shot.getWidth() > maxWidth) {
                int h = Math.max(1, (int) ((long) shot.getHeight() * maxWidth
                        / shot.getWidth()));
                scaled = Bitmap.createScaledBitmap(shot, maxWidth, h, !fast);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos);
            JSONObject r = ok();
            r.put("jpeg_base64", Base64.encodeToString(
                    baos.toByteArray(), Base64.NO_WRAP));
            r.put("width", scaled.getWidth());
            r.put("height", scaled.getHeight());
            r.put("fast", fast);
            r.put("quality", quality);
            if (scaled != shot) {
                scaled.recycle();
            }
            return r;
        } finally {
            shot.recycle();
        }
    }

    private static JSONObject tap(PalmA11y svc, JSONObject args) throws Exception {
        // 1.2.6 默认 fast 手势（30ms）+ prefetch 预读新屏。
        boolean fast = Speed.fast(args);
        String before = PalmA11y.lastTreeHash();
        boolean done;
        if (args.has("text") && !args.optString("text").isEmpty()) {
            done = svc.tapText(args.optString("text"));
        } else if (args.has("fx") || args.has("fy")) {
            float x = (float) args.optDouble("fx", 0.5) * svc.screenWidth();
            float y = (float) args.optDouble("fy", 0.5) * svc.screenHeight();
            done = svc.tapXY(x, y, fast ? 30 : 60);
        } else if (args.has("x") || args.has("y")) {
            done = svc.tapXY((float) args.optDouble("x"),
                    (float) args.optDouble("y"), fast ? 30 : 60);
        } else {
            return fail("missing_target");
        }
        if (!done) {
            return fail("tap_failed");
        }
        return withPrefetch(svc, args, before, fast ? 300 : 450);
    }

    /**
     * 操作后预读新屏（1.2.6 默认开，prefetch:false 关）：先立即读
     * 一次 tree，hash 已变就直接带 lines+hash+next_hints 返回；
     * 没变再 30ms 轮询到 capMs。最终没变只回 unchanged+hash+
     * next_hints（增量，不重复发 lines）。只读，绝不擅自执行下一步。
     */
    private static JSONObject withPrefetch(PalmA11y svc, JSONObject args,
            String beforeHash, long capMs) throws Exception {
        JSONObject r = ok();
        if (!Speed.prefetch(args)) {
            return r;
        }
        mergePrefetch(r, svc, beforeHash, capMs);
        return r;
    }

    private static void mergePrefetch(JSONObject r, PalmA11y svc,
            String beforeHash, long capMs) throws Exception {
        if (svc == null) {
            return;
        }
        String before = beforeHash == null ? "" : beforeHash;
        JSONObject tree = svc.tree(true);
        long deadline = System.currentTimeMillis() + capMs;
        while (!tree.has("error")
                && !before.isEmpty()
                && tree.optString("hash").equals(before)
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(30);
            tree = svc.tree(true);
        }
        if (tree.has("error")) {
            return;
        }
        String hash = tree.optString("hash");
        if (!before.isEmpty() && hash.equals(before)) {
            r.put("unchanged", true);
        } else {
            r.put("lines", tree.optJSONArray("lines"));
        }
        r.put("hash", hash);
        r.put("next_hints", PalmA11y.nextHints());
        r.put("prefetched", true);
    }

    /** 方向 -> 手指起止比例坐标 {fx1,fy1,fx2,fy2}。 */
    private static float[] dirVector(String dir) {
        String d = dir == null ? "up" : dir.toLowerCase();
        switch (d) {
            case "down": return new float[]{0.5f, 0.30f, 0.5f, 0.70f};
            case "left": return new float[]{0.75f, 0.5f, 0.25f, 0.5f};
            case "right": return new float[]{0.25f, 0.5f, 0.75f, 0.5f};
            case "up":
            default: return new float[]{0.5f, 0.70f, 0.5f, 0.30f};
        }
    }

    // ----------------------------------------------------------------- batch

    /**
     * batch{steps:[{tool,args}...]}：1.2.6 默认 approve_once +
     * 整批结束预读一次。外层已在 execute() 审批过一次，批准产生
     * 24h 信任，内层普通步骤免弹（破坏性步仍逐次审批）；
     * 内层默认不逐step prefetch（省等待与体积，step 显式
     * prefetch:true 除外），整批成功后把新屏
     * lines/hash/next_hints 带在结果顶层。任一步失败立即停。
     */
    private static JSONObject batch(Context app, JSONObject args) throws Exception {
        String before = PalmA11y.lastTreeHash();
        JSONArray steps = args.optJSONArray("steps");
        if (steps == null) {
            return fail("missing_steps");
        }
        JSONArray results = new JSONArray();
        for (int i = 0; i < steps.length(); i++) {
            JSONObject step = steps.optJSONObject(i);
            if (step == null) {
                results.put(fail("bad_step"));
                return batchResult(false, results, args, null);
            }
            String tool = step.optString("tool", step.optString("name", ""));
            JSONObject stepArgs = step.optJSONObject("args");
            if (stepArgs == null) {
                // 容错：{tool:"a11y.tap", text:"确定"} 这种扁平写法。
                stepArgs = new JSONObject();
                Iterator<String> keys = step.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if (!"tool".equals(k) && !"name".equals(k)) {
                        stepArgs.put(k, step.opt(k));
                    }
                }
            }
            JSONObject r = runStep(app, tool, stepArgs);
            results.put(r);
            if (!r.optBoolean("ok", false)) {
                return batchResult(false, results, args, null);
            }
        }
        return batchResult(true, results, args, before);
    }

    /**
     * macro{steps:[...]}，步骤可以是 batch 同款对象，或字符串简写：
     *   "back" "home" "tap:文本" "tap:0.5,0.5" "swipe:up" "scroll:down"
     *   "type:文本" "wait:文本" "launch:包名" "sleep:500"
     * 审批/kill/出错停规则与 batch 一致。
     */
    private static JSONObject macro(Context app, JSONObject args) throws Exception {
        String before = PalmA11y.lastTreeHash();
        JSONArray steps = args.optJSONArray("steps");
        if (steps == null) {
            return fail("missing_steps");
        }
        JSONArray results = new JSONArray();
        for (int i = 0; i < steps.length(); i++) {
            Object raw = steps.opt(i);
            String tool;
            JSONObject stepArgs = new JSONObject();
            if (raw instanceof JSONObject) {
                JSONObject step = (JSONObject) raw;
                tool = step.optString("tool", step.optString("name", ""));
                JSONObject a = step.optJSONObject("args");
                if (a != null) {
                    stepArgs = a;
                }
            } else if (raw instanceof String) {
                String s = ((String) raw).trim();
                int colon = s.indexOf(':');
                String head = colon >= 0 ? s.substring(0, colon) : s;
                String tail = colon >= 0 ? s.substring(colon + 1) : "";
                switch (head) {
                    case "back": tool = "a11y.back"; break;
                    case "home": tool = "a11y.home"; break;
                    case "tap": {
                        tool = "a11y.tap";
                        String[] parts = tail.split(",");
                        if (parts.length == 2 && isNumber(parts[0].trim())
                                && isNumber(parts[1].trim())) {
                            stepArgs.put("fx", Double.parseDouble(parts[0].trim()));
                            stepArgs.put("fy", Double.parseDouble(parts[1].trim()));
                        } else {
                            stepArgs.put("text", tail);
                        }
                        break;
                    }
                    case "swipe":
                        tool = "a11y.swipe";
                        stepArgs.put("dir", tail.isEmpty() ? "up" : tail);
                        break;
                    case "scroll":
                        tool = "a11y.scroll";
                        stepArgs.put("dir", tail.isEmpty() ? "down" : tail);
                        break;
                    case "type":
                        tool = "a11y.type";
                        stepArgs.put("text", tail);
                        break;
                    case "wait":
                        tool = "a11y.wait";
                        stepArgs.put("text", tail);
                        break;
                    case "launch":
                        tool = "a11y.launch";
                        stepArgs.put("package", tail);
                        break;
                    case "sleep":
                        tool = "sleep";
                        stepArgs.put("ms", tail.isEmpty() ? 500
                                : Long.parseLong(tail.trim()));
                        break;
                    default:
                        tool = head;
                        break;
                }
            } else {
                results.put(fail("bad_step"));
                return batchResult(false, results, args, null);
            }
            JSONObject r = runStep(app, tool, stepArgs);
            results.put(r);
            if (!r.optBoolean("ok", false)) {
                return batchResult(false, results, args, null);
            }
        }
        return batchResult(true, results, args, before);
    }

    /** batch/macro 单步：kill 检查 + Guard 逐条审批 + 分发（禁止嵌套 batch）。 */
    private static JSONObject runStep(Context app, String tool, JSONObject args) {
        if (tool == null || tool.isEmpty()) {
            return fail("unknown_tool");
        }
        if ("batch".equals(tool) || "macro".equals(tool)) {
            return fail("nested_batch_not_allowed");
        }
        if (Store.isKill(app)) {
            return fail("killed");
        }
        if (!Guard.approve(app, tool, args)) {
            return fail(Store.isKill(app) ? "killed" : "denied");
        }
        // 内层默认不预读：整批结束预读一次即可（见 batchResult）。
        JSONObject stepArgs = args;
        if (tool.startsWith("a11y.") && !args.has("prefetch")
                && !args.has("tree")) {
            try {
                stepArgs = new JSONObject(args.toString());
                stepArgs.put("prefetch", false);
            } catch (Throwable ignored) {
                stepArgs = args;
            }
        }
        return dispatch(app, tool, stepArgs);
    }

    private static JSONObject batchResult(boolean allOk, JSONArray results,
            JSONObject args, String beforeHash) throws Exception {
        JSONObject r = new JSONObject();
        r.put("ok", allOk);
        r.put("approve_once", Speed.approveOnce(args));
        r.put("results", results);
        if (allOk && Speed.prefetch(args)) {
            mergePrefetch(r, PalmA11y.instance, beforeHash, 450);
        }
        r.put("completed", allOk ? results.length()
                : Math.max(0, results.length() - 1));
        if (!allOk) {
            r.put("error", "step_failed");
        }
        return r;
    }

    private static boolean isNumber(String s) {
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // ----------------------------------------------------------------- files

    /** files.* 全部限制在 /sdcard 内（canonical 路径校验，防 ../ 穿越）。 */
    private static JSONObject files(String tool, JSONObject args) throws Exception {
        String path = args.optString("path", "");
        File target = resolveSdcard(path);
        if (target == null) {
            return fail("path_outside_sdcard");
        }
        switch (tool) {
            case "files.list": {
                if (!target.exists()) {
                    return fail("not_found");
                }
                if (!target.isDirectory()) {
                    return fail("not_a_directory");
                }
                JSONArray entries = new JSONArray();
                File[] children = target.listFiles();
                if (children != null) {
                    for (File f : children) {
                        JSONObject e = new JSONObject();
                        e.put("name", f.getName());
                        e.put("path", f.getAbsolutePath());
                        e.put("is_dir", f.isDirectory());
                        e.put("size", f.isDirectory() ? 0 : f.length());
                        e.put("modified", f.lastModified());
                        entries.put(e);
                    }
                }
                JSONObject r = ok();
                r.put("path", target.getAbsolutePath());
                r.put("entries", entries);
                return r;
            }
            case "files.read": {
                if (!target.isFile()) {
                    return fail("not_found");
                }
                int limit = (int) clamp(
                        args.optLong("max_bytes", MAX_FILE_READ_BYTES),
                        1, MAX_FILE_READ_BYTES);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                try (InputStream in = new FileInputStream(target)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while (baos.size() < limit
                            && (n = in.read(buf, 0,
                                    Math.min(buf.length, limit - baos.size()))) > 0) {
                        baos.write(buf, 0, n);
                    }
                }
                JSONObject r = ok();
                r.put("path", target.getAbsolutePath());
                r.put("size", target.length());
                r.put("truncated", target.length() > baos.size());
                r.put("content", new String(baos.toByteArray(),
                        StandardCharsets.UTF_8));
                return r;
            }
            case "files.write": {
                String content = args.optString("content", "");
                boolean append = args.optBoolean("append", false);
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                try (OutputStream out = new FileOutputStream(target, append)) {
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                }
                JSONObject r = ok();
                r.put("path", target.getAbsolutePath());
                r.put("size", target.length());
                return r;
            }
            case "files.mkdir": {
                boolean done = target.exists() ? target.isDirectory()
                        : target.mkdirs();
                if (!done) {
                    return fail("mkdir_failed");
                }
                JSONObject r = ok();
                r.put("path", target.getAbsolutePath());
                return r;
            }
            case "files.delete": {
                if (!target.exists()) {
                    return fail("not_found");
                }
                // 不许删 /sdcard 本身。
                if (target.getCanonicalPath().equals(sdcardRoot().getCanonicalPath())) {
                    return fail("refuse_delete_root");
                }
                if (!deleteRecursively(target)) {
                    return fail("delete_failed");
                }
                JSONObject r = ok();
                r.put("path", target.getAbsolutePath());
                return r;
            }
            default:
                return fail("unknown_tool");
        }
    }

    private static File sdcardRoot() {
        File ext = Environment.getExternalStorageDirectory();
        return ext != null ? ext : new File("/sdcard");
    }

    /** 解析并校验路径在 /sdcard 内；相对路径按 /sdcard 下处理。越界返回 null。 */
    private static File resolveSdcard(String path) {
        try {
            File root = sdcardRoot().getCanonicalFile();
            File target;
            if (path == null || path.trim().isEmpty()) {
                target = root;
            } else {
                String p = path.trim();
                // /sdcard 是 /storage/emulated/0 的软链，统一映射后再校验。
                if (p.equals("/sdcard")) {
                    p = root.getPath();
                } else if (p.startsWith("/sdcard/")) {
                    p = root.getPath() + p.substring("/sdcard".length());
                }
                target = p.startsWith("/") ? new File(p) : new File(root, p);
                target = target.getCanonicalFile();
            }
            String rootPath = root.getPath();
            String targetPath = target.getPath();
            if (targetPath.equals(rootPath)
                    || targetPath.startsWith(rootPath + File.separator)) {
                return target;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean deleteRecursively(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return f.delete();
    }

    // ---------------------------------------------------------------- notify

    private static JSONObject notify(Context app, JSONObject args) throws Exception {
        String title = args.optString("title", "Palm");
        String text = args.optString("text", "");
        NotificationManager nm = (NotificationManager)
                app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return fail("no_notification_manager");
        }
        String channelId = "palm_notify";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(channelId) == null) {
                nm.createNotificationChannel(new NotificationChannel(
                        channelId, "Palm 通知",
                        NotificationManager.IMPORTANCE_DEFAULT));
            }
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(app, channelId)
                : new Notification.Builder(app);
        Notification notification = builder
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .build();
        nm.notify(NOTIFY_SEQ.incrementAndGet(), notification);
        JSONObject r = ok();
        r.put("posted", true);
        return r;
    }

    // ----------------------------------------------------------------- shell

    /**
     * shell{cmd, timeout}：timeout 兼容三种写法——timeout_ms 毫秒、
     * timeout_sec 秒、timeout（>1000 按毫秒，否则按秒）。默认 30s，上限 180s。
     * 优先 Shizuku（shell 权限），失败回退 Runtime.exec（应用权限）。
     */
    private static JSONObject shell(Context app, JSONObject args) throws Exception {
        String cmd = args.optString("cmd", "");
        if (cmd.trim().isEmpty()) {
            return fail("missing_cmd");
        }
        long timeoutMs;
        if (args.has("timeout_ms")) {
            timeoutMs = args.optLong("timeout_ms", 30_000);
        } else if (args.has("timeout_sec")) {
            timeoutMs = args.optLong("timeout_sec", 30) * 1000;
        } else if (args.has("timeout")) {
            long t = args.optLong("timeout", 30);
            timeoutMs = t > 1000 ? t : t * 1000;
        } else {
            timeoutMs = 30_000;
        }
        timeoutMs = clamp(timeoutMs, 1000, 180_000);

        JSONObject viaShizuku = shellViaShizuku(cmd, timeoutMs);
        if (viaShizuku != null) {
            return viaShizuku;
        }
        return shellViaRuntime(cmd, timeoutMs);
    }

    private static JSONObject shellCheck() throws Exception {
        JSONObject r = ok();
        boolean alive = shizukuAlive();
        r.put("shizuku", alive);
        r.put("permission", alive && shizukuPermissionGranted());
        Integer uid = alive ? shizukuUid() : null;
        if (uid != null) {
            r.put("uid", uid.intValue());
        }
        r.put("via", alive ? "shizuku" : "runtime");
        return r;
    }

    // ---- Shizuku 反射层 ----

    private static boolean shizukuAlive() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Method ping = shizuku.getMethod("pingBinder");
            return Boolean.TRUE.equals(ping.invoke(null));
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean shizukuPermissionGranted() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Method check = shizuku.getMethod("checkSelfPermission");
            Object v = check.invoke(null);
            return v instanceof Integer && (Integer) v == 0; // PERMISSION_GRANTED
        } catch (Throwable t) {
            return false;
        }
    }

    private static Integer shizukuUid() {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Object v = shizuku.getMethod("getUid").invoke(null);
            return v instanceof Integer ? (Integer) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 1.2.9 保活/故障恢复。两种坏法都修：
     *  (a) 无障碍被系统关（划掉后台/覆盖装/ColorOS 杀进程）：
     *      用 Shizuku 加回 enabled 列表，不动别人的服务。
     *  (b) 假开故障（2026-12-21 真机）：开关在系统设置里是开的、
     *      名单里也有 Palm，但服务进程已死，设置页报「此服务
     *      出现故障」、Palm 首页显示未开启。旧逻辑一看名单有
     *      就返回成功，永远不修。现在识别 instance==null 且
     *      名单有 Palm，先摘掉再加回，逼系统重新绑定。
     *  只在用户曾经开过时调用，绝不擅自首开。synchronized 防
     *  看门狗/打开 App/开机三处并发摘加打架。 */
    public static synchronized boolean ensureA11yViaShizuku(Context ctx) {
        try {
            if (PalmA11y.instance != null) return true;
            String pkg = ctx.getPackageName();
            String cur = android.provider.Settings.Secure.getString(
                    ctx.getContentResolver(),
                    android.provider.Settings.Secure
                            .ENABLED_ACCESSIBILITY_SERVICES);
            if (!A11yList.isSafe(cur)) return false;
            boolean listed = A11yList.isListed(cur, pkg);
            if (listed) {
                // Fault state: cycle off -> on to force rebind.
                String off = A11yList.without(cur, pkg);
                JSONObject r1 = shellViaShizuku(
                        "settings put secure "
                        + "enabled_accessibility_services '"
                        + off + "'", 8000);
                if (r1 == null || r1.optInt("exit_code", -1) != 0) {
                    return false;
                }
                try { Thread.sleep(700); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            String next = A11yList.with(cur, pkg);
            String cmd = "settings put secure "
                    + "enabled_accessibility_services '" + next + "'; "
                    + "settings put secure accessibility_enabled 1";
            JSONObject r = shellViaShizuku(cmd, 8000);
            if (r == null || r.optInt("exit_code", -1) != 0) {
                return false;
            }
            // Give the system a moment to bind; success is the
            // command landing even if binding takes a beat longer.
            for (int i = 0; i < 30 && PalmA11y.instance == null; i++) {
                try { Thread.sleep(100); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 名单里有 Palm 但服务没活着 = 假开故障（看门狗判据）。
     *  用户手动关掉时名单里没有，看门狗不会跟用户对着干。 */
    public static boolean a11yFaulted(Context ctx) {
        if (PalmA11y.instance != null) return false;
        try {
            String cur = android.provider.Settings.Secure.getString(
                    ctx.getContentResolver(),
                    android.provider.Settings.Secure
                            .ENABLED_ACCESSIBILITY_SERVICES);
            return A11yList.isListed(cur, ctx.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 经 Shizuku IShizukuService.newProcess 执行 sh -c cmd。
     * 任何一步失败（无 binder/无权限/反射异常）返回 null，由调用方回退。
     */
    private static JSONObject shellViaShizuku(String cmd, long timeoutMs) {
        Object remoteProcess = null;
        try {
            if (!shizukuAlive() || !shizukuPermissionGranted()) {
                return null;
            }
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Object binder = shizuku.getMethod("getBinder").invoke(null);
            if (binder == null) {
                return null;
            }
            Class<?> stub = Class.forName("moe.shizuku.server.IShizukuService$Stub");
            Object service = stub.getMethod("asInterface",
                    android.os.IBinder.class).invoke(null, binder);
            if (service == null) {
                return null;
            }
            Method newProcess = service.getClass().getMethod("newProcess",
                    String[].class, String[].class, String.class);
            remoteProcess = newProcess.invoke(service,
                    new String[]{"sh", "-c", cmd}, null, null);
            if (remoteProcess == null) {
                return null;
            }
            Class<?> rpClass = remoteProcess.getClass();
            InputStream stdout = pfdStream(rpClass, remoteProcess, "getInputStream");
            InputStream stderr = pfdStream(rpClass, remoteProcess, "getErrorStream");
            StreamCollector outCollector = new StreamCollector(stdout);
            StreamCollector errCollector = new StreamCollector(stderr);
            outCollector.start();
            errCollector.start();

            Method alive = rpClass.getMethod("alive");
            long deadline = System.currentTimeMillis() + timeoutMs;
            boolean timedOut = false;
            while (Boolean.TRUE.equals(alive.invoke(remoteProcess))) {
                if (System.currentTimeMillis() >= deadline) {
                    timedOut = true;
                    try {
                        rpClass.getMethod("destroy").invoke(remoteProcess);
                    } catch (Throwable ignored) {
                    }
                    break;
                }
                Thread.sleep(50);
            }
            int exitCode = -1;
            if (!timedOut) {
                try {
                    Object v = rpClass.getMethod("exitValue").invoke(remoteProcess);
                    if (v instanceof Integer) {
                        exitCode = (Integer) v;
                    }
                } catch (Throwable ignored) {
                }
            }
            outCollector.joinQuietly(2000);
            errCollector.joinQuietly(2000);

            JSONObject r = ok();
            r.put("via", "shizuku");
            r.put("exit_code", exitCode);
            r.put("stdout", truncate(outCollector.text()));
            r.put("stderr", truncate(errCollector.text()));
            r.put("timed_out", timedOut);
            return r;
        } catch (Throwable t) {
            return null;
        } finally {
            if (remoteProcess != null) {
                try {
                    remoteProcess.getClass().getMethod("destroy")
                            .invoke(remoteProcess);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** IRemoteProcess 的流是 ParcelFileDescriptor，包成 InputStream。 */
    private static InputStream pfdStream(Class<?> rpClass, Object rp, String method) {
        try {
            Object pfd = rpClass.getMethod(method).invoke(rp);
            if (pfd instanceof ParcelFileDescriptor) {
                return new ParcelFileDescriptor.AutoCloseInputStream(
                        (ParcelFileDescriptor) pfd);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static JSONObject shellViaRuntime(String cmd, long timeoutMs)
            throws Exception {
        Process process = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
        StreamCollector outCollector = new StreamCollector(process.getInputStream());
        StreamCollector errCollector = new StreamCollector(process.getErrorStream());
        outCollector.start();
        errCollector.start();
        boolean finished;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            finished = process.waitFor(timeoutMs,
                    java.util.concurrent.TimeUnit.MILLISECONDS);
        } else {
            long deadline = System.currentTimeMillis() + timeoutMs;
            finished = false;
            while (System.currentTimeMillis() < deadline) {
                try {
                    process.exitValue();
                    finished = true;
                    break;
                } catch (IllegalThreadStateException e) {
                    Thread.sleep(50);
                }
            }
        }
        int exitCode = -1;
        if (finished) {
            exitCode = process.exitValue();
        } else {
            process.destroy();
        }
        outCollector.joinQuietly(2000);
        errCollector.joinQuietly(2000);
        JSONObject r = ok();
        r.put("via", "runtime");
        r.put("exit_code", exitCode);
        r.put("stdout", truncate(outCollector.text()));
        r.put("stderr", truncate(errCollector.text()));
        r.put("timed_out", !finished);
        return r;
    }

    /** 后台读流，避免管道塞满导致子进程阻塞。 */
    private static final class StreamCollector extends Thread {
        private final InputStream in;
        private final ByteArrayOutputStream baos = new ByteArrayOutputStream();

        StreamCollector(InputStream in) {
            this.in = in;
            setDaemon(true);
        }

        @Override
        public void run() {
            if (in == null) {
                return;
            }
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    synchronized (baos) {
                        if (baos.size() < MAX_SHELL_OUTPUT_CHARS * 2) {
                            baos.write(buf, 0, n);
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }

        String text() {
            synchronized (baos) {
                return new String(baos.toByteArray(), StandardCharsets.UTF_8);
            }
        }

        void joinQuietly(long ms) {
            try {
                join(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ------------------------------------------------------------------ 工具

    private static JSONObject ok() {
        JSONObject r = new JSONObject();
        try {
            r.put("ok", true);
        } catch (Exception ignored) {
        }
        return r;
    }

    private static JSONObject fail(String error) {
        JSONObject r = new JSONObject();
        try {
            r.put("ok", false);
            r.put("error", error);
        } catch (Exception ignored) {
        }
        return r;
    }

    private static long clamp(long v, long min, long max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= MAX_SHELL_OUTPUT_CHARS
                ? s : s.substring(0, MAX_SHELL_OUTPUT_CHARS) + "\n…[truncated]";
    }
}
