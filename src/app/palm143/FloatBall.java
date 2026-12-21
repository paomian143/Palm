package app.palm143;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

/**
 * 悬浮球 (1.2.5, clean-room 自写，交互参考 Mimir 悬浮球的公开说明：
 * 按住说话、松开预览、单击发送、双击打开 Palm、全局开关)。
 *
 * - 造型可自定义：圆 / 胶囊 / 方圆 / 水滴，大小、透明度、颜色
 *   都在「工具」页悬浮球卡里调，存 Store。
 * - 球上小圆点 = 连接状态（绿在线 / 红急停 / 灰离线），
 *   无障碍没开时显示「!」角标。
 * - 单击（无预览时）打开状态小窗，再单击球关闭（无单独关闭钮）。
 * - 按住 >350ms 开始语音识别（系统 SpeechRecognizer，需录音
 *   权限），松开弹预览框可改字，点「发送」或再单击球发送：
 *   存入语音留言队列，AI 用 voice.next 工具取走，同时复制到
 *   剪贴板兜底。识别不可用时预览框可直接打字。
 * - 全局开关开：前台服务常驻，关掉 Palm 球还在；关：只在
 *   Palm 前台显示（MainActivity onResume/onPause 驱动）。
 * - 拖动移动，松手贴边并记住位置。
 */
public class FloatBall extends Service {

    static final String[] SHAPES = {"圆", "胶囊", "方圆", "水滴"};
    static final String[] COLOR_NAMES = {"蓝", "绿", "橙", "粉", "紫", "黑"};
    static final int[] COLORS = {0xFF0A84FF, 0xFF34C759, 0xFFFF9F0A,
            0xFFFF375F, 0xFF7D5CFF, 0xFF2C2C30};

    private static final int NOTIF_ID = 14302;
    private static final String CHANNEL = "palm_float";

    private static volatile FloatBall instance;
    private static volatile boolean appForeground;

