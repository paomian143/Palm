# Palm

让云端 AI 操作你的 Android 手机——不用 root，不用电脑常开。

Palm 是主开发者 **paomian143** 自主开发的手机端遥控器：液态玻璃界面（边缘高光/折射带清晰、色散低）与远程操控核心均为自写实现，仅复用第三方库 Shizuku（Apache-2.0）与 Android 系统 API。

## 功能

- **1.2.9**：修无障碍假开故障（开关开着服务已死、设置页报故障）——看门狗自动摘加恢复不用手关手开，首页显示「故障·恢复中」；悬浮球默认小号 44dp 不挡视野、大小可调 36–72；状态窗去掉关闭钮，点球打开再点关闭
- **1.2.8**：无障碍保活——划掉后台服务不死，覆盖装/开机/打开 Palm 时无障碍被关会自动恢复不用手开；保活引导（电池不优化/锁定后台/自启动）
- **1.2.7**：修急停后不能再启用/软件关闭；首页精简到状态/连接三步/复制连接信息/急停，教程与高级设置移「我的 → 更多」；连接串末段带管理员钥匙

- **云端 AI 远程操控**：看屏（控件树/截图）、点按、滑动、输入、开应用、读写文件
- **无 root**：Shizuku 特权通道 + 无障碍，普通手机就能跑
- **内录与录屏分段**：录系统声音、后台录屏切段传回
- **安全闸门**：敏感操作手机端弹审批，急停开关一键拒绝指令、解除即恢复（不断连接），配对码永久有效
- **液态玻璃界面**：真折射玻璃卡片/底栏、Q 弹 overscroll、底部可拖滑块导航
- **个性化**：整套主题、自定义颜色、相册背景（可拖动裁剪选位置大小）、文字颜色自适应
- **自建中继**：软件内图文教程，Cloudflare 免费建自己的中继，地址和钥匙归自己管
- **配对二维码 / 一键连接串**：软件生成二维码或 `PALM1|中继地址|钥匙|配对码|speed=turbo,…`（末段是速度指令） 一行串，AI 扫码/粘贴自动解析（内容来自你自己填的配置，APK 内不预置任何私人地址）
- **默认极速（1.2.6 起写死进软件）**：AI 不传任何提速参数也走最快路径——读屏增量、截图快速档、操作预读、next_hints、batch、长连接、审批一次信任 24h 默认全开，不用再跟 AI 说「提速」；「我的 → 更多」可一键复制内嵌的 AI 提速提示词
- **内置 AI 智能体（1.2.6）**：填 DeepSeek 等大模型 API Key，Palm 内置循环看屏→决策→执行，纯聊天模型也能操作手机；Key 用系统钥匙串加密存本地、不上传不进日志，无 Key 不影响中继模式
- **桌面小组件 + 常驻通知**：一键启停服务、看在线状态，通知栏带急停按钮
- **权限向导**：首启一步步带开无障碍/Shizuku/悬浮窗/文件，开完自动打勾
- **检查更新**：软件内连本仓库 `version.json` / Releases，有新版一键下载覆盖安装
- **内置背景 + 图案**：晨雾山峦（默认）/深海光影/暖阳窗格/石墨流光，叠加棋盘折射（默认）/波点/斜纹/极光/网格/几何图案，玻璃折射最明显
- **高刷新率**：默认开，请求设备支持的最高模式（120/144Hz，同分辨率不降画质），动画/弹簧按实际帧率适配；「我的」页可关
- **简洁图标**：单色节点手掌线条 + 自适应图标（前景/背景分离）
- **崩溃日志**：全局异常捕获，闪退记录存本地（保留最近两次），「我的 → 上次闪退记录」可查看/复制

## 截图

<!-- 截图占位：发布前把真机截图放进 docs/screenshots/ 并取消注释
![主页](docs/screenshots/home.png)
![工具](docs/screenshots/tools.png)
![我的](docs/screenshots/mine.png)
-->

截图待补（真机截图后放 `docs/screenshots/`）。

## 安装

1. 下载 Release 里的 APK，覆盖安装即可（同签名，配对信息保留）。
2. 打开 Palm，按主页向导逐项开启：无障碍、Shizuku、文件访问、悬浮窗、录音。
3. 按下面「建中继」拿到中继地址，填进主页「连接 AI」，点「保存并连接」。
4. 点「复制连接信息」发给 AI 那边，顶部变绿点「在线」就连上了。

## 建中继（免费，5 分钟）

中继是手机和 AI 之间的传话筒，用 Cloudflare 免费建一个属于你自己的：

