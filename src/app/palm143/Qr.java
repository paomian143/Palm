package app.palm143;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal QR encoder (clean-room, byte mode, EC level M, versions
 * 1-10) so pairing needs no third-party library. Fixed mask 2 --
 * any mask is valid as long as format bits match; decoders do not
 * require the penalty-optimal mask.
 */
public final class Qr {
    private Qr() {}

    // EC level M block table: {ecPerBlock, g1Blocks, g1DataCw,
    // g2Blocks, g2DataCw} for versions 1..10.
    private static final int[][] BLOCKS = {
        {10, 1, 16, 0, 0}, {16, 1, 28, 0, 0}, {26, 1, 44, 0, 0},
        {18, 2, 32, 0, 0}, {24, 2, 43, 0, 0}, {16, 4, 27, 0, 0},
        {18, 4, 31, 0, 0}, {22, 2, 38, 2, 39}, {22, 3, 36, 2, 37},
        {26, 4, 43, 1, 44},
    };
    private static final int[][] ALIGN = {
        {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
        {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50},
    };
    private static final int[] REMAINDER = {0, 7, 7, 7, 7, 7, 0, 0, 0, 0};
    private static final int MASK = 2;

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x; LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
    }
    private static int gfMul(int a, int b) {
        return (a == 0 || b == 0) ? 0 : EXP[LOG[a] + LOG[b]];
    }

    private static int dataCapacity(int version) {
        int[] b = BLOCKS[version - 1];
        return b[1] * b[2] + b[3] * b[4];
    }

    /** Returns module matrix [y][x], true = dark. Null if too long. */
    public static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int version = -1;
        for (int v = 1; v <= 10; v++) {
            int lenBits = v <= 9 ? 8 : 16;
            if (4 + lenBits + data.length * 8 <= dataCapacity(v) * 8) {
                version = v; break;
            }
        }
        if (version < 0) return null;
        int cap = dataCapacity(version);
        // Bitstream: mode 0100, length, bytes, terminator, pads.
        List<Boolean> bits = new ArrayList<>();
        appendBits(bits, 0b0100, 4);
        appendBits(bits, data.length, version <= 9 ? 8 : 16);
        for (byte by : data) appendBits(bits, by & 0xFF, 8);
        appendBits(bits, 0, Math.min(4, cap * 8 - bits.size()));
        while (bits.size() % 8 != 0) bits.add(false);
        int[] pads = {0xEC, 0x11};
        for (int i = 0; bits.size() < cap * 8; i++)
            appendBits(bits, pads[i % 2], 8);
        int[] codewords = new int[cap];
        for (int i = 0; i < cap; i++) {
            int v = 0;
            for (int j = 0; j < 8; j++)
                v = (v << 1) | (bits.get(i * 8 + j) ? 1 : 0);
            codewords[i] = v;
        }
        // Split into blocks, EC per block, interleave.
        int[] bt = BLOCKS[version - 1];
        List<int[]> dataBlocks = new ArrayList<>();
        List<int[]> ecBlocks = new ArrayList<>();
        int pos = 0;
        for (int g = 0; g < 2; g++) {
            int count = g == 0 ? bt[1] : bt[3];
            int len = g == 0 ? bt[2] : bt[4];
            for (int i = 0; i < count; i++) {
                int[] block = new int[len];
                System.arraycopy(codewords, pos, block, 0, len);
                pos += len;
                dataBlocks.add(block);
                ecBlocks.add(reedSolomon(block, bt[0]));
            }
        }
        List<Boolean> out = new ArrayList<>();
        int maxLen = 0;
        for (int[] b : dataBlocks) maxLen = Math.max(maxLen, b.length);
        for (int i = 0; i < maxLen; i++)
            for (int[] b : dataBlocks)
                if (i < b.length) appendBits(out, b[i], 8);
        for (int i = 0; i < bt[0]; i++)
            for (int[] b : ecBlocks) appendBits(out, b[i], 8);
        appendBits(out, 0, REMAINDER[version - 1]);

