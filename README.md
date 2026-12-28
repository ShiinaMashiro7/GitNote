# GitNote

面向个人使用的 Android GitHub 项目发现应用：双列信息流发现开源项目、看 README、按需用 AI 生成速览/翻译、留在本机收藏，并可连接自己的 GitHub 账号给项目加 Star。

当前实现对应 **0.1**；界面以 V2 设计稿为准，产品规则和数据模型来自 V1 产品简报与本地数据库设计。

## 文档

- [产品简报](design/docs/product-brief.md)
- [数据库设计](design/docs/database/DESIGN.md) · [schema.sql](design/docs/database/schema.sql)
- [V2 设计说明](design/v2/DESIGN.md) · [Android 项目结构](design/v2/ANDROID-STRUCTURE.md)
- [Android 实现说明](docs/ANDROID-IMPLEMENTATION.md)（实际架构、验证记录与已知限制）

`design/` 与 `demo/` 是参考资料，不进入 Android 代码包，也不提交到本地 Git 基线。

## 技术栈

- 单 Activity、单 `app` 模块，包名 `com.gitnote.app`，minSdk 26 / compileSdk 36 / targetSdk 36。
- Kotlin 2.3.20、Compose BOM 2026.03.01、Material 3。
- Navigation Compose 2.9.8（类型安全路由）。
- Room 2.8.5 + KSP 2.3.16（导出 schema 到 `app/schemas`）。
- DataStore Preferences 1.3.0；GitHub Token 与 AI Key 使用 Android Keystore AES-GCM 加密保存，不入库。
- OkHttp 4.12.0 + kotlinx.serialization JSON；无 Retrofit。
- Coil 3.4.0（含 network-okhttp、svg）；CommonMark 0.33.0 解析 README，渲染全部在 Compose 中完成，不使用 WebView。
- 手写 `AppContainer` 依赖注入（不引入 Hilt）；不引入 Paging、WorkManager。
- 公开 GitHub 接口匿名可读；Star/私有账号信息需要自己的 GitHub OAuth App（Device Flow，只申请 `public_repo`）。

## 环境与命令

需要 JDK 17+（构建机使用 JDK 21）、Android SDK（platform 36、build-tools 36.0.0）、可用的 KVM 模拟器或真机。Gradle 由 Wrapper 固定为 9.1.0。

```bash
# 首次编译
./gradlew :app:assembleDebug

# JVM 单元测试
./gradlew :app:testDebugUnitTest

# lint / release 构建
./gradlew :app:lintDebug :app:assembleRelease

# 设备测试（需要先在模拟器/真机运行）
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest

# 安装 debug APK 并启动
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n com.gitnote.app/.MainActivity
```

如果构建机必须经 HTTP 代理访问 Google Maven / Maven Central，把代理配置放在用户级 `~/.gradle/gradle.properties`（不提交到仓库）：

```properties
systemProp.http.proxyHost=...
systemProp.http.proxyPort=...
systemProp.https.proxyHost=...
systemProp.https.proxyPort=...
```

## GitHub 登录（可选）

公开浏览、搜索、README、本地收藏和历史不需要登录。要使用 GitHub Star / Star 列表：

1. 在 GitHub 的 Developer settings → OAuth Apps 创建自己的应用，并启用 Device Flow（设备码流程不需要回调 URL/Client Secret 写入 App）。
2. 把公开的 Client ID 写入不入库的 `local.properties`（或传 Gradle 属性）：

   ```properties
   gitnote.githubClientId=你的ClientID
   ```

3. 重新构建后，在欢迎页/“我的”点“连接 GitHub”。未配置 Client ID 时应用会明确提示，不会伪造登录状态。只申请 `public_repo` scope，不申请 `repo`，也不内置 Client Secret。

## AI（BYOK）

在“我的 → AI 服务”填写 Base URL（默认 `https://api.deepseek.com`，必须 HTTPS）、模型名（默认 `deepseek-chat`）与自己的 API Key。Key 只在 Android Keystore 保护的本地存储中加密保存，界面只显示掩码，可移除；AI 只在用户点击“AI 速览/翻译”时调用，不自动发送 README，也没有内置免费额度。