    private WindowManager wm;
    private BallView ball;
    private WindowManager.LayoutParams ballLp;
    private View panel;
    private EditText panelInput;
    private TextView panelTitle;
    private SpeechRecognizer recognizer;
    private boolean listening;
    private String heard = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            if (ball != null) ball.invalidate();
            handler.postDelayed(this, 2000);
        }
    };

    // ------------------------------------------------------------ control

    /** Reconcile ball visibility with settings + foreground state.
     *  Called from MainActivity resume/pause and settings changes. */
    static void sync(Context ctx, boolean foreground) {
        appForeground = foreground;
        Context app = ctx.getApplicationContext();
        boolean want = Store.isFloatOn(app)
                && Settings.canDrawOverlays(app)
                && (Store.isFloatGlobal(app) || foreground);
        if (want) {
            try {
                Intent i = new Intent(app, FloatBall.class);
                if (Build.VERSION.SDK_INT >= 26) {
                    app.startForegroundService(i);
                } else {
                    app.startService(i);
                }
            } catch (Throwable ignored) {}
            FloatBall svc = instance;
            if (svc != null) svc.handler.post(svc::showBall);
        } else {
            FloatBall svc = instance;
            if (svc != null) svc.handler.post(svc::hideAll);
            if (!Store.isFloatOn(app)) {
                try {
                    app.stopService(new Intent(app, FloatBall.class));
                } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        try { startForegroundCompat(); } catch (Throwable ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try { startForegroundCompat(); } catch (Throwable ignored) {}
        handler.post(this::showBall);
        return Store.isFloatGlobal(this) ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        hideAll();
        destroyRecognizer();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL, "Palm 悬浮球",
                        NotificationManager.IMPORTANCE_MIN));
            }
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 2, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        Notification n = b.setContentTitle("Palm 悬浮球")
                .setContentText("按住说话，单击开/关状态，双击打开 Palm")
                .setSmallIcon(android.R.drawable.presence_online)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        startForeground(NOTIF_ID, n);
    }

    // --------------------------------------------------------------- ball

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int ballW() {
        int size = dp(Store.getFloatSize(this));
        return Store.getFloatShape(this) == 1 ? Math.round(size * 1.55f) : size;
    }

    private int ballH() { return dp(Store.getFloatSize(this)); }

    private void showBall() {
        if (!Store.isFloatOn(this) || !Settings.canDrawOverlays(this)) {
            hideAll();
            return;
        }
        if (!Store.isFloatGlobal(this) && !appForeground) {
            hideAll();
            return;
        }
        try {
            if (ball == null) {
                ball = new BallView(this);
                ball.setContentDescription("Palm 悬浮球");
                ballLp = new WindowManager.LayoutParams(
                        ballW(), ballH(),
                        Build.VERSION.SDK_INT >= 26
                                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                                : WindowManager.LayoutParams.TYPE_PHONE,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                ballLp.gravity = Gravity.TOP | Gravity.START;
                int x = Store.getFloatX(this);
                int y = Store.getFloatY(this);
                int screenW = getResources().getDisplayMetrics().widthPixels;
                ballLp.x = x >= 0 ? x : screenW - ballW() - dp(12);
                ballLp.y = y >= 0 ? y : dp(220);
                wm.addView(ball, ballLp);
                handler.removeCallbacks(statusTick);
                handler.post(statusTick);
            } else {
                ballLp.width = ballW();
                ballLp.height = ballH();
                wm.updateViewLayout(ball, ballLp);
                ball.invalidate();
            }
            ball.setAlpha(Store.getFloatAlpha(this) / 100f);
        } catch (Throwable ignored) {}
    }

    private void hideAll() {
        hidePanel();
        if (ball != null) {
            try { wm.removeView(ball); } catch (Throwable ignored) {}
            ball = null;
        }
    }

    private void snapToEdge() {
        if (ball == null || ballLp == null) return;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        ballLp.x = ballLp.x + ballW() / 2 < screenW / 2
                ? dp(8) : screenW - ballW() - dp(8);
        ballLp.y = Math.max(dp(40),
                Math.min(screenH - ballH() - dp(40), ballLp.y));
        try { wm.updateViewLayout(ball, ballLp); } catch (Throwable ignored) {}
        Store.setFloatPos(this, ballLp.x, ballLp.y);
    }

    // -------------------------------------------------------------- panel

    private void hidePanel() {
        if (panel != null) {
            try { wm.removeView(panel); } catch (Throwable ignored) {}
            panel = null;
            panelInput = null;
            panelTitle = null;
        }
    }

    private WindowManager.LayoutParams panelLp(boolean focusable) {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Math.min(screenW - dp(32), dp(340)),
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                (focusable ? 0
                        : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        return lp;
    }

    private LinearLayout panelShell(String title) {
        hidePanel();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(16));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(22));
        bg.setColor(0xF21C1E24);
        box.setBackground(bg);
        panelTitle = new TextView(this);
        panelTitle.setText(title);
        panelTitle.setTextColor(Color.WHITE);
        panelTitle.setTextSize(16);
        panelTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(panelTitle);
        panel = box;
        return box;
    }

    private Button panelButton(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(click);
        return b;
    }

    private TextView panelText(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(14);
        tv.setPadding(0, dp(8), 0, dp(4));
        return tv;
    }

    /** Single tap: status mini-window + quick emergency stop. */
    private void showStatusPanel() {
        LinearLayout box = panelShell("Palm 状态");
        boolean kill = Store.isKill(this);
        boolean a11y = PalmA11y.instance != null;
        String state = kill ? "急停中（拒绝一切远程指令）"
                : LinkService.wsActive ? "在线，中继已连接"
                : "离线，未连接中继";
        box.addView(panelText(state, Color.WHITE));
        if (!a11y) {
            box.addView(panelText(Engine.a11yFaulted(this)
                    ? "无障碍故障，正在自动恢复…"
                    : "无障碍未开启，悬浮球只能说话/看状态，AI 还不能看屏操控。",
                    0xFFFFB340));
        }
        int notes = Store.voiceNoteCount(this);
        if (notes > 0) {
            box.addView(panelText("有 " + notes + " 条语音留言等 AI 取走",
                    0xFFB9C4D2));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(panelButton(kill ? "解除急停" : "快捷急停", v -> {
            boolean now = !Store.isKill(this);
            Store.setKill(this, now);
            // 1.2.7: 急停只拒绝指令，不断连接、不停前台服务。
            // 旧版停服务后解除不重启，且进程被系统回收导致
            // 软件直接关闭、悬浮球消失。现在解除即恢复。
            if (!now) {
                Store.setServiceWanted(this, true);
                try { LinkService.start(this); } catch (Throwable ignored) {}
            }
            PalmWidget.refreshAll(this);
            toast(now ? "急停已打开，AI 不能操作" : "急停已解除");
            hidePanel();
            if (ball != null) ball.invalidate();
        }), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(panelButton("打开 Palm", v -> {
            hidePanel();
            openPalm();
        }), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (!a11y) {
            row.addView(panelButton("开无障碍", v -> {
                hidePanel();
                try {
                    Intent i = new Intent(
                            Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {}
            }), new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        box.addView(row);
        box.addView(panelText("再点一次悬浮球关闭", 0xFF8494A8));
        try { wm.addView(panel, panelLp(false)); }
        catch (Throwable ignored) { panel = null; }
    }

    /** Release after speaking: editable preview, tap 发送 (or tap
     *  the ball again) to send. */
    private void showPreview(String text) {
        LinearLayout box = panelShell("预览（可改字）");
        panelInput = new EditText(this);
        panelInput.setText(text);
        panelInput.setHint("没听清就直接打字…");
        panelInput.setTextColor(Color.WHITE);
        panelInput.setHintTextColor(0xFF8494A8);
        panelInput.setSelection(panelInput.getText().length());
        box.addView(panelInput);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(panelButton("发送", v -> sendPreview()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(panelButton("重说", v -> {
            hidePanel();
            startListening();
        }), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(panelButton("取消", v -> hidePanel()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(row);
        try { wm.addView(panel, panelLp(true)); }
        catch (Throwable ignored) { panel = null; panelInput = null; }
    }

    private void sendPreview() {
        String text = panelInput != null
                ? panelInput.getText().toString().trim() : "";
        hidePanel();
        if (text.isEmpty()) {
            toast("是空的，没发送");
            return;
        }
        Store.addVoiceNote(this, text);
        try {
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("palm-voice", text));
            }
        } catch (Throwable ignored) {}
        toast("已发送，AI 会取走（也复制到剪贴板了）");
    }

    private void openPalm() {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    private void toast(String msg) {
        handler.post(() -> {
            try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
            catch (Throwable ignored) {}
        });
    }

    // ------------------------------------------------------------- speech

    private void destroyRecognizer() {
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (Throwable ignored) {}
            recognizer = null;
        }
        listening = false;
    }

    private void startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            toast("没给录音权限，先去 Palm 工具页授权");
            showPreview("");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("这台手机没有语音识别服务，直接打字吧");
            showPreview("");
            return;
        }
        heard = "";
        showPreview("正在听…说完松开");
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                recognizer.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle p) {}
                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rms) {}
                    @Override public void onBufferReceived(byte[] b) {}
                    @Override public void onEndOfSpeech() {}
                    @Override public void onError(int error) {
                        listening = false;
                        if (panelInput != null && heard.isEmpty()) {
                            panelInput.setText("");
                            panelInput.setHint("没听清，直接打字或点重说");
                        }
                    }
                    @Override public void onResults(Bundle results) {
                        listening = false;
                        ArrayList<String> list = results.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()) {
                            heard = list.get(0);
                        }
                        if (panelInput != null) {
                            panelInput.setText(heard);
                            panelInput.setSelection(heard.length());
                        }
                    }
                    @Override public void onPartialResults(Bundle partial) {
                        ArrayList<String> list = partial.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION);
                        if (list != null && !list.isEmpty()
                                && panelInput != null) {
                            heard = list.get(0);
                            panelInput.setText(heard);
                            panelInput.setSelection(heard.length());
                        }
                    }
                    @Override public void onEvent(int t, Bundle p) {}
                });
            }
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            recognizer.startListening(intent);
            listening = true;
        } catch (Throwable t) {
            listening = false;
            if (panelInput != null) {
                panelInput.setText("");
                panelInput.setHint("识别启动失败，直接打字吧");
            }
        }
    }

    private void stopListening() {
        if (recognizer != null && listening) {
            try { recognizer.stopListening(); } catch (Throwable ignored) {}
        }
        listening = false;
        // Preview already shows live text; final result lands in it.
        if (panelTitle != null) panelTitle.setText("预览（可改字，点发送）");
    }

    // ----------------------------------------------------------- ball view

    private class BallView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downRawX, downRawY;
        private int startX, startY;
        private long downAt, lastTapAt;
        private boolean dragging, holding;
        private final Runnable holdStart = () -> {
            if (!dragging) {
                holding = true;
                startListening();
            }
        };

        BallView(Context ctx) { super(ctx); }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            int colorIdx = Math.max(0, Math.min(COLORS.length - 1,
                    Store.getFloatColor(getContext())));
            int color = COLORS[colorIdx];
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            int shape = Store.getFloatShape(getContext());
            RectF rect = new RectF(2, 2, w - 2, h - 2);
            switch (shape) {
                case 1: // capsule
                    canvas.drawRoundRect(rect, h / 2f, h / 2f, paint);
                    break;
                case 2: // rounded square
                    canvas.drawRoundRect(rect, h * 0.30f, h * 0.30f, paint);
                    break;
                case 3: { // teardrop
                    Path p = new Path();
                    p.moveTo(w * 0.50f, h * 0.04f);
                    p.cubicTo(w * 0.92f, h * 0.42f, w * 0.88f, h * 0.96f,
                            w * 0.50f, h * 0.96f);
                    p.cubicTo(w * 0.12f, h * 0.96f, w * 0.08f, h * 0.42f,
                            w * 0.50f, h * 0.04f);
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                }
                default: // circle
                    canvas.drawCircle(w / 2f, h / 2f,
                            Math.min(w, h) / 2f - 2, paint);
                    break;
            }
            // gloss highlight
            paint.setColor(0x38FFFFFF);
            canvas.drawCircle(w * 0.36f, h * 0.30f,
                    Math.min(w, h) * 0.20f, paint);
            // mic glyph (simple capsule + arc)
            paint.setColor(Color.WHITE);
            float cx = w / 2f, cy = h / 2f;
            float mw = Math.min(w, h) * 0.16f;
            float mh = Math.min(w, h) * 0.30f;
            canvas.drawRoundRect(new RectF(cx - mw / 2, cy - mh * 0.75f,
                    cx + mw / 2, cy + mh * 0.25f), mw / 2, mw / 2, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.045f));
            float r = Math.min(w, h) * 0.20f;
            canvas.drawArc(new RectF(cx - r, cy - r * 0.9f, cx + r,
                    cy + r * 1.1f), 20f, 140f, false, paint);
            canvas.drawLine(cx, cy + r * 1.05f, cx, cy + r * 1.45f, paint);
            paint.setStyle(Paint.Style.FILL);
            // status dot
            int dot = Store.isKill(getContext()) ? 0xFFFF3B30
                    : LinkService.wsActive ? 0xFF34C759 : 0xFF9AA4B2;
            float badge = Math.min(w, h) * 0.16f;
            paint.setColor(Color.WHITE);
            canvas.drawCircle(w - badge, badge, badge * 0.95f, paint);
            paint.setColor(dot);
            canvas.drawCircle(w - badge, badge, badge * 0.68f, paint);
            // accessibility badge
            if (PalmA11y.instance == null) {
                paint.setColor(0xFFFF9F0A);
                canvas.drawCircle(badge, badge, badge, paint);
                paint.setColor(Color.WHITE);
                paint.setTextSize(badge * 1.35f);
                paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("!", badge, badge * 1.45f, paint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = ballLp.x;
                    startY = ballLp.y;
                    downAt = System.currentTimeMillis();
                    dragging = false;
                    holding = false;
                    handler.postDelayed(holdStart, 350);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downRawX;
                    float dy = e.getRawY() - downRawY;
                    if (!dragging && Math.hypot(dx, dy) > dp(10)) {
                        dragging = true;
                        handler.removeCallbacks(holdStart);
                        if (holding) { stopListening(); holding = false; }
                    }
                    if (dragging) {
                        ballLp.x = startX + Math.round(dx);
                        ballLp.y = startY + Math.round(dy);
                        try { wm.updateViewLayout(ball, ballLp); }
                        catch (Throwable ignored) {}
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    handler.removeCallbacks(holdStart);
                    if (dragging) {
                        snapToEdge();
                    } else if (holding) {
                        holding = false;
                        stopListening();
                    } else if (e.getActionMasked()
                            == MotionEvent.ACTION_UP) {
                        long now = System.currentTimeMillis();
                        if (panelInput != null) {
                            // Preview open: single tap on ball = send.
                            sendPreview();
                            lastTapAt = 0;
                        } else if (panel != null) {
                            // 1.2.9: status panel open -> tap ball
                            // again closes it (no close button).
                            hidePanel();
                            lastTapAt = 0;
                        } else if (now - lastTapAt < 350) {
                            lastTapAt = 0;
                            hidePanel();
                            openPalm();
                        } else {
                            lastTapAt = now;
                            handler.postDelayed(() -> {
                                if (lastTapAt == now && panel == null) {
                                    showStatusPanel();
                                }
                            }, 360);
                        }
                    }
                    dragging = false;
                    return true;
                }
                default:
                    return super.onTouchEvent(e);
            }
        }
    }
}
