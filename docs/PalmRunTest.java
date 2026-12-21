package app.palm143;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.SeekBar;
import android.graphics.Bitmap;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.android.controller.ActivityController;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = "src/main/AndroidManifest.xml")
public class PalmRunTest {
    ActivityController<MainActivity> ctl;
    MainActivity act;
    List<ScrollView> scrolls = new ArrayList<>();
    List<View> swatches = new ArrayList<>();
    List<View> clickables = new ArrayList<>();
    String[] pageNames = {"home", "tools", "mine"};

    void collect(View v) {
        if (v instanceof ScrollView) scrolls.add((ScrollView) v);
        if ("自定义颜色".equals(String.valueOf(v.getContentDescription()))) swatches.add(v);
        if (v.isClickable()) clickables.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i));
        }
    }
    void refresh() {
        scrolls.clear(); swatches.clear(); clickables.clear();
        collect(act.getWindow().getDecorView());
    }
    void idle(long ms) {
        ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
    }
    void touch(ScrollView sv, int action, float y, long t) {
        MotionEvent e = MotionEvent.obtain(t, t, action, 200f, y, 0);
        sv.dispatchTouchEvent(e);
        e.recycle();
    }
    float transY(ScrollView sv) {
        return sv.getChildCount() > 0 ? sv.getChildAt(0).getTranslationY() : 0f;
    }
    int range(ScrollView sv) {
        return Math.max(0, sv.getChildAt(0).getHeight() - sv.getHeight());
    }
    /** Drive fling/computeScroll like real drawing does (old test
     *  never did, which is how the fling-into-edge bug shipped).
     *  Returns frames until displacement reaches ~0. */
    int drive(ScrollView sv, int maxFrames) {
        int settledAt = -1;
        for (int i = 0; i < maxFrames; i++) {
            idle(16);
            try { sv.computeScroll(); } catch (Throwable ignored) {}
            if (settledAt < 0 && Math.abs(transY(sv)) < 0.6f) settledAt = i;
        }
        idle(1000);
        try { sv.computeScroll(); } catch (Throwable ignored) {}
        return settledAt;
    }
    void selectPage(int idx) throws Exception {
        Method m = MainActivity.class.getDeclaredMethod(
                "selectPage", int.class, boolean.class);
        m.setAccessible(true);
        m.invoke(act, idx, false);
        idle(700);
        View decor = act.getWindow().getDecorView();
        decor.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 1080, 2400);
        idle(300);
        refresh();
    }

    void testPage(int idx) throws Exception {
        selectPage(idx);
        assertTrue("expected 3 pages, got " + scrolls.size(), scrolls.size() >= 3);
        // Page order in hierarchy changes (bringToFront); the
        // visible one is the selected page.
        ScrollView sv = null;
        for (ScrollView cand : scrolls)
            if (cand.getVisibility() == View.VISIBLE) sv = cand;
        assertNotNull("no visible page after select " + idx, sv);
        String name = pageNames[idx];
        System.out.println(name + " height=" + sv.getHeight()
                + " childH=" + sv.getChildAt(0).getHeight()
                + " range=" + range(sv) + " visible=" + sv.getVisibility());
        assertEquals(name + " not visible", View.VISIBLE, sv.getVisibility());
        assertTrue(name + " has no height", sv.getHeight() > 0);

        // 1. Pull down at top, release WITH velocity (fling path)
        sv.scrollTo(0, 0);
        long t = android.os.SystemClock.uptimeMillis();
        touch(sv, MotionEvent.ACTION_DOWN, 300, t);
        for (int i = 1; i <= 10; i++)
            touch(sv, MotionEvent.ACTION_MOVE, 300 + i * 40, t + i * 16);
        float stretched = transY(sv);
        System.out.println(name + " top stretched=" + stretched);
        assertTrue(name + " top pull did not displace", stretched > 5f);
        touch(sv, MotionEvent.ACTION_UP, 700, t + 176);
        int frames = drive(sv, 240);
        System.out.println(name + " top release settledFrame=" + frames
                + " transY=" + transY(sv) + " scrollY=" + sv.getScrollY());
        assertEquals(name + " stuck after top pull+fling release",
                0f, transY(sv), 0.6f);

        // 2. Lost UP at top: stretch, never release -> self-heal
        sv.scrollTo(0, 0);
        t = android.os.SystemClock.uptimeMillis();
        touch(sv, MotionEvent.ACTION_DOWN, 300, t);
        for (int i = 1; i <= 10; i++)
            touch(sv, MotionEvent.ACTION_MOVE, 300 + i * 40, t + i * 16);
        System.out.println(name + " lost-up stretched=" + transY(sv));
        idle(6000);
        drive(sv, 60);
        System.out.println(name + " lost-up after heal=" + transY(sv));
        assertEquals(name + " stuck with lost UP", 0f, transY(sv), 0.6f);
        // release the phantom finger so later gestures are clean
        touch(sv, MotionEvent.ACTION_CANCEL, 700,
                android.os.SystemClock.uptimeMillis());
        idle(500);

        // 3. Pull up at bottom, release with velocity
        int max = range(sv);
        sv.scrollTo(0, max);
        t = android.os.SystemClock.uptimeMillis();
        touch(sv, MotionEvent.ACTION_DOWN, 900, t);
        for (int i = 1; i <= 10; i++)
            touch(sv, MotionEvent.ACTION_MOVE, 900 - i * 40, t + i * 16);
        float bottomStretched = transY(sv);
        System.out.println(name + " bottom stretched=" + bottomStretched
                + " max=" + max);
        assertTrue(name + " bottom pull did not displace",
                bottomStretched < -5f);
        touch(sv, MotionEvent.ACTION_UP, 500, t + 176);
        frames = drive(sv, 240);
        System.out.println(name + " bottom release settledFrame=" + frames
                + " transY=" + transY(sv) + " scrollY=" + sv.getScrollY());
        assertEquals(name + " stuck after bottom pull+fling release",
                0f, transY(sv), 0.6f);

        // 4. Hard fling into top edge from mid-scroll (the reported
        //    home/mine wall-stick; tools range may be ~0)
        if (max > 100) {
            sv.scrollTo(0, Math.min(max, 600));
            sv.fling(-12000);
            float peak = 0f;
            int settle = -1;
            for (int i = 0; i < 300; i++) {
                idle(16);
                try { sv.computeScroll(); } catch (Throwable ignored) {}
                peak = Math.max(peak, Math.abs(transY(sv)));
                if (settle < 0 && i > 5 && Math.abs(transY(sv)) < 0.6f
                        && sv.getScrollY() == 0) settle = i;
            }
            idle(1000);
            System.out.println(name + " fling-to-top peak=" + peak
                    + " settleFrame=" + settle + " transY=" + transY(sv)
                    + " scrollY=" + sv.getScrollY());
            assertEquals(name + " stuck after fling into top",
                    0f, transY(sv), 0.6f);
            assertEquals(name + " scrollY not back at top",
                    0, sv.getScrollY());

            // 5. Hard fling into bottom edge
            sv.scrollTo(0, Math.max(0, max - 600));
            sv.fling(12000);
            peak = 0f; settle = -1;
            for (int i = 0; i < 300; i++) {
                idle(16);
                try { sv.computeScroll(); } catch (Throwable ignored) {}
                peak = Math.max(peak, Math.abs(transY(sv)));
                if (settle < 0 && i > 5 && Math.abs(transY(sv)) < 0.6f)
                    settle = i;
            }
            idle(1000);
            System.out.println(name + " fling-to-bottom peak=" + peak
                    + " settleFrame=" + settle + " transY=" + transY(sv)
                    + " scrollY=" + sv.getScrollY() + " max=" + max);
            assertEquals(name + " stuck after fling into bottom",
                    0f, transY(sv), 0.6f);
        } else {
            System.out.println(name + " range small (" + max
                    + "), fling-into-edge N/A");
        }

        // 6. Edge fling outward while displaced must not re-pin
        sv.scrollTo(0, 0);
        t = android.os.SystemClock.uptimeMillis();
        touch(sv, MotionEvent.ACTION_DOWN, 300, t);
        for (int i = 1; i <= 8; i++)
            touch(sv, MotionEvent.ACTION_MOVE, 300 + i * 40, t + i * 50);
        touch(sv, MotionEvent.ACTION_UP, 620, t + 600);
        sv.fling(-9000);
        drive(sv, 180);
        System.out.println(name + " edge-outward-fling transY=" + transY(sv));
        assertEquals(name + " stuck after edge outward fling",
                0f, transY(sv), 0.6f);
    }

    @Test public void runEverything() throws Exception {
        ctl = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().visible();
        act = ctl.get();
        idle(2000);
        refresh();
        System.out.println("scrolls=" + scrolls.size()
                + " swatches=" + swatches.size()
                + " clickables=" + clickables.size());
        assertEquals("expected 3 scroll pages", 3, scrolls.size());

        for (int i = 0; i < 3; i++) testPage(i);


        // Tutorial / text-colour / cache / GitHub entries exist + click
        selectPage(0);
        String[] homeTexts = {"没有中继？自己建一个（免费，图文教程）",
                "一键复制中继代码", "复制手机钥匙", "复制管理员钥匙",
                "打开 Cloudflare 控制台", "复制提速提示词"};
        for (String tx : homeTexts) {
            View v = findText(tx);
            System.out.println("home entry " + tx + " found=" + (v != null));
            assertNotNull("missing entry " + tx, v);
            if (v.isClickable()) { v.performClick(); idle(400); }
        }
        // Prompt button really copies the embedded prompt
        View promptBtn = findText("复制提速提示词");
        assertNotNull(promptBtn);
        View promptChip = promptBtn.getParent() instanceof View
                ? (View) promptBtn.getParent() : promptBtn;
        promptChip.performClick(); idle(300);
        android.content.ClipboardManager cm = (android.content
                .ClipboardManager) act.getSystemService(
                android.content.Context.CLIPBOARD_SERVICE);
        String clip = String.valueOf(cm.getPrimaryClip()
                .getItemAt(0).coerceToText(act));
        System.out.println("prompt clip len=" + clip.length());
        assertEquals(Speed.PROMPT, clip);
        // Built-in AI card: presets switch, no-key start is safe
        selectPage(1);
        String[] aiTexts = {"DeepSeek", "豆包（火山方舟）", "通义千问",
                "自定义（OpenAI 兼容）", "保存 Key", "清除 Key",
                "开始执行", "停止"};
        for (String tx : aiTexts) {
            View v = findTextContains(tx);
            System.out.println("ai entry " + tx + " found=" + (v != null));
            assertNotNull("missing ai entry " + tx, v);
        }
        AiAgent.clearKey(act);
        View qwen = findTextContains("通义千问");
        View qwenChip = qwen.getParent() instanceof View
                ? (View) qwen.getParent() : qwen;
        qwenChip.performClick(); idle(400);
        System.out.println("preset after Qwen click="
                + Store.getAiPreset(act) + " base="
                + Store.getAiBaseUrl(act));
        assertEquals("qwen", Store.getAiPreset(act));
        assertTrue(Store.getAiBaseUrl(act).contains("dashscope"));
        View ds = findText("DeepSeek");
        if (ds == null) ds = findText("✓ DeepSeek");
        View dsChip = ds.getParent() instanceof View
                ? (View) ds.getParent() : ds;
        dsChip.performClick(); idle(400);
        assertEquals("deepseek", Store.getAiPreset(act));
        assertTrue(Store.getAiBaseUrl(act).contains("deepseek"));
        // No key: start must not crash / not call network, just log
        View start = findText("开始执行");
        assertNotNull(start);
        View startBtn = start.getParent() instanceof View
                ? (View) start.getParent() : start;
        startBtn.performClick(); idle(600);
        View logView = findDesc(act.getWindow().getDecorView(), "AI日志");
        assertNotNull(logView);
        String logText = String.valueOf(
                ((TextView) logView).getText());
        System.out.println("ai log no-key=" + logText);
        assertTrue(logText.contains("还没填 API Key"));
        assertFalse(AiAgent.isRunning());
        selectPage(2);
        String[] mineTexts = {"自适应", "深色字", "浅色字", "清理缓存",
                "GitHub 仓库", "高刷新率（120/144Hz）"};
        // text-colour buttons may carry a check prefix; match contains
        for (String tx : mineTexts) {
            View v = findTextContains(tx);
            System.out.println("mine entry " + tx + " found=" + (v != null));
            assertNotNull("missing entry " + tx, v);
        }
        View cacheBtn = findTextContains("清理缓存");
        if (cacheBtn != null && cacheBtn.isClickable()) {
            cacheBtn.performClick(); idle(400);
        }
        View darkText = findTextContains("深色字");
        if (darkText != null && darkText.isClickable()) {
            darkText.performClick(); idle(1500);
        }
        View autoText = findTextContains("自适应");
        if (autoText != null && autoText.isClickable()) {
            autoText.performClick(); idle(1500);
        }

        // Crop page: open with a generated bitmap, drag, zoom, confirm
        try {
            Bitmap bmp = Bitmap.createBitmap(900, 1400,
                    Bitmap.Config.ARGB_8888);
            bmp.eraseColor(0xFF336699);
            Method m = MainActivity.class.getDeclaredMethod(
                    "showCropDialog", Bitmap.class);
            m.setAccessible(true);
            m.invoke(act, bmp);
            idle(800);
            View decor = act.getWindow().getDecorView();
            // dialog is in its own window; search via shadow dialog
            android.app.Dialog dlg = org.robolectric.shadows
                    .ShadowDialog.getLatestDialog();
            System.out.println("crop dialog=" + (dlg != null));
            assertNotNull("crop dialog not shown", dlg);
            View root2 = dlg.getWindow().getDecorView();
            View cropView = findDesc(root2, "背景裁剪");
            View zoomBar = findDesc(root2, "背景缩放");
            System.out.println("cropView=" + (cropView != null)
                    + " zoomBar=" + (zoomBar != null));
            assertNotNull(cropView);
            assertNotNull(zoomBar);
            root2.measure(
                    View.MeasureSpec.makeMeasureSpec(1080,
                            View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2000,
                            View.MeasureSpec.EXACTLY));
            root2.layout(0, 0, 1080, 2000);
            long tt = android.os.SystemClock.uptimeMillis();
            MotionEvent e1 = MotionEvent.obtain(tt, tt,
                    MotionEvent.ACTION_DOWN, 400f, 600f, 0);
            cropView.dispatchTouchEvent(e1); e1.recycle();
            MotionEvent e2 = MotionEvent.obtain(tt, tt + 50,
                    MotionEvent.ACTION_MOVE, 300f, 500f, 0);
            cropView.dispatchTouchEvent(e2); e2.recycle();
            MotionEvent e3 = MotionEvent.obtain(tt, tt + 100,
                    MotionEvent.ACTION_UP, 300f, 500f, 0);
            cropView.dispatchTouchEvent(e3); e3.recycle();
            if (zoomBar instanceof SeekBar) {
                ((SeekBar) zoomBar).setProgress(50);
                idle(300);
            }
            View confirm = findTextIn(root2, "就用这块");
            System.out.println("crop confirm=" + (confirm != null));
            assertNotNull(confirm);
            confirm.performClick();
            idle(1500);
            java.io.File bg = new java.io.File(
                    act.getFilesDir(), "bg-custom.jpg");
            System.out.println("bg-custom exists=" + bg.exists()
                    + " len=" + bg.length());
            assertTrue("cropped background not saved", bg.exists()
                    && bg.length() > 0);
        } catch (AssertionError ae) {
            throw ae;
        } catch (Exception e) {
            fail("crop page failed: " + e);
        }
        selectPage(2);

        // Stress: rapid page switching + background/foreground
        for (int i = 0; i < 12; i++) {
            selectPage(i % 3);
        }
        ctl.pause(); idle(300);
        ctl.resume(); idle(600);
        ctl.pause(); idle(200);
        ctl.resume(); idle(600);
        selectPage(2);
        System.out.println("stress page-switch + bg/fg ok, "
                + "highRefresh=" + Store.isHighRefresh(act));
        assertTrue("high refresh defaults on",
                Store.isHighRefresh(act));

        // Rapid-click every clickable + swatches, 6 rounds
        selectPage(2);
        for (int round = 0; round < 6; round++) {
            refresh();
            System.out.println("round " + round + " clickables="
                    + clickables.size());
            for (View v : new ArrayList<>(clickables)) {
                try { v.performClick(); } catch (Throwable e) {
                    fail("click crash: " + e);
                }
            }
            idle(1500);
        }
        refresh();
        System.out.println("after rapid clicks swatches=" + swatches.size());
        if (!swatches.isEmpty()) {
            View p = swatches.get(0);
            while (p != null && !(p instanceof ScrollView))
                p = (View) p.getParent();
            ScrollView mine = (ScrollView) p;
            int h0 = swatches.get(0).getHeight();
            if (mine != null) mine.scrollTo(0, 600);
            idle(300);
            int sy0 = mine != null ? mine.getScrollY() : 0;
            for (int i = 0; i < Math.min(8, swatches.size()); i++) {
                refresh();
                if (i < swatches.size()) swatches.get(i).performClick();
                idle(120);
            }
            idle(3000);
            refresh();
            System.out.println("swatch h " + h0 + "->"
                    + (swatches.isEmpty() ? -1 : swatches.get(0).getHeight())
                    + " scrollY " + sy0);
            if (!swatches.isEmpty())
                assertEquals("swatch height changed", h0,
                        swatches.get(0).getHeight());
            if (mine != null && sy0 > 0 && !swatches.isEmpty()) {
                View p2 = swatches.get(0);
                while (p2 != null && !(p2 instanceof ScrollView))
                    p2 = (View) p2.getParent();
                ScrollView mine2 = (ScrollView) p2;
                System.out.println("scroll preserved sy0=" + sy0
                        + " now=" + (mine2 != null ? mine2.getScrollY() : -1));
                assertNotNull(mine2);
                assertEquals("scroll position not preserved",
                        sy0, mine2.getScrollY(), 2);
            }
        }
        // final: no page left displaced
        refresh();
        for (ScrollView s : scrolls) {
            drive(s, 120);
            assertEquals("page left displaced", 0f, transY(s), 0.6f);
        }
        // UI screenshot for garble check
        try {
            selectPage(0);
            View decor = act.getWindow().getDecorView();
            decor.measure(
                    View.MeasureSpec.makeMeasureSpec(1080,
                            View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2400,
                            View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, 1080, 2400);
            idle(500);
            Bitmap shot = Bitmap.createBitmap(1080, 2400,
                    Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas =
                    new android.graphics.Canvas(shot);
            decor.draw(canvas);
            String home = System.getenv("HOME");
            if (home == null || home.isEmpty()) {
                home = System.getProperty("user.home");
            }
            java.io.File out = new java.io.File(home,
                    "workspace/your_files/Palm-1.2.9-ui.png");
            try (java.io.FileOutputStream fos =
                    new java.io.FileOutputStream(out)) {
                shot.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            System.out.println("ui shot saved " + out.length());
        } catch (Throwable t) {
            System.out.println("ui shot failed: " + t);
        }
        System.out.println("ALL OK");
    }

    /** Fake a11y: stable/changing hash tree, instant tap, big shot. */
    static class FakeA11y extends PalmA11y {
        String hash = "hashA";
        boolean changeEachRead = false;
        int reads = 0;
        long lastTapMs = -1;
        int tapCount = 0;
        @Override public org.json.JSONObject tree(boolean compact) {
            reads++;
            org.json.JSONObject o = new org.json.JSONObject();
            try {
                org.json.JSONArray lines = new org.json.JSONArray();
                lines.put("[0,0,100,50] 确定 (Button) clickable");
                o.put("lines", lines);
                o.put("count", 1);
                o.put("hash", changeEachRead ? "hash" + reads : hash);
            } catch (Exception ignored) {}
            return o;
        }
        @Override public boolean tapXY(float x, float y, long ms) {
            lastTapMs = ms;
            tapCount++;
            return true;
        }
        @Override public int screenWidth() { return 1080; }
        @Override public int screenHeight() { return 2400; }
        @Override public Bitmap screenshot() {
            return Bitmap.createBitmap(1080, 2400,
                    Bitmap.Config.ARGB_8888);
        }
    }

    static void setLastHash(String h) throws Exception {
        java.lang.reflect.Field f = PalmA11y.class
                .getDeclaredField("lastTreeHash");
        f.setAccessible(true);
        f.set(null, h);
    }

    /** 1.2.6 默认极速：不传参也走快路径（截图 fast / tree 增量 /
     *  prefetch 开 / batch approve_once / 连接串速度字段）。 */
    @Test public void defaultTurbo() throws Exception {
        ctl = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().visible();
        act = ctl.get();
        idle(1000);
        assertEquals("1.2.9", Engine.VERSION);
        Store.setKill(act, false);
        Store.setTrustUntil(act,
                System.currentTimeMillis() + Guard.TRUST_MS);
        assertEquals(24L * 60 * 60 * 1000, Guard.TRUST_MS);

        // Speed defaults, empty args
        org.json.JSONObject empty = new org.json.JSONObject();
        assertTrue(Speed.treeCompact(empty));
        assertTrue(Speed.fast(empty));
        assertEquals(540, Speed.seeMaxWidth(empty));
        assertEquals(55, Speed.seeQuality(empty));
        assertTrue(Speed.prefetch(empty));
        assertTrue(Speed.approveOnce(empty));
        assertEquals("lastHash", Speed.treeSince(empty, "lastHash"));
        // explicit opt-outs still work
        org.json.JSONObject slow = new org.json.JSONObject(
                "{\"compact\":false,\"fast\":false,"
                + "\"prefetch\":false,\"approve_once\":false}");
        assertFalse(Speed.treeCompact(slow));
        assertFalse(Speed.fast(slow));
        assertEquals(720, Speed.seeMaxWidth(slow));
        assertEquals(70, Speed.seeQuality(slow));
        assertFalse(Speed.prefetch(slow));
        assertFalse(Speed.approveOnce(slow));
        assertEquals("", Speed.treeSince(
                new org.json.JSONObject("{\"full\":true}"), "lastHash"));

        // Pair speed field + old-format compat
        String enc = Pair.encode("https://x.workers.dev", "tok", "123456");
        System.out.println("pair=" + enc);
        assertTrue(enc.startsWith("PALM1|https://x.workers.dev|tok|123456|"));
        assertTrue(enc.contains("speed=turbo"));
        String[] dec = Pair.decode(enc);
        assertEquals("https://x.workers.dev", dec[0]);
        assertEquals(Speed.FIELD, dec[3]);
        String[] old = Pair.decode("PALM1|https://x.workers.dev|tok|123456");
        assertEquals("", dec.length > 3 ? old[3] : "missing");
        String enc2 = Pair.encode("https://x.workers.dev", "tok",
                "123456", "admintok");
        String[] dec2 = Pair.decode(enc2);
        assertEquals("tok", dec2[1]);
        assertEquals("admintok", dec2[4]);

        // Prompt embedded, concise, covers the rules
        assertTrue(Speed.PROMPT.contains("默认极速"));
        assertTrue(Speed.PROMPT.contains("a11y.tree"));
        assertTrue(Speed.PROMPT.contains("batch"));
        assertTrue(Speed.PROMPT.length() < 1500);
        assertTrue(Guard.isReadOnly("speed"));
        assertTrue(Guard.isReadOnly("speed.prompt"));

        FakeA11y fake = new FakeA11y();
        PalmA11y.instance = fake;
        try {
            // tree no-arg: screen unchanged since last served -> incremental
            setLastHash("hashA");
            org.json.JSONObject r = Engine.execute(act, "a11y.tree",
                    new org.json.JSONObject());
            System.out.println("tree unchanged=" + r);
            assertTrue(r.optBoolean("ok"));
            assertTrue("no-arg tree must be incremental",
                    r.optBoolean("unchanged"));
            assertFalse(r.has("lines"));
            assertTrue(r.has("next_hints"));
            // full:true forces lines
            r = Engine.execute(act, "a11y.tree",
                    new org.json.JSONObject("{\"full\":true}"));
            assertTrue(r.has("lines"));
            assertFalse(r.optBoolean("unchanged"));
            // changed screen -> lines + hints, no params needed
            fake.hash = "hashB";
            setLastHash("hashA");
            r = Engine.execute(act, "a11y.tree",
                    new org.json.JSONObject());
            assertTrue(r.has("lines"));
            assertEquals("hashB", r.optString("hash"));
            assertTrue(r.has("next_hints"));

            // see no-arg: fast 540/q55
            r = Engine.execute(act, "a11y.see",
                    new org.json.JSONObject());
            System.out.println("see fast w=" + r.optInt("width")
                    + " q=" + r.optInt("quality"));
            assertTrue(r.optBoolean("ok"));
            assertTrue(r.optBoolean("fast"));
            assertEquals(540, r.optInt("width"));
            assertEquals(55, r.optInt("quality"));
            r = Engine.execute(act, "a11y.see",
                    new org.json.JSONObject("{\"fast\":false}"));
            assertEquals(720, r.optInt("width"));
            assertEquals(70, r.optInt("quality"));

            // tap no-arg: fast gesture + prefetch on
            fake.changeEachRead = true;
            setLastHash("beforeTap");
            r = Engine.execute(act, "a11y.tap",
                    new org.json.JSONObject("{\"x\":10,\"y\":20}"));
            System.out.println("tap=" + r);
            assertTrue(r.optBoolean("ok"));
            assertEquals(30, fake.lastTapMs);
            assertTrue("prefetch must default on",
                    r.optBoolean("prefetched"));
            assertTrue(r.has("lines"));
            assertTrue(r.has("next_hints"));
            // prefetch:false opts out
            r = Engine.execute(act, "a11y.tap", new org.json.JSONObject(
                    "{\"x\":10,\"y\":20,\"prefetch\":false}"));
            assertFalse(r.optBoolean("prefetched"));

            // batch no-arg: approve_once, inner no prefetch, final once
            setLastHash("beforeBatch");
            r = Engine.execute(act, "batch", new org.json.JSONObject(
                    "{\"steps\":[{\"tool\":\"a11y.tap\","
                    + "\"args\":{\"x\":1,\"y\":2}},"
                    + "{\"tool\":\"a11y.tap\","
                    + "\"args\":{\"x\":3,\"y\":4}}]}"));
            System.out.println("batch=" + r);
            assertTrue(r.optBoolean("ok"));
            assertTrue(r.optBoolean("approve_once"));
            assertTrue(r.optBoolean("prefetched"));
            assertTrue(r.has("lines"));
            assertFalse(r.optJSONArray("results").optJSONObject(0)
                    .optBoolean("prefetched"));

            // status + speed tools advertise turbo defaults
            r = Engine.execute(act, "status", new org.json.JSONObject());
            assertEquals("turbo", r.optJSONObject("speed")
                    .optString("mode"));
            assertTrue(r.optJSONObject("speed").optBoolean("prefetch"));
            r = Engine.execute(act, "speed.prompt",
                    new org.json.JSONObject());
            assertEquals(Speed.PROMPT, r.optString("prompt"));
        } finally {
            PalmA11y.instance = null;
            setLastHash("");
        }
        System.out.println("TURBO OK");
    }


    /** 1.2.6 内置 AI：预设全、无 Key 不崩、Key 不落日志、步数上限。 */
    @Test public void aiAgent() throws Exception {
        ctl = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().visible();
        act = ctl.get();
        idle(1000);
        Store.setKill(act, false);
        Store.setTrustUntil(act,
                System.currentTimeMillis() + Guard.TRUST_MS);

        // Presets: all required providers, https + model, notes
        String[] wantIds = {"deepseek", "doubao", "qwen", "custom"};
        assertEquals(wantIds.length, AiAgent.PRESETS.length);
        for (String id : wantIds) {
            AiAgent.Preset p = AiAgent.presetById(id);
            assertEquals(id, p.id);
            assertTrue(p.baseUrl.startsWith("https://"));
            assertFalse(p.model.isEmpty());
            System.out.println("preset " + p.name + " " + p.baseUrl
                    + " " + p.model);
        }
        assertTrue(AiAgent.presetById("custom").note.contains("兼容"));
        assertTrue(AiAgent.presetById("doubao").note.contains("接入点"));

        // Preset switching persists
        Store.setAiPreset(act, "doubao");
        assertEquals("doubao", Store.getAiPreset(act));
        Store.setAiPreset(act, "deepseek");
        assertEquals("deepseek", Store.getAiPreset(act));

        // No key: adapter idle, relay-side tools still fine
        AiAgent.clearKey(act);
        assertFalse(AiAgent.hasKey(act));
        assertEquals("", AiAgent.loadKey(act));
        org.json.JSONObject r = Engine.execute(act, "status",
                new org.json.JSONObject());
        assertTrue(r.optBoolean("ok"));
        assertEquals("turbo", r.optJSONObject("speed")
                .optString("mode"));

        // Key never in logs / prefs plaintext / status
        String secret = "sk-test-SECRET-1234567890";
        assertEquals("err *** end",
                AiAgent.sanitize("err " + secret + " end", secret));
        boolean saved = AiAgent.saveKey(act, secret);
        System.out.println("saveKey (keystore) =" + saved);
        String rawPrefs = act.getSharedPreferences("palm",
                android.content.Context.MODE_PRIVATE)
                .getAll().toString();
        assertFalse("key plaintext in prefs", rawPrefs.contains(secret));
        if (saved) {
            assertTrue(AiAgent.hasKey(act));
            assertEquals(secret, AiAgent.loadKey(act));
        } else {
            assertFalse("no plaintext fallback", AiAgent.hasKey(act));
        }
        r = Engine.execute(act, "status", new org.json.JSONObject());
        assertFalse(r.toString().contains(secret));
        AiAgent.clearKey(act);
        assertFalse(AiAgent.hasKey(act));

        // Tool allowlist: no shell / delete for the model
        assertTrue(AiAgent.toolAllowed("a11y.tap"));
        assertTrue(AiAgent.toolAllowed("batch"));
        assertFalse(AiAgent.toolAllowed("shell"));
        assertFalse(AiAgent.toolAllowed("files.delete"));
        assertFalse(AiAgent.toolAllowed("files.write"));
        assertEquals(20, AiAgent.clampSteps(0));
        assertEquals(50, AiAgent.clampSteps(999));
        assertNotNull(AiAgent.parseAction(
                "```json\n{\"done\":true}\n```"));
        assertNull(AiAgent.parseAction("没有 JSON"));

        // Loop step limit: model always taps, cap 3 -> exactly 3
        FakeA11y fake = new FakeA11y();
        fake.changeEachRead = true;
        PalmA11y.instance = fake;
        final java.util.List<String> logs = new ArrayList<>();
        try {
            AiAgent.ModelClient alwaysTap = messages ->
                    "{\"tool\":\"a11y.tap\",\"args\":{\"x\":1,\"y\":2},"
                    + "\"reason\":\"继续\"}";
            AiAgent.Result res = AiAgent.run(act, alwaysTap,
                    "一直点", 3, false, new AiAgent.Listener() {
                        @Override public void onLog(String line) {
                            logs.add(line);
                        }
                        @Override public void onDone(AiAgent.Result rr) {}
                    });
            System.out.println("loop limit steps=" + res.steps
                    + " taps=" + fake.tapCount + " reason=" + res.reason);
            assertEquals("step_limit", res.reason);
            assertEquals(3, res.steps);
            assertEquals(3, fake.tapCount);
            assertFalse(res.finished);
            for (String line : logs) {
                assertFalse(line.contains(secret));
            }
            // Done immediately
            AiAgent.Result res2 = AiAgent.run(act,
                    messages -> "{\"done\":true,\"summary\":\"好了\"}",
                    "任务", 20, false, null);
            assertTrue(res2.finished);
            assertEquals("done", res2.reason);
            assertEquals(1, res2.steps);
            // Kill switch stops the loop before any action
            Store.setKill(act, true);
            int tapsBefore = fake.tapCount;
            AiAgent.Result res3 = AiAgent.run(act, alwaysTap,
                    "任务", 5, false, null);
            assertEquals("killed", res3.reason);
            assertEquals(tapsBefore, fake.tapCount);
            Store.setKill(act, false);
        } finally {
            PalmA11y.instance = null;
            setLastHash("");
            Store.setKill(act, false);
        }
        System.out.println("AI AGENT OK");
    }


    /** 全局崩溃捕获：日志落本地、轮转、带版本（可查看/复制）。 */
    /** 1.2.7 急停反复启停：开=拒绝指令，关=立刻恢复，
     *  且不许把 serviceWanted 关掉（旧版停服务后无法再启用）。 */
    @Test public void killToggleRepeated() throws Exception {
        ctl = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().visible();
        act = ctl.get();
        idle(1000);
        Store.setKill(act, false);
        Store.setServiceWanted(act, true);
        java.lang.reflect.Field f = MainActivity.class
                .getDeclaredField("killSwitch");
        f.setAccessible(true);
        View sw = (View) f.get(act);
        assertNotNull(sw);
        for (int i = 0; i < 6; i++) {
            sw.performClick();
            idle(600);
            boolean on = Store.isKill(act);
            assertEquals(i % 2 == 0, on);
            assertTrue("serviceWanted must stay true",
                    Store.isServiceWanted(act));
            org.json.JSONObject r = Engine.execute(act, "ping",
                    new org.json.JSONObject());
            if (on) {
                assertEquals("killed", r.optString("error"));
            } else {
                assertTrue("ping must recover after kill off: " + r,
                        r.optBoolean("ok"));
            }
        }
        Store.setKill(act, false);
        System.out.println("killToggleRepeated ok");
    }

    @Test public void crashLogger() throws Exception {
        ctl = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().visible();
        act = ctl.get();
        idle(500);
        assertNotNull(Thread.getDefaultUncaughtExceptionHandler());
        PalmApp.writeCrash(act, Thread.currentThread(),
                new RuntimeException("boom-test-1"));
        java.io.File f = new java.io.File(act.getFilesDir(),
                "crash.txt");
        assertTrue(f.exists() && f.length() > 0);
        String body = new String(java.nio.file.Files.readAllBytes(
                f.toPath()), "UTF-8");
        System.out.println("crash log head="
                + body.substring(0, Math.min(80, body.length())));
        assertTrue(body.contains("Palm " + Engine.VERSION));
        assertTrue(body.contains("boom-test-1"));
        PalmApp.writeCrash(act, Thread.currentThread(),
                new RuntimeException("boom-test-2"));
        java.io.File prev = new java.io.File(act.getFilesDir(),
                "crash-prev.txt");
        assertTrue(prev.exists());
        assertTrue(new String(java.nio.file.Files.readAllBytes(
                prev.toPath()), "UTF-8").contains("boom-test-1"));
        assertTrue(new String(java.nio.file.Files.readAllBytes(
                f.toPath()), "UTF-8").contains("boom-test-2"));
        f.delete(); prev.delete();
        System.out.println("CRASH LOGGER OK");
    }

    /** 1.2.9: 假开故障名单解析 + 悬浮球小号默认/范围。 */
    @Test public void a11yFaultAndFloatSize() throws Exception {
        ctl = Robolectric.buildActivity(MainActivity.class)
                .create().start().resume().visible();
        act = ctl.get(); idle(500);
        String pkg = "app.palm143";
        String mine = pkg + "/" + pkg + ".PalmA11y";
        String other = "com.example/com.example.Svc";
        // fault state: listed but (in test) instance null
        assertTrue(A11yList.isListed(other + ":" + mine, pkg));
        assertFalse(A11yList.isListed(other, pkg));
        assertFalse(A11yList.isListed(null, pkg));
        assertFalse(A11yList.isListed("app.palm143x/app.palm143x.S", pkg));
        assertEquals(other, A11yList.without(other + ":" + mine, pkg));
        assertEquals("", A11yList.without(mine, pkg));
        assertEquals(other + ":" + mine,
                A11yList.with(other + ":" + mine, pkg));
        assertEquals(mine, A11yList.with("", pkg));
        assertEquals(mine, A11yList.with(null, pkg));
        assertTrue(A11yList.isSafe(other + ":" + mine));
        assertFalse(A11yList.isSafe("x;rm -rf /"));
        // float size: default small, clamp 36..72
        assertEquals(44, Store.FLOAT_SIZE_DEFAULT);
        assertEquals(36, Store.clampFloatSize(10));
        assertEquals(72, Store.clampFloatSize(999));
        Store.setFloatSize(act, 10);
        assertEquals(36, Store.getFloatSize(act));
        Store.setFloatSize(act, 999);
        assertEquals(72, Store.getFloatSize(act));
        Store.setFloatSize(act, 44);
        assertEquals(44, Store.getFloatSize(act));
        System.out.println("A11Y FAULT + FLOAT SIZE OK");
    }

    View findText(String tx) { refresh(); return findTextIn(
            act.getWindow().getDecorView(), tx); }
    View findTextContains(String tx) {
        refresh();
        return findContainsIn(act.getWindow().getDecorView(), tx);
    }
    View findTextIn(View v, String tx) {
        if (v instanceof TextView
                && tx.equals(String.valueOf(((TextView) v).getText())))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findTextIn(g.getChildAt(i), tx);
                if (r != null) return r;
            }
        }
        return null;
    }
    View findContainsIn(View v, String tx) {
        if (v instanceof TextView
                && String.valueOf(((TextView) v).getText()).contains(tx))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findContainsIn(g.getChildAt(i), tx);
                if (r != null) return r;
            }
        }
        return null;
    }
    View findDesc(View v, String desc) {
        if (desc.equals(String.valueOf(v.getContentDescription())))
            return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findDesc(g.getChildAt(i), desc);
                if (r != null) return r;
            }
        }
        return null;
    }
}
