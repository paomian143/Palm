# Palm

让云端 AI 操作你的 Android 手机——不用 root，不用电脑常开。

Palm 是主开发者 **paomian143** 自主开发的手机端遥控器：液态玻璃界面与远程操控核心均为自写实现，仅复用第三方库 Shizuku（Apache-2.0）与 Android 系统 API。

## 功能

- **云端 AI 远程操控**：看屏（控件树/截图）、点按、滑动、输入、开应用、读写文件
- **无 root**：Shizuku 特权通道 + 无障碍，普通手机就能跑
- **内录与录屏分段**：录系统声音、后台录屏切段传回
- **安全闸门**：敏感操作手机端弹审批，急停开关一键断开，配对码永久有效
- **液态玻璃界面**：真折射玻璃卡片/底栏、Q 弹 overscroll、底部可拖滑块导航
- **个性化**：整套主题、自定义颜色、相册背景（可拖动裁剪选位置大小）、文字颜色自适应
- **自建中继**：软件内图文教程，Cloudflare 免费建自己的中继，地址和钥匙归自己管

## 截图

<!-- 截图占位：发布前把真机截图放进 docs/screenshots/ 并取消注释
![主页](docs/screenshots/home.png)
![工具](docs/screenshots/tools.png)
![我的](docs/screenshots/mine.png)
-->

截图待补（真机截图后放 `docs/screenshots/`）。

## 安装

1. 下载 Release 里的 APK，覆盖安装即可（同签名，配对信息保留）。
2. 打开 Palm，按主页「权限」逐项开启：无障碍、Shizuku、文件访问、悬浮窗、录音。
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
