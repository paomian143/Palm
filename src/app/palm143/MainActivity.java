package app.palm143;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

/**
 * Palm console (clean-room rewrite, light "简序" theme by default).
 *
 * <p>Everything is built in code on top of {@link Glass}: a soft-glow
 * backdrop bitmap is rendered once per window size and handed to Glass,
 * so every card/button/capsule refracts the same background.
 *
 * <p>Assumed same-package contracts (written by the parallel lane):
 * <pre>
 *   Store.getBaseUrl(Context)/setBaseUrl(Context,String)
 *   Store.getPhoneToken(Context)/setPhoneToken(Context,String)
 *   Store.getKill(Context):boolean / setKill(Context,boolean)
 *   Store.getPairCode(Context)/setPairCode(Context,String)
 *   LinkService.start(Context) / stop(Context) / static boolean wsActive
 *   PalmA11y.instance (static, null when the service is off)
 * </pre>
 */
public class MainActivity extends Activity {

    // Palette follows the active skin (see SKINS below).
    private int BG = 0xFFDCE8D2;
    private int INK = 0xFF1C1E24;
    private int SUB = 0xFF55606E;
    private int FAINT = 0xFF7E8896;
    private static final int GREEN = 0xFF34C759;
    private static final int RED = 0xFFFF3B30;
    private static final int BLUE = 0xFF0A84FF;
    private int HAIRLINE = 0x2A1C1E24;


    // ---------------- Skins / backgrounds ----------------
    // name, 5 gradient stops, 3 glow colours, dark?, accent, switch-on colour
    // Button/switch colour sets (green -> red etc.), -1 follows theme.
    private static final Object[][] ACCENTS = {
        {"绿", 0xFF34C759}, {"红", 0xFFFF3B30}, {"蓝", 0xFF0A84FF},
        {"紫", 0xFF7D5CFF}, {"橙", 0xFFFF9F0A}, {"粉", 0xFFFF375F},
    };
    // 1.2.3: stops/glows desaturated toward neutral grey -- a quiet
    // natural environment, so the glass reads as glass, not bubble.
    private static final Object[][] SKINS = {
        {"雾蓝", new int[]{0xFFDFE8EF,0xFFDCE7E2,0xFFE2E9DA,0xFFF0E9D8,0xFFF0E2D6},
         new int[]{0xFF9DB4C4,0xFF9DB8A6,0xFFD3BE9C}, false, 0xFF0A84FF, 0xFF0A84FF},
        {"深海", new int[]{0xFF22363F,0xFF27424C,0xFF2C4C52,0xFF315550,0xFF385E55},
         new int[]{0xFF406A80,0xFF357173,0xFF3E7A66}, true, 0xFF4FC3D9, 0xFF64D2FF},
        {"暖阳", new int[]{0xFFF3E3C8,0xFFF0D9BE,0xFFEDD2BC,0xFFE9C9BE,0xFFDCC0C2},
         new int[]{0xFFDDBA92,0xFFD8A98E,0xFFC49CA4}, false, 0xFFE0704F, 0xFFFF3B30},
        {"森绿", new int[]{0xFFE0EBD8,0xFFD4E4CC,0xFFC6DAC2,0xFFB4CDB4,0xFF9DB8A4},
         new int[]{0xFFACC49E,0xFF7FA888,0xFF5E8A74}, false, 0xFF1E8A62, 0xFF34C759},
        {"紫霞", new int[]{0xFFE6E0EE,0xFFDCD4E8,0xFFD2CBE0,0xFFC6C4D8,0xFFB4BACA},
         new int[]{0xFFB4A4C8,0xFF948CB4,0xFF7E8CA8}, false, 0xFF7357D6, 0xFF7D5CFF},
        {"曜黑", new int[]{0xFF262B33,0xFF2B313A,0xFF313844,0xFF38414E,0xFF404A59},
         new int[]{0xFF3A4658,0xFF304A4A,0xFF4C4456}, true, 0xFF4FC3D9, 0xFFFF9F0A},
        // 6/7 placeholders (photo / custom colour use their own data)
        {"雾蓝", new int[]{0xFFDFE8EF,0xFFDCE7E2,0xFFE2E9DA,0xFFF0E9D8,0xFFF0E2D6},
         new int[]{0xFF9DB4C4,0xFF9DB8A6,0xFFD3BE9C}, false, 0xFF0A84FF, 0xFF0A84FF},
        {"雾蓝", new int[]{0xFFDFE8EF,0xFFDCE7E2,0xFFE2E9DA,0xFFF0E9D8,0xFFF0E2D6},
         new int[]{0xFF9DB4C4,0xFF9DB8A6,0xFFD3BE9C}, false, 0xFF0A84FF, 0xFF0A84FF},
        // 8-11 built-in glass-showcase backgrounds (BgArt scenes);
        // 8 晨雾山峦 is the fresh-install default -- layered hills
        // give the strongest refraction.
        {"晨雾山峦", new int[]{0xFFDCE9F0,0xFFD8E6E2,0xFFE4EAD8,0xFFF0E8D2,0xFFEAD9C2},
         new int[]{0xFFA8BFC8,0xFF9DB8A6,0xFFD3BE9C}, false, 0xFF2E7D9B, 0xFF34C759},
        {"深海光影", new int[]{0xFF1E3646,0xFF234556,0xFF295260,0xFF2F5E64,0xFF356A64},
         new int[]{0xFF406A80,0xFF357173,0xFF3E7A66}, true, 0xFF4FC3D9, 0xFF64D2FF},
        {"暖阳窗格", new int[]{0xFFF6E7CC,0xFFF2DCBC,0xFFF0D2B4,0xFFEDC6B2,0xFFE2B8AC},
         new int[]{0xFFDDBA92,0xFFD8A98E,0xFFC49CA4}, false, 0xFFE0704F, 0xFFFF3B30},
        {"石墨流光", new int[]{0xFF242A33,0xFF2A313C,0xFF313A47,0xFF394453,0xFF424F60},
         new int[]{0xFF3A4658,0xFF304A4A,0xFF4C4456}, true, 0xFF8FB8D8, 0xFFFF9F0A},
    };
    private static final int SKIN_BG_FIRST = 8;
    private static final int SKIN_CUSTOM = 6;       // photo background
    private static final int SKIN_CUSTOM_COLOR = 7; // swatch-picked colour
    private int skinIndex;
    private int customColor;
    private int[] customStops;
    private int[] customGlows;
    private boolean skinDark;
    private boolean bgDark; // background itself is dark (auto text)
    private int textColorChoice = -1; // -1 auto, 0 dark text, 1 light
    private int skinAccent = BLUE;
    private int switchColor = GREEN;
    private int accentChoice = -1;
    private boolean switchingTheme;
    private long lastThemeRebuildAt;
    private Runnable pendingThemeChange;
    private final Runnable applyPendingTheme = () -> {
        Runnable c = pendingThemeChange;
        pendingThemeChange = null;
        if (c != null) {
            lastThemeRebuildAt = 0;
            rebuildForThemeNow(c);
        }
    };
    private final java.util.HashMap<String, Long> lastActionAt =
            new java.util.HashMap<>();
    private int pageAnimGen;
    private long pageAnimUntil;
    private long lastSelectAt;
    private int navPressGen;
    private float navLensVel;      // px/s, for spring release
    private long navLastMoveAt;
    private int navSpringGen;
    private boolean pingInFlight;
    private boolean shotInFlight;
    private boolean stopDialogShowing;
    private long lastRefreshAt;
    private boolean capturing;
    private Toast currentToast;
    private Bitmap lastShotBitmap;

    /** True if this action fired too recently (rapid-tap guard). */
    private boolean rapid(String key, long windowMs) {
        long now = android.os.SystemClock.uptimeMillis();
        Long last = lastActionAt.get(key);
        if (last != null && now - last < windowMs) return true;
        lastActionAt.put(key, now);
        return false;
    }
    /** Relay tutorial video link. Fill in after uploading the
     *  tutorial video (e.g. Douyin); empty = show placeholder. */
    private static final String RELAY_VIDEO_URL = "";
    private TextView licenseView;
    private TextView pairHint;
    private LinearLayout wizardCard;
    private View permTitleView;
    private View permCardView;
    private final TextView[] wizardSteps = new TextView[4];
    private TextView updateStatus;
    private boolean updateBusy;
    private boolean a11yReminderShown;

