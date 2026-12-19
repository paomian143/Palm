package app.palm143;

import org.json.JSONObject;

/**
 * One-line connection string the AI side can auto-parse, also the
 * QR payload:
 *   PALM1|<baseUrl>|<phoneToken>|<pairCode>|speed=turbo,tree=since,...
 * The 5th segment (1.2.6) carries the speed directives so the AI
 * side knows the defaults are already turbo -- nobody has to tell
 * it to speed up. Old 4-segment strings still decode (speed="").
 * Values come only from the user's own filled-in config -- nothing
 * is baked into the APK. Parser also accepts the old JSON form.
 */
public final class Pair {
    private Pair() {}

    public static String encode(String baseUrl, String token, String code) {
        return encode(baseUrl, token, code, "");
    }

    /** 1.2.7: 末段带管理员钥匙，AI 侧用它连中继（手机钥匙是
     *  手机连中继用的，两把别混）。旧串无此段照样能解。 */
    public static String encode(String baseUrl, String token, String code,
            String adminToken) {
        String s = "PALM1|" + clean(baseUrl) + "|" + clean(token)
                + "|" + clean(code) + "|" + Speed.FIELD;
        if (adminToken != null && !adminToken.trim().isEmpty()) {
            s += "|admin=" + clean(adminToken);
        }
        return s;
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim().replace("|", "");
    }

    /** Returns {baseUrl, phoneToken, pairCode, speedField} or null. */
    public static String[] decode(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        // Find the PALM1 token inside a longer pasted message too.
        int at = s.indexOf("PALM1|");
        if (at >= 0) {
            String tail = s.substring(at);
            int end = tail.length();
            for (int i = 0; i < tail.length(); i++) {
                char c = tail.charAt(i);
                if (Character.isWhitespace(c)) { end = i; break; }
            }
            String[] parts = tail.substring(0, end).split("\\|", -1);
            if (parts.length >= 3) {
                String admin = "";
                if (parts.length > 5 && parts[5].trim().startsWith("admin=")) {
                    admin = parts[5].trim().substring(6);
                }
                return new String[]{parts[1].trim(), parts[2].trim(),
                        parts.length > 3 ? parts[3].trim() : "",
                        parts.length > 4 ? parts[4].trim() : "", admin};
            }
            return null;
        }
        try {
            JSONObject json = new JSONObject(s);
            String url = json.optString("baseUrl", "").trim();
            String token = json.optString("phoneToken", "").trim();
            if (url.isEmpty() && token.isEmpty()) return null;
            return new String[]{url, token,
                    json.optString("pairCode", "").trim(),
                    json.optString("speed", "").trim()};
        } catch (Throwable t) {
            return null;
        }
    }
}
