package app.palm143;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

/**
 * Palm 本地配置存储（clean-room 自写）。
 *
 * 全部落在 SharedPreferences "palm" 里，无数据库、无文件。
 * 所有方法 static，第一个参数 Context（内部统一转 applicationContext，
 * 避免持有 Activity 引用）。deviceId 首次读取时自动生成 8 位 hex 并落盘；
 * phoneToken 由 {@link #ensureToken(Context)} 按需生成 64 位 hex。
 */
public final class Store {

    private static final String PREFS = "palm";

    private static final String K_BASE_URL = "baseUrl";
    private static final String K_PHONE_TOKEN = "phoneToken";
    private static final String K_KILL = "kill";
    private static final String K_TRUST_UNTIL = "trustUntil";
    private static final String K_PAIR_CODE = "pairCode";
    private static final String K_ADMIN_TOKEN = "adminToken";
    private static final String K_TEXT_COLOR = "textColorChoice";
    private static final String K_DEVICE_ID = "deviceId";
    private static final String K_SKIN = "skin";
    private static final String K_ACCENT = "accentChoice";
    private static final String K_CUSTOM_COLOR = "customColor";
    private static final String K_WIZARD_DONE = "wizardDone";
    private static final String K_PATTERN = "bg_pattern";
    private static final String K_A11Y_WAS_ON = "a11yWasOn";
    private static final String K_SERVICE_WANTED = "serviceWanted";

    private static final SecureRandom RANDOM = new SecureRandom();

    private Store() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // Type-safe reads: after an overlay upgrade a key could hold a
    // value of a different type than this build expects (written by
    // an older iteration). SharedPreferences getters throw
    // ClassCastException then -- on the launch path that reads as a
    // first-launch flash-crash. Return the default and drop the key.
    private static String safeString(Context ctx, String key) {
        try {
            String v = prefs(ctx).getString(key, "");
            return v == null ? "" : v;
        } catch (Throwable t) {
            try { prefs(ctx).edit().remove(key).apply(); }
            catch (Throwable ignored) {}
            return "";
        }
    }

    private static boolean safeBoolean(Context ctx, String key) {
        try {
            return prefs(ctx).getBoolean(key, false);
        } catch (Throwable t) {
            try { prefs(ctx).edit().remove(key).apply(); }
            catch (Throwable ignored) {}
            return false;
        }
    }

    private static long safeLong(Context ctx, String key) {
        try {
            return prefs(ctx).getLong(key, 0L);
        } catch (Throwable t) {
            try { prefs(ctx).edit().remove(key).apply(); }
            catch (Throwable ignored) {}
            return 0L;
        }
    }

    private static int safeInt(Context ctx, String key, int def) {
        try {
            return prefs(ctx).getInt(key, def);
        } catch (Throwable t) {
            try { prefs(ctx).edit().remove(key).apply(); }
            catch (Throwable ignored) {}
            return def;
        }
    }

    // ---------------------------------------------------------------- baseUrl

    /** 中继地址，如 https://relay.example.com（不带尾斜杠）。未配置返回 ""。 */
    public static String getBaseUrl(Context ctx) {
        return safeString(ctx, K_BASE_URL);
    }

    public static String baseUrl(Context ctx) {
        return getBaseUrl(ctx);
    }

    public static void setBaseUrl(Context ctx, String url) {
        String v = url == null ? "" : url.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        prefs(ctx).edit().putString(K_BASE_URL, v).apply();
    }

    // ------------------------------------------------------------- phoneToken

    /** 手机端令牌（请求头 X-Token）。未生成返回 ""。 */
    public static String getPhoneToken(Context ctx) {
        return safeString(ctx, K_PHONE_TOKEN);
    }

    public static String phoneToken(Context ctx) {
        return getPhoneToken(ctx);
    }

    public static void setPhoneToken(Context ctx, String token) {
        prefs(ctx).edit()
                .putString(K_PHONE_TOKEN, token == null ? "" : token.trim())
                .apply();
    }

    /**
     * 确保 phoneToken 存在：已有则原样返回，没有则生成 64 位随机 hex
     * （32 字节 SecureRandom）落盘后返回。
     */
    public static String ensureToken(Context ctx) {
        String existing = getPhoneToken(ctx);
        if (!existing.isEmpty()) {
            return existing;
        }
        String generated = randomHex(32);
        // commit：令牌丢了会导致配对失效，这里同步落盘更稳妥。
        prefs(ctx).edit().putString(K_PHONE_TOKEN, generated).commit();
        return generated;
    }

