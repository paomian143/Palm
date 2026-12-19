package app.palm143;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * After reboot or overlay update: restart the link service if the
 * user had it running, and if accessibility got switched off by
 * the system (common after overlay installs) post a reminder that
 * jumps straight to accessibility settings.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        try {
            if (Store.isServiceWanted(ctx) && !Store.getKill(ctx)
                    && !Store.getBaseUrl(ctx).isEmpty()) {
                LinkService.start(ctx);
            }
            if (Store.wasA11yOn(ctx) && !isA11yEnabled(ctx)) {
                // 1.2.8: 先用 Shizuku 自动重开，失败才提醒手动开。
                final Context app = ctx.getApplicationContext();
                new Thread(() -> {
                    if (!Engine.ensureA11yViaShizuku(app)) {
                        notifyA11yOff(app);
                    }
                }, "palm-a11y-heal").start();
            }
            PalmWidget.refreshAll(ctx);
        } catch (Throwable ignored) {}
    }

    static boolean isA11yEnabled(Context ctx) {
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return enabled != null
                    && enabled.contains(ctx.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void notifyA11yOff(Context ctx) {
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        String channel = "palm_alert";
        if (android.os.Build.VERSION.SDK_INT >= 26
                && nm.getNotificationChannel(channel) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    channel, "Palm 提醒",
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent open = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | PendingIntent.FLAG_IMMUTABLE;
        Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, channel)
                : new Notification.Builder(ctx);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Palm 无障碍被系统关了")
                .setContentText("点这里重新打开，AI 才能看屏操控")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(
                        ctx, 3, open, flags));
        nm.notify(14302, b.build());
    }
}
