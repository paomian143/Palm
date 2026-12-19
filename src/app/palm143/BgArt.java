package app.palm143;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Built-in glass-showcase backgrounds, drawn procedurally (no image
 * assets): layered light/shadow scenes with enough contrast and
 * structure for the glass refraction to bend visibly, kept natural
 * and low-saturation so the glass reads as glass, not bubble.
 * Styles: 0 晨雾山峦 (light, default), 1 深海光影 (dark),
 * 2 暖阳窗格 (light), 3 石墨流光 (dark).
 */
final class BgArt {
    private BgArt() {}

    static final String[] NAMES = {"晨雾山峦", "深海光影", "暖阳窗格", "石墨流光"};

    /** Overlay patterns (0=off). Subtle alpha so text stays
     *  readable; structure is what makes glass edges refract. */
    static final String[] PATTERNS = {"关闭", "棋盘折射", "波点光斑",
            "斜纹光影", "极光流光", "网格波纹", "几何切面"};

    static Bitmap patternThumbnail(int pattern, int[] stops,
                                   boolean dark, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h, stops,
                new float[]{0f, 0.3f, 0.55f, 0.8f, 1f},
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        drawPattern(c, w, h, pattern, dark);
        return bmp;
    }

    static void drawPattern(Canvas c, int w, int h, int pattern,
                            boolean dark) {
        if (pattern <= 0) return;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int light = dark ? 0x12FFFFFF : 0x16FFFFFF;
        int shade = dark ? 0x0A000000 : 0x0A000000;
        switch (pattern) {
            case 1: { // checkerboard: strongest refraction read
                float cell = w / 4f;
                for (int y = 0; y * cell < h; y++) {
                    for (int x = 0; x < 4; x++) {
                        p.setColor(((x + y) % 2 == 0) ? light : shade);
                        c.drawRect(x * cell, y * cell,
                                (x + 1) * cell, (y + 1) * cell, p);
                    }
                }
                break;
            }
            case 2: { // dot bokeh grid
                float step = w / 5f;
                for (int y = 0; y * step < h + step; y++) {
                    for (int x = 0; x < 6; x++) {
                        float cx = x * step + (y % 2) * step * 0.5f;
                        float cy = y * step;
                        glow(c, p, cx, cy, step * 0.42f,
                                dark ? 0xFFCFE8F2 : 0xFFFFFFFF,
                                dark ? 20 : 30);
                    }
                }
                break;
            }
            case 3: { // diagonal stripes
                c.save();
                c.rotate(-24f, w / 2f, h / 2f);
                float band = w / 7f;
                for (int i = -4; i * band < w * 2; i++) {
                    p.setColor(i % 2 == 0 ? light : shade);
                    c.drawRect(i * band, -h * 0.4f,
                            i * band + band, h * 1.4f, p);
                }
                c.restore();
                break;
            }
            case 4: { // aurora ribbons
                int[] cols = {0xFF7FD8B8, 0xFF7FB8E8, 0xFFB89FE0};
                for (int i = 0; i < 3; i++) {
                    Path ribbon = new Path();
                    float baseY = h * (0.18f + i * 0.22f);
                    ribbon.moveTo(0, baseY);
                    for (int x = 0; x <= w; x += Math.max(4, w / 50)) {
                        float t = (float) x / w;
                        float y = baseY + h * 0.07f * (float) Math.sin(
                                t * 3.2f * Math.PI + i * 1.9f);
                        ribbon.lineTo(x, y);
                    }
                    for (int x = w; x >= 0; x -= Math.max(4, w / 50)) {
                        float t = (float) x / w;
                        float y = baseY + h * 0.16f + h * 0.07f
                                * (float) Math.sin(
                                        t * 3.2f * Math.PI + i * 1.9f);
                        ribbon.lineTo(x, y);
                    }
                    ribbon.close();
                    p.setShader(new LinearGradient(0, baseY, 0,
                            baseY + h * 0.16f,
                            new int[]{(dark ? 0x1C000000 : 0x14000000)
                                            | (cols[i] & 0x00FFFFFF),
                                    cols[i] & 0x00FFFFFF},
                            null, Shader.TileMode.CLAMP));
                    c.drawPath(ribbon, p);
                    p.setShader(null);
                }
                break;
            }
            case 5: { // wavy grid
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.2f, w * 0.004f));
                p.setColor(dark ? 0x18FFFFFF : 0x14000000);
                float step = w / 6f;
                for (int i = 0; i <= 6; i++) {
                    Path v = new Path();
                    for (int y = 0; y <= h; y += Math.max(6, h / 60)) {
                        float x = i * step + step * 0.22f * (float) Math.sin(
                                (float) y / h * 4f * Math.PI + i);
                        if (y == 0) v.moveTo(x, y); else v.lineTo(x, y);
                    }
                    c.drawPath(v, p);
                }
                for (int j = 0; j * step < h; j++) {
                    Path hz = new Path();
                    for (int x = 0; x <= w; x += Math.max(6, w / 60)) {
                        float y = j * step + step * 0.22f * (float) Math.sin(
                                (float) x / w * 4f * Math.PI + j);
                        if (x == 0) hz.moveTo(x, y); else hz.lineTo(x, y);
                    }
                    c.drawPath(hz, p);
                }
                p.setStyle(Paint.Style.FILL);
                break;
            }
            default: { // geometric facets
                float cell = w / 4f;
                for (int y = 0; y * cell < h + cell; y++) {
                    for (int x = 0; x < 4; x++) {
                        float x0 = x * cell, y0 = y * cell;
                        Path tri = new Path();
                        if ((x + y) % 2 == 0) {
                            tri.moveTo(x0, y0);
                            tri.lineTo(x0 + cell, y0);
                            tri.lineTo(x0, y0 + cell);
                        } else {
                            tri.moveTo(x0 + cell, y0);
                            tri.lineTo(x0 + cell, y0 + cell);
                            tri.lineTo(x0, y0 + cell);
                        }
                        tri.close();
                        p.setColor(((x * 3 + y) % 3 == 0) ? light : shade);
                        c.drawPath(tri, p);
                    }
                }
                break;
            }
        }
    }

    static Bitmap thumbnail(int style, int[] stops, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h, stops,
                new float[]{0f, 0.3f, 0.55f, 0.8f, 1f},
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        draw(c, w, h, style);
        return bmp;
    }

    static void draw(Canvas c, int w, int h, int style) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        switch (style) {
            case 1: deepSea(c, p, w, h); break;
            case 2: warmWindow(c, p, w, h); break;
            case 3: graphite(c, p, w, h); break;
            default: mistHills(c, p, w, h); break;
        }
    }

    private static void glow(Canvas c, Paint p, float cx, float cy,
                             float r, int color, int alpha) {
        int center = (alpha << 24) | (color & 0x00FFFFFF);
        int edge = color & 0x00FFFFFF;
        p.setShader(new RadialGradient(cx, cy, r,
                new int[]{center, edge}, null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    private static Path hill(int w, int h, float baseY, float amp,
                             float phase, float freq) {
        Path path = new Path();
        path.moveTo(0, h);
        for (int x = 0; x <= w; x += Math.max(4, w / 60)) {
            float t = (float) x / w;
            float y = baseY
                    - amp * (float) Math.sin(t * freq * Math.PI + phase)
                    - amp * 0.45f * (float) Math.sin(
                            t * freq * 2.7f * Math.PI + phase * 2f);
            path.lineTo(x, y);
        }
        path.lineTo(w, h);
        path.close();
        return path;
    }

    /** Light layered hills + sun glow + mist bands: strongest
     *  light/dark layering for refraction, still quiet colours. */
    private static void mistHills(Canvas c, Paint p, int w, int h) {
        glow(c, p, w * 0.78f, h * 0.16f, w * 0.55f, 0xFFF2DFAE, 120);
        glow(c, p, w * 0.78f, h * 0.16f, w * 0.20f, 0xFFFFF3D0, 150);
        int[] layers = {0x9AB8CBD2, 0xA8AAC2B4, 0xB88FAD9C, 0xC8739484};
        float[] bases = {0.46f, 0.58f, 0.72f, 0.88f};
        for (int i = 0; i < layers.length; i++) {
            // mist band above each ridge
            p.setColor(0x2EFFFFFF);
            c.drawRect(0, h * (bases[i] - 0.10f), w,
                    h * (bases[i] - 0.015f), p);
            p.setColor(layers[i]);
            c.drawPath(hill(w, h, h * bases[i], h * 0.045f,
                    i * 1.7f, 1.1f + i * 0.35f), p);
        }
        glow(c, p, w * 0.10f, h * 0.08f, w * 0.6f, 0xFFB9CBD8, 60);
    }

    /** Dark sea: diagonal god-rays, wave layers, faint bubbles. */
    private static void deepSea(Canvas c, Paint p, int w, int h) {
        glow(c, p, w * 0.5f, -h * 0.05f, w * 0.9f, 0xFF7FB6C4, 70);
        p.setColor(0x14AFD8E2);
        for (int i = 0; i < 4; i++) {
            float x0 = w * (0.08f + i * 0.26f);
            Path ray = new Path();
            ray.moveTo(x0, 0);
            ray.lineTo(x0 + w * 0.10f, 0);
            ray.lineTo(x0 - w * 0.16f, h * 0.85f);
            ray.lineTo(x0 - w * 0.30f, h * 0.85f);
            ray.close();
            c.drawPath(ray, p);
        }
        int[] layers = {0x663A6A78, 0x80305A68, 0x9C264A58};
        float[] bases = {0.68f, 0.80f, 0.92f};
        for (int i = 0; i < layers.length; i++) {
            p.setColor(layers[i]);
            c.drawPath(hill(w, h, h * bases[i], h * 0.028f,
                    i * 2.3f, 1.6f + i * 0.5f), p);
        }
        p.setColor(0x38D8EEF4);
        for (int i = 0; i < 26; i++) {
            float x = ((i * 137) % 100) / 100f * w;
            float y = ((i * 89) % 100) / 100f * h;
            float r = w * (0.004f + (i % 4) * 0.003f);
            c.drawCircle(x, y, r, p);
        }
    }

    /** Warm window light: bright panes, soft shadow bands. */
    private static void warmWindow(Canvas c, Paint p, int w, int h) {
        glow(c, p, w * 0.85f, h * 0.10f, w * 0.7f, 0xFFFFE3B0, 130);
        c.save();
        c.rotate(-14f, w / 2f, h / 2f);
        p.setColor(0x30FFF6E0);
        for (int i = 0; i < 3; i++) {
            float x = w * (-0.1f + i * 0.42f);
            c.drawRect(x, -h * 0.2f, x + w * 0.26f, h * 1.2f, p);
        }
        p.setColor(0x1E8A6A52);
        for (int i = 0; i < 3; i++) {
            float x = w * (0.16f + i * 0.42f);
            c.drawRect(x, -h * 0.2f, x + w * 0.07f, h * 1.2f, p);
        }
        c.restore();
        p.setColor(0xB8B98F72);
        c.drawPath(hill(w, h, h * 0.90f, h * 0.03f, 0.6f, 1.2f), p);
        glow(c, p, w * 0.08f, h * 0.95f, w * 0.55f, 0xFFC49A7C, 70);
    }

    /** Dark graphite: diagonal sheen bands + contour arcs. */
    private static void graphite(Canvas c, Paint p, int w, int h) {
        c.save();
        c.rotate(-24f, w / 2f, h / 2f);
        int[] bands = {0x1CFFFFFF, 0x12FFFFFF, 0x24FFFFFF, 0x0EFFFFFF};
        float[] xs = {-0.2f, 0.25f, 0.62f, 1.0f};
        float[] ws = {0.30f, 0.16f, 0.22f, 0.30f};
        for (int i = 0; i < bands.length; i++) {
            p.setShader(new LinearGradient(w * xs[i], 0,
                    w * (xs[i] + ws[i]), 0,
                    new int[]{0x00FFFFFF, bands[i], 0x00FFFFFF},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(w * xs[i], -h * 0.3f, w * (xs[i] + ws[i]),
                    h * 1.3f, p);
        }
        p.setShader(null);
        c.restore();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, w * 0.004f));
        for (int i = 0; i < 5; i++) {
            p.setColor(0x2AFFFFFF - i * 0x03000000);
            float r = w * (0.35f + i * 0.22f);
            c.drawArc(new RectF(w * 0.95f - r, h * 0.08f - r,
                    w * 0.95f + r, h * 0.08f + r), 90f, 110f, false, p);
        }
        p.setStyle(Paint.Style.FILL);
        glow(c, p, w * 0.15f, h * 0.9f, w * 0.6f, 0xFF5A6A7C, 55);
    }
}