点击“获取模型”会用当前 Base URL 和本次输入（或已保存）的 Key 请求 OpenAI 兼容的 `GET /models`，成功后从内嵌列表点选即可回填模型名；服务商不支持该接口或返回空列表时仍可手动填写模型名。获取模型不会保存 Key，也不会发送任何 README 内容；选好模型后仍需点“保存配置”。

## README 展示与封面

- 详情页 README 由原生 Compose 渲染（CommonMark + GFM 表格/删除线），并用纯 Kotlin 预处理器支持常见 README HTML：`<p>`/`<div>`/`<center>`、`<h1>`–`<h6>`、`<a>`、`<img>`、`<picture>`、`<details>`/`<summary>`、`<br>`、`<b>`/`<strong>`、`<i>`/`<em>`、`<code>`/`<pre>`、列表、表格、引用、`<hr>` 等；`<script>`/`<style>`/`<svg>`/`<iframe>` 等整段丢弃，不执行脚本、不使用 WebView。居中/宽度/颜色等排版属性会简化为常规文本流，HTML 只做语义降级。
- README 中的相对图片地址与 GitHub raw 绝对图片地址统一解析到 jsDelivr CDN（`https://cdn.jsdelivr.net/gh/{owner}/{repo}@{branch}/{path}`），因为 `raw.githubusercontent.com` 在部分网络会被 DNS 污染或阻断（本环境模拟器解析到 127.0.0.1）。已缓存的历史 raw 封面地址也会在图片请求时自动改写到 CDN。非 https 或加载失败的图片回退 alt 文本，不影响正文阅读。
- 仓库封面（卡片与详情页兜底）优先使用 README 中第一张**非徽章**图片：Markdown `![]()` 或 HTML `<img>` 按出现顺序提取，相对路径自动解析，代码块/行内代码内的图片不计入；`shields.io`、badgen、codecov、GitHub workflow 等徽章会跳过。README 没有可用图片时保持原逻辑：`coverUrl` 为空则用渐变 + 首字母兜底。

## 收藏与更新提醒

- 底部导航“收藏”的角标表示**本地收藏或 GitHub Star 中有更新的仓库数量**（同一仓库只计一次）；没有更新时不显示。
- 打开一条有更新的仓库详情后，该仓库标记为已读，角标自动减 1，列表中的“有更新”红点也同步消失；之后更新检查发现新的 commit 或 README 变化时会重新标记为有更新，角标再加 1。
- 更新检查在进入/刷新收藏页时进行（受 30 分钟新鲜期限制）；首次检查只建立基线，不会把所有项目都标成“有更新”。

## 离线与演示数据

- 真实数据来自 GitHub；打开过的信息流、仓库、README 与成功生成的 AI 结果会缓存到 Room，离线时继续显示最近缓存，并标注缓存/离线状态。
- 清理缓存不会删除本地收藏、隐藏、历史、Star 状态与设置；清除个人数据会删除本地用户数据、设置、凭证和图片缓存。
- **Release 构建不内置虚构业务数据。** Debug 构建在“我的”里提供“载入演示数据/清除演示数据”入口，使用 V2 原型的 14 个样例项目，便于无网络/无凭据时查看全部界面状态。

## 数据与隐私

- 云备份与设备迁移已关闭；Manifest 只申请 `INTERNET`，禁止明文 HTTP。
- 本地数据表与约束见数据库设计；清理缓存与个人数据的边界由测试守护。
- Token/Key、README 原文与 Prompt 不写入日志；AI 输出只作为文本渲染，不执行其中任何内容，也不能触发 Star 等写操作。
- README 图片由 jsDelivr（`cdn.jsdelivr.net`）第三方 CDN 提供；应用只向该 CDN 发起图片 GET 请求，不发送 Key、Token 或本地数据。
- 0.1 不提供跨设备同步、自建后端、Git 客户端操作、Issue/PR/Follow、多账号或后台轮询。
