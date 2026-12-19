package app.palm143;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Clean-room liquid-glass container.
 *
 * <p>Principle (written from scratch, Kyant0-style liquid glass idea only):
 * a signed-distance field of a rounded rectangle drives everything.
 * Refraction is concentrated in a thin band near the edge (the centre
 * stays clear), the red/blue channels are sampled with a larger/smaller
 * bend than green so the whole rim splits into a rainbow fringe, and a
 * one-pixel band just inside the rim gets a sharp specular line.
 *
 * <p>The backdrop is a full-window bitmap supplied by the host activity
 * via {@link #setBackdrop(Bitmap)}; each glass view samples it at its own
 * window position, so the glass refracts whatever is behind it. On
 * API &lt; 33, with no backdrop, or if shader creation fails, the view
 * degrades to a translucent rounded rectangle with a hairline stroke.
 */
public class Glass extends FrameLayout {

    // ------------------------------------------------------------------
    // AGSL shader (API 33+). Coordinates: fragCoord is view-local pixels,
    // uOffset/uScale map it into backdrop-bitmap pixels.
    // ------------------------------------------------------------------
    private static final String AGSL =
            "uniform shader backdrop;\n"
            + "uniform float2 uSize;\n"        // view size, px
            + "uniform float2 uOffset;\n"      // view origin in backdrop px
            + "uniform float uScale;\n"        // view px -> backdrop px
            + "uniform float uRadius;\n"       // corner radius, px
            + "uniform float uThickness;\n"    // refraction band depth, px
            + "uniform float uRefract;\n"      // max edge bend, px
            + "uniform float uPress;\n"        // 0..1 press feedback
            + "uniform float4 uTint;\n"        // rgb + alpha of the tint wash\n"
            + "uniform float uDisp;\n"         // chromatic dispersion strength\n"
            + "uniform float uSat;\n"          // edge saturation lift\n"
            + "uniform float uMag;\n"          // centre magnification\n"
            + "uniform float uRim;\n"          // spectral rim strength\n"
            + "uniform float uBlur;\n"
            + "uniform float uWrinkle;\n"
            + "uniform float uFrost;\n"           // whole-face blur, backdrop px\n"
            + "\n"
            + "float sdRoundBox(float2 p, float2 halfSize, float r) {\n"
            + "    float2 q = abs(p) - (halfSize - r);\n"
            + "    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "\n"
            + "half4 blur5(float2 c, float rad) {\n"
            + "    if (rad < 0.6) { return backdrop.eval(c); }\n"
            + "    float d = rad * 0.72;\n"
            + "    half4 s = backdrop.eval(c) * 0.24;\n"
            + "    s += backdrop.eval(c + float2( rad, 0.0)) * 0.13;\n"
            + "    s += backdrop.eval(c + float2(-rad, 0.0)) * 0.13;\n"
            + "    s += backdrop.eval(c + float2(0.0,  rad)) * 0.13;\n"
            + "    s += backdrop.eval(c + float2(0.0, -rad)) * 0.13;\n"
            + "    s += backdrop.eval(c + float2( d,  d)) * 0.06;\n"
            + "    s += backdrop.eval(c + float2(-d,  d)) * 0.06;\n"
            + "    s += backdrop.eval(c + float2( d, -d)) * 0.06;\n"
            + "    s += backdrop.eval(c + float2(-d, -d)) * 0.06;\n"
            + "    return s;\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float2 halfSize = uSize * 0.5;\n"
            + "    float r = min(uRadius, min(halfSize.x, halfSize.y));\n"
            + "    float2 p = fragCoord - halfSize;\n"
            + "    float d = sdRoundBox(p, halfSize, r);\n"
            + "    float aa = 1.0 - smoothstep(-1.2, 0.0, d);\n"
            + "    float inside = 1.0 - smoothstep(-3.0, 0.0, d);\n"
            + "    if (aa <= 0.001) { return half4(0.0); }\n"
            + "\n"
            // Outward normal from the SDF gradient (numeric).
            + "    float e = 2.5;\n"
            + "    float gx = sdRoundBox(p + float2(e, 0.0), halfSize, r)\n"
            + "             - sdRoundBox(p - float2(e, 0.0), halfSize, r);\n"
            + "    float gy = sdRoundBox(p + float2(0.0, e), halfSize, r)\n"
            + "             - sdRoundBox(p - float2(0.0, e), halfSize, r);\n"
            + "    float2 n = normalize(float2(gx, gy) + float2(1e-5));\n"
            + "\n"
            // Edge factor: 1 at the rim, 0 once deeper than the band.
            // Cubed so bending hugs the edge and the centre stays clear.
            + "    float depth = smoothstep(0.0, 1.0, clamp(-d / max(uThickness, 1.0), 0.0, 1.0));\n"
            + "    float edge = 1.0 - depth;\n"
            + "    float bendCurve = edge * edge * (3.0 - 2.0 * edge); // smoothstep: round on/off, no kink\n"
            // Cap the inward offset well inside the corner radius.
            // Offsetting along normals by ~r reaches the centre of
            // curvature at pill tips: the sample locus folds there
            // and paints a white caustic arc tick (bottom lens
            // r=22dp vs R-channel offset 24dp in 1.1.2). Keeping
            // bend <= 0.38r (R channel <= 0.52r, see disp cap)
            // keeps the mapping monotonic everywhere.
            + "    float bend = min(bendCurve * uRefract, r * 0.38);\n"
            + "\n"
            // Sample position: pull the backdrop sample inward along the
            // normal near the rim (lens-like), plus a whisper of centre
            // magnification so the middle is not perfectly flat.
            + "    float2 screenPos = uOffset + fragCoord * uScale;\n"
            + "    float2 centrePull = -p * uMag * (1.0 - edge) * uScale;\n"
            + "    float2 base = screenPos + centrePull;\n"
            // Optical wrinkle (long-press): the edge band ripples like
            // a pressed gel lens -- tangential sinusoidal displacement
            // plus matching caustic bright/dark folds. Amplitude is
            // small and broad so it never folds into stray arc ticks.
            // 1.2.3: wrinkle phase from POSITION, never from the
            // normal angle -- sin(10*atan(n)) painted radial fan
            // spokes inside the long-pressed nav lens (real-device
            // screenshot). Low-frequency spatial waves = soft
            // optical fold, no tearing, no spokes.
            + "    float wrPhase = p.x * 0.055 + p.y * 0.038"
            + " + uWrinkle * 1.7;\n"
            + "    float wrWave2 = sin(p.x * 0.021 - p.y * 0.047"
            + " + uWrinkle * 1.1);\n"
            + "    float wrAmp = uWrinkle * edge * edge"
            + " * uThickness * 0.045;\n"
            + "    base += float2(-n.y, n.x) * sin(wrPhase)"
            + " * wrAmp * uScale;\n"
            + "    base += n * wrWave2 * wrAmp * 0.4 * uScale;\n"
            + "\n"
            // Low blur in the centre, frostier toward the rim.
            // Frost is whole-face (glass over real content);
            // uBlur only adds a little extra toward the rim.
            + "    float blurRad = uFrost + mix(0.0, uBlur, edge * edge) * uScale;\n"
            + "\n"
            // Chromatic dispersion: R bends most, B least, all the way
            // around the rim -> rainbow fringe on the whole perimeter.
            + "    float dispCap = max(0.0, r * 0.52 / max(bend, 1.0) - 1.0);\n"
            + "    float disp = min(uDisp, dispCap) * edge;\n"
            + "    float2 offG = -n * bend * uScale;\n"
            + "    float2 offR = -n * bend * (1.0 + disp) * uScale;\n"
            + "    float2 offB = -n * bend * (1.0 - disp) * uScale;\n"
            + "    half4 gCol = blur5(base + offG, blurRad);\n"
            + "    float rC = blur5(base + offR, blurRad).r;\n"
            + "    float bC = blur5(base + offB, blurRad).b;\n"
            + "    half3 col = half3(rC, gCol.g, bC);\n"
            + "\n"
            // Gentle saturation lift, like real glass over a bright scene.
            + "    float lum = float(dot(col, half3(0.299, 0.587, 0.114)));\n"
            + "    col = mix(half3(lum), col, mix(1.0, uSat, edge));\n"
            + "    col = (col - half3(0.5)) * 1.012 + half3(0.497);\n"
            + "\n"
            // Tint wash: very light in the centre, a touch more at rim.
            + "    float tintA = uTint.a * (0.32 + 0.68 * edge);\n"
            + "    col = mix(col, half3(uTint.rgb), clamp(tintA, 0.0, 0.85));\n"
            + "\n"
            // Broad edge light only (no thin bands): thin rim/specular
            // rings folded into stray white arc ticks at the pill tips
            // (1.1.1 bug) because bend/thickness made the sample mapping
            // non-monotonic. Highlight/shade now fall off over the
            // whole edge band, like light on a thick glass edge.
            + "    float facing = clamp(dot(n, normalize(float2(-0.55, -1.0))),"
            + " 0.0, 1.0);\n"
            + "    float edgeLight = pow(edge, 3.5) * inside;\n"
            + "    col += half3(edgeLight * (0.012 + 0.034 * facing)"
            + " * (0.7 + 0.6 * uRim) * (1.0 + 0.5 * uPress));\n"
            + "    float away = clamp(dot(n, normalize(float2(0.55, 1.0))),"
            + " 0.0, 1.0);\n"
            + "    col *= 1.0 - edgeLight * away * 0.10;\n"
            + "\n"
            // Realistic environment reflection: fresnel-weighted sky/
            // horizon/ground gradient reflected off the rim normal,
            // plus a mirrored inner-reflection sample and fine
            // micro-texture grain so the surface is not flat plastic.
            + "    float fres = pow(edge, 3.8);\n"
            + "    half3 sky = half3(0.78, 0.86, 0.97);\n"
            + "    half3 horizon = half3(0.99, 0.96, 0.90);\n"
            + "    half3 ground = half3(0.72, 0.76, 0.72);\n"
            + "    half3 env = n.y < -0.15 ? mix(horizon, sky, clamp(-n.y, 0.0, 1.0))\n"
            + "        : mix(horizon, ground, clamp(n.y, 0.0, 1.0));\n"
            + "    col = mix(col, env, fres * inside * 0.055 * (0.6 + 0.4 * uRim));\n"
            // Spectral rim like the 1.0.3 reference, but desaturated
            // toward grey so the fringe reads as real glass dispersion,
            // not neon paint. Broad edge^4 falloff, no thin ring.
            + "    float ang = atan(n.y, n.x);\n"
            + "    half3 spec3 = half3(0.5) + 0.5 * cos(ang + half3(2.6, 4.7, 0.5));\n"
            + "    float specLum = float(dot(spec3, half3(0.299, 0.587, 0.114)));\n"
            + "    spec3 = mix(half3(specLum), spec3, 0.15);\n"
            // Ring band peaks a few px INSIDE the rim and fades to
            // zero at the exact boundary, so it reads as a coloured
            // glass edge -- never a hard white outline -- and does
            // not depend on backdrop sampling (cannot "fall off"
            // when the backdrop changes).
            + "    float ringDist = clamp(-d / max(uThickness * 0.16, 1.0), 0.0, 1.0);\n"
            + "    float ringBand = sin(ringDist * 3.14159);\n"
            + "    col = mix(col, half3(0.94), ringBand * ringBand * (0.05 + 0.25 * uRim) * inside);\n"
            + "    col *= 1.0 - ringBand * away * 0.05 * inside;\n"
            + "    col += half3((sin(wrPhase) * 0.5 + wrWave2 * 0.5)"
            + " * uWrinkle * pow(edge, 3.0) * inside * 0.028);\n"

            // Diagonal sheen across the face, barely there.
            + "    float sheen = clamp(0.5 - (p.x + p.y)\n"
            + "        / max(uSize.x + uSize.y, 1.0), 0.0, 1.0);\n"
            + "    col += half3(pow(sheen, 3.0) * 0.008 * inside);\n"
            + "\n"
            + "    return half4(clamp(col, 0.0, 1.0) * aa, aa);\n"
            + "}\n";

    // ------------------------------------------------------------------
    // Shared backdrop
    // ------------------------------------------------------------------
    // Two backdrops, deliberately separate:
    //  - staticBackdrop: the plain background gradient. Cards/buttons
    //    refract ONLY this. If they sampled the live capture (which
    //    contains the cards themselves), every capture would feed the
    //    previous frame's grey edge band back in and the frame would
    //    grow/sharpen each cycle -- the grey-frame bug in 1.0.7.
    //  - liveBackdrop: bg + page content (no nav), sampled only by
    //    views flagged useLiveBackdrop (the nav capsule/lens), so the
    //    lens warps real scrolling text like the reference video.
    private static Bitmap backdrop;
    private static Bitmap liveBackdrop;
    // Root-space Y where the live strip capture starts (0 = full frame).
    private static float liveOriginY;
    // Scroll delta (view px) since strip capture; host updates it on
    // every scroll event so content through the nav moves at display
    // rate between recaptures (14/s recapture alone stepped/jerked).
    private static float liveShiftY;

    public static void setLiveShift(float dyPx) {
        // Hard safety clamp (1.2.2): the strip only has ~56dp of
        // margin; a larger shift samples outside the bitmap and
        // the dispersion turns clamped edge pixels into rainbow /
        // white glitch blobs in the nav (seen on real device).
        dyPx = Math.max(-170f, Math.min(170f, dyPx));
        if (Math.abs(dyPx - liveShiftY) < 0.5f) return;
        liveShiftY = dyPx;
        invalidateAll(true);
    }
    private static final List<WeakReference<Glass>> REGISTRY = new ArrayList<>();

    // Replaced bitmaps are recycled only after a delay and keeping
    // the last few: recycling one still referenced by a recorded
    // display list crashes drawing; never recycling leaks native
    // memory across captures/theme switches (a crash source).
    private static final java.util.ArrayDeque<Bitmap> RETIRED =
            new java.util.ArrayDeque<>();
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private static void retire(Bitmap old, Bitmap current) {
        // Never recycle backdrop bitmaps: recorded display lists
        // (including on hidden pages) may still reference them,
        // and recycling a bitmap the render thread later replays
        // is a native crash that no try/catch can stop -- a prime
        // suspect in rapid theme/page tapping crashes. Dropping
        // the reference lets GC reclaim native memory safely.
        if (old == null || old == current) return;
        synchronized (RETIRED) {
            RETIRED.addLast(old);
            while (RETIRED.size() > 2) RETIRED.pollFirst();
        }
    }

    /** Host supplies the static background bitmap for ordinary glass. */
    public static void setBackdrop(Bitmap bmp) {
        if (bmp != null && bmp.isRecycled()) return;
        Bitmap old = backdrop;
        backdrop = bmp;
        retire(old, bmp);
        invalidateAll(false);
    }

    /** Host supplies the live content capture for flagged glass only. */
    public static void setLiveBackdrop(Bitmap bmp) {
        setLiveBackdrop(bmp, 0f);
    }

    /**
     * Strip variant: bmp covers root rows starting at originY.
     * Only the strip under the floating nav is captured (low-res), so
     * the bar shows the real content scrolling beneath it without
     * redrawing the whole page into a bitmap every frame.
     */
    public static void setLiveBackdrop(Bitmap bmp, float originY) {
        if (bmp != null && bmp.isRecycled()) return;
        Bitmap old = liveBackdrop;
        liveBackdrop = bmp;
        liveOriginY = originY;
        retire(old, bmp);
        invalidateAll(true);
    }

    private static void invalidateAll(boolean liveOnly) {
        List<WeakReference<Glass>> snapshot;
        synchronized (REGISTRY) {
            snapshot = new ArrayList<>(REGISTRY);
        }
        for (WeakReference<Glass> ref : snapshot) {
            Glass g = ref.get();
            if (g != null && (!liveOnly || g.useLiveBackdrop)) {
                g.invalidate();
            }
        }
    }

    /** Invalidate every glass view (elastic overscroll transforms). */
    public static void refreshAll() {
        invalidateAll(false);
    }

    public static Bitmap getBackdrop() {
        return backdrop;
    }

    // ------------------------------------------------------------------
    // Instance state
    // ------------------------------------------------------------------
    private float radiusPx;
    private int tintColor = Color.WHITE;
    private float tintAlpha = 0.015f;
    private float press;                 // animated 0..1
    private float wrinkle;               // long-press optical fold 0..1
    private ValueAnimator wrinkleAnim;
    // Per-view optics: cards stay quiet, the nav lens goes extreme.
    // 1.1.6: every piece of glass uses the bottom-nav recipe --
    // clear true glass, blurred see-through, round smooth edge.
    private float thicknessDp = 10f;
    private float refractDp = 5f;
    private float dispersion = 0.04f;
    private float saturation = 1.03f;
    private float magnification = 0.006f;
    private float rimStrength = 0.10f;
    private float blurPx = 0.04f;
    private float frostPx = 0.15f; // whole-face blur, backdrop px
    private ValueAnimator pressAnim;
    private boolean useLiveBackdrop;

    /** Whole-face blur radius in backdrop pixels (0 = clear centre). */
    public void setFrost(float backdropPx) {
        frostPx = backdropPx;
        invalidate();
    }

    /** Opt this piece of glass into sampling the live content capture. */
    public void setUseLiveBackdrop(boolean live) {
        useLiveBackdrop = live;
        invalidate();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fallbackFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF rect = new RectF();
    private final int[] loc = new int[2];
    private final int[] rootLoc = new int[2];

    // One RuntimeShader PER glass view. A single shared shader whose
    // input bitmap / uniforms are mutated per draw is NOT safe under
    // hardware acceleration: recorded draws can end up sampling
    // whichever backdrop was bound last in the frame. That made the
    // cards (static backdrop) sample the live capture (which contains
    // the cards themselves), so their grey edge band fed back and
    // persisted frame after frame -- the grey-frame bug. Per-instance
    // shaders bind once and never cross-contaminate.
    private RuntimeShader shader;
    private Bitmap boundBackdrop;
    // Per-instance only: one view's shader hiccup must never poison
    // every other glass view into the white fallback (1.1.2 bug).
    private boolean shaderFailed;

    public Glass(Context context) {
        this(context, 24f);
    }

    /** @param radiusDp corner radius in dp (use a large value for pills). */
    public Glass(Context context, float radiusDp) {
        super(context);
        setWillNotDraw(false);
        radiusPx = dp(context, radiusDp);
        fallbackStroke.setStyle(Paint.Style.STROKE);
        fallbackStroke.setStrokeWidth(Math.max(1f, dp(context, 1.1f)));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float r = Math.min(radiusPx,
                        Math.min(view.getWidth(), view.getHeight()) / 2f);
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        setElevation(0f);
    }

    public void setRadiusDp(float radiusDp) {
        radiusPx = dp(getContext(), radiusDp);
        invalidateOutline();
        invalidate();
    }

    /** Tint wash colour/strength. Centre stays light; rim takes more. */
    public void setTint(int color, float alpha) {
        tintColor = color;
        tintAlpha = alpha;
        invalidate();
    }

    /** Tune refraction/dispersion/magnification for this piece of glass. */
    public void setOptics(float thicknessDp, float refractDp, float dispersion,
                          float saturation, float magnification,
                          float rimStrength, float blurPx) {
        this.thicknessDp = thicknessDp;
        this.refractDp = refractDp;
        this.dispersion = dispersion;
        this.saturation = saturation;
        this.magnification = magnification;
        this.rimStrength = rimStrength;
        this.blurPx = blurPx;
        invalidate();
    }

    /** Animate the press feedback that deepens refraction/highlight. */
    public void setPress(float target, boolean animate) {
        if (pressAnim != null) {
            pressAnim.removeAllUpdateListeners();
            pressAnim.cancel();
            pressAnim = null;
        }
        if (!animate) {
            press = target;
            invalidate();
            return;
        }
        pressAnim = ValueAnimator.ofFloat(press, target);
        pressAnim.setDuration(160);
        pressAnim.setInterpolator(new DecelerateInterpolator());
        pressAnim.addUpdateListener(a -> {
            press = (float) a.getAnimatedValue();
            invalidate();
        });
        pressAnim.start();
    }

    /** Animate the long-press optical wrinkle (gel-lens fold). */
    public void setWrinkle(float target, boolean animate) {
        if (wrinkleAnim != null) {
            wrinkleAnim.removeAllUpdateListeners();
            wrinkleAnim.cancel();
            wrinkleAnim = null;
        }
        if (!animate) { wrinkle = target; invalidate(); return; }
        wrinkleAnim = ValueAnimator.ofFloat(wrinkle, target);
        wrinkleAnim.setDuration(target > wrinkle ? 380 : 300);
        wrinkleAnim.setInterpolator(new DecelerateInterpolator());
        wrinkleAnim.addUpdateListener(a -> {
            wrinkle = (float) a.getAnimatedValue();
            invalidate();
        });
        wrinkleAnim.start();
    }

    // Redraw when any ancestor scrolls: the sampled backdrop offset moves.
    private final android.view.ViewTreeObserver.OnScrollChangedListener scrollListener =
            this::invalidate;

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        synchronized (REGISTRY) {
            REGISTRY.removeIf(ref -> ref.get() == null || ref.get() == this);
            REGISTRY.add(new WeakReference<>(this));
        }
        getViewTreeObserver().addOnScrollChangedListener(scrollListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pressAnim != null) {
            pressAnim.removeAllUpdateListeners();
            pressAnim.cancel();
            pressAnim = null;
        }
        if (wrinkleAnim != null) {
            wrinkleAnim.removeAllUpdateListeners();
            wrinkleAnim.cancel();
            wrinkleAnim = null;
        }
        animate().cancel();
        // Free the GPU program promptly on rebuild/detach instead
        // of holding 100+ shaders until GC catches up.
        shader = null;
        boundBackdrop = null;
        getViewTreeObserver().removeOnScrollChangedListener(scrollListener);
        synchronized (REGISTRY) {
            REGISTRY.removeIf(ref -> ref.get() == null || ref.get() == this);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        invalidateOutline();
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------
    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = Math.min(radiusPx, Math.min(w, h) / 2f);

        // Hard clip to the rounded shape: nothing (rim, specular,
        // shadow of the shader) may paint outside the glass bounds.
        clipPath.reset();
        rect.set(0, 0, w, h);
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
        int clipSave = canvas.save();
        canvas.clipPath(clipPath);
        Bitmap bmp = useLiveBackdrop && liveBackdrop != null
                && !liveBackdrop.isRecycled() ? liveBackdrop : backdrop;
        if (!canvas.isHardwareAccelerated()) {
            // AGSL RuntimeShader only works on a hardware canvas.
            // Drawing glass into a software bitmap (the old live
            // backdrop capture did this every 2s / on scroll) fails
            // there -- and the catch below used to set the static
            // shaderFailed flag, permanently downgrading EVERY
            // glass view to the white-stroke fallback: colour ring
            // gone, white arc lines, plastic fog. Software draws
            // now take the soft fallback and touch no global state.
            try { drawFallback(canvas, w, h, r); } catch (Throwable ignored) {}
            canvas.restoreToCount(clipSave);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !shaderFailed
                && bmp != null && !bmp.isRecycled()) {
            try {
                drawShaderGlass(canvas, w, h, r, bmp);
                canvas.restoreToCount(clipSave);
                return;
            } catch (Throwable t) {
                // This view falls back; other glass keeps working.
                shaderFailed = true;
                shader = null;
                boundBackdrop = null;
            }
        }
        try { drawFallback(canvas, w, h, r); } catch (Throwable ignored) {}
        canvas.restoreToCount(clipSave);
    }

    private void drawShaderGlass(Canvas canvas, int w, int h, float r,
                                 Bitmap bmp) {
        if (shader == null) {
            shader = new RuntimeShader(AGSL);
            boundBackdrop = null;
        }
        RuntimeShader runtimeShader = shader;
        if (boundBackdrop != bmp || boundBackdrop.isRecycled()) {
            BitmapShader bs = new BitmapShader(bmp,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            runtimeShader.setInputShader("backdrop", bs);
            boundBackdrop = bmp;
        }
        // Map this view's position into backdrop pixels. Both backdrop
        // bitmaps are rendered in root-view coordinates (origin at the
        // root's top-left), so subtract the root's window location --
        // using the raw window location shifts the sample by whatever
        // decor/status-bar offset the window has.
        getLocationInWindow(loc);
        View root = getRootView();
        float scale = 1f;
        int originX = 0, originY = 0;
        if (root != null && root.getWidth() > 0) {
            scale = (float) bmp.getWidth() / root.getWidth();
            root.getLocationInWindow(rootLoc);
            originX = rootLoc[0];
            originY = rootLoc[1];
        }
        float density = getResources().getDisplayMetrics().density;

        runtimeShader.setFloatUniform("uSize", w, h);
        float stripY = useLiveBackdrop ? liveOriginY : 0f;
        runtimeShader.setFloatUniform("uOffset",
                (loc[0] - originX) * scale,
                (loc[1] - originY - stripY + (useLiveBackdrop ? liveShiftY : 0f)) * scale);
        runtimeShader.setFloatUniform("uScale", scale);
        runtimeShader.setFloatUniform("uRadius", r);
        runtimeShader.setFloatUniform("uThickness", thicknessDp * density);
        runtimeShader.setFloatUniform("uRefract", refractDp * density);
        runtimeShader.setFloatUniform("uPress", press);
        runtimeShader.setFloatUniform("uTint",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                tintAlpha);
        runtimeShader.setFloatUniform("uDisp", dispersion);
        runtimeShader.setFloatUniform("uSat", saturation);
        runtimeShader.setFloatUniform("uMag", magnification);
        runtimeShader.setFloatUniform("uRim", rimStrength);
        runtimeShader.setFloatUniform("uBlur", blurPx);
        runtimeShader.setFloatUniform("uWrinkle", wrinkle);
        runtimeShader.setFloatUniform("uFrost", frostPx);
        paint.setShader(runtimeShader);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }

    private void drawFallback(Canvas canvas, int w, int h, float r) {
        rect.set(0, 0, w, h);
        int fill = Color.argb(
                (int) Math.min(235, 16 + tintAlpha * 260),
                Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor));
        fallbackFill.setColor(fill);
        canvas.drawRoundRect(rect, r, r, fallbackFill);
        // Hairline rim + brighter top edge, echoing the shader highlight.
        fallbackStroke.setColor(Color.argb(135, 255, 255, 255));
        float inset = fallbackStroke.getStrokeWidth() / 2f;
        rect.inset(inset, inset);
        canvas.drawRoundRect(rect, r, r, fallbackStroke);
        rect.set(inset, inset, w - inset, h * 0.55f);
        fallbackStroke.setColor(Color.argb(175, 255, 255, 255));
        canvas.save();
        canvas.clipRect(0, 0, w, h * 0.5f);
        canvas.drawRoundRect(rect, r, r, fallbackStroke);
        canvas.restore();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0) {
            float r = Math.min(radiusPx, Math.min(w, h) / 2f);
            clipPath.reset();
            rect.set(0, 0, w, h);
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
            int save = canvas.save();
            try {
                canvas.clipPath(clipPath);
                super.dispatchDraw(canvas);
            } finally {
                canvas.restoreToCount(save);
            }
        } else {
            super.dispatchDraw(canvas);
        }
    }

    // ------------------------------------------------------------------
    // Factories
    // ------------------------------------------------------------------

    /** Wrap content in a glass card. @param radius corner radius in dp. */
    /** White-wash alpha for clear glass, follows light/dark theme. */
    public static float defaultTintAlpha = 0.015f;

    public static View card(Context context, View content, float radius) {
        Glass glass = new Glass(context, radius);
        glass.setTint(Color.WHITE, defaultTintAlpha);
        glass.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        glass.setFrost(0.15f);
        glass.setElevation(0f);
        if (content != null) {
            glass.addView(content, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return glass;
    }

    /** Default label colour, follows the active skin (light/dark). */
    public static int defaultTextColor = 0xFF1C1E24;

    /** Pill glass button; 12 ms haptic tick + press refraction on tap. */
    public static View button(Context context, String text, OnClickListener onClick) {
        return button(context, text, onClick, Color.WHITE,
                defaultTintAlpha, defaultTextColor);
    }

    /** Tinted variant (primary / danger actions). */
    public static View button(Context context, String text, OnClickListener onClick,
                              int tintColor, float tintAlpha, int textColor) {
        Glass glass = new Glass(context, 999f);
        glass.setTint(tintColor, tintAlpha);
        // Same recipe as the bottom bar / its slider (slider-clear).
        glass.setOptics(10f, 5f, 0.04f, 1.03f, 0.006f, 0.10f, 0.04f);
        glass.setFrost(0.15f);
        glass.setElevation(0f);
        glass.setClickable(true);
        glass.setFocusable(true);

        TextView label = new TextView(context);
        label.setText(text);
        label.setTextColor(textColor);
        label.setTextSize(15f);
        label.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        label.setGravity(Gravity.CENTER);
        label.setPadding(dp(context, 18f), dp(context, 12f),
                dp(context, 18f), dp(context, 12f));
        glass.addView(label, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        glass.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    glass.setPress(1f, true);
                    glass.animate().scaleX(0.965f).scaleY(0.965f)
                            .setDuration(120).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    glass.setPress(0f, true);
                    glass.animate().scaleX(1f).scaleY(1f)
                            .setDuration(220)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f))
                            .start();
                    break;
                default:
                    break;
            }
            return false; // keep click handling
        });
        final long[] lastClick = {0L};
        glass.setOnClickListener(v -> {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastClick[0] < 320) return; // rapid-tap guard
            lastClick[0] = now;
            buzz(context);
            if (onClick != null) onClick.onClick(v);
        });
        return glass;
    }

    /** Short 12 ms vibration tick used across the UI. */
    public static void buzz(Context context) {
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) context
                        .getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createOneShot(
                        12, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(12);
            }
        } catch (Throwable ignored) {
            // Haptics are decoration; never crash the UI for them.
        }
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources()
                .getDisplayMetrics().density);
    }
}