1. 打开 [Cloudflare 控制台](https://dash.cloudflare.com/)，免费注册/登录。
2. 「Workers 和 Pages」→「创建」→「Worker」，起名（如 `palm-relay`），点「部署」。
3. 「编辑代码」全选删掉，粘贴 [`relay/worker.js`](relay/worker.js) 的内容（或在 Palm 主页教程里点「一键复制中继代码」），点「部署」。
4. Worker「设置」→「绑定」→「添加」→「Durable Object」：变量名 `RELAY`，类选 `Relay`，保存。
5. 「设置」→「变量和机密」加两个：
   - `PHONE_TOKEN`：Palm 教程里「复制手机钥匙」的值
   - `ADMIN_TOKEN`：Palm 教程里「复制管理员钥匙」的值（发给 AI 那边，别发给不相干的人）
6. 复制 Worker 的 `https://…workers.dev` 地址填回 Palm，保存并连接。

## 从源码构建

需要 Android SDK build-tools（aapt2/d8/zipalign/apksigner）与 JDK 17：

```bash
aapt2 compile --dir res -o build/res.zip
aapt2 link -o build/unsigned.apk -I $ANDROID_JAR --manifest AndroidManifest.xml build/res.zip --java build/gen
javac -encoding UTF-8 -source 17 -target 17 -cp $ANDROID_JAR:libs/shizuku-api.jar:libs/shizuku-aidl.jar:libs/shizuku-provider.jar -d build/classes $(find src build/gen -name "*.java")
# d8 打 dex、zipalign、apksigner 用你自己的签名密钥签名
```

签名密钥请自己保管好，丢了就无法覆盖升级已发布的包。

二进制文件（Shizuku jar、应用图标 PNG）未随仓库推送，见 [`libs/README.md`](libs/README.md)。

## 许可证

Palm 本体以 [MIT](LICENSE) 许可证发布。

第三方：Shizuku © RikkaApps，Apache License 2.0（`libs/` 内 jar）。
液态玻璃为自写 AGSL 实现，设计思路参考公开的液态玻璃视觉效果，未包含第三方玻璃库代码。

## 内置 AI（没有能操作手机的 AI 时用这个）

工具页「内置 AI」：选一家预设（地址/模型自动填好，都可改）→ 填 API Key 保存 → 写任务 → 开始执行。Palm 在手机内循环：看屏（控件树，视觉模型可开「带截图」）→ 模型回一个 JSON 动作 → 执行（走同一套审批/急停，敏感操作弹窗确认）→ 再看屏，直到完成、步数上限（默认 20、可改）或你点停止/急停。

预设（1.2.6 先做三家 + 自定义，全部走 OpenAI 兼容 `/chat/completions`；其余厂商后置，也可走自定义填）：

| 预设 | 接口地址 | 默认模型 |
|---|---|---|
| DeepSeek | `https://api.deepseek.com/v1` | `deepseek-chat` |
| 豆包（火山方舟） | `https://ark.cn-beijing.volces.com/api/v3` | `doubao-seed-1-6`（也可填推理接入点 ID） |
| 通义千问 | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` |
| 自定义 | 自己填 | 自己填（任何 OpenAI 兼容接口） |

操作极速，思考看模型：读屏/点按/预读等操作走 Palm 默认极速，模型想多久取决于模型本身，换更快的模型思考就更快。

Key 安全：用 Android Keystore 加密后存本地，明文不落盘、不进日志/状态，只在请求时放进 Authorization 头发给你选的接口。不填 Key 时内置 AI 不工作，中继模式照常。

## AI 侧用法（默认极速，1.2.6 起）

速度已固定进软件：**AI 不传提速参数，服务端默认就是极速**，不用再跟 AI 说提速。连接串末段带速度指令 `speed=turbo,tree=since,see=fast,prefetch,hints,batch,keepalive,trust24h`；主页「复制 AI 提速提示词」可一键复制内嵌提示词发给别的 AI；AI 也可调只读工具 `speed` / `speed.prompt` 自查默认与提示词，`status` 返回里带 `speed` 清单。

- 读屏：`a11y.tree` 不传参即 compact 增量——服务端记住上次发出的 hash，屏幕没变只回 `{unchanged:true,hash,count,next_hints}`（约 100 字节），变了回 lines + hash + `next_hints`（返回/确认/下一步等常用按钮坐标）。手里没有 lines 的新会话传 `{full:true}` 强制全量；`{compact:false}` 回全量节点树。带 `since_hash` 的旧写法仍兼容。
- 截图：`a11y.see` 不传参即快速档 540px/q55（体积约为 720/q70 的一半）；要看清小字传 `{fast:false}`。
- 操作预读默认开：`a11y.tap`（默认 fast 30ms 手势）/swipe/scroll/back/home/launch/type 等结果直接带新屏 lines/hash/next_hints（没变只回 unchanged），不用再发一次 tree；`{prefetch:false}` 可关。预判只读，绝不擅自执行下一步；敏感操作仍走审批。
- 多步操作用 `batch`/`macro` 一次往返：默认 approve_once（批准一次、普通步靠 24h 信任免弹，破坏性步仍逐次审批），内层默认不逐 step 预读、整批结束预读一次；每步仍逐条过急停检查，失败即停。
- 常用按钮可直接用 next_hints 坐标（`a11y.tap {x,y}`），或 `a11y.tap {text:"确定"}` 走软件内位置缓存。
- 长连接默认开：WebSocket + 25s 心跳，断线自动退避重连（poll 回退）；AI 侧保持长连接复用、不要先 ping/status 探活。
- 连接串解析：`PALM1|<baseUrl>|<phoneToken>|<pairCode>|<speed 字段>`，旧四段串与旧 JSON 格式仍兼容。

## 发布流程（维护者）

每次更新先给用户真机验，用户同意后才推仓库/发 Release。发布时：同步源码、把 `version.json` 的 versionCode/versionName 改为新版、`apkUrl` 填 Release 里 `Palm-x.y.z.apk` 的下载地址、建同名 tag 的 Release 并附 APK。软件「检查更新」先读 `version.json`，失败再读 Releases latest。签名密钥/密码/APK/私人中继与令牌永不进仓库。
