package app.palm143;

import rikka.shizuku.ShizukuProvider;

/**
 * Shizuku provider without the Sui (Magisk) auto-initialisation.
 *
 * <p>The stock {@link ShizukuProvider#onCreate()} calls
 * {@code Sui.init()}, which reflectively looks up the hidden API
 * {@code android.os.ServiceManager.getService}. On newer targetSdk
 * levels that lookup is blocked, the cached Method stays null, and
 * the follow-up invoke throws a NullPointerException inside the
 * provider — i.e. the process dies before MainActivity ever runs
 * ("打不开一直闪退"). Palm only uses the Shizuku manager binder
 * delivered through {@code call("sendBinder", ...)}, which is
 * inherited unchanged, so skipping Sui init loses nothing.
 */
public class PalmShizukuProvider extends ShizukuProvider {

    @Override
    public boolean onCreate() {
        // Deliberately do not call super.onCreate(): it only does
        // Sui initialisation, which Palm does not use.
        // Providers run before Application.onCreate: install the
        // crash logger here so even an early first-launch crash
        // leaves a readable stack in crash.txt.
        try { PalmApp.installCrashLogger(getContext()); }
        catch (Throwable ignored) {}
        return true;
    }
}