    // ------------------------------------------------------------- adminToken

    /** 管理员钥匙（自建中继时填进 Worker 的 ADMIN_TOKEN，给 AI 那边用）。 */
    public static String getAdminToken(Context ctx) {
        return safeString(ctx, K_ADMIN_TOKEN);
    }

    public static String ensureAdminToken(Context ctx) {
        String existing = getAdminToken(ctx);
        if (!existing.isEmpty()) return existing;
        String generated = randomHex(24);
        prefs(ctx).edit().putString(K_ADMIN_TOKEN, generated).commit();
        return generated;
    }

    /** 文字颜色：-1 自适应（默认），0 深色字，1 浅色字。 */
    public static int getTextColorChoice(Context ctx) {
        return safeInt(ctx, K_TEXT_COLOR, -1);
    }

    public static void setTextColorChoice(Context ctx, int choice) {
        prefs(ctx).edit().putInt(K_TEXT_COLOR, choice).apply();
    }

    // ------------------------------------------------------------------- kill

    /** 急停开关：true 时 Guard 拒绝一切工具（连接保持，见 LinkService）。 */
    public static boolean isKill(Context ctx) {
        return safeBoolean(ctx, K_KILL);
    }

    public static boolean getKill(Context ctx) {
        return isKill(ctx);
    }

    public static boolean kill(Context ctx) {
        return isKill(ctx);
    }

    public static void setKill(Context ctx, boolean kill) {
        prefs(ctx).edit().putBoolean(K_KILL, kill).commit();
    }

    // ------------------------------------------------------------- trustUntil

    /** 审批信任到期时间（epoch 毫秒）。0 表示无信任。 */
    public static long getTrustUntil(Context ctx) {
        return safeLong(ctx, K_TRUST_UNTIL);
    }

    public static long trustUntil(Context ctx) {
        return getTrustUntil(ctx);
    }

    public static void setTrustUntil(Context ctx, long untilMs) {
        prefs(ctx).edit().putLong(K_TRUST_UNTIL, untilMs).apply();
    }

    public static void clearTrust(Context ctx) {
        setTrustUntil(ctx, 0L);
    }

    // --------------------------------------------------------------- pairCode

    /** 配对码（认领/配对流程用），未设置返回 ""。 */
    public static String getPairCode(Context ctx) {
        return safeString(ctx, K_PAIR_CODE);
    }

    public static String pairCode(Context ctx) {
        return getPairCode(ctx);
    }

    public static void setPairCode(Context ctx, String code) {
        prefs(ctx).edit()
                .putString(K_PAIR_CODE, code == null ? "" : code.trim())
                .apply();
    }

    // --------------------------------------------------------------- deviceId

    /** 设备标识：首次读取自动生成 8 位 hex 并落盘，之后保持不变。 */
    public static String getDeviceId(Context ctx) {
        String v = safeString(ctx, K_DEVICE_ID);
        if (v == null || v.isEmpty()) {
            v = randomHex(4);
            prefs(ctx).edit().putString(K_DEVICE_ID, v).commit();
        }
        return v;
    }

    public static String deviceId(Context ctx) {
        return getDeviceId(ctx);
    }

    public static void setDeviceId(Context ctx, String id) {
        prefs(ctx).edit()
                .putString(K_DEVICE_ID, id == null ? "" : id.trim())
                .apply();
    }

    // ------------------------------------------------------------------- skin

    public static int getSkin(Context ctx) {
        return safeInt(ctx, K_SKIN, 8); // fresh: 晨雾山峦
    }

    public static void setSkin(Context ctx, int skin) {
        prefs(ctx).edit().putInt(K_SKIN, skin).apply();
    }

    /** Button/switch colour choice: -1 = follow theme, else index. */
    public static int getAccentChoice(Context ctx) {
        return safeInt(ctx, K_ACCENT, -1);
    }

    public static void setAccentChoice(Context ctx, int choice) {
        prefs(ctx).edit().putInt(K_ACCENT, choice).apply();
    }

    /** Custom skin colour picked from the swatch grid (ARGB, 0 = none). */
    public static int getCustomColor(Context ctx) {
        return safeInt(ctx, K_CUSTOM_COLOR, 0);
    }

    public static void setCustomColor(Context ctx, int color) {
        prefs(ctx).edit().putInt(K_CUSTOM_COLOR, color).apply();
    }

    // ------------------------------------------------- wizard / restore state

