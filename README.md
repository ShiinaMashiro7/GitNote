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

## 离线与演示数据

- 真实数据来自 GitHub；打开过的信息流、仓库、README 与成功生成的 AI 结果会缓存到 Room，离线时继续显示最近缓存，并标注缓存/离线状态。
- 清理缓存不会删除本地收藏、隐藏、历史、Star 状态与设置；清除个人数据会删除本地用户数据、设置、凭证和图片缓存。
- **Release 构建不内置虚构业务数据。** Debug 构建在“我的”里提供“载入演示数据/清除演示数据”入口，使用 V2 原型的 14 个样例项目，便于无网络/无凭据时查看全部界面状态。

## 数据与隐私

- 云备份与设备迁移已关闭；Manifest 只申请 `INTERNET`，禁止明文 HTTP。
- 本地数据表与约束见数据库设计；清理缓存与个人数据的边界由测试守护。
- Token/Key、README 原文与 Prompt 不写入日志；AI 输出只作为文本渲染，不执行其中任何内容，也不能触发 Star 等写操作。
- 0.1 不提供跨设备同步、自建后端、Git 客户端操作、Issue/PR/Follow、多账号或后台轮询。
