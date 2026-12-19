package app.palm143;

import android.app.Application;
import android.content.Context;

/**
 * Installs the crash logger for the whole process (UI + services),
 * so a crash in LinkService/Media is recorded too, not only crashes
 * after MainActivity happened to run. The log lands in the app's
 * private files as crash.txt and is shown under 我的 → 上次闪退记录.
 *
 * <p>Installed from PalmShizukuProvider as well as here: content
 * providers are created BEFORE Application.onCreate, so a provider /
 * early-process crash on first launch previously left no log at all
 * and looked like an unexplained flash-crash.
 */
public class PalmApp extends Application {

    private static volatile boolean loggerInstalled;

    public static void installCrashLogger(final Context ctx) {
        if (loggerInstalled || ctx == null) return;
        synchronized (PalmApp.class) {
            if (loggerInstalled) return;
            loggerInstalled = true;
            final Context app = ctx.getApplicationContext() != null
                    ? ctx.getApplicationContext() : ctx;
            final Thread.UncaughtExceptionHandler prev =
                    Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
                writeCrash(app, thread, error);
                if (prev != null) prev.uncaughtException(thread, error);
            });
        }
    }

    /** Write crash.txt (rotating the previous one to crash-prev.txt). */
    static void writeCrash(Context app, Thread thread, Throwable error) {
        try {
            java.io.File dir = app.getFilesDir();
            java.io.File f = new java.io.File(dir, "crash.txt");
            try {
                java.io.File prevFile =
                        new java.io.File(dir, "crash-prev.txt");
                if (f.exists()) {
                    if (prevFile.exists()) prevFile.delete();
                    f.renameTo(prevFile);
                }
            } catch (Throwable ignored) {
            }
            String when = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date());
            try (java.io.FileWriter w = new java.io.FileWriter(f)) {
                w.write("Palm " + Engine.VERSION + " " + when
                        + " thread=" + thread.getName() + "\n"
                        + android.util.Log.getStackTraceString(error));
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        installCrashLogger(this);
    }
}
