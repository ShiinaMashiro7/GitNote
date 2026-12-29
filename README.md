# GitNote

GitNote 是一款本地优先的 Android GitHub 项目发现与阅读应用：双列信息流浏览项目，原生渲染 README，按需用 AI 生成速览或翻译，在本机保存收藏和历史，并可选连接自己的 GitHub 账号。

## 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01-discover.png" width="260" alt="发现页：双列项目信息流"><br><sub>发现 · 双列信息流</sub></td>
    <td align="center"><img src="docs/screenshots/02-hot.png" width="260" alt="热门页：仓库趋势榜与区间涨星榜"><br><sub>热门 · 趋势与区间涨星</sub></td>
    <td align="center"><img src="docs/screenshots/03-detail-readme.png" width="260" alt="项目详情页：README 原生渲染"><br><sub>详情 · README 阅读</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/04-ai-overview.png" width="260" alt="AI 速览结果页"><br><sub>AI 速览 · 结果与用量</sub></td>
    <td align="center"><img src="docs/screenshots/05-readme-translation.png" width="260" alt="README 译文模式"><br><sub>译文 · 按章节懒翻译</sub></td>
    <td align="center"><img src="docs/screenshots/06-profile.png" width="260" alt="我的页面：账号、AI 用量与本地数据"><br><sub>我的 · 本地数据与设置</sub></td>
  </tr>
</table>

## 功能

- **发现与搜索**：7 个主题分类、仓库与作者搜索、作者主页及其仓库列表，支持分页和离线缓存。
- **热门榜单**：GitHub Trending 网页榜（今天 / 七天 / 三十天）与按创建时间筛选的升星榜。
- **README 阅读**：CommonMark + GFM 表格/删除线、常见 HTML 语义降级、中文 README 优先，图片和封面通过 jsDelivr 加载。
- **AI 速览**：使用用户自己的 OpenAI 兼容服务；本地结果优先展示，后台核对 README 版本，可手动重新分析并显示 Token/费用用量。
- **翻译**：可按章节懒翻译 README，也可预翻译仓库描述；默认使用 Google ML Kit 本地端侧翻译（英文 ↔ 简体中文），可在设置中切换为 AI 翻译。点击“译文”前会检查当前引擎依赖，缺少 AI Key 或简体中文语言包时直接提示无法翻译并停留在原文。
- **收藏与历史**：本地收藏、GitHub Star、最近看过、隐藏项目和更新提醒。
- **GitHub 账号**：设备码授权（Device Flow），只申请 `public_repo`，访问令牌保存在 Android Keystore 保护的本地存储中。
- **隐私**：无自建后端、无 WebView、无跨设备同步；缓存与个人数据可分别清理。

## 技术栈

- 单 Activity、单 `app` 模块，`com.gitnote.app`，minSdk 26 / compileSdk 36 / targetSdk 36。
- Kotlin 2.3.20、Jetpack Compose、Material 3、Navigation Compose。
- Room 2.8.5 + KSP、DataStore Preferences。
- OkHttp、kotlinx.serialization、Coil、CommonMark、Google ML Kit Translate。
- Gradle Wrapper 9.3.1、Android Gradle Plugin 9.1.1、JDK 21 运行时 / JDK 17 工具链。

## 容器构建（推荐）

只需要本机安装 Docker（Linux、macOS 或 WSL，脚本使用 bash），不需要安装 JDK、Android SDK 或额外配置 Gradle 路径。首次运行会自动构建镜像，后续复用缓存。项目源码不参与镜像构建，修改代码不会触发镜像层重建；镜像只在不存在或 `docker/Dockerfile` 变化时重建。

```bash
# debug APK（按 ABI 拆分，并保留 universal 包）
./scripts/container-build.sh debug

# release APK（按 ABI 拆分，并保留 universal 包）
./scripts/container-build.sh release

# JVM 单元测试 / lint / 两者
./scripts/container-build.sh test
./scripts/container-build.sh lint
./scripts/container-build.sh check

# 进入容器或执行任意 Gradle 参数
./scripts/container-build.sh shell
./scripts/container-build.sh gradle :app:assembleDebug --info
```

脚本默认使用 `docker` 和 `linux/amd64` 平台，可通过 `CONTAINER_RUNTIME=podman`、`GITNOTE_CONTAINER_PLATFORM` 修改；Gradle/Android 缓存位于 `~/.cache/gitnote-build`，可通过 `GITNOTE_CONTAINER_CACHE` 修改。项目目录挂载进容器，构建产物直接写回 `app/build/outputs/`。

镜像固定 Android cmdline-tools 24.0、platform 36、build-tools 36.0.0 和 JDK 21/17。宿主的 Android SDK 配置不会覆盖容器内路径，也不会写回宿主文件；镜像中不包含任何配置值或密钥材料。

### 网络代理

构建脚本默认读取环境变量中的代理配置，同时用于镜像构建（apt、SDK 下载）和容器内 Gradle 依赖/发行版下载：

```bash
export http_proxy=http://127.0.0.1:7890
export https_proxy=http://127.0.0.1:7890
export no_proxy=localhost,127.0.0.1

./scripts/container-build.sh release
```

