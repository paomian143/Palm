package app.palm143;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * In-app update against the public GitHub repo paomian143/Palm.
 * Primary source: version.json on main (tiny, no API rate limit);
 * fallback: Releases API latest tag + .apk asset. Download goes to
 * cacheDir and installs through ApkProvider (same signature, so
 * overlay install keeps pairing). Release scheme: each release
 * bumps version.json {versionCode, versionName, apkUrl, notes} and
 * attaches Palm-x.y.z.apk to the matching GitHub Release.
 */
public final class Update {
    private Update() {}

    public static final String VERSION_URL =
            "https://raw.githubusercontent.com/paomian143/Palm/main/version.json";
    public static final String RELEASES_URL =
            "https://api.github.com/repos/paomian143/Palm/releases/latest";

    public static class Info {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String notes = "";
    }

    public interface Callback {
        void onResult(Info info, String error);
    }

    public static int currentVersionCode(Activity a) {
        try {
            return (int) a.getPackageManager()
                    .getPackageInfo(a.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String currentVersionName(Activity a) {
        try {
            String v = a.getPackageManager()
                    .getPackageInfo(a.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Network on a worker thread; callback on the UI thread. */
    public static void check(Activity a, Callback cb) {
        new Thread(() -> {
            Info info = null;
            String error = null;
            try {
                info = fetchVersionJson();
            } catch (Throwable t) {
                error = t.getMessage();
            }
            if (info == null) {
                try {
                    info = fetchLatestRelease();
                    error = null;
                } catch (Throwable t) {
                    if (error == null) error = t.getMessage();
                }
            }
            final Info fi = info;
            final String fe = error;
            a.runOnUiThread(() -> cb.onResult(fi, fe));
        }, "palm-update").start();
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection conn =
                (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "Palm-Android");
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400
                    ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) throw new Exception("HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            if (code >= 400) throw new Exception("HTTP " + code);
            return out.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    static Info parseVersionJson(String body) throws Exception {
        JSONObject json = new JSONObject(body);
        Info info = new Info();
        info.versionCode = json.optInt("versionCode", 0);
        info.versionName = json.optString("versionName", "");
        info.apkUrl = json.optString("apkUrl", "");
        info.notes = json.optString("notes", "");
        if (info.versionCode <= 0) throw new Exception("版本信息不完整");
        return info;
    }

    private static Info fetchVersionJson() throws Exception {
        return parseVersionJson(httpGet(VERSION_URL));
    }

    static Info parseRelease(String body) throws Exception {
        JSONObject json = new JSONObject(body);
        String tag = json.optString("tag_name", "").trim();
        String name = tag.startsWith("v") ? tag.substring(1) : tag;
        Info info = new Info();
        info.versionName = name;
        info.versionCode = versionCodeOf(name);
        info.notes = json.optString("body", "");
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String assetName = asset.optString("name", "");
                if (assetName.toLowerCase().endsWith(".apk")) {
                    info.apkUrl = asset.optString("browser_download_url", "");
                    break;
                }
            }
        }
        if (info.versionCode <= 0) throw new Exception("没有可用的 Release");
        return info;
    }

    /** "1.2.4" -> 124 (matches manifest versionCode scheme). */
    static int versionCodeOf(String versionName) {
        try {
            String[] p = versionName.trim().split("\\.");
            if (p.length < 3) return 0;
            return Integer.parseInt(p[0]) * 100
                    + Integer.parseInt(p[1]) * 10
                    + Integer.parseInt(p[2].replaceAll("[^0-9].*$", ""));
        } catch (Throwable t) {
            return 0;
        }
    }

    private static Info fetchLatestRelease() throws Exception {
        return parseRelease(httpGet(RELEASES_URL));
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onDone(File apk, String error);
    }

    public static void download(Activity a, Info info,
                                DownloadCallback cb) {
        if (info.apkUrl == null
                || !info.apkUrl.toLowerCase().startsWith("https://")) {
            cb.onDone(null, "下载地址不是 https，已拒绝");
            return;
        }
        new Thread(() -> {
            File out = new File(a.getCacheDir(),
                    "Palm-" + info.versionName + ".apk");
            String error = null;
            HttpURLConnection conn = null;
            try {
                if (info.apkUrl == null || info.apkUrl.isEmpty())
                    throw new Exception("这个版本没有 APK 下载地址");
                conn = (HttpURLConnection)
                        new URL(info.apkUrl).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "Palm-Android");
                int code = conn.getResponseCode();
                if (code >= 400) throw new Exception("下载失败 HTTP " + code);
                long total = conn.getContentLengthLong();
                long done = 0;
                int lastPct = -1;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                final int p = pct;
                                a.runOnUiThread(() -> cb.onProgress(p));
                            }
                        }
                    }
                }
                if (out.length() < 10000)
                    throw new Exception("下载的文件太小，可能不是 APK");
            } catch (Throwable t) {
                error = t.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
            final String fe = error;
            a.runOnUiThread(() -> cb.onDone(fe == null ? out : null, fe));
        }, "palm-download").start();
    }

    /** Fire the system installer; returns false if install-unknown
     *  permission is missing (caller guides to settings). */
    public static boolean install(Activity a, File apk) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !a.getPackageManager().canRequestPackageInstalls()) {
            try {
                a.startActivity(new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Throwable ignored) {}
            return false;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(ApkProvider.uriFor(a, apk),
                    "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(intent);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
