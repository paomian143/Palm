package app.palm143;

import org.json.JSONObject;

/**
 * 默认极速（1.2.6 起写死进软件）：AI 不传任何提速参数，
 * 服务端也走最快路径；显式传 false / full:true 才退出快档。
 *
 * - a11y.tree 不传参 = compact 增量：屏幕没变只回
 *   {unchanged:true,hash,count,next_hints}，变了回 lines+hash+next_hints。
 *   服务端记住上次发出的 hash，AI 连 since_hash 都不用带；
 *   新会话手里没有 lines 时传 {full:true} 强制全量。
 * - a11y.see 不传参 = fast 档 540px/q55；{fast:false} 回 720px/q70。
 * - a11y.tap 等操作不传参 = fast 手势 + prefetch 预读新屏
 *   （lines/hash/next_hints 随操作结果一起回，省一次往返）；
 *   {prefetch:false} 关。batch/macro 内层默认不逐step预读，
 *   只在整批结束预读一次。
 * - next_hints 默认随 tree/prefetch 返回；batch 默认 approve_once；
 *   长连接（WS+25s 心跳）与审批一次信任 24h 本就是默认。
 */
public final class Speed {

    /** PALM1 连接串第 5 段速度指令字段。 */
    public static final String FIELD =
            "speed=turbo,tree=since,see=fast,prefetch,hints,batch,"
                    + "keepalive,trust24h";

    /** 软件内嵌 AI 提速提示词（精简版，一键复制发给别的 AI）。 */
    public static final String PROMPT =
            "你是操作安卓手机的 AI，手机端软件叫 Palm，通过中继发指令。"
            + "Palm 1.2.6 起默认极速已写死在软件里，你不用传提速参数，"
            + "照下面用就是最快：\n"
            + "1. 连接：用户给连接串 PALM1|<中继地址>|<钥匙>|<配对码>|"
            + "speed=turbo,...（最后一段是速度指令，照做即可）；"
            + "钥匙只放请求头鉴权，不写进 URL/日志。保持长连接复用，"
            + "不要每条重连，不要先 ping/status 探活，直接发正式指令。\n"
            + "2. 读屏优先控件树、别先截图：a11y.tree 不传参即增量返回，"
            + "屏幕没变只回 {unchanged:true}，变了回 lines+hash+next_hints；"
            + "手里没有 lines 时传 {full:true} 要全量。"
            + "不要重复读同一屏，不要要全量节点树。\n"
            + "3. 截图只在控件树看不懂时用：a11y.see 不传参即快速档"
            + "（540px，体积减半）；要看清小字才传 {fast:false}。\n"
            + "4. 操作默认带预读：a11y.tap 等操作结果直接带新屏"
            + "lines/hash/next_hints，不用再发一次 tree；"
            + "常用按钮直接用 next_hints 坐标点，或 tap {text:\"确定\"} "
            + "走位置缓存。多步用 batch/macro 一次往返"
            + "（整批结束自动预读一次）。不要一步一往返，"
            + "不要并行预排多条指令，一条流水线顺序发。\n"
            + "5. 预判下一步只准备、不擅自执行；删除/付款/验证码/"
            + "发消息等敏感操作等用户确认。普通操作批准一次后 "
            + "24 小时免弹窗；用户拒绝一次立刻停，不重试、不换路；"
            + "用户急停/说停，所有操作立刻停止。\n"
            + "6. 等待用 a11y.wait 轮询，不要固定 sleep 长时间。"
            + "内录/录屏分段取走即删，不占手机存储。";

    private Speed() {
    }

    /** tree 默认 compact（增量）；显式 compact:false 才回全量节点树。 */
    public static boolean treeCompact(JSONObject args) {
        return args == null || args.optBoolean("compact", true);
    }

    /**
     * tree 增量基准 hash：优先 AI 传的 since_hash（兼容 sinceHash/hash），
     * 没传就用服务端上次发出的 hash（lastServedHash）——这就是
     * “不传参也增量”。full:true 或 since_hash:"none" 强制全量（返回 ""）。
     */
    public static String treeSince(JSONObject args, String lastServedHash) {
        if (args != null) {
            if (args.optBoolean("full", false)) {
                return "";
            }
            String since = args.optString("since_hash", "");
            if (since.isEmpty()) {
                since = args.optString("sinceHash", "");
            }
            if (since.isEmpty() && args.has("hash")) {
                since = args.optString("hash", "");
            }
            if ("none".equalsIgnoreCase(since)) {
                return "";
            }
            if (!since.isEmpty()) {
                return since;
            }
        }
        return lastServedHash == null ? "" : lastServedHash;
    }

    /** see/tap 默认 fast；显式 fast:false 才回普通档。 */
    public static boolean fast(JSONObject args) {
        return args == null || args.optBoolean("fast", true);
    }

    /** see 默认宽度：fast 540 / 普通 720，显式 max_width 优先。 */
    public static int seeMaxWidth(JSONObject args) {
        long def = fast(args) ? 540 : 720;
        long v = args == null ? def : args.optLong("max_width", def);
        return (int) Math.max(64, Math.min(4096, v));
    }

    /** see 默认质量：fast q55 / 普通 q70，显式 quality 优先。 */
    public static int seeQuality(JSONObject args) {
        long def = fast(args) ? 55 : 70;
        long v = args == null ? def : args.optLong("quality", def);
        return (int) Math.max(10, Math.min(100, v));
    }

    /**
     * 操作预读默认开；prefetch:false 关，tree:true 强制开
     * （兼容旧写法）。batch 内层由 Engine 注入 prefetch:false，
     * 整批结束再预读一次。
     */
    public static boolean prefetch(JSONObject args) {
        if (args == null) {
            return true;
        }
        if (args.optBoolean("tree", false)) {
            return true;
        }
        return args.optBoolean("prefetch", true);
    }

    /** batch/macro 默认 approve_once（批准一次，普通步靠 24h 信任免弹）。 */
    public static boolean approveOnce(JSONObject args) {
        return args == null || args.optBoolean("approve_once", true);
    }

    /** status / speed 工具返回的默认极速清单。 */
    public static JSONObject describe() {
        JSONObject s = new JSONObject();
        try {
            s.put("mode", "turbo");
            s.put("field", FIELD);
            s.put("tree", "compact+since_hash(default)");
            s.put("see_fast", true);
            s.put("prefetch", true);
            s.put("next_hints", true);
            s.put("batch_approve_once", true);
            s.put("keepalive", "websocket+25s_ping");
            s.put("trust_ms", Guard.TRUST_MS);
        } catch (Throwable ignored) {
        }
        return s;
    }
}