支持 `http_proxy` / `https_proxy` / `no_proxy` 及对应的大写变量；需要显式覆盖时使用 `GITNOTE_HTTP_PROXY`、`GITNOTE_HTTPS_PROXY`、`GITNOTE_NO_PROXY`。代理值只传给镜像构建和容器运行环境，不作为持久化配置写入最终镜像。`generate-release-keystore.sh` 在需要构建镜像时也遵循同一组代理变量。

### 本地配置

新克隆的仓库无需任何本地配置文件即可用容器构建。需要本机构建或配置可选功能时，可基于受版本控制的 [local.properties.example](local.properties.example) 创建本地 `local.properties`；后者只保存在当前机器上，已被 `.gitignore` 忽略，不会提交。

```bash
cp local.properties.example local.properties
```

| 配置项 | 用途 | 未配置时的行为 |
| --- | --- | --- |
| `sdk.dir` | 本机直接构建时的 Android SDK 路径 | 容器构建不需要；本机构建使用 `ANDROID_HOME` / `ANDROID_SDK_ROOT`，Android Studio 也会自动写入 |
| `gitnote.githubClientId` | GitHub OAuth App 的公开 Client ID，用于设备码登录 | 公开浏览、搜索、README 和 AI 功能可用；应用内 GitHub 登录与 Star 不可用 |
| `gitnote.releaseStoreFile`、`gitnote.releaseStorePassword`、`gitnote.releaseKeyAlias`、`gitnote.releaseKeyPassword` | Release 发布签名 | 四项全部留空时使用本机 debug 密钥；仅填写部分项时构建失败 |

### 生成发布密钥库

```bash
./scripts/generate-release-keystore.sh
```

脚本生成 PKCS12 格式的 RSA 2048 发布密钥库，默认路径为 `.run/gitnote-release.jks`，别名 `gitnote`，并写入本地 `local.properties`。已有密钥库时脚本不会覆盖，以免发布签名身份改变；使用 `--no-local-config` 只输出配置项，不修改本地文件。宿主没有 `keytool` 时会复用容器构建镜像执行。

密钥库和口令需要一并备份。丢失密钥库后无法为已签名应用生成可覆盖升级的新版本，签名身份变化后已安装的用户需要卸载重装。密钥库、口令和 `local.properties` 均不应提交到仓库或分享给他人。

### 构建提示

执行 `assembleDebug` 或 `assembleRelease` 后，构建日志会输出摘要，包含版本、构建类型、签名方式和 GitHub 登录状态：

- 配置完整的发布签名时，release APK 使用发布密钥库签名。
- 未配置发布签名时，release APK 使用本机 debug 密钥签名，可直接安装，仅适合本地使用；它不代表官方发布签名，也不能覆盖安装使用其他签名的同版本应用。
- 未配置 GitHub Client ID 时，构建摘要会提示应用内 GitHub 登录与 Star 不可用。
- Release 签名只配置了一部分时，Gradle 在配置阶段直接报错。

### 产物

- Debug APK：`app/build/outputs/apk/debug/app-<abi>-debug.apk`、`app/build/outputs/apk/debug/app-universal-debug.apk`。
- Release APK：`app/build/outputs/apk/release/app-<abi>-release.apk`、`app/build/outputs/apk/release/app-universal-release.apk`。
- ABI 包含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`，另提供 universal 兜底包；侧载时选择设备对应的 ABI，不确定时使用 universal。
- Release 开启 R8 代码压缩与资源压缩，debug 不压缩；ML Kit 所需的 R8 keep 规则见 `app/proguard-rules.pro`。修改构建配置或升级 AGP 后，请用 release APK 实测语言包下载与翻译，并确认各 ABI 产物包含 `libtranslate_jni.so`。

## 本机构建（可选）

需要 JDK 21（Gradle 运行时）、JDK 17（Kotlin 工具链，可由 Gradle 工具链解析器准备），以及 Android SDK platform 36、build-tools 36.0.0。Android SDK 路径通过 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 或本地 `local.properties` 的 `sdk.dir` 指定。

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleRelease
```

## 测试

- JVM 单元测试：`./gradlew :app:testDebugUnitTest`，覆盖仓库、缓存、网络解析、翻译、状态机与 ViewModel。
- 数据库仪器测试：`./gradlew :app:connectedDebugAndroidTest`，需要已连接的模拟器或真机。
- 容器负责编译、JVM 测试、lint 和打包；设备测试需要模拟器或真机环境。

## 文档

- [Android 实现说明](docs/ANDROID-IMPLEMENTATION.md)：模块结构、数据层、网络与构建约定。
- README 展示用的实机截图位于 [`docs/screenshots/`](docs/screenshots/)；产品设计稿、参考 demo 等本地素材不进入版本库。

## 许可证

除另有说明外，本仓库中的项目源代码、文档、图标与截图采用 [Apache License 2.0](LICENSE) 授权，Copyright 2026 ShiinaMashiro7。

- [LICENSE](LICENSE)：Apache-2.0 完整文本
- [NOTICE](NOTICE)：项目版权与归属声明
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)：主要第三方依赖及其许可证；其中 Google ML Kit Translate 适用 Google 的 ML Kit Terms of Service，不属于 Apache-2.0 授权范围。
