package app.palm143;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;

import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 工具执行审批（clean-room 自写）。{@link #approve} 是阻塞调用，
 * 必须在工作线程上调用（主线程调用会直接拒绝，避免死锁/ANR）。
 *
 * 规则（按顺序判定）：
 * 1. kill 急停开启 -> 一律拒绝（只读工具也不例外）。
 * 2. 只读工具 -> 免审放行。
 * 3. 破坏性工具（files.delete、shell 含 rm / pm uninstall / pm clear /
 *    settings put / reboot）-> 每次都弹审批，批准不产生信任。
 * 4. 其余普通工具 -> trustUntil 未过期免弹；否则弹审批，
 *    批准后 trustUntil = now + 24h。
 * 5. 用户拒绝或审批超时 60s -> 清除信任并拒绝。
 *
 * 审批 UI：系统 AlertDialog + TYPE_APPLICATION_OVERLAY 窗口，
 * 需要悬浮窗权限（Settings.canDrawOverlays）；无权限时直接拒绝
 * （技术性拒绝，不清信任）。普通工具在信任有效期内不需要悬浮窗权限。
 */
public final class Guard {

    /** 批准普通工具后授予的信任时长：24 小时。 */
    public static final long TRUST_MS = 24L * 60L * 60L * 1000L;

    /** 审批弹窗等待上限：60 秒，超时按拒绝处理。 */
    public static final long APPROVE_TIMEOUT_MS = 60_000L;

    private static final Set<String> READ_ONLY = new HashSet<>();
    static {
        READ_ONLY.add("ping");
        READ_ONLY.add("status");
        READ_ONLY.add("a11y.tree");
        READ_ONLY.add("a11y.see");
        READ_ONLY.add("a11y.wait");
        READ_ONLY.add("files.list");
        READ_ONLY.add("files.read");
        READ_ONLY.add("shell.check");
        READ_ONLY.add("audio.status");
        READ_ONLY.add("screen.status");
        READ_ONLY.add("audio.next");
        READ_ONLY.add("screen.next");
        READ_ONLY.add("voice.next");
        READ_ONLY.add("voice.count");
        READ_ONLY.add("speed");
        READ_ONLY.add("speed.prompt");
    }

    /** shell 命令里的 rm（独立词，避免误伤 "confirm" 之类）。 */
    private static final Pattern RM_PATTERN =
            Pattern.compile("(?<![\\w./-])rm(?=\\s|$)");

    private Guard() {
    }

    public static boolean isReadOnly(String tool) {
        return tool != null && READ_ONLY.contains(tool);
    }

    public static boolean isDestructive(String tool, JSONObject args) {
        if (tool == null) {
            return false;
        }
        if ("files.delete".equals(tool)) {
            return true;
        }
        if ("files.write".equals(tool) && args != null
                && !args.optBoolean("append", false)) {
            // Overwriting an existing file is destructive.
            String path = args.optString("path", "");
            try {
                java.io.File root = android.os.Environment
                        .getExternalStorageDirectory().getCanonicalFile();
                java.io.File target = path.startsWith("/")
                        ? new java.io.File(path).getCanonicalFile()
                        : new java.io.File(root, path).getCanonicalFile();
                if (target.getPath().startsWith(root.getPath())
                        && target.isFile() && target.length() > 0) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        if ("shell".equals(tool)) {
            String cmd = args == null ? "" : args.optString("cmd", "");
            return isDestructiveShell(cmd);
        }
        return false;
    }

    static boolean isDestructiveShell(String cmd) {
        if (cmd == null || cmd.isEmpty()) {
            return false;
        }
        String c = cmd.toLowerCase();
        if (RM_PATTERN.matcher(c).find()) {
            return true;
        }
        return c.contains("pm uninstall")
                || c.contains("pm clear")
                || c.contains("pm disable")
                || c.contains("settings put")
                || c.contains("reboot")
                || c.contains("shutdown")
                || c.contains("mkfs")
                || c.contains("shred")
                || c.contains("truncate")
                || c.contains("-delete")
                || c.contains("killall")
                || c.contains("setprop")
                || c.contains("svc wifi")
                || c.contains("svc data")
                || Pattern.compile("(?<![\\w./-])dd(?=\\s|$)")
                        .matcher(c).find()
                || Pattern.compile("(?<![\\w./-])mv(?=\\s|$)")
                        .matcher(c).find();
    }

    /**
     * 阻塞审批。返回 true 才允许执行该工具。
     *
     * @param ctx  任意 Context（内部转 applicationContext）
     * @param tool 工具名，如 "a11y.tap" / "shell"
     * @param args 工具参数（可为 null），仅用于破坏性判定与弹窗展示
     */
    public static boolean approve(Context ctx, String tool, JSONObject args) {
        if (ctx == null || tool == null) {
            return false;
        }
        Context app = ctx.getApplicationContext();

        // 1) 急停：拒绝一切。
        if (Store.isKill(app)) {
            return false;
        }

        // 2) 只读免审。
        if (isReadOnly(tool)) {
            return true;
        }

        boolean destructive = isDestructive(tool, args);

        // 3) 普通工具信任期内免弹。
        if (!destructive && Store.getTrustUntil(app) > System.currentTimeMillis()) {
            return true;
        }

        // 4) 需要弹窗。主线程阻塞等待会死锁弹窗交互，直接拒绝。
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return false;
        }
        // 无悬浮窗权限无法弹审批窗 -> 拒绝（不清信任）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(app)) {
            return false;
        }

        Boolean decided = showApprovalDialog(app, tool, args, destructive);
        if (decided == null) {
            // 超时按拒绝：清信任。
            Store.clearTrust(app);
            return false;
        }
        if (!decided) {
            // 用户拒绝：清信任。
            Store.clearTrust(app);
            return false;
        }
        // 批准：普通工具授予 24h 信任；破坏性工具逐次审批，不产生信任。
        if (!destructive) {
            Store.setTrustUntil(app, System.currentTimeMillis() + TRUST_MS);
        }
        return true;
    }

    /**
     * 在主线程弹审批窗并阻塞等待结果。
     *
     * @return TRUE 批准 / FALSE 拒绝 / null 超时或弹窗失败
     */
    private static Boolean showApprovalDialog(Context app, String tool,
                                              JSONObject args, boolean destructive) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean result = new AtomicBoolean(false);
        final AtomicBoolean settled = new AtomicBoolean(false);
        final AlertDialog[] dialogRef = new AlertDialog[1];

        StringBuilder msg = new StringBuilder();
        msg.append(destructive ? "⚠ 破坏性操作，需逐次批准\n\n" : "远程请求执行工具\n\n");
        msg.append("工具：").append(tool);
        if (args != null && args.length() > 0) {
            String text = args.toString();
            if (text.length() > 500) {
                text = text.substring(0, 500) + "…";
            }
            msg.append("\n参数：").append(text);
        }
        if (!destructive) {
            msg.append("\n\n批准后 24 小时内普通工具免审（破坏性操作仍逐次审批）。");
        }

        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                AlertDialog dialog = new AlertDialog.Builder(
                        app, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Palm 审批")
                        .setMessage(msg.toString())
                        .setCancelable(false)
                        .setPositiveButton("批准", (d, w) -> {
                            if (settled.compareAndSet(false, true)) {
                                result.set(true);
                                latch.countDown();
                            }
                        })
                        .setNegativeButton("拒绝", (d, w) -> {
                            if (settled.compareAndSet(false, true)) {
                                result.set(false);
                                latch.countDown();
                            }
                        })
                        .create();
                if (dialog.getWindow() != null) {
                    int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;
                    dialog.getWindow().setType(type);
                }
                dialogRef[0] = dialog;
                dialog.show();
            } catch (Throwable t) {
                if (settled.compareAndSet(false, true)) {
                    result.set(false);
                    latch.countDown();
                }
            }
        });

        boolean inTime;
        try {
            inTime = latch.await(APPROVE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            inTime = false;
        }
        if (!inTime) {
            settled.set(true);
            main.post(() -> {
                try {
                    if (dialogRef[0] != null && dialogRef[0].isShowing()) {
                        dialogRef[0].dismiss();
                    }
                } catch (Throwable ignored) {
                }
            });
            return null;
        }
        return result.get();
    }
}