    private static int mixColor(int a, int b, float t) {
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    private static float luminance(int c) {
        return (0.299f * Color.red(c) + 0.587f * Color.green(c)
                + 0.114f * Color.blue(c)) / 255f;
    }

    private void applySkinPalette() {
        skinIndex = Store.getSkin(this);
        if (skinIndex < 0 || skinIndex >= SKINS.length) skinIndex = SKIN_BG_FIRST;
        customColor = Store.getCustomColor(this);
        if (skinIndex == SKIN_CUSTOM_COLOR && customColor == 0) skinIndex = 0;
        Object[] sk = SKINS[Math.min(skinIndex, SKINS.length - 1)];
        skinDark = (skinIndex == SKIN_CUSTOM
                || skinIndex == SKIN_CUSTOM_COLOR)
                ? false : (Boolean) sk[3];
        skinAccent = (Integer) sk[4];
        switchColor = (Integer) sk[5];
        customStops = null;
        customGlows = null;
        if (skinIndex == SKIN_CUSTOM_COLOR) {
            // Whole skin derived from the picked swatch: light tints
            // for the background journey (dark text stays readable
            // for every swatch), the colour itself for accent/switch
            // (darkened a touch if it is too pale to read as text).
            int c = customColor | 0xFF000000;
            // Dark swatches get extra white in the gradient, or
            // dark text would sink into the bottom stop.
            float lift = Math.max(0f, 0.62f - luminance(c)) * 0.34f;
            customStops = new int[]{
                    mixColor(c, Color.WHITE, Math.min(0.93f, 0.82f + lift)),
                    mixColor(c, Color.WHITE, Math.min(0.88f, 0.68f + lift)),
                    mixColor(c, Color.WHITE, Math.min(0.80f, 0.52f + lift)),
                    mixColor(c, Color.WHITE, Math.min(0.70f, 0.38f + lift)),
                    mixColor(c, Color.WHITE, Math.min(0.60f, 0.26f + lift))};
            customGlows = new int[]{
                    mixColor(c, Color.WHITE, 0.18f), c,
                    mixColor(c, Color.BLACK, 0.18f)};
            skinAccent = luminance(c) > 0.72f
                    ? mixColor(c, Color.BLACK, 0.38f) : c;
            switchColor = skinAccent;
        }
        accentChoice = Store.getAccentChoice(this);
        if (accentChoice >= 0 && accentChoice < ACCENTS.length) {
            skinAccent = (Integer) ACCENTS[accentChoice][1];
            switchColor = skinAccent;
        } else {
            accentChoice = -1;
        }
        int[] stops = customStops != null ? customStops : (int[]) sk[1];
        BG = stops[2];
        // Background darkness for adaptive text: preset skins know,
        // custom colour from its gradient, photo by sampling it.
        if (skinIndex == SKIN_CUSTOM) {
            bgDark = photoIsDark();
        } else if (skinIndex == SKIN_CUSTOM_COLOR) {
            bgDark = luminance(stops[2]) < 0.42f;
        } else {
            bgDark = skinDark;
        }
        skinDark = bgDark;
        textColorChoice = Store.getTextColorChoice(this);
        boolean lightText = textColorChoice == 1
                || (textColorChoice != 0 && bgDark);
        if (lightText) {
            INK = 0xFFF2F5F9; SUB = 0xFFB9C4D2; FAINT = 0xFF8494A8;
            HAIRLINE = 0x33FFFFFF;
        } else {
            INK = 0xFF1C1E24; SUB = 0xFF55606E; FAINT = 0xFF7E8896;
            HAIRLINE = 0x2A1C1E24;
        }
        Glass.defaultTextColor = INK;
        Glass.defaultTintAlpha = skinDark ? 0.008f : 0.015f;
    }

    /** Average luminance of the custom photo background. */
    private boolean photoIsDark() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "bg-custom.jpg");
            if (!f.exists()) return false;
            android.graphics.BitmapFactory.Options opts =
                    new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = 16;
            android.graphics.Bitmap bmp =
                    android.graphics.BitmapFactory.decodeFile(f.getPath(), opts);
            if (bmp == null) return false;
            long sum = 0; int n = 0;
            for (int y = 0; y < bmp.getHeight(); y += 4) {
                for (int x = 0; x < bmp.getWidth(); x += 4) {
                    sum += (int) (luminance(bmp.getPixel(x, y)) * 255);
                    n++;
                }
            }
            bmp.recycle();
            return n > 0 && (sum / (float) n) < 108f;
        } catch (Throwable t) {
            return false;
        }
    }

    private void switchTextColor(int choice) {
        rebuildForTheme(() -> Store.setTextColorChoice(this, choice));
    }

    private void switchSkin(int index) {
        rebuildForTheme(() -> Store.setSkin(this, index));
    }

    private void switchAccent(int choice) {
        rebuildForTheme(() -> Store.setAccentChoice(this, choice));
    }

    /** Pick a custom skin colour from the swatch grid. */
    private void switchCustomColor(int color) {
        rebuildForTheme(() -> {
            Store.setCustomColor(this, color | 0xFF000000);
            Store.setSkin(this, SKIN_CUSTOM_COLOR);
            Store.setAccentChoice(this, -1);
        });
    }

    /** Rebuild UI for a theme/accent change, keeping page + scroll. */
    private void rebuildForTheme(Runnable change) {
      if (isFinishing() || isDestroyed()) return;
      pendingThemeChange = change;
      handler.removeCallbacks(applyPendingTheme);
      handler.postDelayed(applyPendingTheme, 400);
    }

    private void rebuildForThemeNow(Runnable change) {
      if (isFinishing() || isDestroyed()) return;
      // Rapid swatch/theme tapping used to rebuild the whole UI
      // (100+ glass shaders + full-screen backdrop) per tap and
      // OOM/jank-crash. Coalesce: at most one rebuild per 450ms,
      // latest choice wins.
      if (switchingTheme) {
          pendingThemeChange = change;
          handler.removeCallbacks(applyPendingTheme);
          handler.postDelayed(applyPendingTheme, 400);
          return;
      }
      lastThemeRebuildAt = android.os.SystemClock.uptimeMillis();
      switchingTheme = true;
      try {
        handler.removeCallbacks(navWrinkleHold);
        handler.removeCallbacks(captureSettle);
        int page = currentPage;
        int scrollY = pages[page] != null ? pages[page].getScrollY() : 0;
        for (ElasticScrollView pv0 : pages) {
            if (pv0 != null) pv0.cancelElastic(true);
        }
        change.run();
        applySkinPalette();
        backdropW = 0; backdropH = 0;
        pageAnimGen++;
        pageAnimUntil = 0;
        buildUi();
        currentPage = page;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] != null) {
                pages[i].animate().cancel();
                pages[i].setTranslationX(0);
                pages[i].setAlpha(1f);
                pages[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
            }
        }
        if (pages[page] != null) {
            final ElasticScrollView pv = pages[page];
            final int sy = scrollY;
            // Rebuilt page starts at scrollY=0; showing it for a
            // frame then restoring scroll is the visible sink /
            // jump. Keep it invisible until restored (with a
            // delayed force-visible fallback).
            pv.setVisibility(View.INVISIBLE);
            pv.post(() -> {
                try { pv.scrollTo(0, sy); } catch (Throwable ignored) {}
                pv.setVisibility(View.VISIBLE);
            });
            pv.postDelayed(() -> {
                if (pv.getVisibility() == View.INVISIBLE) {
                    pv.setVisibility(View.VISIBLE);
                }
            }, 400);
        }
        updateNavLabels();
        refreshStatus();
        setupWindow();
        scheduleCapture();
      } catch (Throwable t) {
        android.util.Log.e("Palm", "theme switch failed", t);
        toast("换主题失败，已保持原样");
      } finally {
        switchingTheme = false;
      }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();

    private FrameLayout root;
    private ImageView bgImage;
    private int backdropW, backdropH;

    private final ElasticScrollView[] pages = new ElasticScrollView[3];
    private long firstStatusAt;
    private int currentPage;
    private View columnView;
    private FrameLayout navHolder;
    private Glass navGlass;
    private Glass navLens;
    private final TextView[] navLabels = new TextView[3];
    private final NavIcon[] navIcons = new NavIcon[3];
    private final View[] navItems = new View[3];
    private float navSegW;
    private float navLensW;
    private float navBaseX;
    private int navHighlight = -1;
    private boolean navDragging;
    private float navLastX;
    private boolean capturePending;
    private long lastCaptureAt;
    private int captureScrollY;
    private int capturePage = -1;
    private final Runnable captureSettle = () -> {
        capturePending = false;
        captureStrip(true);
    };

    private View onlineDot;
    private final Map<String, TextView> statusValues = new HashMap<>();
    private final Map<String, View> statusDots = new HashMap<>();
    private final Map<String, TextView> permPills = new HashMap<>();
    private TextView pairCodeView;

    private EditText baseUrlInput;
    private EditText tokenInput;

    private FrameLayout killSwitch;
    private Glass killTrack;
    private Glass killKnob;

    private TextView toolResult;
    private ImageView shotPreview;
    private EditText aiBaseInput;
    private EditText aiModelInput;
    private EditText aiKeyInput;
    private EditText aiTaskInput;
    private EditText aiStepsInput;
    private TextView aiNoteView;
    private TextView aiLogView;
    private final Map<String, TextView> aiChipLabels = new HashMap<>();

    private final Runnable refreshLoop = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            refreshStatus();
            // Elastic watchdog: no page may sit displaced.
            for (ElasticScrollView pv : pages) {
                if (pv != null) {
                    try { pv.ensureSettled(); } catch (Throwable ignored) {}
                }
            }
            handler.postDelayed(this, 2000);
        }
    };

    // ==================================================================
    // Lifecycle
    // ==================================================================
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Crash logger installed process-wide by PalmApp.
        firstStatusAt = android.os.SystemClock.uptimeMillis() + 350;
        try {
            applySkinPalette();
            requestHighRefreshRate();
            setupWindow();
            buildUi();
            ensurePairCode();
            refreshStatus();
        } catch (Throwable t) {
            // Never flash-crash on launch: show the error so it can be
            // screenshotted and fixed instead of guessing.
            android.util.Log.e("Palm", "onCreate failed", t);
            TextView err = new TextView(this);
            err.setText("Palm 启动出错（截图发我）\n\n" + t
                    + "\n\n" + android.util.Log.getStackTraceString(t));
            err.setTextSize(14);
            err.setPadding(dp(24), dp(48), dp(24), dp(24));
            ScrollView scroll = new ScrollView(this);
            scroll.addView(err);
            setContentView(scroll);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        pageAnimUntil = 0;
        try { healPages(); } catch (Throwable ignored) {}
        for (ElasticScrollView pv : pages) {
            if (pv != null) {
                try { pv.ensureSettled(); } catch (Throwable ignored) {}
            }
        }
        try { refreshStatus(); } catch (Throwable ignored) {}
        try { trimCache(); } catch (Throwable ignored) {}
        handler.removeCallbacks(refreshLoop);
        handler.postDelayed(refreshLoop, 2000);
        try { FloatBall.sync(this, true); } catch (Throwable ignored) {}
        try { requestHighRefreshRate(); } catch (Throwable ignored) {}
        try { healA11yIfNeeded(); } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        for (ElasticScrollView pv : pages) {
            if (pv != null) pv.cancelElastic(true);
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        // Non-global ball hides when Palm leaves foreground.
        try { FloatBall.sync(this, false); } catch (Throwable ignored) {}
        handler.removeCallbacks(refreshLoop);
        // Backgrounded mid-bounce, the animator can stall and the
        // page comes back stretched/stuck: settle before leaving.
        for (ElasticScrollView pv : pages) {
            if (pv != null) {
                try { pv.cancelElastic(true); } catch (Throwable ignored) {}
            }
        }
        super.onPause();
    }

    private float appliedRefreshRate = 60f;

    /**
     * 高帧（默认开，「我的」可关）：选设备支持的最高刷新率模式
     * （同分辨率下 90/120/144Hz 取最高，不降分辨率），
     * preferredDisplayModeId + preferredRefreshRate 双请求。
     * 关时恢复系统默认（0 = 不指定）。
     */
    private void requestHighRefreshRate() {
        try {
            Window window = getWindow();
            if (window == null) return;
            WindowManager.LayoutParams attrs = window.getAttributes();
            if (!Store.isHighRefresh(this)) {
                attrs.preferredRefreshRate = 0f;
                attrs.preferredDisplayModeId = 0;
                appliedRefreshRate = 60f;
                window.setAttributes(attrs);
                return;
            }
            float bestRate = 60f;
            Display display = getWindowManager().getDefaultDisplay();
            if (display != null) {
                Display.Mode current = display.getMode();
                Display.Mode best = null;
                for (Display.Mode mode : display.getSupportedModes()) {
                    if (mode.getPhysicalWidth()
                                    == current.getPhysicalWidth()
                            && mode.getPhysicalHeight()
                                    == current.getPhysicalHeight()
                            && (best == null
                                || mode.getRefreshRate()
                                        > best.getRefreshRate())) {
                        best = mode;
                    }
                }
                if (best != null) {
                    attrs.preferredDisplayModeId = best.getModeId();
                    bestRate = best.getRefreshRate();
                }
            }
            attrs.preferredRefreshRate = bestRate;
            appliedRefreshRate = bestRate;
            window.setAttributes(attrs);
        } catch (Throwable ignored) {
            // Refresh-rate request is best-effort.
        }
    }

    /** 当前帧间隔 ms：弹簧/弹性动画按实际帧率走，不锁 60fps。 */
    private long frameIntervalMs() {
        float rate = appliedRefreshRate;
        try {
            Display display = getWindowManager().getDefaultDisplay();
            if (display != null) {
                float r = display.getRefreshRate();
                if (r > 30f) rate = Math.max(rate, r);
            }
        } catch (Throwable ignored) {
        }
        long ms = Math.round(1000f / Math.max(30f, rate));
        return Math.max(7L, Math.min(17L, ms));
    }

    private void setupWindow() {
        // Best-effort only: on some Android 16 builds
        // Window.getInsetsController() NPEs inside PhoneWindow when
        // called before the decor view exists (setupWindow runs before
        // setContentView). Never let cosmetic bar styling block launch.
        try {
            Window window = getWindow();
            if (window == null) return;
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                // Defer until decor view is attached/created.
                View decor = null;
                try { decor = window.getDecorView(); } catch (Throwable ignored) {}
                if (decor != null) {
                    decor.post(() -> {
                        try {
                            WindowInsetsController c = window.getInsetsController();
                            if (c != null) {
                                int flags = skinDark ? 0
                                        : WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                                c.setSystemBarsAppearance(flags,
                                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                            }
                        } catch (Throwable ignored) {}
                    });
                }
            } else {
                View decor = window.getDecorView();
                if (decor != null) {
                    decor.setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                }
            }
        } catch (Throwable ignored) {
            // Launch continues with default system bars.
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int navBarHeight() {
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    // ==================================================================
    // Backdrop: light grey + soft colour glows, fed to Glass.
    // ==================================================================
    private void renderBackdrop(int w, int h) {
      try {
        if (w <= 0 || h <= 0 || (w == backdropW && h == backdropH)) return;
        backdropW = w;
        backdropH = h;
        // Render at most 720px wide: full-res backdrop + a shader per
        // card is heavy on the GPU; Glass maps coordinates by scale.
        float shrink = Math.min(1f, 720f / w);
        w = Math.max(1, Math.round(w * shrink));
        h = Math.max(1, Math.round(h * shrink));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Whole-screen gradient (not flat BG + faint glows): a real
        // diagonal colour journey mist-blue -> sage -> warm sand ->
        // soft clay, so every glass edge has a gradient to bend and
        // the refraction/fringe is actually visible. Natural,
        // low-saturation stops -- realistic, not neon.
        Object[] sk = SKINS[Math.min(skinIndex, SKINS.length - 1)];
        int[] stops = customStops != null ? customStops : (int[]) sk[1];
        int[] glows = customGlows != null ? customGlows : (int[]) sk[2];
        boolean customDrawn = false;
        if (skinIndex == SKIN_CUSTOM) {
            try {
                java.io.File f = new java.io.File(getFilesDir(), "bg-custom.jpg");
                if (f.exists()) {
                    android.graphics.BitmapFactory.Options bounds =
                            new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeFile(f.getPath(), bounds);
                    android.graphics.BitmapFactory.Options opts =
                            new android.graphics.BitmapFactory.Options();
                    int sample = 1;
                    while (bounds.outWidth / (sample * 2) >= 720
                            && bounds.outHeight / (sample * 2) >= 720) {
                        sample *= 2;
                    }
                    opts.inSampleSize = sample;
                    Bitmap src = android.graphics.BitmapFactory.decodeFile(
                            f.getPath(), opts);
                    if (src != null) {
                        float scale = Math.max((float) w / src.getWidth(),
                                (float) h / src.getHeight());
                        float dw = src.getWidth() * scale, dh = src.getHeight() * scale;
                        canvas.drawBitmap(src, null,
                                new RectF((w - dw) / 2, (h - dh) / 2,
                                        (w + dw) / 2, (h + dh) / 2), paint);
                        // Slight veil so text stays readable over photos.
                        paint.setColor(0x12FFFFFF);
                        canvas.drawRect(0, 0, w, h, paint);
                        src.recycle();
                        customDrawn = true;
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (!customDrawn) {
            paint.setShader(new LinearGradient(0, 0, w, h, stops,
                    new float[]{0f, 0.30f, 0.55f, 0.80f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            // 1.2.3: environment toned down -- big soft washes only,
            // no defined colour discs. Saturated blobs behind the
            // glass were what made it read as soap bubble/plastic;
            // real glass sits over a quiet, natural scene.
            glow(canvas, paint, w * 0.02f, h * 0.04f, w * 1.05f, glows[0]);
            glow(canvas, paint, w * 1.05f, h * 0.50f, w * 1.0f, glows[1]);
            glow(canvas, paint, w * 0.05f, h * 1.0f, w * 1.05f, glows[2]);
            if (skinIndex >= SKIN_BG_FIRST) {
                BgArt.draw(canvas, w, h, skinIndex - SKIN_BG_FIRST);
            }
        }
        // No diagonal light bands / grain in the backdrop: with a
        // large refraction bend their edges warp into stray bright
        // arcs inside every card/button (1.1.0 border-arc bug), and
        // grain read as dirt/speckles. Smooth gradient only; the
        // glass edge itself provides the reflection.
        BgArt.drawPattern(canvas, w, h, Store.getBgPattern(this),
                skinDark);
        paint.setShader(new LinearGradient(0, 0, 0, h * 0.35f,
                0x0DFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h * 0.35f, paint);
        paint.setShader(null);
        if (bgImage != null) bgImage.setImageBitmap(bmp);
        Glass.setBackdrop(bmp);
      } catch (Throwable ignored) {
        // Backdrop is decoration; never crash launch/layout for it.
        backdropW = 0; backdropH = 0;
      }
    }

    private void glow(Canvas canvas, Paint paint, float cx, float cy,
                      float radius, int color) {
        int transparent = color & 0x00FFFFFF;
        paint.setShader(new RadialGradient(cx, cy, radius,
                new int[]{withAlpha(color, 34), withAlpha(color, 16), transparent},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setShader(null);
    }

    /** Soft-edged colour disc: defined enough for glass to bend. */
    private void disc(Canvas canvas, Paint paint, float cx, float cy,
                      float radius, int color) {
        int transparent = color & 0x00FFFFFF;
        paint.setShader(new RadialGradient(cx, cy, radius,
                new int[]{withAlpha(color, 54), withAlpha(color, 46),
                        withAlpha(color, 20), transparent},
                new float[]{0f, 0.68f, 0.92f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setShader(null);
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    // ==================================================================
    // Live strip capture under the nav (see scheduleCapture).
    // ==================================================================
    private void scheduleCapture() {
        // 1.1.5: smooth see-through nav. The strip under the bar is
        // captured at 0.30 scale (was 0.16: blocky/foggy), but NOT on
        // every scroll frame -- instead the scroll delta since the
        // capture is fed to Glass as a sample shift, so the content
        // seen through the bar moves at display rate and stays glued
        // to the real content above it. Recapture only when the
        // shift grows past the strip margin, the page changes, or
        // scrolling settles. (1.1.4 recaptured ~14x/s: the refracted
        // content stepped against the 120Hz scroll -- jerky.)
        if (isFinishing() || isDestroyed() || root == null
                || navHolder == null || columnView == null) return;
        int scrollY = pages[currentPage] != null
                ? pages[currentPage].getScrollY() : 0;
        int dy = scrollY - captureScrollY;
        float elastic = pages[currentPage] != null
                ? pages[currentPage].elasticDisplay() : 0f;
        if (Math.abs(elastic) > 0.5f) {
            // Content is elastically displaced: shift the nav's
            // sampled strip by the same amount so refraction stays
            // glued, and do not recapture mid-bounce (the capture
            // would bake the transform in and double-count it).
            // 1.2.2: clamp! dy can be thousands of px during a
            // fling while elastic is nonzero; unclamped shift made
            // the nav shader sample far outside the captured strip
            // -> rainbow/white glitch blobs (real-device video).
            Glass.setLiveShift(clamp(dy - elastic, -dp(48), dp(48)));
            handler.removeCallbacks(captureSettle);
            capturePending = true;
            handler.postDelayed(captureSettle, 650);
            return;
        }
        if (capturePage == currentPage && Math.abs(dy) <= dp(40)) {
            Glass.setLiveShift(clamp(dy, -dp(48), dp(48)));
            handler.removeCallbacks(captureSettle);
            capturePending = true;
            handler.postDelayed(captureSettle, 160);
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (now < pageAnimUntil) {
            handler.removeCallbacks(captureSettle);
            capturePending = true;
            handler.postDelayed(captureSettle, 200);
            return;
        }
        if (now - lastCaptureAt < 90) {
            Glass.setLiveShift(clamp(dy, -dp(56), dp(56)));
            handler.removeCallbacks(captureSettle);
            capturePending = true;
            handler.postDelayed(captureSettle, 50);
            return;
        }
        captureStrip(false);
    }

    private void captureStrip(boolean force) {
        if (capturing) return;
        if (isFinishing() || isDestroyed() || root == null
                || navHolder == null || columnView == null) return;
        int scrollY = pages[currentPage] != null
                ? pages[currentPage].getScrollY() : 0;
        if (pages[currentPage] != null
                && Math.abs(pages[currentPage].elasticDisplay()) > 0.5f) {
            handler.removeCallbacks(captureSettle);
            handler.postDelayed(captureSettle, 220);
            return;
        }
        if (!force && capturePage == currentPage
                && Math.abs(scrollY - captureScrollY) <= dp(40)) {
            Glass.setLiveShift(scrollY - captureScrollY);
            return;
        }
        lastCaptureAt = android.os.SystemClock.uptimeMillis();
        capturing = true;
        try {
            int rootW = root.getWidth();
            int rootH = root.getHeight();
            if (rootW <= 0 || rootH <= 0) return;
            int stripTop = Math.max(0, navHolder.getTop() - dp(56));
            int stripH = rootH - stripTop;
            if (stripH <= 0) return;
            float scale = 0.30f;
            int bmpW = Math.max(1, Math.round(rootW * scale));
            int bmpH = Math.max(1, Math.round(stripH * scale));
            Bitmap bmp = Bitmap.createBitmap(bmpW, bmpH,
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            canvas.scale(scale, scale);
            canvas.translate(0, -stripTop);
            canvas.clipRect(0, stripTop, rootW, rootH);
            if (bgImage != null) {
                int save = canvas.save();
                canvas.translate(bgImage.getLeft(), bgImage.getTop());
                bgImage.draw(canvas);
                canvas.restoreToCount(save);
            }
            int save = canvas.save();
            canvas.translate(columnView.getLeft(), columnView.getTop());
            columnView.draw(canvas);
            canvas.restoreToCount(save);
            captureScrollY = scrollY;
            capturePage = currentPage;
            Glass.setLiveShift(0);
            Glass.setLiveBackdrop(bmp, stripTop);
        } catch (Throwable t) {
            android.util.Log.e("Palm", "strip capture failed", t);
        } finally {
            capturing = false;
        }
    }

    // ==================================================================
    // UI construction
    // ==================================================================
    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        bgImage = new ImageView(this);
        bgImage.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(bgImage, matchParent());
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) ->
                renderBackdrop(r - l, b - t));

        LinearLayout column = new LinearLayout(this);
        columnView = column;
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, statusBarHeight() + dp(6), 0, 0);
        root.addView(column, matchParent());

        column.addView(buildTopBar(), wrapWidth());
        FrameLayout pageHost = new FrameLayout(this);
        column.addView(pageHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        pages[0] = page(buildHomePage());
        pages[1] = page(buildToolsPage());
        pages[2] = page(buildMinePage());
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            pageHost.addView(pages[i], matchParent());
        }
        // Floating nav overlays the pages: content scrolls underneath
        // the dark capsule and warps inside the selected lens.
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(84) + navBarHeight(), Gravity.BOTTOM);
        root.addView(buildBottomNav(), navLp);
        setContentView(root);
        capturePage = -1;
        captureScrollY = 0;
        Glass.setLiveShift(0);
        // Let the first frame (backdrop + glass shader compile)
        // land before the strip capture software-draws the page:
        // doing both at once on cold start is a jank/crash risk.
        root.postDelayed(this::scheduleCapture, 450);
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(22), dp(10), dp(22), dp(6));

        TextView title = text("Palm", 30, INK, true);
        title.setLetterSpacing(0.01f);
        bar.addView(title);
        bar.addView(spacer(dp(10), 1));
        onlineDot = dot(9, FAINT);
        bar.addView(onlineDot);
        bar.addView(spacer(dp(6), 1));
        TextView onlineText = text("离线", 13, SUB, false);
        statusValues.put("online", onlineText);
        bar.addView(onlineText);
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView sub = text("主题换装 ›", 13, skinAccent, true);
        sub.setPadding(dp(10), dp(6), dp(2), dp(6));
        sub.setOnClickListener(v -> {
            if (rapid("themeLink", 500)) return;
            Glass.buzz(this);
            selectPage(2, true);
        });
        bar.addView(sub);
        return bar;
    }

    // ---------------- Home ----------------
    private LinearLayout buildHomePage() {
        LinearLayout col = pageColumn();

        // Permission wizard (first run / anything missing)
        wizardCard = buildWizardCard();
        col.addView(wizardCard);

        // Status card
        col.addView(sectionTitle("状态"));
        LinearLayout status = cardContent();
        status.addView(statusRow("service", "连接", "AI 能不能连上"));
        status.addView(hairline());
        status.addView(statusRow("a11y", "无障碍", "看屏与操控，点这里去开"));
        status.addView(hairline());
        status.addView(statusRow("shizuku", "Shizuku", "不用 root 的特权"));
        status.addView(hairline());
        col.addView(Glass.card(this, status, 26));

        // Permissions (hidden while the wizard is showing the
        // same four items -- no duplicate占屏)
        permTitleView = sectionTitle("权限");
        col.addView(permTitleView);
        LinearLayout perms = cardContent();
        perms.addView(permRow("a11y", "无障碍", "读控件、点按、滑动",
                v -> safeStart(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "打不开无障碍设置")));
        perms.addView(hairline());
        perms.addView(permRow("shizuku", "Shizuku", "无 root 特权通道",
                v -> onShizukuRow()));
        perms.addView(hairline());
        perms.addView(permRow("files", "文件访问", "读写手机存储",
                v -> onFilesRow()));
        perms.addView(hairline());
        perms.addView(permRow("overlay", "悬浮窗", "审批弹窗与悬浮提示",
                v -> openOverlaySettings()));
        perms.addView(hairline());
        perms.addView(permRow("record", "录音", "内录与麦克风",
                v -> onRecordRow()));
        perms.addView(hairline());
        perms.addView(permRow("battery", "保活（防杀后台）",
                "电池不优化+自启动，划掉后台也不死",
                v -> onBatteryRow()));
        permCardView = Glass.card(this, perms, 26);
        col.addView(permCardView);
        syncPermVisibility();

        // Pairing -- written for first-time users, no jargon.
        col.addView(sectionTitle("连接 AI"));
        LinearLayout pair = cardContent();
        pair.addView(text("三步连上：", 15, INK, true));
        pair.addView(spacer(1, dp(8)));
        pair.addView(text("① 填中继地址（https:// 开头那串；没有就点下面教程自己建）", 13, SUB, false));
        pair.addView(spacer(1, dp(4)));
        pair.addView(text("② 点「保存并连接」（钥匙自动生成，不用记）",
                13, SUB, false));
        pair.addView(spacer(1, dp(4)));
        pair.addView(text("③ 点「复制连接信息」，发给 AI。顶部变绿就是连上了", 13, SUB, false));
        pair.addView(spacer(1, dp(14)));
        pair.addView(text("中继地址", 13, SUB, true));
        pair.addView(spacer(1, dp(6)));
        baseUrlInput = input("例如 https://xxx.workers.dev",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        baseUrlInput.setText(nullToEmpty(Store.getBaseUrl(this)));
        pair.addView(glassWrap(baseUrlInput), wrapWidth());
        pair.addView(spacer(1, dp(14)));
        pair.addView(Glass.button(this, "保存并连接", v -> saveAndStart(),
                skinAccent, 0.45f, skinDark ? Color.WHITE : 0xFF1C1E24), wrapWidth());
        pair.addView(spacer(1, dp(10)));
        LinearLayout pairBtns = new LinearLayout(this);
        pairBtns.setOrientation(LinearLayout.HORIZONTAL);
        View copyBtn = Glass.button(this, "复制连接信息（发给 AI）",
                v -> copyConnectionJson());
        pairBtns.addView(copyBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pair.addView(pairBtns, wrapWidth());
        pairHint = text("", 12, SUB, false);
        pair.addView(spacer(1, dp(8)));
        pair.addView(pairHint);
        col.addView(Glass.card(this, pair, 26));

        // Safety
        col.addView(sectionTitle("急停"));
        LinearLayout safety = cardContent();
        LinearLayout killRow = new LinearLayout(this);
        killRow.setOrientation(LinearLayout.HORIZONTAL);
        killRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout killTexts = new LinearLayout(this);
        killTexts.setOrientation(LinearLayout.VERTICAL);
        killTexts.addView(text("急停开关", 16, INK, true));
        killTexts.addView(text("打开后 AI 立刻不能操作，关掉就恢复", 12, SUB, false));
        killRow.addView(killTexts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        killRow.addView(buildKillSwitch());
        safety.addView(killRow);
        col.addView(Glass.card(this, safety, 26));

        return col;
    }

    /** Step-by-step permission wizard: each row opens the right
     *  settings page; checks refresh automatically on return.
     *  Hides itself once everything is on or the user skips. */
    private LinearLayout buildWizardCard() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(sectionTitle("新手向导（开完自动打勾）"));
        LinearLayout box = cardContent();
        String[][] steps = {
            {"① 无障碍", "看屏与操控，必须开"},
            {"② Shizuku", "无 root 特权，先启动 Shizuku 再授权"},
            {"③ 悬浮窗", "审批弹窗要用到"},
            {"④ 文件访问", "读写手机存储"},
        };
        View.OnClickListener[] actions = {
            v -> safeStart(new Intent(
                    Settings.ACTION_ACCESSIBILITY_SETTINGS),
                    "打不开无障碍设置"),
            v -> onShizukuRow(),
            v -> openOverlaySettings(),
            v -> onFilesRow(),
        };
        for (int i = 0; i < steps.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(10), 0, dp(10));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            wizardSteps[i] = text("○ " + steps[i][0], 16, INK, true);
            texts.addView(wizardSteps[i]);
            texts.addView(text(steps[i][1], 12, SUB, false));
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(text("去开启 ›", 14, skinAccent, true));
            row.setClickable(true);
            row.setOnClickListener(v -> {
                if (rapid("wizard" + idx, 500)) return;
                Glass.buzz(this);
                actions[idx].onClick(v);
            });
            box.addView(row);
            if (i < steps.length - 1) box.addView(hairline());
        }
        box.addView(spacer(1, dp(8)));
        box.addView(Glass.button(this, "都开好了 / 先跳过", v -> {
            Store.setWizardDone(this, true);
            if (wizardCard != null) wizardCard.setVisibility(View.GONE);
            syncPermVisibility();
            toast("向导已收起，权限在下面「权限」里也能开");
        }), wrapWidth());
        wrap.addView(Glass.card(this, box, 26));
        if (Store.isWizardDone(this)) wrap.setVisibility(View.GONE);
        return wrap;
    }

    private void refreshWizard(boolean a11y, boolean shizuku,
                               boolean overlay, boolean files) {
        if (wizardCard == null || wizardSteps[0] == null) return;
        boolean[] done = {a11y, shizuku, overlay, files};
        String[] names = {"① 无障碍", "② Shizuku", "③ 悬浮窗", "④ 文件访问"};
        boolean all = true;
        for (int i = 0; i < 4; i++) {
            wizardSteps[i].setText((done[i] ? "✓ " : "○ ") + names[i]);
            wizardSteps[i].setTextColor(done[i] ? switchColor : INK);
            if (!done[i]) all = false;
        }
        if (all && !Store.isWizardDone(this)) {
            Store.setWizardDone(this, true);
            wizardCard.setVisibility(View.GONE);
            syncPermVisibility();
            toast("权限全开，向导完成 ✓");
        }
    }

    /** 1.2.7 首页精简：权限卡只在向导没完成时露面，
     *  全开后首页不再重复列权限（状态行可点去开）。 */
    private void syncPermVisibility() {
        boolean wizardShowing = wizardCard != null
                && wizardCard.getVisibility() == View.VISIBLE;
        int vis = (!wizardShowing && !Store.isWizardDone(this))
                ? View.VISIBLE : View.GONE;
        if (permTitleView != null) permTitleView.setVisibility(vis);
        if (permCardView != null) permCardView.setVisibility(vis);
    }

    /** Self-host relay tutorial (expandable, inside pairing card). */
    private View buildRelayTutorial() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE);
        wrap.addView(Glass.button(this,
                "没有中继？自己建一个（免费，图文教程）", v -> {
                    body.setVisibility(body.getVisibility() == View.VISIBLE
                            ? View.GONE : View.VISIBLE);
                }), wrapWidth());
        body.addView(spacer(1, dp(12)));
        body.addView(text("中继就是手机和 AI 之间的传话筒。用 Cloudflare "
                + "免费建一个属于你自己的，5 分钟，不花钱，地址和钥匙"
                + "都归你自己管。照下面做：", 13, SUB, false));
        String[] steps = {
            "① 打开 Cloudflare 控制台（下面按钮），免费注册/登录。",
            "② 左边选「Workers 和 Pages」→「创建」→「Worker」，"
                    + "名字随便起（比如 palm-relay），点「部署」。",
            "③ 点「编辑代码」，把里面原有的代码全选删掉，粘贴下面"
                    + "「一键复制中继代码」复制的内容，点右上角「部署」。",
            "④ 回到这个 Worker 的「设置」→「绑定」→「添加」→"
                    + "「Durable Object」：变量名填 RELAY，类选 Relay，保存。",
            "⑤ 「设置」→「变量和机密」加两个：PHONE_TOKEN 填下面"
                    + "「复制手机钥匙」复制的值；ADMIN_TOKEN 填下面"
                    + "「复制管理员钥匙」复制的值。保存后点「部署」生效。",
            "⑥ Worker 页面上有一串 https://…workers.dev 地址，"
                    + "复制它，填回上面「中继地址」，点「保存并连接」。",
            "⑦ 把中继地址和管理员钥匙发给 AI 那边（管理员钥匙别发给"
                    + "不相干的人，谁拿到谁就能连你的手机）。连上后顶部"
                    + "变绿点「在线」就成了。",
        };
        for (String step : steps) {
            body.addView(spacer(1, dp(8)));
            body.addView(text(step, 13, SUB, false));
        }
        body.addView(spacer(1, dp(14)));
        body.addView(Glass.button(this, "一键复制中继代码", v -> {
            copyText("palm-relay-code", RelayCode.code());
            toast("中继代码已复制，去 Cloudflare 编辑代码里粘贴");
        }), wrapWidth());
        body.addView(spacer(1, dp(10)));
        LinearLayout keys = new LinearLayout(this);
        keys.setOrientation(LinearLayout.HORIZONTAL);
        keys.addView(Glass.button(this, "复制手机钥匙", v -> {
            String token = Store.ensureToken(this);
            if (tokenInput != null) tokenInput.setText(token);
            copyText("palm-phone-token", token);
            toast("手机钥匙已复制，填到 PHONE_TOKEN");
        }), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        keys.addView(spacer(dp(10), 1));
        keys.addView(Glass.button(this, "复制管理员钥匙", v -> {
            copyText("palm-admin-token", Store.ensureAdminToken(this));
            toast("管理员钥匙已复制，填到 ADMIN_TOKEN，并发给 AI 那边");
        }), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(keys, wrapWidth());
        body.addView(spacer(1, dp(10)));
        body.addView(Glass.button(this, "打开 Cloudflare 控制台", v ->
                openUrl("https://dash.cloudflare.com/")), wrapWidth());
        body.addView(spacer(1, dp(12)));
        if (RELAY_VIDEO_URL.isEmpty()) {
            body.addView(text("视频教程：即将上线（录好后链接会放在这里，"
                    + "先照上面图文做，一样能建好）", 12, FAINT, false));
        } else {
            body.addView(Glass.button(this, "看视频教程", v ->
                    openUrl(RELAY_VIDEO_URL)), wrapWidth());
        }
        wrap.addView(body, wrapWidth());
        return wrap;
    }


    /** 1.2.7: 首页精简后挪到「我的」的次要入口。 */
    private View buildMoreCard() {
        LinearLayout box = cardContent();
        box.addView(Glass.button(this, "粘贴连接信息一键填",
                v -> pasteConnection()), wrapWidth());
        box.addView(spacer(1, dp(10)));
        box.addView(spacer(1, dp(10)));
        box.addView(Glass.button(this, "配对二维码",
                v -> showPairQr()), wrapWidth());
        box.addView(spacer(1, dp(10)));
        box.addView(text("默认极速已写死进软件：AI 不用传提速参数，"
                + "读屏增量、截图快速档、操作预读、审批一次信任默认全开。",
                13, SUB, false));
        box.addView(spacer(1, dp(8)));
        box.addView(Glass.button(this, "复制提速提示词",
                v -> {
                    copyText("palm-speed-prompt", Speed.PROMPT);
                    toast("提速提示词已复制，发给 AI 那边就行");
                }), wrapWidth());
        box.addView(spacer(1, dp(10)));
        box.addView(buildRelayTutorial(), wrapWidth());
        final LinearLayout advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        advanced.addView(spacer(1, dp(10)));
        advanced.addView(text("手机钥匙（自动生成，一般不用看；"
                + "换新钥匙后要重新复制连接信息给 AI）", 13, SUB, true));
        advanced.addView(spacer(1, dp(6)));
        tokenInput = input("保存时会自动生成",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        tokenInput.setTypeface(Typeface.MONOSPACE);
        tokenInput.setText(nullToEmpty(Store.getPhoneToken(this)));
        advanced.addView(glassWrap(tokenInput), wrapWidth());
        advanced.addView(spacer(1, dp(10)));
        advanced.addView(Glass.button(this, "换一把新钥匙", v -> {
            tokenInput.setText(generateToken());
            toast("已换新钥匙，记得点保存并连接，再复制连接信息给 AI");
        }), wrapWidth());
        box.addView(Glass.button(this, "高级设置", v ->
                advanced.setVisibility(advanced.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE)), wrapWidth());
        box.addView(advanced, wrapWidth());
        box.addView(spacer(1, dp(10)));
        box.addView(Glass.button(this, "停止服务", v -> confirmStopService(),
                RED, 0.16f, RED), wrapWidth());
        return Glass.card(this, box, 26);
    }

    // ---------------- Tools ----------------
    private LinearLayout buildToolsPage() {
        LinearLayout col = pageColumn();
        col.addView(sectionTitle("常用工具"));
        LinearLayout tools = cardContent();
        tools.addView(Glass.button(this, "测试中继能不能连上", v -> pingRelay(),
                skinAccent, 0.45f, skinDark ? Color.WHITE : 0xFF1C1E24), wrapWidth());
        tools.addView(spacer(1, dp(10)));
        tools.addView(Glass.button(this, "截图测试", v -> screenshotTest()), wrapWidth());
        tools.addView(spacer(1, dp(10)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        View refreshBtn = Glass.button(this, "刷新状态", v -> {
            refreshStatus();
            toast("状态已刷新");
        });
        row.addView(refreshBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(spacer(dp(10), 1));
        View newPairBtn = Glass.button(this, "换配对码", v -> {
            String code = String.format("%06d", random.nextInt(1_000_000));
            Store.setPairCode(this, code);
            refreshStatus();
            toast("新配对码 " + code);
        });
        row.addView(newPairBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tools.addView(row, wrapWidth());
        tools.addView(spacer(1, dp(14)));
        toolResult = text("结果会显示在这里", 13, SUB, false);
        tools.addView(toolResult);
        col.addView(Glass.card(this, tools, 26));

        col.addView(sectionTitle("内置 AI（DeepSeek 等纯聊天模型也能操作手机）"));
        col.addView(buildAiCard());

        col.addView(sectionTitle("悬浮球"));
        col.addView(buildFloatCard());

        col.addView(sectionTitle("截图预览"));
        LinearLayout preview = cardContent();
        shotPreview = new ImageView(this);
        shotPreview.setAdjustViewBounds(true);
        shotPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        shotPreview.setMinimumHeight(dp(120));
        preview.addView(shotPreview, wrapWidth());
        col.addView(Glass.card(this, preview, 26));
        return col;
    }

    // ---------------- Floating ball settings ----------------
    private View floatToggleRow(String label, String desc,
                                java.util.function.BooleanSupplier get,
                                java.util.function.Consumer<Boolean> set) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 16, INK, true));
        texts.addView(text(desc, 12, SUB, false));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pill = text(get.getAsBoolean() ? "开" : "关", 13,
                get.getAsBoolean() ? switchColor : SUB, true);
        pill.setPadding(dp(14), dp(5), dp(14), dp(5));
        pill.setContentDescription(label + "开关");
        row.addView(pill);
        row.setClickable(true);
        row.setOnClickListener(v -> {
            if (rapid("float:" + label, 400)) return;
            Glass.buzz(this);
            boolean now = !get.getAsBoolean();
            set.accept(now);
            pill.setText(now ? "开" : "关");
            pill.setTextColor(now ? switchColor : SUB);
            FloatBall.sync(this, true);
        });
        return row;
    }


    // ---------------- Built-in AI agent (1.2.6) ----------------
    private View buildAiCard() {
        LinearLayout box = cardContent();
        box.addView(text("填一个大模型的 API Key，Palm 内置智能体"
                + "循环看屏→决策→执行，纯聊天模型也能操作手机。"
                + "Key 用系统钥匙串加密存本地，不上传、不进日志；"
                + "不填 Key 不影响中继模式。", 13, SUB, false));
        box.addView(spacer(1, dp(12)));
        box.addView(text("选一家（地址/模型自动填好，都能改）",
                13, SUB, true));
        box.addView(spacer(1, dp(8)));
        aiChipLabels.clear();
        String current = Store.getAiPreset(this);
        LinearLayout row = null;
        for (int i = 0; i < AiAgent.PRESETS.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                box.addView(row, wrapWidth());
                box.addView(spacer(1, dp(8)));
            }
            final AiAgent.Preset preset = AiAgent.PRESETS[i];
            View chip = Glass.button(this,
                    (preset.id.equals(current) ? "✓ " : "")
                            + preset.name,
                    v -> selectAiPreset(preset));
            if (chip instanceof ViewGroup
                    && ((ViewGroup) chip).getChildCount() > 0
                    && ((ViewGroup) chip).getChildAt(0)
                            instanceof TextView) {
                aiChipLabels.put(preset.id,
                        (TextView) ((ViewGroup) chip).getChildAt(0));
            }
            row.addView(chip, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i % 3 != 2) {
                row.addView(spacer(dp(8), 1));
            }
        }
        aiNoteView = text(AiAgent.presetById(current).note, 12, SUB,
                false);
        box.addView(aiNoteView);
        box.addView(spacer(1, dp(10)));
        box.addView(text("接口地址（OpenAI 兼容）", 13, SUB, true));
        box.addView(spacer(1, dp(6)));
        aiBaseInput = input("https://api.deepseek.com/v1",
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_URI);
        String savedBase = Store.getAiBaseUrl(this);
        aiBaseInput.setText(savedBase.isEmpty()
                ? AiAgent.presetById(current).baseUrl : savedBase);
        box.addView(glassWrap(aiBaseInput), wrapWidth());
        box.addView(spacer(1, dp(10)));
        box.addView(text("模型", 13, SUB, true));
        box.addView(spacer(1, dp(6)));
        aiModelInput = input("deepseek-chat",
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        String savedModel = Store.getAiModel(this);
        aiModelInput.setText(savedModel.isEmpty()
                ? AiAgent.presetById(current).model : savedModel);
        box.addView(glassWrap(aiModelInput), wrapWidth());
        box.addView(spacer(1, dp(10)));
        box.addView(text(AiAgent.hasKey(this)
                ? "API Key（已保存，加密存本地；重填可更换）"
                : "API Key（加密存本地，不上传）", 13, SUB, true));
        box.addView(spacer(1, dp(6)));
        aiKeyInput = input(AiAgent.hasKey(this)
                        ? "已保存 ••••••••" : "sk-…",
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(glassWrap(aiKeyInput), wrapWidth());
        box.addView(spacer(1, dp(10)));
        LinearLayout keyRow = new LinearLayout(this);
        keyRow.setOrientation(LinearLayout.HORIZONTAL);
        View saveKeyBtn = Glass.button(this, "保存 Key",
                v -> saveAiConfig(true));
        keyRow.addView(saveKeyBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        keyRow.addView(spacer(dp(10), 1));
        View clearKeyBtn = Glass.button(this, "清除 Key", v -> {
            AiAgent.clearKey(this);
            if (aiKeyInput != null) {
                aiKeyInput.setText("");
                aiKeyInput.setHint("sk-…");
            }
            toast("Key 已清除");
        });
        keyRow.addView(clearKeyBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(keyRow, wrapWidth());
        box.addView(spacer(1, dp(14)));
        box.addView(text("让它做什么", 13, SUB, true));
        box.addView(spacer(1, dp(6)));
        aiTaskInput = input("例如：打开抖音，搜一下猫咪视频",
                InputType.TYPE_CLASS_TEXT);
        box.addView(glassWrap(aiTaskInput), wrapWidth());
        box.addView(spacer(1, dp(10)));
        LinearLayout stepRow = new LinearLayout(this);
        stepRow.setOrientation(LinearLayout.HORIZONTAL);
        stepRow.setGravity(Gravity.CENTER_VERTICAL);
        stepRow.addView(text("步数上限", 13, SUB, true));
        stepRow.addView(spacer(dp(10), 1));
        aiStepsInput = input("20", InputType.TYPE_CLASS_NUMBER);
        aiStepsInput.setText(String.valueOf(
                Store.getAiMaxSteps(this)));
        stepRow.addView(glassWrap(aiStepsInput),
                new LinearLayout.LayoutParams(dp(90),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        stepRow.addView(spacer(dp(14), 1));
        TextView visionPill = text(Store.isAiVision(this)
                ? "带截图：开" : "带截图：关", 13, SUB, true);
        visionPill.setPadding(dp(10), dp(8), dp(10), dp(8));
        visionPill.setContentDescription("AI带截图开关");
        visionPill.setClickable(true);
        visionPill.setOnClickListener(v -> {
            boolean on = !Store.isAiVision(this);
            Store.setAiVision(this, on);
            visionPill.setText(on ? "带截图：开" : "带截图：关");
            toast(on ? "每步带快速截图（视觉模型用）"
                    : "只发控件树（纯文本模型用这个）");
        });
        stepRow.addView(visionPill);
        box.addView(stepRow, wrapWidth());
        box.addView(spacer(1, dp(12)));
        LinearLayout runRow = new LinearLayout(this);
        runRow.setOrientation(LinearLayout.HORIZONTAL);
        View startBtn = Glass.button(this, "开始执行",
                v -> startAiAgent(), skinAccent, 0.45f,
                skinDark ? Color.WHITE : 0xFF1C1E24);
        runRow.addView(startBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        runRow.addView(spacer(dp(10), 1));
        View stopBtn = Glass.button(this, "停止", v -> {
            AiAgent.requestStop();
            toast("已请求停止");
        });
        runRow.addView(stopBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(runRow, wrapWidth());
        box.addView(spacer(1, dp(10)));
        aiLogView = text("智能体日志会显示在这里", 13, SUB, false);
        aiLogView.setContentDescription("AI日志");
        box.addView(aiLogView);
        return Glass.card(this, box, 26);
    }

    private void selectAiPreset(AiAgent.Preset preset) {
        Store.setAiPreset(this, preset.id);
        Store.setAiBaseUrl(this, preset.baseUrl);
        Store.setAiModel(this, preset.model);
        if (aiBaseInput != null) aiBaseInput.setText(preset.baseUrl);
        if (aiModelInput != null) aiModelInput.setText(preset.model);
        if (aiNoteView != null) aiNoteView.setText(preset.note);
        for (Map.Entry<String, TextView> e : aiChipLabels.entrySet()) {
            AiAgent.Preset p = AiAgent.presetById(e.getKey());
            e.getValue().setText((p.id.equals(preset.id) ? "✓ " : "")
                    + p.name);
        }
        toast("已选 " + preset.name);
    }

    /** 保存地址/模型/步数；Key 非空时加密保存后清空输入框。 */
    private boolean saveAiConfig(boolean toastIt) {
        try {
            if (aiBaseInput != null) {
                Store.setAiBaseUrl(this,
                        aiBaseInput.getText().toString());
            }
            if (aiModelInput != null) {
                Store.setAiModel(this,
                        aiModelInput.getText().toString());
            }
            if (aiStepsInput != null) {
                try {
                    Store.setAiMaxSteps(this, Integer.parseInt(
                            aiStepsInput.getText().toString().trim()));
                } catch (Throwable ignored) {
                }
            }
            String key = aiKeyInput == null ? ""
                    : aiKeyInput.getText().toString().trim();
            if (!key.isEmpty()) {
                if (!AiAgent.saveKey(this, key)) {
                    toast("Key 保存失败（系统钥匙串不可用），"
                            + "没有明文保存");
                    return false;
                }
                aiKeyInput.setText("");
                aiKeyInput.setHint("已保存 ••••••••");
            }
            if (toastIt) {
                toast(AiAgent.hasKey(this)
                        ? "已保存，Key 加密存本地"
                        : "已保存（还没填 Key，填了才能开始）");
            }
            return true;
        } catch (Throwable t) {
            toast("保存失败");
            return false;
        }
    }

    private void startAiAgent() {
        try {
            if (AiAgent.isRunning()) {
                toast("智能体正在跑，先点停止");
                return;
            }
            saveAiConfig(false);
            if (!AiAgent.hasKey(this)) {
                aiLog("还没填 API Key：选一家、填 Key 保存后"
                        + "再开始。不填不影响中继模式。");
                toast("先填 API Key");
                return;
            }
            String task = aiTaskInput == null ? ""
                    : aiTaskInput.getText().toString().trim();
            if (task.isEmpty()) {
                toast("先写让它做什么");
                return;
            }
            if (Store.isKill(this)) {
                toast("急停开关开着，先关掉急停");
                return;
            }
            String key = AiAgent.loadKey(this);
            if (key.isEmpty()) {
                toast("Key 读不出来，重新填一次");
                return;
            }
            String base = Store.getAiBaseUrl(this);
            String model = Store.getAiModel(this);
            int steps = Store.getAiMaxSteps(this);
            boolean vision = Store.isAiVision(this);
            aiLog("开始：" + task + "（模型 " + model
                    + "，上限 " + steps + " 步）");
            Thread thread = new Thread(() -> {
                AiAgent.run(this,
                        new AiAgent.HttpModel(base, model, key),
                        task, steps, vision,
                        new AiAgent.Listener() {
                            @Override public void onLog(String line) {
                                runOnUiThread(() -> aiLog(
                                        AiAgent.sanitize(line, key)));
                            }
                            @Override public void onDone(
                                    AiAgent.Result r) {
                                runOnUiThread(() -> toast(
                                        AiAgent.sanitize(
                                                r.summary, key)));
                            }
                        });
            }, "palm-ai-agent");
            thread.setDaemon(true);
            thread.start();
        } catch (Throwable t) {
            toast("启动失败");
        }
    }

    private void aiLog(String line) {
        try {
            if (aiLogView == null || isFinishing()
                    || isDestroyed()) return;
            String old = String.valueOf(aiLogView.getText());
            if (old.startsWith("智能体日志")) old = "";
            String next = (old.isEmpty() ? "" : old + "\n") + line;
            if (next.length() > 4000) {
                next = next.substring(next.length() - 4000);
            }
            aiLogView.setText(next);
        } catch (Throwable ignored) {
        }
    }

    private View buildFloatCard() {
        LinearLayout box = cardContent();
        box.addView(text("按住说话松开预览，单击打开状态、再单击关闭，"
                + "双击打开 Palm，可拖动贴边。大小可调，默认小号不挡视野。", 13, SUB, false));
        box.addView(floatToggleRow("悬浮球", "总开关：关掉后球不再显示",
                () -> Store.isFloatOn(this), on -> {
                    Store.setFloatOn(this, on);
                    if (on && !Settings.canDrawOverlays(this)) {
                        toast("先开悬浮窗权限，球才能显示");
                        openOverlaySettings();
                    }
                }));
        box.addView(hairline());
        box.addView(floatToggleRow("全局悬浮球",
                "开：关掉 Palm 球还在；关：只在 Palm 里显示",
                () -> Store.isFloatGlobal(this),
                on -> Store.setFloatGlobal(this, on)));
        if (PalmA11y.instance == null) {
            TextView warn = text("无障碍未开启，悬浮球不会带操控能力"
                    + "（球上会有橙色 ! 角标）", 13, RED, true);
            warn.setPadding(0, dp(8), 0, dp(2));
            box.addView(warn);
            box.addView(Glass.button(this, "去开启无障碍", v ->
                    safeStart(new Intent(
                            Settings.ACTION_ACCESSIBILITY_SETTINGS),
                            "打不开无障碍设置")), wrapWidth());
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            TextView warn = text("未授予麦克风权限，按住悬浮球无法收音",
                    13, RED, true);
            warn.setPadding(0, dp(8), 0, dp(2));
            box.addView(warn);
            box.addView(Glass.button(this, "去授权麦克风",
                    v -> onRecordRow()), wrapWidth());
        }
        box.addView(spacer(1, dp(14)));
        box.addView(text("造型", 13, SUB, true));
        box.addView(spacer(1, dp(8)));
        LinearLayout shapeRow = new LinearLayout(this);
        shapeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < FloatBall.SHAPES.length; i++) {
            final int idx = i;
            shapeRow.addView(Glass.button(this,
                    (Store.getFloatShape(this) == idx ? "✓ " : "")
                            + FloatBall.SHAPES[i],
                    v -> rebuildForTheme(() -> {
                        Store.setFloatShape(this, idx);
                        FloatBall.sync(this, true);
                    })),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i < FloatBall.SHAPES.length - 1) {
                shapeRow.addView(spacer(dp(8), 1));
            }
        }
        box.addView(shapeRow, wrapWidth());
        box.addView(spacer(1, dp(14)));
        final TextView sizeLabel = text("大小 " + Store.getFloatSize(this),
                13, SUB, true);
        box.addView(sizeLabel);
        SeekBar sizeBar = new SeekBar(this);
        sizeBar.setContentDescription("悬浮球大小");
        sizeBar.setMax(36); // 36..72dp
        sizeBar.setProgress(Store.getFloatSize(this) - 36);
        sizeBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p,
                    boolean fromUser) {
                Store.setFloatSize(MainActivity.this, p + 36);
                sizeLabel.setText("大小 " + (p + 36));
                FloatBall.sync(MainActivity.this, true);
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        box.addView(sizeBar, wrapWidth());
        final TextView alphaLabel = text(
                "透明度 " + Store.getFloatAlpha(this) + "%", 13, SUB, true);
        box.addView(alphaLabel);
        SeekBar alphaBar = new SeekBar(this);
        alphaBar.setContentDescription("悬浮球透明度");
        alphaBar.setMax(65);
        alphaBar.setProgress(Store.getFloatAlpha(this) - 35);
        alphaBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p,
                    boolean fromUser) {
                Store.setFloatAlpha(MainActivity.this, p + 35);
                alphaLabel.setText("透明度 " + (p + 35) + "%");
                FloatBall.sync(MainActivity.this, true);
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        box.addView(alphaBar, wrapWidth());
        box.addView(spacer(1, dp(8)));
        box.addView(text("颜色", 13, SUB, true));
        box.addView(spacer(1, dp(8)));
        LinearLayout colorRow = new LinearLayout(this);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < FloatBall.COLORS.length; i++) {
            final int idx = i;
            colorRow.addView(Glass.button(this,
                    (Store.getFloatColor(this) == idx ? "✓ " : "")
                            + FloatBall.COLOR_NAMES[i],
                    v -> rebuildForTheme(() -> {
                        Store.setFloatColor(this, idx);
                        FloatBall.sync(this, true);
                    }), FloatBall.COLORS[i], 0.55f, Color.WHITE),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i < FloatBall.COLORS.length - 1) {
                colorRow.addView(spacer(dp(6), 1));
            }
        }
        box.addView(colorRow, wrapWidth());
        return Glass.card(this, box, 26);
    }

    // ---------------- Mine ----------------
    private LinearLayout buildMinePage() {
        LinearLayout col = pageColumn();
        col.addView(sectionTitle("更多（一般不用）"));
        col.addView(buildMoreCard());
        col.addView(sectionTitle("主题换装"));
        col.addView(buildSkinCard());
        col.addView(sectionTitle("开发者"));
        col.addView(buildDeveloperCard());
        col.addView(sectionTitle("关于"));
        LinearLayout about = cardContent();
        about.addView(text("Palm 1.2.9", 17, INK, true));
        about.addView(spacer(1, dp(4)));
        about.addView(text("由主开发者 paomian143 自主开发：液态玻璃界面与"
                + "远程操控核心均为自写实现，仅复用第三方库 Shizuku"
                + "（Apache-2.0）与 Android 系统 API。",
                13, SUB, false));
        about.addView(spacer(1, dp(12)));
        final TextView refreshRow = text(
                "高刷新率（120/144Hz）："
                        + (Store.isHighRefresh(this) ? "开" : "关"),
                15, INK, true);
        refreshRow.setPadding(0, dp(8), 0, dp(8));
        refreshRow.setContentDescription("高刷新率开关");
        refreshRow.setClickable(true);
        refreshRow.setOnClickListener(v -> {
            boolean on = !Store.isHighRefresh(this);
            Store.setHighRefresh(this, on);
            refreshRow.setText("高刷新率（120/144Hz）："
                    + (on ? "开" : "关"));
            requestHighRefreshRate();
            toast(on ? "高帧已开（请求设备最高刷新率）"
                    : "高帧已关（系统默认）");
        });
        about.addView(refreshRow);
        col.addView(Glass.card(this, about, 26));
        col.addView(sectionTitle("缓存"));
        col.addView(buildCacheCard());
        View crash = buildCrashCard();
        if (crash != null) {
            col.addView(sectionTitle("上次闪退记录"));
            col.addView(crash);
        }
        return col;
    }

    /** If a crash was recorded, show it so it can be copied/sent. */
    private View buildCrashCard() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "crash.txt");
            if (!f.exists() || f.length() == 0) return null;
            byte[] buf = new byte[(int) Math.min(f.length(), 6000)];
            int n;
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                n = in.read(buf);
            }
            if (n <= 0) return null;
            final String body = new String(buf, 0, n, "UTF-8");
            LinearLayout box = cardContent();
            box.addView(text("把这段复制发给开发者，就能定位闪退原因：",
                    13, SUB, false));
            box.addView(spacer(1, dp(8)));
            TextView tv = text(body.length() > 1200
                    ? body.substring(0, 1200) + "…" : body, 11, SUB, false);
            tv.setTypeface(Typeface.MONOSPACE);
            box.addView(tv);
            box.addView(spacer(1, dp(10)));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(Glass.button(this, "复制闪退记录", v -> {
                copyText("palm-crash", body);
                toast("已复制");
            }), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(spacer(dp(10), 1));
            row.addView(Glass.button(this, "清除记录", v -> {
                try { f.delete(); } catch (Throwable ignored) {}
                toast("已清除，重新打开「我的」页生效");
            }), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(row, wrapWidth());
            return Glass.card(this, box, 26);
        } catch (Throwable t) {
            return null;
        }
    }

    private View buildSkinCard() {
        LinearLayout box = cardContent();
        box.addView(text("整套主题（点一下，背景、主按钮、开关、选中色一起变）",
                13, SUB, true));
        box.addView(spacer(1, dp(10)));
        for (int row = 0; row < 2; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int colI = 0; colI < 3; colI++) {
                final int idx = row * 3 + colI;
                Object[] sk = SKINS[idx];
                int[] stops = (int[]) sk[1];
                boolean dark = (Boolean) sk[3];
                String name = (skinIndex == idx ? "✓ " : "") + sk[0];
                View btn = Glass.button(this, name, v -> switchSkin(idx),
                        stops[2], 0.45f, dark ? Color.WHITE : 0xFF1C1E24);
                line.addView(btn, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (colI < 2) line.addView(spacer(dp(8), 1));
            }
            box.addView(line);
            if (row == 0) box.addView(spacer(1, dp(8)));
        }
        box.addView(spacer(1, dp(16)));
        box.addView(text("内置背景（明暗层次多，玻璃折射最明显）",
                13, SUB, true));
        box.addView(spacer(1, dp(10)));
        LinearLayout bgLine = new LinearLayout(this);
        bgLine.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < BgArt.NAMES.length; i++) {
            final int idx = SKIN_BG_FIRST + i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView thumb = new ImageView(this);
            thumb.setImageBitmap(BgArt.thumbnail(i,
                    (int[]) SKINS[idx][1], 180, 320));
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setContentDescription("内置背景 " + BgArt.NAMES[i]);
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(dp(14));
            ring.setStroke(dp(3), skinIndex == idx
                    ? skinAccent : Color.TRANSPARENT);
            thumb.setBackground(ring);
            thumb.setClipToOutline(true);
            thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(),
                            v.getHeight(), dp(14));
                }
            });
            cell.addView(thumb, new LinearLayout.LayoutParams(
                    dp(64), dp(112)));
            TextView label = text((skinIndex == idx ? "✓ " : "")
                    + BgArt.NAMES[i], 12,
                    skinIndex == idx ? skinAccent : SUB,
                    skinIndex == idx);
            label.setGravity(Gravity.CENTER);
            cell.addView(label);
            cell.setClickable(true);
            cell.setOnClickListener(v -> switchSkin(idx));
            bgLine.addView(cell, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        box.addView(bgLine, wrapWidth());
        box.addView(spacer(1, dp(16)));
        box.addView(text("背景图案（叠在背景上，默认柔和不抢眼）",
                13, SUB, true));
        box.addView(spacer(1, dp(10)));
        LinearLayout patLine = new LinearLayout(this);
        patLine.setOrientation(LinearLayout.HORIZONTAL);
        int curPattern = Store.getBgPattern(this);
        int[] patStops = (int[]) SKINS[Math.min(skinIndex,
                SKINS.length - 1)][1];
        for (int i = 0; i < BgArt.PATTERNS.length; i++) {
            final int pat = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView thumb = new ImageView(this);
            thumb.setImageBitmap(BgArt.patternThumbnail(i, patStops,
                    skinDark, 120, 200));
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setContentDescription("背景图案 " + BgArt.PATTERNS[i]);
            GradientDrawable ring = new GradientDrawable();
            ring.setCornerRadius(dp(10));
            ring.setStroke(dp(3), curPattern == i
                    ? skinAccent : Color.TRANSPARENT);
            thumb.setBackground(ring);
            thumb.setClipToOutline(true);
            thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v,
                        android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(),
                            v.getHeight(), dp(10));
                }
            });
            cell.addView(thumb, new LinearLayout.LayoutParams(
                    dp(42), dp(68)));
            TextView label = text(BgArt.PATTERNS[i], 10,
                    curPattern == i ? skinAccent : SUB,
                    curPattern == i);
            label.setGravity(Gravity.CENTER);
            cell.addView(label);
            cell.setClickable(true);
            cell.setOnClickListener(v -> rebuildForTheme(
                    () -> Store.setBgPattern(this, pat)));
            patLine.addView(cell, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        box.addView(patLine, wrapWidth());
        box.addView(spacer(1, dp(16)));
        box.addView(text("按钮 / 开关打开时的颜色（例如把绿色换成红色）",
                13, SUB, true));
        box.addView(spacer(1, dp(10)));
        LinearLayout accentLine = new LinearLayout(this);
        accentLine.setOrientation(LinearLayout.HORIZONTAL);
        accentLine.addView(Glass.button(this,
                (accentChoice < 0 ? "✓ " : "") + "跟随主题",
                v -> switchAccent(-1)),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        accentLine.addView(spacer(dp(8), 1));
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            int color = (Integer) ACCENTS[i][1];
            accentLine.addView(Glass.button(this,
                    (accentChoice == idx ? "✓ " : "") + ACCENTS[i][0],
                    v -> switchAccent(idx), color, 0.55f, skinDark ? Color.WHITE : 0xFF1C1E24),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i < 2) accentLine.addView(spacer(dp(8), 1));
        }
        box.addView(accentLine, wrapWidth());
        box.addView(spacer(1, dp(8)));
        LinearLayout accentLine2 = new LinearLayout(this);
        accentLine2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 3; i < ACCENTS.length; i++) {
            final int idx = i;
            int color = (Integer) ACCENTS[i][1];
            accentLine2.addView(Glass.button(this,
                    (accentChoice == idx ? "✓ " : "") + ACCENTS[i][0],
                    v -> switchAccent(idx), color, 0.55f, skinDark ? Color.WHITE : 0xFF1C1E24),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i < ACCENTS.length - 1) accentLine2.addView(spacer(dp(8), 1));
        }
        box.addView(accentLine2, wrapWidth());
        box.addView(spacer(1, dp(8)));
        LinearLayout preview = new LinearLayout(this);
        preview.setOrientation(LinearLayout.HORIZONTAL);
        preview.setGravity(Gravity.CENTER_VERTICAL);
        preview.addView(text("预览：开关打开是这个颜色", 13, SUB, false),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Glass previewTrack = new Glass(this, 999f);
        previewTrack.setTint(switchColor, 0.55f);
        previewTrack.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        previewTrack.setFrost(0.15f);
        Glass previewKnob = new Glass(this, 999f);
        previewKnob.setTint(Color.WHITE, 0.85f);
        FrameLayout.LayoutParams knobLp = new FrameLayout.LayoutParams(
                dp(28), dp(28), Gravity.CENTER_VERTICAL | Gravity.END);
        knobLp.rightMargin = dp(2);
        previewTrack.addView(previewKnob, knobLp);
        preview.addView(previewTrack,
                new LinearLayout.LayoutParams(dp(54), dp(32)));
        box.addView(preview, wrapWidth());
        box.addView(spacer(1, dp(16)));
        box.addView(text("自定义颜色（点一个色块，整套皮肤换成这个颜色）",
                13, SUB, true));
        box.addView(spacer(1, dp(10)));
        // Swatch grid: 8 hues x 3 depths + a neutral row. Tapping a
        // block derives the whole skin (background tints, accent,
        // switch colour) from that colour; the picked block gets a
        // ring + check.
        float[] hues = {4f, 28f, 48f, 95f, 150f, 200f, 255f, 325f};
        float[][] satVal = {{0.42f, 0.98f}, {0.68f, 0.92f}, {0.85f, 0.72f}};
        for (int rI = 0; rI < satVal.length; rI++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int cI = 0; cI < hues.length; cI++) {
                int color = Color.HSVToColor(new float[]{
                        hues[cI], satVal[rI][0], satVal[rI][1]});
                line.addView(swatchView(color),
                        new LinearLayout.LayoutParams(0, dp(38), 1f));
                if (cI < hues.length - 1) line.addView(spacer(dp(6), 1));
            }
            box.addView(line, wrapWidth());
            box.addView(spacer(1, dp(6)));
        }
        LinearLayout neutrals = new LinearLayout(this);
        neutrals.setOrientation(LinearLayout.HORIZONTAL);
        int[] neutralColors = {0xFF8E8E93, 0xFF636366, 0xFF48484A,
                0xFF2C2C2E, 0xFF8A6D4B, 0xFFB08968, 0xFF5E503F,
                0xFF1C1E24};
        for (int i = 0; i < neutralColors.length; i++) {
            neutrals.addView(swatchView(neutralColors[i]),
                    new LinearLayout.LayoutParams(0, dp(38), 1f));
            if (i < neutralColors.length - 1) {
                neutrals.addView(spacer(dp(6), 1));
            }
        }
        box.addView(neutrals, wrapWidth());
        // Always reserve this line's height: appearing only for
        // custom colour used to grow the card and shove every
        // row below down (the swatch-row sink/jump).
        box.addView(spacer(1, dp(8)));
        TextView customNote = text("✓ 正在用自定义颜色", 13,
                skinAccent, true);
        customNote.setHeight(dp(20));
        if (skinIndex != SKIN_CUSTOM_COLOR) customNote.setAlpha(0f);
        box.addView(customNote);
        box.addView(spacer(1, dp(16)));
        box.addView(text("文字颜色（自适应会按背景明暗自动选）",
                13, SUB, true));
        box.addView(spacer(1, dp(10)));
        LinearLayout textLine = new LinearLayout(this);
        textLine.setOrientation(LinearLayout.HORIZONTAL);
        String[] textNames = {"自适应", "深色字", "浅色字"};
        int[] textVals = {-1, 0, 1};
        for (int i = 0; i < 3; i++) {
            final int val = textVals[i];
            textLine.addView(Glass.button(this,
                    (textColorChoice == val ? "✓ " : "") + textNames[i],
                    v -> switchTextColor(val)),
                    new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i < 2) textLine.addView(spacer(dp(8), 1));
        }
        box.addView(textLine, wrapWidth());
        box.addView(spacer(1, dp(14)));
        box.addView(Glass.button(this, skinIndex == SKIN_CUSTOM
                ? "✓ 自定义背景图（点按换图）" : "相册选图做背景", v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.setType("image/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(intent, 7101);
            } catch (Throwable t) {
                toast("打不开相册");
            }
        }), wrapWidth());
        return Glass.card(this, box, 26);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != 7101 || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        // Copy off the main thread: a large photo copy here froze /
        // ANR-crashed the UI.
        new Thread(() -> {
            boolean ok = false;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 java.io.OutputStream out = new java.io.FileOutputStream(
                         new java.io.File(getFilesDir(), "bg-pending.jpg"))) {
                if (in == null) throw new java.io.IOException("no stream");
                byte[] buf = new byte[8192];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 20L * 1024 * 1024) {
                        throw new java.io.IOException("image too large");
                    }
                    out.write(buf, 0, n);
                }
                ok = total > 0;
            } catch (Throwable ignored) {
            }
            final boolean done = ok;
            handler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (done) {
                    showCropPage();
                } else {
                    toast("背景图读取失败");
                }
            });
        }, "palm-bg-copy").start();
    }

    /** One tappable colour block in the custom-colour grid. */
    private View swatchView(final int color) {
        TextView block = new TextView(this);
        boolean selected = skinIndex == SKIN_CUSTOM_COLOR
                && (customColor | 0xFF000000) == (color | 0xFF000000);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(12));
        bg.setColor(color | 0xFF000000);
        // Constant stroke width + check glyph (transparent when
        // unselected): selection must never change row height.
        bg.setStroke(dp(3), selected
                ? (luminance(color) > 0.6f ? 0xFF1C1E24 : Color.WHITE)
                : Color.TRANSPARENT);
        block.setText("✓");
        block.setTextColor(selected
                ? (luminance(color) > 0.6f ? 0xFF1C1E24 : Color.WHITE)
                : Color.TRANSPARENT);
        block.setTextSize(16);
        block.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        block.setGravity(Gravity.CENTER);
        block.setIncludeFontPadding(false);
        block.setBackground(bg);
        block.setClickable(true);
        block.setFocusable(true);
        block.setContentDescription("自定义颜色");
        block.setOnClickListener(v -> {
            if (rapid("swatch", 300)) return;
            Glass.buzz(this);
            switchCustomColor(color);
        });
        return block;
    }

    // ---------------- Background crop page ----------------
    /** Crop view: drag to position, pinch or slider to zoom.
     *  The frame is the whole view (portrait screen aspect). */
    private class CropView extends View {
        Bitmap bmp;
        float scale = 1f, minScale = 1f, offX, offY;
        private float lastX, lastY;
        private final ScaleGestureDetector pinch =
                new ScaleGestureDetector(MainActivity.this,
                        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            @Override
                            public boolean onScale(ScaleGestureDetector d) {
                                setScale(scale * d.getScaleFactor(),
                                        d.getFocusX(), d.getFocusY());
                                return true;
                            }
                        });
        CropView(Bitmap bmp) {
            super(MainActivity.this);
            this.bmp = bmp;
            setContentDescription("背景裁剪");
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (bmp != null && w > 0 && h > 0) {
                minScale = Math.max(w / (float) bmp.getWidth(),
                        h / (float) bmp.getHeight());
                if (scale < minScale) scale = minScale;
                clampOff();
            }
        }
        void setScale(float ns, float fx, float fy) {
            ns = Math.max(minScale, Math.min(minScale * 4f, ns));
            float k = ns / scale;
            offX = fx - (fx - offX) * k;
            offY = fy - (fy - offY) * k;
            scale = ns;
            clampOff();
            invalidate();
        }
        void setZoomFraction(float f) {
            setScale(minScale * (1f + f * 3f),
                    getWidth() / 2f, getHeight() / 2f);
        }
        float zoomFraction() {
            return minScale <= 0 ? 0
                    : Math.max(0f, Math.min(1f,
                            (scale / minScale - 1f) / 3f));
        }
        private void clampOff() {
            if (bmp == null) return;
            float dw = bmp.getWidth() * scale;
            float dh = bmp.getHeight() * scale;
            offX = Math.max(getWidth() - dw, Math.min(0f, offX));
            offY = Math.max(getHeight() - dh, Math.min(0f, offY));
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bmp == null) return;
            canvas.drawColor(0xFF101216);
            canvas.save();
            canvas.translate(offX, offY);
            canvas.scale(scale, scale);
            canvas.drawBitmap(bmp, 0, 0, null);
            canvas.restore();
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            pinch.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX(); lastY = e.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!pinch.isInProgress() && e.getPointerCount() == 1) {
                        offX += e.getX() - lastX;
                        offY += e.getY() - lastY;
                        clampOff();
                        invalidate();
                    }
                    lastX = e.getX(); lastY = e.getY();
                    return true;
                default:
                    return true;
            }
        }
        /** Source rect currently framed by the view. */
        android.graphics.Rect sourceRect() {
            int x = Math.max(0, Math.round(-offX / scale));
            int y = Math.max(0, Math.round(-offY / scale));
            int w = Math.min(bmp.getWidth() - x,
                    Math.round(getWidth() / scale));
            int h = Math.min(bmp.getHeight() - y,
                    Math.round(getHeight() / scale));
            return new android.graphics.Rect(x, y, x + w, y + h);
        }
    }

    private void showCropPage() {
        try {
            java.io.File pending =
                    new java.io.File(getFilesDir(), "bg-pending.jpg");
            android.graphics.BitmapFactory.Options bounds =
                    new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(
                    pending.getPath(), bounds);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= 1440
                    || bounds.outHeight / (sample * 2) >= 1440) {
                sample *= 2;
            }
            android.graphics.BitmapFactory.Options opts =
                    new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            final Bitmap bmp = android.graphics.BitmapFactory.decodeFile(
                    pending.getPath(), opts);
            if (bmp == null) { toast("背景图读取失败"); return; }
            showCropDialog(bmp);
        } catch (Throwable t) {
            toast("背景图读取失败");
        }
    }

    private void showCropDialog(final Bitmap bmp) {
        final CropView crop = new CropView(bmp);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(8));
        box.addView(text("拖动选位置，双指或滑杆缩放大小", 14, INK, true));
        box.addView(spacer(1, dp(10)));
        int cropH = root != null && root.getHeight() > 0
                ? (int) (root.getHeight() * 0.58f) : dp(520);
        box.addView(crop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, cropH));
        box.addView(spacer(1, dp(8)));
        final SeekBar zoom = new SeekBar(this);
        zoom.setContentDescription("背景缩放");
        zoom.setMax(100);
        zoom.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(
                            SeekBar sb, int progress, boolean fromUser) {
                        if (fromUser) crop.setZoomFraction(progress / 100f);
                    }
                    @Override public void onStartTrackingTouch(SeekBar sb) {}
                    @Override public void onStopTrackingTouch(SeekBar sb) {}
                });
        box.addView(zoom, wrapWidth());
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("选背景位置和大小")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("就用这块", null)
                .create();
        dialog.setOnShowListener(d -> dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        android.graphics.Rect r = crop.sourceRect();
                        Bitmap out = Bitmap.createBitmap(bmp, r.left, r.top,
                                Math.max(1, r.width()),
                                Math.max(1, r.height()));
                        // Cap stored background at 1440px wide.
                        if (out.getWidth() > 1440) {
                            float k = 1440f / out.getWidth();
                            out = Bitmap.createScaledBitmap(out, 1440,
                                    Math.max(1, Math.round(
                                            out.getHeight() * k)), true);
                        }
                        try (java.io.OutputStream os =
                                new java.io.FileOutputStream(new java.io.File(
                                        getFilesDir(), "bg-custom.jpg"))) {
                            out.compress(Bitmap.CompressFormat.JPEG, 88, os);
                        }
                        new java.io.File(getFilesDir(),
                                "bg-pending.jpg").delete();
                        dialog.dismiss();
                        switchSkin(SKIN_CUSTOM);
                        toast("背景已换");
                    } catch (Throwable t) {
                        toast("裁剪保存失败");
                    }
                }));
        dialog.show();
    }

    // ---------------- Cache ----------------
    private long dirSize(java.io.File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) sum += dirSize(k);
        return sum;
    }

    private long cacheBytes() {
        return dirSize(getCacheDir())
                + dirSize(new java.io.File(getFilesDir(), "bg-pending.jpg"));
    }

    private String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024f);
        return String.format("%.1f MB", b / 1048576f);
    }

    /** Cache cap: over 20MB, delete oldest cache files first. */
    private void trimCache() {
        try {
            long cap = 20L * 1024 * 1024;
            java.io.File dir = getCacheDir();
            java.io.File[] kids = dir == null ? null : dir.listFiles();
            if (kids == null) return;
            java.util.Arrays.sort(kids, (a, b) ->
                    Long.compare(a.lastModified(), b.lastModified()));
            long total = cacheBytes();
            for (java.io.File k : kids) {
                if (total <= cap) break;
                long len = dirSize(k);
                if (k.delete()) total -= len;
            }
        } catch (Throwable ignored) {}
    }

    private View buildCacheCard() {
        LinearLayout box = cardContent();
        final TextView sizeView = text(
                "图片/临时缓存占用：" + fmtBytes(cacheBytes())
                        + "（背景图本身不算缓存，不会被清）",
                13, SUB, false);
        box.addView(sizeView);
        box.addView(spacer(1, dp(10)));
        box.addView(Glass.button(this, "清理缓存", v -> {
            try {
                java.io.File dir = getCacheDir();
                java.io.File[] kids = dir == null ? null : dir.listFiles();
                if (kids != null) {
                    for (java.io.File k : kids) deleteRec(k);
                }
                new java.io.File(getFilesDir(), "bg-pending.jpg").delete();
                lastShotBitmap = null;
                if (shotPreview != null) shotPreview.setImageBitmap(null);
                sizeView.setText("图片/临时缓存占用："
                        + fmtBytes(cacheBytes())
                        + "（背景图本身不算缓存，不会被清）");
                toast("缓存已清理");
            } catch (Throwable t) {
                toast("清理失败");
            }
        }), wrapWidth());
        return Glass.card(this, box, 26);
    }

    private void deleteRec(java.io.File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            java.io.File[] kids = f.listFiles();
            if (kids != null) for (java.io.File k : kids) deleteRec(k);
        }
        f.delete();
    }

    private View buildDeveloperCard() {
        LinearLayout dev = cardContent();
        dev.addView(infoRow("主开发者", "paomian143", null));
        dev.addView(hairline());
        dev.addView(infoRow("抖音主页", "抖音号 66069276737", v -> openUrl(
                "https://v.douyin.com/jY5JlYhu_dU/")));
        dev.addView(hairline());
        dev.addView(infoRow("GitHub 仓库", "paomian143/Palm", v -> openUrl(
                "https://github.com/paomian143/Palm")));
        dev.addView(hairline());
        dev.addView(infoRow("检查更新", "当前 1.2.9", v -> checkUpdate()));
        updateStatus = text("", 12, SUB, false);
        updateStatus.setPadding(dp(2), dp(2), dp(2), dp(6));
        dev.addView(updateStatus);
        dev.addView(hairline());
        dev.addView(infoRow("开源许可证", "查看", v -> {
            if (licenseView != null) {
                licenseView.setVisibility(
                        licenseView.getVisibility() == View.VISIBLE
                                ? View.GONE : View.VISIBLE);
            }
        }));
        // License text lives in the page on glass with theme ink:
        // a system dialog paired white text with a white background
        // in dark themes (unreadable). In-page can never mismatch.
        licenseView = text(
                "Palm 本体\n"
                + "由主开发者 paomian143 自主开发，界面与远程操控核心"
                + "均为自写实现。\n\n"
                + "Shizuku（第三方库）\n"
                + "Copyright \u00a9 RikkaApps\n"
                + "Licensed under the Apache License, Version 2.0.\n"
                + "http://www.apache.org/licenses/LICENSE-2.0\n\n"
                + "液态玻璃效果为自写 AGSL 实现，设计思路参考公开的"
                + "液态玻璃视觉效果，未包含 AndroidLiquidGlass 等"
                + "第三方玻璃库的代码。\n\n"
                + "底部透镜弹簧动画思路参考 LiquidDock"
                + "（allenyelger-hash，Apache-2.0），为自写实现、"
                + "按三页签重新校准，未包含其代码。\n\n"
                + "其余功能仅使用 Android 系统 API。",
                13, INK, false);
        licenseView.setLineSpacing(0, 1.3f);
        licenseView.setPadding(0, dp(10), 0, dp(4));
        licenseView.setVisibility(View.GONE);
        dev.addView(licenseView);
        return Glass.card(this, dev, 26);
    }

    // ---------------- Bottom capsule nav ----------------
    // Reference behaviour: a dark, translucent floating capsule; the
    // selected item is a clear glass lens taller than the capsule
    // (overflowing top/bottom) that magnifies and refracts whatever
    // scrolls beneath it. Dragging grows/stretches the lens with a
    // chromatic fringe; release springs it into place and it settles.
    private View buildBottomNav() {
        navHolder = new FrameLayout(this);
        navHolder.setPadding(dp(26), 0, dp(26), navBarHeight() + dp(6));
        navHolder.setClipChildren(false);
        navHolder.setClipToPadding(false);

        // Whole bar is clear glass (no black, no milky fog): almost
        // no white wash; the content beneath shows through, blurred
        // by the low-res strip capture + whole-face frost in shader.
        navGlass = new Glass(this, 999f);
        navGlass.setTint(Color.WHITE, skinDark ? 0.008f : 0.015f);
        navGlass.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        navGlass.setFrost(0.70f); // clear glass: light blur only, no fog
        navGlass.setUseLiveBackdrop(true);
        navGlass.setElevation(0f); // no shadow arc on glass
        FrameLayout.LayoutParams capLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58),
                Gravity.CENTER_VERTICAL);
        navHolder.addView(navGlass, capLp);

        // Selected lens: clear, strong refraction + magnification.
        navLens = new Glass(this, 999f);
        navLens.setTint(Color.WHITE, skinDark ? 0.006f : 0.010f);
        navLens.setOptics(12f, 6.5f, 0.06f, 1.04f, 0.02f, 0.14f, 0.04f);
        navLens.setFrost(0.25f); // lens clearer than the bar
        navLens.setUseLiveBackdrop(true);
        navLens.setElevation(0f); // z by add order: glass < lens < items
        FrameLayout.LayoutParams lensLp = new FrameLayout.LayoutParams(
                dp(68), dp(48), Gravity.CENTER_VERTICAL | Gravity.START);
        navHolder.addView(navLens, lensLp);

        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.HORIZONTAL);
        items.setPadding(dp(5), 0, dp(5), 0);
        String[] names = {"主页", "工具", "我的"};
        for (int i = 0; i < 3; i++) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            NavIcon icon = new NavIcon(this, i);
            navIcons[i] = icon;
            item.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
            TextView label = text(names[i], 10.5f, INK, true);
            label.setGravity(Gravity.CENTER);
            navLabels[i] = label;
            item.addView(label);
            navItems[i] = item;
            items.addView(item, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        items.setElevation(0f); // added last, sits above the lens
        FrameLayout.LayoutParams itemsLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58),
                Gravity.CENTER_VERTICAL);
        navHolder.addView(items, itemsLp);

        navHolder.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            float capsuleW = (r - l) - dp(52);
            if (capsuleW <= 0) return;
            navSegW = (capsuleW - dp(10)) / 3f;
            navLensW = Math.min(navSegW - dp(28), dp(76));
            navBaseX = dp(5) + (navSegW - navLensW) / 2f;
            ViewGroup.LayoutParams lp = navLens.getLayoutParams();
            if (lp.width != (int) navLensW) {
                lp.width = (int) navLensW;
                navLens.setLayoutParams(lp);
            }
            if (!navDragging) {
                navLens.setTranslationX(navBaseX + currentPage * navSegW);
            }
        });
        navHolder.setOnTouchListener(this::onNavTouch);
        navHighlight = -1;
        updateNavLabels();
        return navHolder;
    }

    /** Draggable lens: follows finger, grows/stretches, springs home. */
    private boolean onNavTouch(View v, MotionEvent event) {
      try {
        if (navSegW <= 0 || navLens == null) return true;
        float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                navDragging = true;
                navSpringGen++;
                navLensVel = 0f;
                navLastMoveAt = android.os.SystemClock.uptimeMillis();
                navLastX = x;
                navLens.animate().cancel();
                navLens.setPress(1f, true);
                // Long-press: after a short hold the lens wrinkles
                // like pressed gel and swells a touch more.
                handler.postDelayed(navWrinkleHold, 200);
                // Press-lift: lens swells like a droplet picked up
                // (3-tab calibration: wider slots, grow more).
                navLens.animate().scaleX(1.13f).scaleY(1.10f)
                        .setDuration(170)
                        .setInterpolator(new OvershootInterpolator(1.6f))
                        .start();
                moveLensTo(x);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                float dx = x - navLastX;
                navLastX = x;
                long nowMove = android.os.SystemClock.uptimeMillis();
                long dtMs = Math.max(1, nowMove - navLastMoveAt);
                navLastMoveAt = nowMove;
                navLensVel = 0.65f * navLensVel
                        + 0.35f * (dx * 1000f / dtMs);
                moveLensTo(x);
                // Area-preserving strain: faster drag stretches
                // the lens wider and thinner, like pulled gel.
                float strain = Math.min(0.16f,
                        Math.abs(navLensVel) / dp(2600));
                float stretch = 1.13f * (1f + strain);
                navLens.setScaleX(stretch);
                navLens.setScaleY(1.10f / (float) Math.sqrt(1f + strain));
                // Switch page before release once the lens centre
                // crosses a slot midpoint (LiquidDock-style).
                int nearest = (int) clamp(Math.round(
                        (navLens.getTranslationX() - navBaseX)
                                / navSegW), 0, 2);
                if (nearest != currentPage) {
                    selectPage(nearest, true);
                }
                // Drag speed feeds the fold: faster = deeper wrinkle.
                if (Math.abs(dx) > dp(6)) navLens.setWrinkle(
                        Math.min(1f, 0.45f + Math.abs(dx) / dp(60)), true);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                navDragging = false;
                handler.removeCallbacks(navWrinkleHold);
                navLens.setPress(0f, true);
                navLens.setWrinkle(0f, true);
                int index = (int) clamp(Math.round(
                        (navLens.getTranslationX() - navBaseX) / navSegW), 0, 2);
                if (index != currentPage) Glass.buzz(this);
                selectPage(index, true);
                springLensTo(navBaseX + index * navSegW, navLensVel);
                navLens.animate().scaleX(1f).scaleY(1f)
                        .setDuration(420)
                        .setInterpolator(new OvershootInterpolator(1.2f))
                        .start();
                scheduleCapture();
                return true;
            }
            default:
                return true;
        }
      } catch (Throwable t) {
        navDragging = false;
        return true;
      }
    }

    private final Runnable navWrinkleHold = () -> {
        if (navDragging && navLens != null) {
            navLens.setWrinkle(1f, true);
            navLens.animate().scaleX(1.09f).scaleY(1.07f)
                    .setDuration(320)
                    .setInterpolator(new OvershootInterpolator(1.4f))
                    .start();
            Glass.buzz(this);
        }
    };

    /** Exact damped-spring lens travel (own implementation,
     *  3-tab calibrated: omega 13.5 rad/s, zeta 0.72 -- one soft
     *  overshoot, settles ~450ms; drag velocity carries over). */
    private void springLensTo(float targetX, float velocity) {
        if (navLens == null) return;
        final int gen = ++navSpringGen;
        final float[] pos = {navLens.getTranslationX()};
        final float[] vel = {velocity};
        final long[] last = {android.os.SystemClock.uptimeMillis()};
        Runnable step = new Runnable() {
            @Override public void run() {
                if (gen != navSpringGen || navDragging
                        || navLens == null) return;
                long now = android.os.SystemClock.uptimeMillis();
                float dt = Math.min(0.05f,
                        Math.max(0.001f, (now - last[0]) / 1000f));
                last[0] = now;
                double omega = 13.5, zeta = 0.72;
                double x0 = pos[0] - targetX, v0 = vel[0];
                double wd = omega * Math.sqrt(1 - zeta * zeta);
                double e = Math.exp(-zeta * omega * dt);
                double cos = Math.cos(wd * dt), sin = Math.sin(wd * dt);
                double b = (v0 + zeta * omega * x0) / wd;
                double x1 = e * (x0 * cos + b * sin);
                double v1 = e * ((b * wd - zeta * omega * x0) * cos
                        - (x0 * wd + zeta * omega * b) * sin);
                pos[0] = (float) (targetX + x1);
                vel[0] = (float) v1;
                navLens.setTranslationX(pos[0]);
                if (Math.abs(x1) < 0.6 && Math.abs(v1) < 12) {
                    navLens.setTranslationX(targetX);
                    return;
                }
                handler.postDelayed(this, frameIntervalMs());
            }
        };
        handler.post(step);
    }

    private void moveLensTo(float fingerX) {
        // fingerX is in holder coords; lens layout left already sits
        // at holder padding dp(26), translation is relative to that.
        float tx = clamp(fingerX - dp(26) - navLensW / 2f,
                navBaseX, navBaseX + navSegW * 2);
        navLens.setTranslationX(tx);
        int nearest = (int) clamp(Math.round((tx - navBaseX) / navSegW), 0, 2);
        if (nearest != navHighlight) {
            highlightNavLabel(nearest);
            Glass.buzz(this); // tick as the lens crosses each item
        }
    }

    private void highlightNavLabel(int index) {
        navHighlight = index;
        for (int i = 0; i < 3; i++) {
            boolean sel = i == index;
            int color = sel ? skinAccent : INK;
            navLabels[i].setTextColor(color);
            navIcons[i].setColor(color);
            if (navItems[i] != null) {
                navItems[i].animate()
                        .scaleX(sel ? 1.06f : 1f)
                        .scaleY(sel ? 1.06f : 1f)
                        .setDuration(190)
                        .setInterpolator(new OvershootInterpolator(1.2f))
                        .start();
            }
        }
    }

    private void updateNavLabels() {
        highlightNavLabel(currentPage);
    }

    private void selectPage(int index, boolean animate) {
        index = (int) clamp(index, 0, 2);
        int from = currentPage;
        currentPage = index;
        updateNavLabels();
        if (navLens != null && navSegW > 0 && !navDragging) {
            navLens.animate().cancel();
            springLensTo(navBaseX + index * navSegW, 0f);
            if (!navDragging && from != index) {
                // Tap: lens swells while travelling, then settles.
                navLens.setPress(1f, true);
                final int pressGen = ++navPressGen;
                navLens.animate().scaleX(1.04f).scaleY(1.02f)
                        .setDuration(200).withEndAction(() -> {
                            if (pressGen != navPressGen || navDragging) return;
                            navLens.setPress(0f, true);
                            navLens.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(300)
                                    .setInterpolator(new OvershootInterpolator(1.2f))
                                    .start();
                        }).start();
            }
        }
        handler.removeCallbacks(captureSettle);
        capturePending = true;
        handler.postDelayed(captureSettle, 380);
        if (from == index) return;
        final int gen = ++pageAnimGen;
        long nowSel = android.os.SystemClock.uptimeMillis();
        // Rapid page tapping: skip animation entirely and settle
        // instantly -- stacked fade animations are what left an
        // invisible page on top intercepting touches.
        boolean fast = nowSel - lastSelectAt < 260;
        lastSelectAt = nowSel;
        for (ElasticScrollView pv : pages) {
            if (pv != null) {
                pv.cancelElastic(true);
                pv.animate().cancel();
            }
        }
        View incoming = pages[index];
        View outgoing = pages[from];
        if (incoming == null || outgoing == null) return;
        // Root cause of "back on home, vertical scroll stuck":
        // pages are stacked home(0) < tools(1) < mine(2). Coming
        // back to home, the outgoing page sits ABOVE home; if its
        // fade-out end-action was cancelled/stale (rapid switch,
        // backgrounding mid-animation), it stayed VISIBLE at
        // alpha 0 and swallowed every touch -- home looked fine
        // but would not scroll until something hid that page.
        // Fixes: incoming always brought to front, every other
        // page hidden immediately, and a deterministic settle
        // timer (not just the animation end-action) hides all
        // non-current pages.
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == null || i == index || i == from) continue;
            pages[i].setVisibility(View.GONE);
            pages[i].setTranslationX(0);
            pages[i].setAlpha(1f);
        }
        incoming.setTranslationX(0);
        incoming.setAlpha(1f);
        outgoing.setTranslationX(0);
        outgoing.setAlpha(1f);
        incoming.setVisibility(View.VISIBLE);
        incoming.bringToFront();
        if (animate && !fast && root != null && root.getWidth() > 0) {
            pageAnimUntil = nowSel + 340;
            float dir = index > from ? 1f : -1f;
            incoming.setTranslationX(dir * root.getWidth() * 0.22f);
            incoming.setAlpha(0f);
            incoming.animate().translationX(0).alpha(1f).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator()).start();
            outgoing.animate().translationX(-dir * root.getWidth() * 0.12f)
                    .alpha(0f).setDuration(240)
                    .withEndAction(() -> settlePages(gen)).start();
            handler.postDelayed(() -> settlePages(gen), 360);
        } else {
            pageAnimUntil = 0;
            outgoing.setVisibility(View.GONE);
            outgoing.setTranslationX(0);
            outgoing.setAlpha(1f);
        }
    }

    /** Deterministic page settle: only the current page may stay
     *  visible/touchable, whatever happened to the animations. */
    private void settlePages(int gen) {
        if (gen != pageAnimGen) return;
        pageAnimUntil = 0;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == null) continue;
            if (i == currentPage) {
                pages[i].setVisibility(View.VISIBLE);
                pages[i].setTranslationX(0);
                pages[i].setAlpha(1f);
                pages[i].bringToFront();
            } else {
                pages[i].animate().cancel();
                pages[i].setVisibility(View.GONE);
                pages[i].setTranslationX(0);
                pages[i].setAlpha(1f);
                pages[i].cancelElastic(true);
            }
        }
    }

    /** Self-heal before any touch: if no page animation is
     *  running, no non-current page may be visible. */
    private void healPages() {
        if (android.os.SystemClock.uptimeMillis() < pageAnimUntil) return;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == null) continue;
            if (i == currentPage) {
                if (pages[i].getVisibility() != View.VISIBLE
                        || pages[i].getAlpha() < 0.99f) {
                    pages[i].animate().cancel();
                    pages[i].setVisibility(View.VISIBLE);
                    pages[i].setAlpha(1f);
                    pages[i].setTranslationX(0);
                }
                ViewGroup parent = (ViewGroup) pages[i].getParent();
                if (parent != null && parent.indexOfChild(pages[i])
                        != parent.getChildCount() - 1) {
                    pages[i].bringToFront();
                }
            } else if (pages[i].getVisibility() == View.VISIBLE) {
                pages[i].animate().cancel();
                pages[i].setVisibility(View.GONE);
                pages[i].setAlpha(1f);
                pages[i].setTranslationX(0);
                pages[i].cancelElastic(true);
            }
        }
    }

    /** Stroke icons (home / gear / person), tinted like the labels. */
    private static class NavIcon extends View {
        private final int type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        NavIcon(Context context, int type) {
            super(context);
            this.type = type;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(0xFFF2F4F7);
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float u = Math.min(getWidth(), getHeight()) / 24f;
            if (u <= 0) return;
            paint.setStrokeWidth(1.9f * u);
            path.reset();
            if (type == 0) { // home
                path.moveTo(4f * u, 11f * u);
                path.lineTo(12f * u, 4.5f * u);
                path.lineTo(20f * u, 11f * u);
                path.moveTo(6.5f * u, 9.5f * u);
                path.lineTo(6.5f * u, 19.5f * u);
                path.lineTo(17.5f * u, 19.5f * u);
                path.lineTo(17.5f * u, 9.5f * u);
                canvas.drawPath(path, paint);
                canvas.drawLine(12f * u, 19.5f * u, 12f * u, 14.5f * u, paint);
            } else if (type == 1) { // gear
                canvas.drawCircle(12f * u, 12f * u, 3.4f * u, paint);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    canvas.drawLine(
                            (float) (12 + 5.2 * Math.cos(a)) * u,
                            (float) (12 + 5.2 * Math.sin(a)) * u,
                            (float) (12 + 7.6 * Math.cos(a)) * u,
                            (float) (12 + 7.6 * Math.sin(a)) * u, paint);
                }
                canvas.drawCircle(12f * u, 12f * u, 5.2f * u, paint);
            } else { // person
                canvas.drawCircle(12f * u, 8f * u, 3.8f * u, paint);
                path.moveTo(4.5f * u, 20f * u);
                path.quadTo(12f * u, 13.5f * u, 19.5f * u, 20f * u);
                canvas.drawPath(path, paint);
            }
        }
    }

    // Horizontal swipe anywhere (except the nav capsule) switches pages.
    private float swipeDownX, swipeDownY;
    private boolean swipeInNav;
    private int pendingSwipeTarget = -1;

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
      try {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                try { healPages(); } catch (Throwable ignored) {}
                swipeDownX = event.getRawX();
                swipeDownY = event.getRawY();
                swipeInNav = false;
                if (navHolder != null) {
                    int[] loc = new int[2];
                    navHolder.getLocationOnScreen(loc);
                    swipeInNav = event.getRawY() >= loc[1]
                            && event.getRawY() <= loc[1] + navHolder.getHeight();
                }
                break;
            }
            case MotionEvent.ACTION_UP: {
                if (!swipeInNav) {
                    float dx = event.getRawX() - swipeDownX;
                    float dy = event.getRawY() - swipeDownY;
                    if (Math.abs(dx) > dp(72)
                            && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                        int target = currentPage + (dx < 0 ? 1 : -1);
                        if (target >= 0 && target < 3) {
                            pendingSwipeTarget = target;
                        }
                    }
                }
                break;
            }
            default:
                break;
        }
      } catch (Throwable ignored) {}
        boolean handled = super.dispatchTouchEvent(event);
        // Switch pages only AFTER the UP was delivered to the
        // outgoing page: switching first meant the outgoing
        // ScrollView got its UP while already displaced/hidden,
        // leaving its drag/fling state wedged for the return.
        if (pendingSwipeTarget >= 0
                && event.getActionMasked() == MotionEvent.ACTION_UP) {
            int target = pendingSwipeTarget;
            pendingSwipeTarget = -1;
            Glass.buzz(this);
            selectPage(target, true);
        }
        int act = event.getActionMasked();
        if (act == MotionEvent.ACTION_UP
                || act == MotionEvent.ACTION_CANCEL
                || act == MotionEvent.ACTION_OUTSIDE) {
            // Whatever consumed the gesture (nav, button, swipe),
            // a displaced page must spring home -- never wait for
            // the next tap to unstick.
            for (ElasticScrollView pv : pages) {
                if (pv != null) {
                    try { pv.onGestureEnd(); } catch (Throwable ignored) {}
                }
            }
        }
        return handled;
    }

    // ==================================================================
    // Rows & small builders
    // ==================================================================
    private LinearLayout pageColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(6), dp(18),
                dp(96) + navBarHeight() + dp(72));
        return col;
    }

    private ElasticScrollView page(LinearLayout content) {
        ElasticScrollView scroll = new ElasticScrollView();
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> scheduleCapture());
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private void onElasticChanged(ElasticScrollView page) {
        // Glass samples the backdrop at its window position; the
        // elastic transform moves it, so redraw glass and keep the
        // nav strip glued to the displaced content.
        Glass.refreshAll();
        if (pages[currentPage] == page) scheduleCapture();
    }

    /**
     * Q-elastic overscroll, deliberately simple (1.2.1 rewrite).
     *
     * <p>The previous design (scale/pivot stretch + ValueAnimator
     * spring + watchdog state machine) kept wedging stretched
     * until the next tap. This version has exactly one moving
     * part: while the page is displaced, a main-looper Handler
     * ticks every 16ms and spring-decays the displacement to
     * zero. No animator to cancel, no finger-state to lose, no
     * View.postDelayed (which stalls when a page is GONE /
     * detached). Displacement only, no scale transform.
     *
     * <p>While a finger is actively touching (event within the
     * last second) the tick holds position; a lost UP/CANCEL
     * therefore self-heals within ~1s, and a normal release
     * springs home immediately with a ~12% overshoot wobble.
     */
    private class ElasticScrollView extends ScrollView {
        private float rawOver;      // undamped excess px (+ = pulled down at top)
        private float displayOver;  // damped displacement on screen
        private float velocity;     // spring velocity, px per tick
        private boolean touching;
        private long lastTouchAt;
        private boolean ticking;
        private long lastTickAt;
        private final Handler handler =
                new Handler(Looper.getMainLooper());

        private final Runnable tick = () -> {
            lastTickAt = android.os.SystemClock.uptimeMillis();
            try {
                if (Math.abs(rawOver) < 2.5f
                        && Math.abs(velocity) < 6f) {
                    rawOver = 0f;
                    velocity = 0f;
                    applyElastic();
                    ticking = false;
                    scheduleCapture();
                    return;
                }
                // 1.2.2: holding a pull-down still >1s is normal;
                // the old 1s timeout sprang the page up under the
                // finger, then the next MOVE re-displaced it --
                // looked stuck/jittering at the top. Activity-level
                // UP/CANCEL handling makes a truly lost UP rare;
                // 4s is only a last-resort self-heal.
                boolean held = touching
                        && android.os.SystemClock.uptimeMillis()
                                - lastTouchAt < 4000;
                if (!held) {
                    // 1.2.3: faster, smoother spring (~140ms to
                    // settle, ~3% overshoot, no judder tail) so
                    // even a wedged page snaps home immediately.
                    // dt-scaled: same feel at 60/120/144Hz.
                    float f = Math.max(0.25f, Math.min(3f,
                            frameIntervalMs() / 16.67f));
                    velocity += (-0.30f * rawOver
                            - 0.64f * velocity) * f;
                    rawOver += velocity * f;
                    applyElastic();
                }
            } catch (Throwable ignored) {
                rawOver = 0f;
                velocity = 0f;
                try { applyElastic(); } catch (Throwable ignored2) {}
                ticking = false;
                return;
            }
            handler.postDelayed(this.tick, frameIntervalMs());
        };

        private void ensureTicking() {
            // Watchdog: if the tick chain was somehow lost while
            // the flag stayed set, restart it instead of wedging
            // displaced until the next tap.
            if (ticking && android.os.SystemClock.uptimeMillis()
                    - lastTickAt > 150) {
                handler.removeCallbacks(tick);
                ticking = false;
            }
            if (!ticking && (rawOver != 0f || velocity != 0f)) {
                ticking = true;
                lastTickAt = android.os.SystemClock.uptimeMillis();
                handler.postDelayed(tick, frameIntervalMs());
            }
        }

        ElasticScrollView() {
            super(MainActivity.this);
            setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            if (Build.VERSION.SDK_INT >= 31) {
                try { setEdgeEffectColor(Color.TRANSPARENT); }
                catch (Throwable ignored) {}
            }
        }

        float elasticDisplay() { return displayOver; }

        void cancelElastic(boolean reset) {
            touching = false;
            velocity = 0f;
            if (reset) {
                rawOver = 0f;
                applyElastic();
            } else {
                ensureTicking();
            }
        }

        /** Gesture ended somewhere in the activity: spring home. */
        void onGestureEnd() {
            touching = false;
            ensureTicking();
        }

        void ensureSettled() {
            if (!touching) ensureTicking();
        }

        private float damp(float raw) {
            float max = dp(72); // 1.2.2: 118dp left a huge blank gap
            return Math.signum(raw) * max
                    * (1f - (float) Math.exp(
                            -Math.abs(raw) / (max * 1.15f)));
        }

        private void applyElastic() {
            displayOver = damp(rawOver);
            View child = getChildAt(0);
            if (child != null) {
                child.setTranslationY(displayOver);
                child.setScaleX(1f);
                child.setScaleY(1f);
            }
            onElasticChanged(this);
        }

        @Override
        protected boolean overScrollBy(int deltaX, int deltaY,
                int scrollX, int scrollY, int scrollRangeX,
                int scrollRangeY, int maxOverScrollX,
                int maxOverScrollY, boolean isTouchEvent) {
            try {
                if (!isTouchEvent) {
                    // 1.2.3 ROOT-CAUSE FIX (home/mine stuck on the
                    // wall, tools fine): fling/computeScroll calls
                    // this with deltaY = scrollerCurrY - mScrollY.
                    // mScrollY stays clamped at the edge (we never
                    // let it overscroll), so while the scroller is
                    // beyond the edge deltaY is the FULL overshoot
                    // offset every frame, not an increment. The old
                    // code accumulated it (rawOver -= excess), so
                    // every frame re-pinned the page at max stretch
                    // and fought the spring for the whole fling +
                    // springback; only a tap (which aborts the
                    // scroller) let it bounce home. The tools page
                    // is short -- no scroll range, no fling momentum
                    // -- so it never hit this path; home/mine are
                    // long and fling into the edge. Fix: map the
                    // scroller overshoot ABSOLUTELY (set, never
                    // accumulate); as the scroller springs back the
                    // displacement follows it to zero.
                    int proposed = scrollY + deltaY;
                    int clamped = (int) clamp(proposed, 0, scrollRangeY);
                    if (clamped != scrollY) super.scrollTo(0, clamped);
                    float overshoot = proposed - clamped;
                    float cap = dp(120);
                    rawOver = clamp(-overshoot, -cap, cap);
                    velocity = 0f;
                    applyElastic();
                    ensureTicking();
                    return overshoot != 0f;
                }
                float remaining = deltaY;
                if (remaining == 0f) return false;
                // Pushing back consumes the stretch first.
                if (rawOver != 0f
                        && Math.signum(remaining)
                                == Math.signum(rawOver)) {
                    float consume = Math.min(Math.abs(rawOver),
                            Math.abs(remaining));
                    rawOver -= Math.signum(rawOver) * consume;
                    remaining -= Math.signum(remaining) * consume;
                    velocity = 0f;
                    applyElastic();
                    ensureTicking();
                    if (remaining == 0f) return true;
                }
                int proposed = scrollY + Math.round(remaining);
                int clamped = (int) clamp(proposed, 0, scrollRangeY);
                int actual = clamped - scrollY;
                if (actual != 0) super.scrollTo(0, clamped);
                float excess = remaining - actual;
                if (excess != 0f) {
                    // Fling excess must not accumulate frame after
                    // frame against the spring (page hung displaced
                    // at the top); cap it much lower than touch.
                    float cap = dp(320);
                    rawOver = clamp(rawOver - excess, -cap, cap);
                    velocity = 0f;
                    applyElastic();
                    ensureTicking();
                    return true; // hit barrier: clear velocity
                }
                return false;
            } catch (Throwable t) {
                rawOver = 0f;
                velocity = 0f;
                try { applyElastic(); } catch (Throwable ignored) {}
                return super.overScrollBy(deltaX, deltaY, scrollX,
                        scrollY, scrollRangeX, scrollRangeY,
                        maxOverScrollX, maxOverScrollY, isTouchEvent);
            }
        }

        @Override
        public void fling(int velocityY) {
            // Already at the edge and flinging further out: the
            // scroller would spend its whole overscroll+springback
            // beyond the edge feeding displacement. Just spring
            // the elastic home instead.
            try {
                View child = getChildAt(0);
                int range = child == null ? 0 : Math.max(0,
                        child.getHeight()
                                - (getHeight() - getPaddingTop()
                                        - getPaddingBottom()));
                if ((getScrollY() <= 0 && velocityY < 0)
                        || (getScrollY() >= range && velocityY > 0)) {
                    touching = false;
                    ensureTicking();
                    return;
                }
            } catch (Throwable ignored) {}
            super.fling(velocityY);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            lastTouchAt = android.os.SystemClock.uptimeMillis();
            if (action == MotionEvent.ACTION_DOWN
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                touching = true;
                velocity = 0f; // catch mid-bounce
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                ensureTicking();
            }
            try {
                return super.dispatchTouchEvent(event);
            } catch (Throwable t) {
                touching = false;
                ensureTicking();
                return true;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            touching = false;
            rawOver = 0f;
            velocity = 0f;
            handler.removeCallbacks(tick);
            ticking = false;
            try { applyElastic(); } catch (Throwable ignored) {}
            super.onDetachedFromWindow();
        }
    }

    private LinearLayout cardContent() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(16), dp(18), dp(16));
        return col;
    }

    private TextView sectionTitle(String title) {
        TextView tv = text(title, 13, SUB, true);
        tv.setPadding(dp(8), dp(18), 0, dp(8));
        tv.setLetterSpacing(0.06f);
        return tv;
    }

    private View statusRow(String key, String label, String desc) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        View d = dot(9, FAINT);
        statusDots.put(key, d);
        row.addView(d);
        row.addView(spacer(dp(12), 1));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 15, INK, true));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = text("—", 14, SUB, true);
        statusValues.put(key, value);
        row.addView(value);
        if ("a11y".equals(key)) {
            row.setOnClickListener(v -> safeStart(new Intent(
                    Settings.ACTION_ACCESSIBILITY_SETTINGS),
                    "打不开无障碍设置"));
        } else if ("shizuku".equals(key)) {
            row.setOnClickListener(v -> onShizukuRow());
        }
        return row;
    }

    private View permRow(String key, String label, String desc,
                         View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 16, INK, true));
        texts.addView(text(desc, 12, SUB, false));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pill = text("未开启", 12, SUB, true);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        permPills.put(key, pill);
        row.addView(pill);
        row.addView(spacer(dp(6), 1));
        row.addView(text("›", 20, FAINT, false));
        row.setOnClickListener(v -> {
            if (rapid("perm:" + label, 600)) return;
            Glass.buzz(this);
            onClick.onClick(v);
        });
        return row;
    }

    private View infoRow(String label, String value, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        row.addView(text(label, 16, INK, true),
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(text(value, 14, SUB, false));
        if (onClick != null) {
            row.addView(spacer(dp(6), 1));
            row.addView(text("›", 20, FAINT, false));
            row.setOnClickListener(v -> {
                if (rapid("info:" + label, 500)) return;
                Glass.buzz(this);
                onClick.onClick(v);
            });
        }
        return row;
    }

    private EditText input(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(FAINT);
        et.setTextColor(INK);
        et.setTextSize(15);
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        et.setBackgroundColor(Color.TRANSPARENT);
        return et;
    }

    /** Wrap a field in the same clear glass as the bottom bar. */
    private View glassWrap(View inner) {
        Glass glass = new Glass(this, 16f);
        glass.setTint(Color.WHITE, Glass.defaultTintAlpha);
        glass.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        glass.setFrost(0.15f);
        glass.setElevation(0f);
        glass.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return glass;
    }

    /** iOS-style glass switch: on-colour follows the theme choice. */
    private View buildKillSwitch() {
        killSwitch = new FrameLayout(this);
        killTrack = new Glass(this, 999f);
        killTrack.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        killTrack.setFrost(0.15f);
        killSwitch.addView(killTrack,
                new FrameLayout.LayoutParams(dp(54), dp(32)));
        killKnob = new Glass(this, 999f);
        killKnob.setTint(Color.WHITE, 0.85f);
        killKnob.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        killKnob.setFrost(0.15f);
        FrameLayout.LayoutParams knobLp = new FrameLayout.LayoutParams(
                dp(28), dp(28), Gravity.CENTER_VERTICAL | Gravity.START);
        knobLp.leftMargin = dp(2);
        killSwitch.addView(killKnob, knobLp);
        killSwitch.setOnClickListener(v -> {
            if (rapid("kill", 400)) return;
            Glass.buzz(this);
            boolean now = !Store.getKill(this);
            Store.setKill(this, now);
            // 1.2.7: 同悬浮球，急停不断连接，解除即恢复。
            if (!now) {
                Store.setServiceWanted(this, true);
                try { LinkService.start(this); } catch (Throwable ignored) {}
            }
            PalmWidget.refreshAll(this);
            toast(now ? "急停已打开，AI 不能操作" : "急停已解除");
            updateKillUi(true);
            refreshStatus();
        });
        updateKillUi(false);
        return killSwitch;
    }

    private void updateKillUi(boolean animate) {
        if (killTrack == null || killKnob == null) return;
        boolean on = Store.getKill(this);
        killTrack.setTint(on ? switchColor : 0xFFD8DBE0, on ? 0.55f : 0.35f);
        float tx = on ? dp(22) : 0;
        if (animate) {
            killKnob.animate().translationX(tx).setDuration(240)
                    .setInterpolator(new OvershootInterpolator(1.4f)).start();
        } else {
            killKnob.setTranslationX(tx);
        }
    }

    // ==================================================================
    // Status / permissions
    // ==================================================================
    private void ensurePairCode() {
        String code = Store.getPairCode(this);
        if (code == null || code.trim().isEmpty()) {
            code = String.format("%06d", random.nextInt(1_000_000));
            Store.setPairCode(this, code);
        }
    }

    private void refreshStatus() {
      long nowR = android.os.SystemClock.uptimeMillis();
      if (nowR - lastRefreshAt < 200) return;
      lastRefreshAt = nowR;
      // First launch: keep Shizuku binder IPC + permission probes
      // off the very first frame; status fills in a beat later.
      if (android.os.SystemClock.uptimeMillis() < firstStatusAt) {
          handler.removeCallbacks(refreshLoop);
          handler.postDelayed(refreshLoop, 380);
          return;
      }
      try {
        boolean ws = false;
        try {
            ws = LinkService.wsActive;
        } catch (Throwable ignored) {
        }
        boolean a11y = PalmA11y.instance != null;
        boolean shizuku = shizukuAlive();
        boolean shizukuGranted = shizuku && shizukuGranted();

        setDot(onlineDot, ws ? switchColor : FAINT);
        setStatus("online", ws ? "在线" : "离线", ws ? switchColor : SUB);
        setStatus("service", ws ? "运行中" : "未连接", ws ? switchColor : SUB);
        setDot(statusDots.get("service"), ws ? switchColor : FAINT);
        setStatus("a11y", a11y ? "已开启"
                : Engine.a11yFaulted(this) ? "故障·恢复中" : "未开启",
                a11y ? switchColor : SUB);
        setDot(statusDots.get("a11y"), a11y ? switchColor : FAINT);
        setStatus("shizuku",
                shizukuGranted ? "已授权" : (shizuku ? "待授权" : "未运行"),
                shizukuGranted ? switchColor : SUB);
        setDot(statusDots.get("shizuku"), shizukuGranted ? switchColor : FAINT);

        if (pairCodeView != null) {
            String code = Store.getPairCode(this);
            pairCodeView.setText(code == null || code.isEmpty() ? "------" : code);
        }
        setPill("a11y", a11y);
        setPill("shizuku", shizukuGranted);
        setPill("files", hasFilesAccess());
        setPill("overlay", Settings.canDrawOverlays(this));
        setPill("record", checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED);
        refreshWizard(a11y, shizukuGranted,
                Settings.canDrawOverlays(this), hasFilesAccess());
        if (a11y) {
            if (!Store.wasA11yOn(this)) Store.setA11yWasOn(this, true);
            a11yReminderShown = false;
        } else if (Store.wasA11yOn(this) && !a11yReminderShown
                && !Store.getBaseUrl(this).isEmpty()) {
            // Overlay update switched accessibility off: say so once.
            a11yReminderShown = true;
            toast("无障碍被系统关了，去主页向导第一步重新打开");
        }
        updateKillUi(false);
        if (pairHint != null) {
            pairHint.setText(ws ? "✓ 已连上（顶部绿点「在线」）。"
                    + "还没把连接信息给 AI 的话，点上面复制发过去。"
                    : "还没连上：填好中继地址后点「保存并连接」，"
                    + "再复制连接信息给 AI。");
            pairHint.setTextColor(ws ? switchColor : SUB);
        }
      } catch (Throwable t) {
        android.util.Log.e("Palm", "refreshStatus failed", t);
      }
    }

    private void setStatus(String key, String value, int color) {
        TextView tv = statusValues.get(key);
        if (tv != null) {
            tv.setText(value);
            tv.setTextColor(color);
        }
    }

    private void setPill(String key, boolean granted) {
        TextView pill = permPills.get(key);
        if (pill == null) return;
        String label = granted ? "已开启" : "未开启";
        Object tag = pill.getTag();
        String stateKey = label + "|" + switchColor + "|" + skinDark;
        if (stateKey.equals(tag)) return;
        pill.setTag(stateKey);
        pill.setText(label);
        pill.setTextColor(granted ? switchColor : SUB);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(999));
        bg.setColor(granted ? withAlpha(switchColor, 38) : (skinDark ? 0x26FFFFFF : 0x1A1C1E24));
        pill.setBackground(bg);
    }

    /** startActivity that can never crash the UI. */
    private void safeStart(Intent intent, String failToast) {
        try {
            startActivity(intent);
        } catch (Throwable t) {
            toast(failToast);
        }
    }

    private boolean hasFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    // Shizuku via reflection: no compile-time coupling, graceful absence.
    private Object shizukuCall(String method, Class<?>[] types, Object... args)
            throws Exception {
        Class<?> clazz = Class.forName("rikka.shizuku.Shizuku");
        Method m = clazz.getMethod(method, types);
        return m.invoke(null, args);
    }

    private boolean shizukuAlive() {
        try {
            Object r = shizukuCall("pingBinder", new Class<?>[0]);
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean shizukuGranted() {
        try {
            Object r = shizukuCall("checkSelfPermission", new Class<?>[0]);
            return r instanceof Integer
                    && (Integer) r == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void onShizukuRow() {
        if (shizukuAlive() && !shizukuGranted()) {
            try {
                shizukuCall("requestPermission",
                        new Class<?>[]{int.class}, 0);
                toast("已向 Shizuku 请求授权");
                return;
            } catch (Throwable ignored) {
            }
        }
        Intent launch = getPackageManager()
                .getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch != null) {
            safeStart(launch, "打不开 Shizuku");
        } else {
            toast("未找到 Shizuku，请先安装并启动它");
        }
    }

    /** 1.2.9: 无障碍被系统关、或假开故障（开关开着服务已死）
     *  时，打开 Palm 自动用 Shizuku 恢复，不用手关手开。
     *  只恢复用户曾经开过的。 */
    private void healA11yIfNeeded() {
        if (!Store.wasA11yOn(this) || PalmA11y.instance != null) {
            return;
        }
        new Thread(() -> {
            boolean ok = Engine.ensureA11yViaShizuku(this);
            runOnUiThread(() -> {
                toast(ok ? "无障碍已自动恢复"
                        : "无障碍被系统关了，点状态行手动重开");
                try { refreshStatus(); } catch (Throwable ignored) {}
            });
        }, "palm-a11y-heal").start();
    }

    /** 保活引导：电池不优化（系统弹窗）+ 自启动/锁定后台说明。
     *  ColorOS 强杀时软件自己救不回来，这三样是真解法。 */
    private void onBatteryRow() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(
                    getPackageName())) {
                toast("电池已不优化。再把 Palm 在后台卡片里锁定、"
                        + "自启动打开，就最稳");
                try {
                    safeStart(new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())),
                            "打不开应用设置");
                } catch (Throwable ignored) {}
                return;
            }
            Intent intent = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            safeStart(intent, "打不开电池设置");
            toast("选允许。再锁定后台卡片+开自启动");
        } catch (Throwable t) {
            toast("打不开电池设置，去设置里搜 Palm 电池");
        }
    }

    private void onFilesRow() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                safeStart(intent, "打不开文件访问设置");
                return;
            } catch (Throwable ignored) {
            }
            try {
                safeStart(new Intent(
                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        "打不开文件访问设置");
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            requestPermissions(
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 41);
        } catch (Throwable ignored) {}
    }

    private void openOverlaySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            safeStart(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                    "打不开悬浮窗设置");
        }
    }

    private void onRecordRow() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            toast("录音权限已开启");
            return;
        }
        boolean asked = false;
        try {
            asked = getSharedPreferences("palm_ui", MODE_PRIVATE)
                    .getBoolean("asked_record", false);
        } catch (Throwable ignored) {}
        if (!asked) {
            getSharedPreferences("palm_ui", MODE_PRIVATE).edit()
                    .putBoolean("asked_record", true).apply();
            try {
                requestPermissions(
                        new String[]{Manifest.permission.RECORD_AUDIO}, 42);
            } catch (Throwable ignored) {}
        } else {
            // Already asked once: send the user to app settings instead.
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            safeStart(intent, "打不开应用设置");
        }
    }

    // ==================================================================
    // Actions
    // ==================================================================
    private void saveAndStart() {
      if (rapid("save", 800)) return;
      try {
        String baseUrl = baseUrlInput == null || baseUrlInput.getText() == null
                ? "" : baseUrlInput.getText().toString().trim();
        String token = tokenInput == null || tokenInput.getText() == null
                ? "" : tokenInput.getText().toString().trim();
        // Be forgiving: spaces, missing https://, trailing slash.
        baseUrl = baseUrl.replace(" ", "");
        if (!baseUrl.isEmpty() && !baseUrl.contains("://")) {
            baseUrl = "https://" + baseUrl;
        }
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        if (baseUrl.isEmpty() || !baseUrl.contains(".")) {
            toast("先填中继地址（https:// 开头的那串，没有就向给你 Palm 的人要）");
            if (baseUrlInput != null) baseUrlInput.requestFocus();
            return;
        }
        if (token.isEmpty()) {
            // Auto-generate the phone key: user never has to invent one.
            token = generateToken();
            if (tokenInput != null) tokenInput.setText(token);
        }
        Store.setBaseUrl(this, baseUrl);
        Store.setPhoneToken(this, token);
        if (baseUrlInput != null) baseUrlInput.setText(baseUrl);
        if (Store.getKill(this)) {
            toast("已保存，但急停开着，服务未启动（关掉下面急停开关再点保存）");
            return;
        }
        Store.setServiceWanted(this, true);
        LinkService.start(this);
        PalmWidget.refreshAll(this);
        toast("已保存，正在连接…连上后顶部变绿点「在线」");
        handler.postDelayed(this::refreshStatus, 800);
        handler.postDelayed(this::refreshStatus, 2500);
      } catch (Throwable t) {
        toast("保存失败：" + t.getMessage());
      }
    }

    private String generateToken() {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private void copyConnectionJson() {
        try {
            String baseUrl = baseUrlInput != null && baseUrlInput.getText() != null
                    ? baseUrlInput.getText().toString().trim() : "";
            if (baseUrl.isEmpty()) baseUrl = nullToEmpty(Store.getBaseUrl(this));
            if (!baseUrl.isEmpty() && !baseUrl.contains("://")) {
                baseUrl = "https://" + baseUrl;
            }
            String token = tokenInput != null && tokenInput.getText() != null
                    ? tokenInput.getText().toString().trim() : "";
            if (token.isEmpty()) token = nullToEmpty(Store.getPhoneToken(this));
            if (token.isEmpty()) {
                token = generateToken();
                if (tokenInput != null) tokenInput.setText(token);
            }
            if (!baseUrl.isEmpty()) Store.setBaseUrl(this, baseUrl);
            Store.setPhoneToken(this, token);
            // One-line string the AI side auto-parses (same payload
            // as the pairing QR code).
            copyText("palm-connection", Pair.encode(baseUrl, token,
                    nullToEmpty(Store.getPairCode(this)),
                    Store.ensureAdminToken(this)));
            toast(baseUrl.isEmpty()
                    ? "已复制，但中继地址还是空的，先填地址再复制一次"
                    : "连接信息已复制，去 AI 那边粘贴就行");
        } catch (Throwable t) {
            toast("复制失败：" + t.getMessage());
        }
    }

    /** Paste a connection string copied from the AI side, fill + save. */
    private void pasteConnection() {
        try {
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            CharSequence clip = cm != null && cm.hasPrimaryClip()
                    && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip().getItemCount() > 0
                    ? cm.getPrimaryClip().getItemAt(0).coerceToText(this) : null;
            if (clip == null || clip.toString().trim().isEmpty()) {
                toast("剪贴板是空的，先复制连接信息再点这里");
                return;
            }
            String[] parsed = Pair.decode(clip.toString());
            if (parsed == null) {
                toast("剪贴板里不是连接信息，检查复制的内容");
                return;
            }
            String baseUrl = parsed[0];
            String token = parsed[1];
            if (baseUrl.isEmpty() && token.isEmpty()) {
                toast("剪贴板里不是连接信息，检查复制的内容");
                return;
            }
            if (!baseUrl.isEmpty() && baseUrlInput != null) {
                baseUrlInput.setText(baseUrl);
            }
            if (!token.isEmpty() && tokenInput != null) {
                tokenInput.setText(token);
            }
            toast("已填好，正在保存并连接…");
            saveAndStart();
        } catch (Throwable t) {
            toast("粘贴内容看不懂，请确认复制的是整段连接信息");
        }
    }

    /** Pairing QR from the user's own filled-in config only. */
    private void showPairQr() {
        if (rapid("pairqr", 600)) return;
        try {
            String baseUrl = baseUrlInput != null
                    && baseUrlInput.getText() != null
                    ? baseUrlInput.getText().toString().trim() : "";
            if (baseUrl.isEmpty()) baseUrl = nullToEmpty(Store.getBaseUrl(this));
            if (!baseUrl.isEmpty() && !baseUrl.contains("://"))
                baseUrl = "https://" + baseUrl;
            String token = tokenInput != null
                    && tokenInput.getText() != null
                    ? tokenInput.getText().toString().trim() : "";
            if (token.isEmpty()) token = Store.ensureToken(this);
            if (baseUrl.isEmpty()) {
                toast("先填中继地址，再显示二维码");
                return;
            }
            String payload = Pair.encode(baseUrl, token,
                    nullToEmpty(Store.getPairCode(this)),
                    Store.ensureAdminToken(this));
            Bitmap qr = Qr.toBitmap(payload, dp(260));
            if (qr == null) {
                toast("连接信息太长，二维码生成失败，用复制连接信息吧");
                return;
            }
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(dp(20), dp(16), dp(20), dp(8));
            ImageView img = new ImageView(this);
            img.setImageBitmap(qr);
            img.setContentDescription("配对二维码");
            box.addView(img, new LinearLayout.LayoutParams(dp(260), dp(260)));
            TextView hint = text("让 AI 那边扫这个码，自动填中继地址和钥匙。\n"
                    + "二维码含你的钥匙，别发给不相干的人。",
                    13, SUB, false);
            hint.setGravity(Gravity.CENTER);
            box.addView(hint);
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("配对二维码")
                    .setView(box)
                    .setPositiveButton("关闭", null)
                    .show();
            styleDialog(dialog);
        } catch (Throwable t) {
            toast("二维码生成失败：" + t.getMessage());
        }
    }

    /** Check GitHub for a newer Palm; download + install in-app. */
    private void checkUpdate() {
        if (updateBusy) return;
        updateBusy = true;
        if (updateStatus != null) updateStatus.setText("正在检查更新…");
        Update.check(this, (info, error) -> {
            updateBusy = false;
            if (isFinishing() || isDestroyed()) return;
            int cur = Update.currentVersionCode(this);
            String curName = Update.currentVersionName(this);
            if (info == null) {
                if (updateStatus != null) updateStatus.setText(
                        "检查失败（网络？）：" + error);
                toast("检查更新失败，稍后再试");
                return;
            }
            if (info.versionCode <= cur) {
                if (updateStatus != null) updateStatus.setText(
                        "已是最新版 " + curName);
                toast("已是最新版 " + curName);
                return;
            }
            if (updateStatus != null) updateStatus.setText(
                    "有新版 " + info.versionName + "（当前 " + curName + "）");
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("有新版 Palm " + info.versionName)
                    .setMessage((info.notes == null || info.notes.isEmpty()
                            ? "覆盖安装，配对和设置都保留。"
                            : info.notes)
                            + "\n\n现在下载安装？")
                    .setNegativeButton("稍后", null)
                    .setPositiveButton("下载安装", (d, w) -> downloadUpdate(info))
                    .show();
            styleDialog(dialog);
        });
    }

    private void downloadUpdate(Update.Info info) {
        if (updateBusy) return;
        updateBusy = true;
        if (updateStatus != null) updateStatus.setText("正在下载… 0%");
        Update.download(this, info, new Update.DownloadCallback() {
            @Override public void onProgress(int percent) {
                if (updateStatus != null)
                    updateStatus.setText("正在下载… " + percent + "%");
            }
            @Override public void onDone(java.io.File apk, String error) {
                updateBusy = false;
                if (apk == null) {
                    if (updateStatus != null)
                        updateStatus.setText("下载失败：" + error);
                    toast("下载失败：" + error);
                    return;
                }
                if (updateStatus != null)
                    updateStatus.setText("下载完成，正在打开安装…");
                if (!Update.install(MainActivity.this, apk)) {
                    if (updateStatus != null) updateStatus.setText(
                            "请先允许 Palm 安装应用，再点检查更新");
                    toast("先在设置里允许安装，再回来点检查更新");
                }
            }
        });
    }

    private void confirmStopService() {
        if (isFinishing() || isDestroyed() || stopDialogShowing) return;
        stopDialogShowing = true;
        try {
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("停止服务？")
                    .setMessage("远程连接会立即断开，直到你重新保存并连接。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("停止", (d, which) -> {
                        Store.setServiceWanted(this, false);
                        LinkService.stop(this);
                        PalmWidget.refreshAll(this);
                        toast("服务已停止");
                        handler.postDelayed(this::refreshStatus, 400);
                    })
                    .show();
            dialog.setOnDismissListener(d -> stopDialogShowing = false);
            styleDialog(dialog);
        } catch (Throwable ignored) { stopDialogShowing = false; }
    }

    /** Pair dialog background/text explicitly for light AND dark
     *  themes (system defaults paired white text on white). */
    private void styleDialog(AlertDialog dialog) {
        try {
            if (dialog.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(20));
                bg.setColor(skinDark ? 0xFF1E232C : 0xFFFFFFFF);
                dialog.getWindow().setBackgroundDrawable(bg);
            }
            int titleId = getResources().getIdentifier(
                    "alertTitle", "id", "android");
            View title = titleId > 0 ? dialog.findViewById(titleId) : null;
            if (title instanceof TextView) ((TextView) title).setTextColor(INK);
            TextView message = dialog.findViewById(android.R.id.message);
            if (message != null) message.setTextColor(SUB);
            android.widget.Button pos = dialog.getButton(
                    AlertDialog.BUTTON_POSITIVE);
            if (pos != null) pos.setTextColor(RED);
            android.widget.Button neg = dialog.getButton(
                    AlertDialog.BUTTON_NEGATIVE);
            if (neg != null) neg.setTextColor(skinAccent);
        } catch (Throwable ignored) {}
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            copyText("palm-link", url);
            toast("打不开浏览器，链接已复制");
        }
    }

    /** Reachability check against the relay root (never /poll: that
     *  would steal a queued command). */
    private void pingRelay() {
        if (pingInFlight) return;
        String baseUrl = nullToEmpty(Store.getBaseUrl(this)).trim();
        if (baseUrl.isEmpty()) {
            baseUrl = baseUrlInput.getText().toString().trim();
        }
        if (baseUrl.isEmpty()) {
            toolResult.setText("先在主页「连接 AI」里填中继地址并保存");
            return;
        }
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        final String url = baseUrl + "/";
        final String token = nullToEmpty(Store.getPhoneToken(this));
        toolResult.setText("正在测试中继能不能连上…");
        pingInFlight = true;
        new Thread(() -> {
            long start = System.currentTimeMillis();
            String result;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setRequestMethod("GET");
                if (!token.isEmpty()) conn.setRequestProperty("X-Token", token);
                int code = conn.getResponseCode();
                try (InputStream in = code >= 400
                        ? conn.getErrorStream() : conn.getInputStream()) {
                    if (in != null) {
                        byte[] buf = new byte[512];
                        // Drain a little so the connection closes cleanly.
                        while (in.read(buf) > 0) {
                            // discard
                        }
                    }
                }
                long ms = System.currentTimeMillis() - start;
                result = "✓ 中继能连上（HTTP " + code + "，" + ms + " ms）";
            } catch (Throwable t) {
                long ms = System.currentTimeMillis() - start;
                result = "✗ 中继连不上（" + ms + " ms）：检查地址对不对、网络通不通 · " + t.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
            final String text = result;
            handler.post(() -> { pingInFlight = false; if (!isFinishing() && !isDestroyed() && toolResult != null) toolResult.setText(text); });
        }, "palm-ping").start();
    }

    private void screenshotTest() {
        if (shotInFlight) return;
        Object service = PalmA11y.instance;
        if (service == null) {
            toolResult.setText("无障碍服务未开启，先去主页权限里打开");
            return;
        }
        toolResult.setText("截图中…");
        shotInFlight = true;
        new Thread(() -> {
            String result;
            Bitmap bitmap = null;
            try {
                Method m = service.getClass().getMethod("screenshot");
                Object r = m.invoke(service);
                if (r instanceof Bitmap) {
                    bitmap = (Bitmap) r;
                    result = "截图成功 · " + bitmap.getWidth()
                            + "×" + bitmap.getHeight();
                } else {
                    result = "截图已触发（无预览返回）";
                }
            } catch (NoSuchMethodException e) {
                result = "截图接口尚未就绪（PalmA11y.screenshot 缺失）";
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                result = "截图失败：" + cause.getMessage();
            }
            final String text = result;
            final Bitmap bmp = bitmap;
            handler.post(() -> {
                shotInFlight = false;
                if (isFinishing() || isDestroyed()) return;
                if (toolResult != null) toolResult.setText(text);
                if (bmp != null && shotPreview != null) {
                    Bitmap old = lastShotBitmap;
                    lastShotBitmap = bmp;
                    shotPreview.setImageBitmap(bmp);
                    // Never recycle: a recorded display list may
                    // still reference the old bitmap; recycling it
                    // can crash the render thread. GC reclaims it.
                }
            });
        }, "palm-shot").start();
    }

    // ==================================================================
    // Tiny helpers
    // ==================================================================
    private int dp(float value) {
        return Glass.dp(this, value);
    }

    private TextView text(String s, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private View dot(int sizeDp, int color) {
        View v = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        v.setBackground(bg);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private void setDot(View v, int color) {
        if (v == null) return;
        if (Integer.valueOf(color).equals(v.getTag())) return;
        v.setTag(color);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        v.setBackground(bg);
    }

    private View hairline() {
        View v = new View(this);
        v.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.5f)));
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        v.setLayoutParams(lp);
        return v;
    }

    private View spacer(int w, int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        return v;
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrapWidth() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private void copyText(String label, String content) {
        try {
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(
                        label, content == null ? "" : content));
            }
        } catch (Throwable ignored) {}
    }

    private void toast(String message) {
        if (isFinishing() || isDestroyed()) return;
        try {
            if (currentToast != null) currentToast.cancel();
            currentToast = Toast.makeText(this, message, Toast.LENGTH_SHORT);
            currentToast.show();
        } catch (Throwable ignored) {}
    }
}
