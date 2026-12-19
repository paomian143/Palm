package app.palm143;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Palm 无障碍服务（clean-room 自写）。
 *
 * 单例 {@link #instance} 在 onServiceConnected 时设置，断开时清空。
 * 坐标约定：tapXY 是像素；swipe / pinch 的 fx/fy 是 0~1 屏幕比例。
 * 手势全部走 dispatchGesture 并同步等待完成回调（带超时），
 * 因此这些方法应在工作线程调用，不要在主线程调用。
 *
 * 截图用 AccessibilityService.takeScreenshot（API 30+），
 * 需要无障碍配置 xml 里 android:canTakeScreenshot="true"。
 */
public class PalmA11y extends AccessibilityService {

    public static volatile PalmA11y instance;

    private static final int MAX_TREE_NODES = 2000;
    private static final int MAX_TREE_DEPTH = 60;

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                setServiceInfo(info);
            }
        } catch (Throwable ignored) {
        }
        instance = this;
        try { Store.setA11yWasOn(this, true); } catch (Throwable ignored) {}
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不做事件驱动逻辑，全部按命令拉取。
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (instance == this) {
            instance = null;
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    // -------------------------------------------------------------- 屏幕尺寸

    public int screenWidth() {
        return screenSize()[0];
    }

    public int screenHeight() {
        return screenSize()[1];
    }

    private int[] screenSize() {
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Rect b = wm.getCurrentWindowMetrics().getBounds();
                if (b.width() > 0 && b.height() > 0) {
                    return new int[]{b.width(), b.height()};
                }
            }
        } catch (Throwable ignored) {
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    // ------------------------------------------------------------------ tree

    /**
     * 控件树。
     *
     * compact=false：返回根节点对象
     *   {text, desc, cls, clickable, bounds:[l,t,r,b], children:[...]}
     *   （有 viewId 时另带 id）。
     * compact=true：只留有 text/desc 或 clickable 的节点，扁平化为
     *   {lines:["[l,t,r,b] text desc (cls) clickable", ...], hash, count}
     *   hash 为 lines 内容的 SHA-256 前 16 位 hex，用于判断界面是否变化。
     * 无活动窗口时返回 {error:"no_window"}。
     */
    // Prefetch caches: last compact tree + common-button positions,
    // filled on every tree read so the next tap/wait is instant.
    private static volatile String lastTreeHash = "";
    private static volatile org.json.JSONArray lastTreeLines;
    private static final java.util.Map<String, int[]> hintCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long hintCacheAt;

    public static String lastTreeHash() { return lastTreeHash; }

    /** Common next-step buttons seen in the last tree read. */
    public static JSONObject nextHints() {
        JSONObject hints = new JSONObject();
        try {
            if (System.currentTimeMillis() - hintCacheAt < 5000) {
                for (java.util.Map.Entry<String, int[]> e
                        : hintCache.entrySet()) {
                    org.json.JSONArray b = new org.json.JSONArray();
                    for (int v : e.getValue()) b.put(v);
                    hints.put(e.getKey(), b);
                }
            }
        } catch (Throwable ignored) {}
        return hints;
    }

    /** Compact tree with incremental reply: if the caller's
     *  sinceHash matches, lines are omitted (unchanged=true) --
     *  a few dozen bytes instead of the full tree per poll. */
    public JSONObject treeSince(String sinceHash) {
        JSONObject full = tree(true);
        if (full.has("error")) return full;
        String hash = full.optString("hash");
        if (sinceHash != null && !sinceHash.isEmpty()
                && sinceHash.equals(hash)) {
            JSONObject out = new JSONObject();
            try {
                out.put("unchanged", true);
                out.put("hash", hash);
                out.put("count", full.optInt("count"));
            } catch (Throwable ignored) {}
            return out;
        }
        return full;
    }

    public JSONObject tree(boolean compact) {
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) {
                JSONObject err = new JSONObject();
                err.put("error", "no_window");
                return err;
            }
            if (compact) {
                JSONArray lines = new JSONArray();
                collectLines(root, lines, new int[]{0});
                JSONObject out = new JSONObject();
                out.put("lines", lines);
                out.put("count", lines.length());
                String hash = hashLines(lines);
                out.put("hash", hash);
                lastTreeHash = hash;
                lastTreeLines = lines;
                return out;
            }
            int[] budget = new int[]{MAX_TREE_NODES};
            return nodeToJson(root, 0, budget);
        } catch (Exception e) {
            JSONObject err = new JSONObject();
            try {
                err.put("error", "tree_failed:" + e.getMessage());
            } catch (Exception ignored) {
            }
            return err;
        } finally {
            recycleQuietly(root);
        }
    }

    private JSONObject nodeToJson(AccessibilityNodeInfo node, int depth, int[] budget)
            throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("text", str(node.getText()));
        obj.put("desc", str(node.getContentDescription()));
        obj.put("cls", shortClass(str(node.getClassName())));
        obj.put("clickable", node.isClickable());
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        JSONArray bounds = new JSONArray();
        bounds.put(r.left).put(r.top).put(r.right).put(r.bottom);
        obj.put("bounds", bounds);
        String viewId = node.getViewIdResourceName();
        if (viewId != null && !viewId.isEmpty()) {
            obj.put("id", viewId);
        }
        JSONArray children = new JSONArray();
        if (depth < MAX_TREE_DEPTH && budget[0] > 0) {
            int count = node.getChildCount();
            for (int i = 0; i < count && budget[0] > 0; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) {
                    continue;
                }
                budget[0]--;
                try {
                    children.put(nodeToJson(child, depth + 1, budget));
                } finally {
                    recycleQuietly(child);
                }
            }
        }
        obj.put("children", children);
        return obj;
    }

    private void collectLines(AccessibilityNodeInfo node, JSONArray lines, int[] seen) {
        if (node == null || seen[0] >= MAX_TREE_NODES) {
            return;
        }
        seen[0]++;
        String text = str(node.getText()).trim();
        String desc = str(node.getContentDescription()).trim();
        boolean clickable = node.isClickable();
        if (!text.isEmpty() || !desc.isEmpty() || clickable) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            StringBuilder sb = new StringBuilder();
            sb.append('[').append(r.left).append(',').append(r.top)
                    .append(',').append(r.right).append(',').append(r.bottom).append(']');
            if (!text.isEmpty()) {
                sb.append(' ').append(oneLine(text));
            }
            if (!desc.isEmpty() && !desc.equals(text)) {
                sb.append(" desc:").append(oneLine(desc));
            }
            sb.append(" (").append(shortClass(str(node.getClassName()))).append(')');
            if (clickable) {
                sb.append(" clickable");
            }
            lines.put(sb.toString());
            String label = !text.isEmpty() ? text : desc;
            if (label.length() <= 6 && (label.equals("返回")
                    || label.equals("确认") || label.equals("确定")
                    || label.equals("下一步") || label.equals("取消")
                    || label.equals("允许") || label.equals("完成")
                    || label.equals("继续"))) {
                hintCache.put(label, new int[]{r.left, r.top,
                        r.right, r.bottom});
                hintCacheAt = System.currentTimeMillis();
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) {
                continue;
            }
            try {
                collectLines(child, lines, seen);
            } finally {
                recycleQuietly(child);
            }
        }
    }

    private static String hashLines(JSONArray lines) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < lines.length(); i++) {
                md.update(lines.optString(i).getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                sb.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------- tap

    /** 按文本点击：先精确匹配 text/desc，再包含匹配；优先可点击节点。 */
    public boolean tapText(String target) {
        if (target == null || target.isEmpty()) {
            return false;
        }
        // Prefetched position for common buttons (fresh < 2.5s):
        // coordinate-direct, skips the full tree search.
        int[] hint = hintCache.get(target);
        if (hint != null
                && System.currentTimeMillis() - hintCacheAt < 2500) {
            if (tapXY((hint[0] + hint[2]) / 2f,
                    (hint[1] + hint[3]) / 2f)) {
                return true;
            }
        }
        AccessibilityNodeInfo found = findByText(target);
        if (found == null) {
            return false;
        }
        try {
            Rect r = new Rect();
            found.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0) {
                if (tapXY(r.centerX(), r.centerY())) {
                    return true;
                }
            }
            // 手势失败兜底：找可点击祖先执行 ACTION_CLICK。
            AccessibilityNodeInfo cur = found;
            for (int i = 0; i < 6 && cur != null; i++) {
                if (cur.isClickable()
                        && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                AccessibilityNodeInfo parent = cur.getParent();
                if (cur != found) {
                    recycleQuietly(cur);
                }
                cur = parent;
            }
            if (cur != null && cur != found) {
                recycleQuietly(cur);
            }
            return false;
        } finally {
            recycleQuietly(found);
        }
    }

    /** 像素坐标点击（短手势）。 */
    public boolean tapXY(float x, float y) {
        return tapXY(x, y, 60);
    }

    public boolean tapXY(float x, float y, long durationMs) {
        Path path = new Path();
        path.moveTo(x, y);
        // 给一个 1px 的微小位移，部分机型对零长度路径不触发点击。
        path.lineTo(x + 1f, y + 1f);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(
                        path, 0, Math.max(10, durationMs)))
                .build();
        return dispatchAndWait(gesture, durationMs + 2000);
    }

    // ----------------------------------------------------------------- swipe

    /** 比例坐标滑动（fx/fy 为 0~1）。 */
    public boolean swipe(float fx1, float fy1, float fx2, float fy2, long ms) {
        int[] size = screenSize();
        return swipePx(fx1 * size[0], fy1 * size[1],
                fx2 * size[0], fy2 * size[1], ms);
    }

    public boolean swipePx(float x1, float y1, float x2, float y2, long ms) {
        long duration = Math.max(30, ms);
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
        return dispatchAndWait(gesture, duration + 2000);
    }

    // ----------------------------------------------------------------- pinch

    /**
     * 双指捏合/张开。scale>1 张开（放大），scale<1 捏合（缩小）；
     * fx/fy 为中心点比例坐标。两指沿对角线对称移动。
     */
    public boolean pinch(float scale, float fx, float fy) {
        if (scale <= 0) {
            return false;
        }
        int[] size = screenSize();
        float cx = clamp01(fx) * size[0];
        float cy = clamp01(fy) * size[1];
        float maxR = Math.min(size[0], size[1]) * 0.32f;
        float clampedScale = Math.max(0.3f, Math.min(3f, scale));
        float startR;
        float endR;
        if (clampedScale >= 1f) {
            endR = maxR;
            startR = Math.max(24f, endR / clampedScale);
        } else {
            startR = maxR;
            endR = Math.max(24f, startR * clampedScale);
        }
        // 对角方向单位向量
        float dx = 0.7071f;
        float dy = 0.7071f;
        Path p1 = new Path();
        p1.moveTo(cx - dx * startR, cy - dy * startR);
        p1.lineTo(cx - dx * endR, cy - dy * endR);
        Path p2 = new Path();
        p2.moveTo(cx + dx * startR, cy + dy * startR);
        p2.lineTo(cx + dx * endR, cy + dy * endR);
        long duration = 350;
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0, duration))
                .addStroke(new GestureDescription.StrokeDescription(p2, 0, duration))
                .build();
        return dispatchAndWait(gesture, duration + 2000);
    }

    /** 双指同向滑动，dir: up/down/left/right（手指移动方向）。 */
    public boolean twoFingerSwipe(String dir) {
        int[] size = screenSize();
        float w = size[0];
        float h = size[1];
        float gap = Math.min(w, h) * 0.12f; // 两指间距的一半
        float x1, y1, x2, y2, ox, oy;
        String d = dir == null ? "up" : dir.toLowerCase();
        switch (d) {
            case "down":
                x1 = w * 0.5f; y1 = h * 0.30f; x2 = w * 0.5f; y2 = h * 0.70f;
                ox = gap; oy = 0;
                break;
            case "left":
                x1 = w * 0.75f; y1 = h * 0.5f; x2 = w * 0.25f; y2 = h * 0.5f;
                ox = 0; oy = gap;
                break;
            case "right":
                x1 = w * 0.25f; y1 = h * 0.5f; x2 = w * 0.75f; y2 = h * 0.5f;
                ox = 0; oy = gap;
                break;
            case "up":
            default:
                x1 = w * 0.5f; y1 = h * 0.70f; x2 = w * 0.5f; y2 = h * 0.30f;
                ox = gap; oy = 0;
                break;
        }
        Path p1 = new Path();
        p1.moveTo(x1 - ox, y1 - oy);
        p1.lineTo(x2 - ox, y2 - oy);
        Path p2 = new Path();
        p2.moveTo(x1 + ox, y1 + oy);
        p2.lineTo(x2 + ox, y2 + oy);
        long duration = 300;
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0, duration))
                .addStroke(new GestureDescription.StrokeDescription(p2, 0, duration))
                .build();
        return dispatchAndWait(gesture, duration + 2000);
    }

    // ------------------------------------------------------------------ type

    /**
     * 输入文本：优先对当前聚焦的可编辑节点 ACTION_SET_TEXT
     * （已有内容时追加，不覆盖；hint 文本不算已有内容）；
     * 失败则走剪贴板 + ACTION_PASTE。没有聚焦节点时先找第一个
     * 可编辑节点聚焦/点击再试。
     */
    public boolean type(String text) {
        if (text == null) {
            return false;
        }
        AccessibilityNodeInfo node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (node == null || !node.isEditable()) {
            recycleQuietly(node);
            node = findFirstEditable();
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    tapXY(r.centerX(), r.centerY());
                    sleepQuietly(120);
                }
                AccessibilityNodeInfo focused =
                        findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (focused != null && focused.isEditable()) {
                    recycleQuietly(node);
                    node = focused;
                } else {
                    recycleQuietly(focused);
                }
            }
        }
        if (node == null) {
            return false;
        }
        try {
            String existing = str(node.getText());
            String hint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? str(node.getHintText()) : "";
            if (existing.equals(hint)) {
                existing = "";
            }
            Bundle args = new Bundle();
            args.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    existing + text);
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return true;
            }
            // 兜底：剪贴板粘贴（在光标处插入）。
            ClipboardManager cm =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("palm", text));
                sleepQuietly(30);
                return node.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
            return false;
        } finally {
            recycleQuietly(node);
        }
    }

    // ------------------------------------------------------------- 全局动作等

    public boolean back() {
        return performGlobalAction(GLOBAL_ACTION_BACK);
    }

    public boolean home() {
        return performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /** 按包名启动应用（启动器 Intent，NEW_TASK）。 */
    public boolean launch(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent == null) {
                intent = new Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setPackage(pkg);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 等待目标文本（text 或 desc 包含）出现，超时返回 false。 */
    public boolean waitText(String target, long timeoutMs) {
        if (target == null || target.isEmpty()) {
            return false;
        }
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
        while (true) {
            AccessibilityNodeInfo found = findByText(target);
            if (found != null) {
                recycleQuietly(found);
                return true;
            }
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            sleepQuietly(60);
        }
    }

    // ------------------------------------------------------------- screenshot

    /**
     * 同步截图（API 30+ takeScreenshot）。失败或系统版本过低返回 null。
     * 返回的是软件 Bitmap（ARGB_8888 副本），调用方负责 recycle。
     */
    public Bitmap screenshot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Bitmap> result = new AtomicReference<>(null);
        ExecutorService executor = shotExecutor();
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, executor,
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(
                                AccessibilityService.ScreenshotResult screenshotResult) {
                            HardwareBuffer buffer = null;
                            try {
                                buffer = screenshotResult.getHardwareBuffer();
                                Bitmap hw = Bitmap.wrapHardwareBuffer(
                                        buffer, screenshotResult.getColorSpace());
                                if (hw != null) {
                                    result.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                                    hw.recycle();
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                if (buffer != null) {
                                    buffer.close();
                                }
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            latch.countDown();
                        }
                    });
            latch.await(5, TimeUnit.SECONDS);
        } catch (Throwable t) {
            return null;
        }
        return result.get();
    }

    private static volatile ExecutorService shotExec;

    private static ExecutorService shotExecutor() {
        ExecutorService e = shotExec;
        if (e == null || e.isShutdown()) {
            e = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "palm-shot");
                t.setDaemon(true);
                return t;
            });
            shotExec = e;
        }
        return e;
    }

    // ------------------------------------------------------------------ 内部

    private boolean dispatchAndWait(GestureDescription gesture, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Boolean> ok = new AtomicReference<>(false);
        boolean dispatched = dispatchGesture(gesture,
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription g) {
                        ok.set(true);
                        latch.countDown();
                    }

                    @Override
                    public void onCancelled(GestureDescription g) {
                        ok.set(false);
                        latch.countDown();
                    }
                },
                new Handler(Looper.getMainLooper()));
        if (!dispatched) {
            return false;
        }
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return ok.get();
    }

    /**
     * BFS 找文本节点：精确匹配优先于包含匹配，同级优先 clickable。
     * 返回的节点由调用方 recycle；遍历中其余节点内部回收。
     */
    private AccessibilityNodeInfo findByText(String target) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return null;
        }
        AccessibilityNodeInfo exact = null;
        AccessibilityNodeInfo contains = null;
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int seen = 0;
        while (!queue.isEmpty() && seen < MAX_TREE_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            seen++;
            String text = str(node.getText()).trim();
            String desc = str(node.getContentDescription()).trim();
            boolean isExact = text.equals(target) || desc.equals(target);
            boolean isContains = !isExact
                    && (text.contains(target) || desc.contains(target));
            boolean captured = false;
            if (isExact && (exact == null || (node.isClickable() && !exact.isClickable()))) {
                if (exact != null) {
                    recycleQuietly(exact);
                }
                exact = node;
                captured = true; // 所有权转移，不回收
            } else if (isContains && contains == null) {
                contains = node;
                captured = true;
            }
            // 无论是否捕获都展开子节点（可点击的精确匹配可能在子层）。
            {
                int count0 = node.getChildCount();
                for (int i = 0; i < count0; i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) {
                        queue.add(child);
                    }
                }
            }
            if (!captured) {
                recycleQuietly(node);
            }
            if (exact != null && exact.isClickable()) {
                break;
            }
        }
        while (!queue.isEmpty()) {
            recycleQuietly(queue.poll());
        }
        if (exact != null) {
            recycleQuietly(contains);
            return exact;
        }
        return contains;
    }

    private AccessibilityNodeInfo findFirstEditable() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return null;
        }
        Deque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int seen = 0;
        while (!queue.isEmpty() && seen < MAX_TREE_NODES) {
            AccessibilityNodeInfo node = queue.poll();
            seen++;
            if (node.isEditable()) {
                while (!queue.isEmpty()) {
                    recycleQuietly(queue.poll());
                }
                return node;
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
            recycleQuietly(node);
        }
        while (!queue.isEmpty()) {
            recycleQuietly(queue.poll());
        }
        return null;
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }

    private static String shortClass(String cls) {
        if (cls == null) {
            return "";
        }
        int dot = cls.lastIndexOf('.');
        return dot >= 0 ? cls.substring(dot + 1) : cls;
    }

    private static String oneLine(String s) {
        return s.replace('\n', ' ').replace('\r', ' ');
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @SuppressWarnings("deprecation")
    private static void recycleQuietly(AccessibilityNodeInfo node) {
        if (node != null) {
            try {
                node.recycle();
            } catch (Throwable ignored) {
            }
        }
    }
}