    /** Background overlay pattern; default checkerboard (most
     *  visible glass refraction), 0 = off. */
    /** Per-install secret so other apps cannot fake widget taps
     *  (the widget receiver itself must stay exported for the
     *  launcher). */
    public static String widgetSecret(Context ctx) {
        String v = prefs(ctx).getString("widget_secret", "");
        if (v == null || v.isEmpty()) {
            v = java.util.UUID.randomUUID().toString();
            prefs(ctx).edit().putString("widget_secret", v).apply();
        }
        return v;
    }

    public static int getBgPattern(Context ctx) {
        // 1.2.5: checkerboard default was too strong/flashy on
        // real devices (dark grey wash, glass unreadable). New
        // installs default to soft dots; existing checkerboard
        // users are migrated once to dots (they can re-pick
        // checkerboard afterwards, it is much weaker now anyway).
        if (!safeBoolean(ctx, "pattern_v125")) {
            prefs(ctx).edit().putBoolean("pattern_v125", true).apply();
            if (safeInt(ctx, K_PATTERN, 2) == 1) {
                prefs(ctx).edit().putInt(K_PATTERN, 2).apply();
            }
        }
        return safeInt(ctx, K_PATTERN, 2);
    }

    public static void setBgPattern(Context ctx, int pattern) {
        prefs(ctx).edit().putInt(K_PATTERN, pattern).apply();
    }

    public static boolean isWizardDone(Context ctx) {
        return safeBoolean(ctx, K_WIZARD_DONE);
    }

    public static void setWizardDone(Context ctx, boolean done) {
        prefs(ctx).edit().putBoolean(K_WIZARD_DONE, done).apply();
    }

    /** Accessibility was on at some point (overlay updates often
     *  switch it off; used to remind the user to re-enable). */
    public static boolean wasA11yOn(Context ctx) {
        return safeBoolean(ctx, K_A11Y_WAS_ON);
    }

    public static void setA11yWasOn(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(K_A11Y_WAS_ON, on).apply();
    }

    /** User explicitly started the service (boot/update restore). */
    public static boolean isServiceWanted(Context ctx) {
        return safeBoolean(ctx, K_SERVICE_WANTED);
    }

    public static void setServiceWanted(Context ctx, boolean wanted) {
        prefs(ctx).edit().putBoolean(K_SERVICE_WANTED, wanted).apply();
    }

    // ------------------------------------------------------- floating ball

    /** Floating ball master switch (default off). */
    public static boolean isFloatOn(Context ctx) {
        return safeBoolean(ctx, "float_on");
    }

    public static void setFloatOn(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("float_on", on).apply();
    }