        int size = version * 4 + 17;
        boolean[][] mod = new boolean[size][size];
        boolean[][] fn = new boolean[size][size];
        drawFunctionPatterns(mod, fn, version);
        placeData(mod, fn, out);
        applyMask(mod, fn);
        drawFormat(mod, fn);
        if (version >= 7) drawVersion(mod, version);
        return mod;
    }

    private static void appendBits(List<Boolean> bits, int val, int n) {
        for (int i = n - 1; i >= 0; i--) bits.add(((val >>> i) & 1) != 0);
    }

    private static int[] reedSolomon(int[] data, int ecLen) {
        int[] gen = {1};
        for (int i = 0; i < ecLen; i++) {
            int[] next = new int[gen.length + 1];
            for (int j = 0; j < gen.length; j++) {
                next[j] ^= gfMul(gen[j], EXP[i]);
                next[j + 1] ^= gen[j];
            }
            gen = next;
        }
        // gen is in ascending-power order with leading coeff last;
        // do polynomial division with coefficients high->low.
        int[] divisor = new int[ecLen + 1];
        for (int i = 0; i <= ecLen; i++) divisor[i] = gen[ecLen - i];
        int[] rem = new int[ecLen];
        for (int b : data) {
            int factor = b ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int i = 0; i < ecLen; i++)
                rem[i] ^= gfMul(divisor[i + 1], factor);
        }
        return rem;
    }

    private static void set(boolean[][] mod, boolean[][] fn,
                            int x, int y, boolean dark) {
        if (x < 0 || y < 0 || x >= mod.length || y >= mod.length) return;
        mod[y][x] = dark;
        fn[y][x] = true;
    }

    private static void drawFunctionPatterns(boolean[][] mod,
                                             boolean[][] fn, int version) {
        int size = mod.length;
        // Timing
        for (int i = 0; i < size; i++) {
            set(mod, fn, 6, i, i % 2 == 0);
            set(mod, fn, i, 6, i % 2 == 0);
        }
        // Finders + separators
        drawFinder(mod, fn, 3, 3);
        drawFinder(mod, fn, size - 4, 3);
        drawFinder(mod, fn, 3, size - 4);
        // Alignment
        int[] centers = ALIGN[version - 1];
        for (int cy : centers) for (int cx : centers) {
            boolean corner = (cx == centers[0] && cy == centers[0])
                    || (cx == centers[0] && cy == centers[centers.length - 1])
                    || (cx == centers[centers.length - 1] && cy == centers[0]);
            if (corner && centers.length > 1) continue;
            for (int dy = -2; dy <= 2; dy++)
                for (int dx = -2; dx <= 2; dx++)
                    set(mod, fn, cx + dx, cy + dy,
                            Math.max(Math.abs(dx), Math.abs(dy)) != 1);
        }
        // Reserve format info areas (filled later) + dark module
        for (int i = 0; i < 9; i++) {
            if (!fn[8][i]) set(mod, fn, i, 8, false);
            if (!fn[i][8]) set(mod, fn, 8, i, false);
        }
        for (int i = 0; i < 8; i++) {
            set(mod, fn, size - 1 - i, 8, false);
            set(mod, fn, 8, size - 1 - i, false);
        }
        set(mod, fn, 8, size - 8, true); // dark module
        if (version >= 7) {
            for (int i = 0; i < 6; i++)
                for (int j = 0; j < 3; j++) {
                    set(mod, fn, size - 11 + j, i, false);
                    set(mod, fn, i, size - 11 + j, false);
                }
        }
    }

    private static void drawFinder(boolean[][] mod, boolean[][] fn,
                                   int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++)
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                set(mod, fn, cx + dx, cy + dy, dist != 2 && dist != 4);
            }
    }

    private static void placeData(boolean[][] mod, boolean[][] fn,
                                  List<Boolean> bits) {
        int size = mod.length;
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!fn[y][x] && i < bits.size()) {
                        mod[y][x] = bits.get(i++);
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] mod, boolean[][] fn) {
        int size = mod.length;
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                if (fn[y][x]) continue;
                boolean flip;
                switch (MASK) {
                    case 0: flip = (x + y) % 2 == 0; break;
                    case 1: flip = y % 2 == 0; break;
                    case 2: flip = x % 3 == 0; break;
                    case 3: flip = (x + y) % 3 == 0; break;
                    case 4: flip = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: flip = (x * y) % 2 + (x * y) % 3 == 0; break;
                    case 6: flip = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                    default: flip = ((x + y) % 2 + (x * y) % 3) % 2 == 0;
                }
                if (flip) mod[y][x] = !mod[y][x];
            }
    }

    private static void drawFormat(boolean[][] mod, boolean[][] fn) {
        int size = mod.length;
        // EC level M indicator = 00; data = indicator(2) + mask(3)
        int data = MASK;
        int rem = data;
        for (int i = 0; i < 10; i++)
            rem = (rem << 1) ^ (((rem >>> 9) & 1) != 0 ? 0x537 : 0);
        int bits = ((data << 10) | (rem & 0x3FF)) ^ 0x5412;
        for (int i = 0; i < 15; i++) {
            boolean dark = ((bits >>> i) & 1) != 0;
            // First copy
            if (i < 6) set(mod, fn, 8, i, dark);
            else if (i == 6) set(mod, fn, 8, 7, dark);
            else if (i == 7) set(mod, fn, 8, 8, dark);
            else if (i == 8) set(mod, fn, 7, 8, dark);
            else set(mod, fn, 14 - i, 8, dark);
            // Second copy
            if (i < 8) set(mod, fn, size - 1 - i, 8, dark);
            else set(mod, fn, 8, size - 15 + i, dark);
        }
        set(mod, fn, 8, size - 8, true);
    }

    private static void drawVersion(boolean[][] mod, int version) {
        int rem = version;
        for (int i = 0; i < 12; i++)
            rem = (rem << 1) ^ (((rem >>> 11) & 1) != 0 ? 0x1F25 : 0);
        int bits = (version << 12) | (rem & 0xFFF);
        int size = mod.length;
        for (int i = 0; i < 18; i++) {
            boolean dark = ((bits >>> i) & 1) != 0;
            mod[i / 3][size - 11 + i % 3] = dark;
            mod[size - 11 + i % 3][i / 3] = dark;
        }
    }

    /** Render with quiet zone. Returns null if text too long. */
    public static Bitmap toBitmap(String text, int px) {
        boolean[][] mod = encode(text);
        if (mod == null) return null;
        int n = mod.length;
        int quiet = 4;
        int total = n + quiet * 2;
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[px * px];
        for (int y = 0; y < px; y++) {
            int my = y * total / px - quiet;
            for (int x = 0; x < px; x++) {
                int mx = x * total / px - quiet;
                boolean dark = mx >= 0 && my >= 0 && mx < n && my < n
                        && mod[my][mx];
                pixels[y * px + x] = dark ? Color.BLACK : Color.WHITE;
            }
        }
        bmp.setPixels(pixels, 0, px, 0, 0, px, px);
        return bmp;
    }
}
