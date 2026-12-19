package app.palm143;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Desktop widget: connection status + one-tap start/stop.
 *  Glass look approximated with a translucent rounded background
 *  (RemoteViews cannot run the AGSL glass shader). */
public class PalmWidget extends AppWidgetProvider {
    public static final String ACTION_TOGGLE = "app.palm143.WIDGET_TOGGLE";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) mgr.updateAppWidget(id, buildViews(ctx));
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        if (ACTION_TOGGLE.equals(intent.getAction())
                && Store.widgetSecret(ctx).equals(
                        intent.getStringExtra("s"))) {
            toggle(ctx);
            refreshAll(ctx);
        }
    }

    static void toggle(Context ctx) {
        if (LinkService.running) {
            Store.setServiceWanted(ctx, false);
            LinkService.stop(ctx);
        } else if (!Store.getKill(ctx)
                && !Store.getBaseUrl(ctx).isEmpty()) {
            Store.setServiceWanted(ctx, true);
            LinkService.start(ctx);
        } else {
            // Not configured / kill switch on: open the app instead.
            Intent launch = ctx.getPackageManager()
                    .getLaunchIntentForPackage(ctx.getPackageName());
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(launch);
            }
        }
    }

    public static void refreshAll(Context ctx) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            int[] ids = mgr.getAppWidgetIds(
                    new ComponentName(ctx, PalmWidget.class));
            for (int id : ids) mgr.updateAppWidget(id, buildViews(ctx));
        } catch (Throwable ignored) {}
    }

    static RemoteViews buildViews(Context ctx) {
        RemoteViews views = new RemoteViews(ctx.getPackageName(),
                R.layout.widget_palm);
        boolean online = LinkService.wsActive;
        boolean running = LinkService.running;
        views.setTextViewText(R.id.widget_status,
                online ? "● 在线" : (running ? "◐ 连接中…" : "○ 离线"));
        views.setTextViewText(R.id.widget_button,
                running ? "停止服务" : "启动服务");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | PendingIntent.FLAG_IMMUTABLE;
        Intent toggle = new Intent(ctx, PalmWidget.class)
                .setAction(ACTION_TOGGLE)
                .putExtra("s", Store.widgetSecret(ctx));
        views.setOnClickPendingIntent(R.id.widget_button,
                PendingIntent.getBroadcast(ctx, 1, toggle, flags));
        Intent launch = ctx.getPackageManager()
                .getLaunchIntentForPackage(ctx.getPackageName());
        if (launch != null) {
            views.setOnClickPendingIntent(R.id.widget_root,
                    PendingIntent.getActivity(ctx, 2, launch, flags));
        }
        return views;
    }
}