    /** Global: ball stays when Palm is closed. Off = only while
     *  Palm is in the foreground. */
    public static boolean isFloatGlobal(Context ctx) {
        try {
            return prefs(ctx).getBoolean("float_global", true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setFloatGlobal(Context ctx, boolean global) {
        prefs(ctx).edit().putBoolean("float_global", global).apply();
    }

    /** Shape: 0 圆 / 1 胶囊 / 2 方圆 / 3 水滴. */
    public static int getFloatShape(Context ctx) {
        return safeInt(ctx, "float_shape", 0);
    }

    public static void setFloatShape(Context ctx, int shape) {
        prefs(ctx).edit().putInt("float_shape", shape).apply();
    }

    /** Ball size in dp, 36..72, default 44 (1.2.9: old 58
     *  default blocked too much of the screen; users still on
     *  the old default are migrated once, then free to resize). */
    public static final int FLOAT_SIZE_MIN = 36;
    public static final int FLOAT_SIZE_MAX = 72;
    public static final int FLOAT_SIZE_DEFAULT = 44;

    public static int clampFloatSize(int dp) {
        return Math.max(FLOAT_SIZE_MIN,
                Math.min(FLOAT_SIZE_MAX, dp));
    }

    public static int getFloatSize(Context ctx) {
        if (!safeBoolean(ctx, "float_size_v129")) {
            prefs(ctx).edit().putBoolean("float_size_v129", true)
                    .apply();
            if (safeInt(ctx, "float_size", FLOAT_SIZE_DEFAULT) == 58) {
                prefs(ctx).edit().putInt("float_size",
                        FLOAT_SIZE_DEFAULT).apply();
            }
        }
        return clampFloatSize(safeInt(ctx, "float_size",
                FLOAT_SIZE_DEFAULT));
    }

    public static void setFloatSize(Context ctx, int dp) {
        prefs(ctx).edit().putInt("float_size",
                clampFloatSize(dp)).apply();
    }

    /** Ball opacity percent, 35..100. */
    public static int getFloatAlpha(Context ctx) {
        return Math.max(35, Math.min(100,
                safeInt(ctx, "float_alpha", 92)));
    }

    public static void setFloatAlpha(Context ctx, int pct) {
        prefs(ctx).edit().putInt("float_alpha",
                Math.max(35, Math.min(100, pct))).apply();
    }

    /** Colour choice index into FloatBall.COLORS, -1 = blue default. */
    public static int getFloatColor(Context ctx) {
        return safeInt(ctx, "float_color", 0);
    }

    public static void setFloatColor(Context ctx, int idx) {
        prefs(ctx).edit().putInt("float_color", idx).apply();
    }

    public static int getFloatX(Context ctx) {
        return safeInt(ctx, "float_x", -1);
    }

    public static int getFloatY(Context ctx) {
        return safeInt(ctx, "float_y", -1);
    }

    public static void setFloatPos(Context ctx, int x, int y) {
        prefs(ctx).edit().putInt("float_x", x)
                .putInt("float_y", y).apply();
    }

    // ---------------------------------------------------------- voice notes

    /** Queue a voice note typed/spoken from the floating ball.
     *  The AI drains it with the voice.next tool. Capped at 20. */
    public static void addVoiceNote(Context ctx, String text) {
        if (text == null || text.trim().isEmpty()) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(
                    safeString(ctx, "voice_notes").isEmpty()
                            ? "[]" : safeString(ctx, "voice_notes"));
            org.json.JSONObject item = new org.json.JSONObject();
            item.put("text", text.trim());
            item.put("ts", System.currentTimeMillis());
            arr.put(item);
            while (arr.length() > 20) arr.remove(0);
            prefs(ctx).edit()
                    .putString("voice_notes", arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** Pop the oldest voice note, or null when empty. */
    public static org.json.JSONObject popVoiceNote(Context ctx) {
        try {
            String raw = safeString(ctx, "voice_notes");
            if (raw.isEmpty()) return null;
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            if (arr.length() == 0) return null;
            org.json.JSONObject first = arr.optJSONObject(0);
            arr.remove(0);
            prefs(ctx).edit()
                    .putString("voice_notes", arr.toString()).apply();
            if (first != null) first.put("remaining", arr.length());
            return first;
        } catch (Throwable t) {
            return null;
        }
    }

    public static int voiceNoteCount(Context ctx) {
        try {
            String raw = safeString(ctx, "voice_notes");
            return raw.isEmpty() ? 0
                    : new org.json.JSONArray(raw).length();
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------------------------------------------------- 内置 AI 配置
    // API Key 本身不在这里：AiAgent 用 Android Keystore 加密后
    // 单独存密文，这里只存预设/地址/模型/步数等非敏感配置。

    public static String getAiPreset(Context ctx) {
        String v = safeString(ctx, "aiPreset");
        return v.isEmpty() ? "deepseek" : v;
    }

    public static void setAiPreset(Context ctx, String id) {
        prefs(ctx).edit().putString("aiPreset",
                id == null ? "deepseek" : id).apply();
    }

    public static String getAiBaseUrl(Context ctx) {
        return safeString(ctx, "aiBaseUrl");
    }

    public static void setAiBaseUrl(Context ctx, String url) {
        prefs(ctx).edit().putString("aiBaseUrl",
                url == null ? "" : url.trim()).apply();
    }

    public static String getAiModel(Context ctx) {
        return safeString(ctx, "aiModel");
    }

    public static void setAiModel(Context ctx, String model) {
        prefs(ctx).edit().putString("aiModel",
                model == null ? "" : model.trim()).apply();
    }

    public static int getAiMaxSteps(Context ctx) {
        return AiAgent.clampSteps(safeInt(ctx, "aiMaxSteps", 0));
    }

    public static void setAiMaxSteps(Context ctx, int steps) {
        prefs(ctx).edit().putInt("aiMaxSteps",
                AiAgent.clampSteps(steps)).apply();
    }

    public static boolean isAiVision(Context ctx) {
        return safeBoolean(ctx, "aiVision");
    }

    public static void setAiVision(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("aiVision", on).apply();
    }

    /** 高刷新率（120/144Hz）默认开，用户可在「我的」关。 */
    public static boolean isHighRefresh(Context ctx) {
        try {
            return prefs(ctx).getBoolean("highRefresh", true);
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setHighRefresh(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean("highRefresh", on).apply();
    }

    // ------------------------------------------------------------------ utils

    private static String randomHex(int byteCount) {
        byte[] bytes = new byte[byteCount];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(byteCount * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
