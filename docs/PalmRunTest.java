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
                "打开 Cloudflare 控制台"};
        for (String tx : homeTexts) {
            View v = findText(tx);
            System.out.println("home entry " + tx + " found=" + (v != null));
            assertNotNull("missing entry " + tx, v);
            if (v.isClickable()) { v.performClick(); idle(400); }
        }
        selectPage(2);
        String[] mineTexts = {"自适应", "深色字", "浅色字", "清理缓存",
                "GitHub 仓库"};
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

        // Rapid-click every clickable + swatches, 3 rounds
        selectPage(2);
        for (int round = 0; round < 3; round++) {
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
        System.out.println("ALL OK");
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
