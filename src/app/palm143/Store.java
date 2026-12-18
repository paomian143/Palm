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
        return safeInt(ctx, K_SKIN, 0);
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
