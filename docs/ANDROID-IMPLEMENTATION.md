# GitNote Android 实现说明

本文说明当前仓库的模块边界、核心数据流、构建方式和已知限制。界面行为以代码和资源为准。

## 1. 范围与结构

单 Activity、单 `app` 模块，包名 `com.gitnote.app`，minSdk 26 / compileSdk 36 / targetSdk 36。

```text
app/src/main/kotlin/com/gitnote/app/
├── app/                          AppContainer、根导航、类型安全路由
├── core/common/                  AppResult/AppError、CacheKeys、FeedQueries、DebugLog
├── core/model/                   仓库、README、作者、账号、AI、设置、翻译模型
├── core/network/                 代理校验与 DynamicProxySelector
├── core/designsystem/            主题、组件、Markdown 解析与渲染
├── domain/repository/            GitNoteRepository 接口与演示数据入口
├── data/local/                   Room 数据库、实体、DAO、约束触发器
├── data/remote/github/           GitHub REST、Device Flow、Trending 抓取
├── data/remote/ai/               OpenAI 兼容 Chat Completions 客户端
├── data/translation/             ML Kit 后端与本地 Markdown 翻译器
├── data/repository/              DefaultGitNoteRepository、TranslationGuard
├── preferences/                  DataStoreSettingsStore
├── security/                     AndroidKeystoreSecretStore
└── feature/                      各页面、ViewModel 与 UI 状态
app/src/debug/                    仅 debug：演示数据、素材和插画拦截器
app/src/release/                  仅 release：无演示数据
app/src/sharedTest/               测试用 FakeGitNoteRepository
app/schemas/                      Room 导出的数据库 schema
```

依赖注入使用手写 `AppContainer`，不引入 Hilt。`GitNoteApplication` 负责创建容器、初始化 Coil `ImageLoader`、观察代理设置并在启动时执行凭证与星标状态恢复。

## 2. 启动与导航

- `GitNoteApp` 观察设置；未完成首次引导时显示 `OnboardingScreen`，完成后进入主导航。
- 主 tab 为发现、热门、收藏、我的；搜索、作者、详情、历史、隐藏项目、AI 速览、设置、翻译设置、GitHub 授权均为全屏子页。
- 使用 Navigation Compose 类型安全路由；tab 切换通过 `saveState` / `restoreState` 保留各自返回栈。
- 外部链接仅允许 HTTPS，并尽量通过系统浏览器打开。README 与 AI 输出只作为文本或图片内容处理，不执行脚本，不使用 WebView。
- GitHub 授权使用设备码流程：界面显示用户码、复制按钮和打开官方验证页的入口。

## 3. 功能边界

| 区域 | 实现要点 |
| --- | --- |
| 发现 | 内置与自定义主题，每页最多 24 条。频道与推荐喜好分别设置，Room 驱动列表。 |
| 热门 | GitHub Trending 网页榜与按创建时间筛选并按总 Star 排序的高星仓库；Trending 没有“总共”榜，界面明确说明。 |
| 搜索与作者 | 仓库/作者两种搜索、最近搜索、作者仓库本地排序与语言筛选。 |
| 详情与 README | 缓存优先、ETag 条件刷新、原生 Compose 渲染 README、封面取首张非徽章图片。 |
| AI 速览 | 本地结果优先展示，后台核对 README SHA 与生成配置；重新分析强制刷新 README 并绕过缓存。 |
| 翻译 | 按章节分块懒翻译；支持 AI 与 ML Kit 本地引擎，失败分块只在用户点击重试时重发；缺少当前引擎依赖时在“译文”入口直接提示并停留在原文。 |
| 收藏与历史 | 本地收藏、GitHub Star、最近看过、隐藏项目及更新标记；底部角标统计有更新的收藏/Star。 |
| 设置与数据 | 网络代理、翻译设置、AI 配置、清除缓存、清除个人数据；debug 构建额外提供演示数据入口。 |
| 更新 | 从构建注入的 HTTPS manifest 读取版本、更新日志和 APK 地址，使用 GitHub Token（若已登录）、ETag 与本地缓存降低请求频率。 |

### 发现页取数

- 每个频道使用其英文 GitHub Topic。推荐使用「喜好设置」选中的最多 4 个 Topic，并按选择顺序分配每页配额。喜好为空时使用通用条件 `archived:false fork:false`。
- 候选保留各查询的 GitHub 顺序。每次预取最多 8 页原始候选（192 条），触底时每个手势最多追加一页，下拉刷新取下一页候选并替换当前列表。某个主题不足时用其他已选主题补齐。
- 切换频道保留内存中的候选和已展示页。应用重启只复用有效首页，加载后续页会重新取候选并排除已经展示的仓库。
- 发现页长按卡片与详情共用隐藏记录。已隐藏项目可在「我的」恢复，发现页隐藏后也可以立即撤销。

### 提示与反馈约定

- 加载失败按 `AppError` 分流：无缓存时显示整页错误态与重试；已有缓存时显示“刷新超时 / 离线 / 限流 / HTTP 失败，显示已缓存内容”横幅并可重试；加载更多失败在页脚显示对应原因与重试。README 与作者页同样保留超时/离线原因。
- 只有用户主动触发且结果本身不够明确的操作为成功提示：发现 / 热门 / 搜索下拉刷新成功显示“已刷新”；Library 手动刷新无更新时显示“已刷新，暂无更新”，有更新沿用更新数量提示。首次加载、自动刷新与错误态重试不额外提示。
- 收藏 / Star、隐藏 / 恢复、AI 生成、翻译分块、清除数据、保存设置、登录 / 退出、复制等操作由界面状态变化或就地反馈确认结果，不再叠加 Toast / Snackbar。
- 调试日志 Toast 仅在 debug 构建且用户手动开启“调试日志”后出现；release 不显示且不提供开关。所有用户可见的超时/失败提示都不依赖调试日志开关。

## 4. 数据层

- Room 数据库 `gitnote.db`，version 1，schema 导出到 `app/schemas/` 并纳入 Git，作为后续迁移与 schema 校验的版本基线。
- 主要表：`github_account`、`repo_cache`、`readme_cache`、`search_page_cache`、`search_page_item`、`ai_result_cache`、`local_repo_state`、`repo_note`、`repo_history`、`star_state`、`repo_update_state`。
- 约束由 `BEFORE INSERT/UPDATE` 触发器维护；每次打开数据库都会先删除再重建触发器，避免升级安装沿用旧定义。
- DAO 避开旧版 Android SQLite 不支持的 UPSERT 语法，在事务中显式查询/插入/更新。
- README 换版会通过外键清理整篇级缓存；块翻译缓存与描述翻译缓存按内容 hash 复用，不随 README 版本失效。
- 缓存 TTL 与数量预算集中在 `StorageDefaults`：搜索页约 15 分钟、仓库元数据 30 分钟、README 24 小时，更新检查新鲜期 30 分钟。
- 清理缓存保留收藏、隐藏、历史、Star、设置和凭证；清除个人数据会清理全部本地用户数据、设置、凭证与图片缓存。

## 5. 网络、安全与凭证

- GitHub REST 请求支持 ETag/304；公开请求可匿名访问，需要身份的接口才读取访问令牌。
- GitHub 授权令牌、刷新令牌及 AI API Key 保存在 Android Keystore 加密存储中，不写入 Room、DataStore、日志或错误文本。
- AI 使用用户配置的 OpenAI 兼容端点，支持 `/models` 列表发现、Chat Completions、取消、错误脱敏和 `usage.cost` 解析；没有内置额度。
- 应用内代理通过共享 OkHttp 的 `DynamicProxySelector` 生效：默认关闭；关闭时回退到运行时的系统默认 `ProxySelector`（每次选路重新获取，系统选择器为空或抛异常时直连）。启用后覆盖 GitHub API、Trending 页面、OAuth 设备码接口与令牌刷新、AI 请求和 Coil 图片请求；不覆盖系统浏览器中的 GitHub 授权页，也不代理 ML Kit 语言包下载。只支持无认证、能建立 CONNECT 隧道的 HTTP/HTTPS 代理，不修改系统代理。
- Manifest 只声明 `INTERNET`，禁止明文 HTTP，关闭云备份与设备迁移。
- README 图片和封面通过 jsDelivr CDN 获取，不向 CDN 发送令牌、Key 或本地数据。

## 6. README 渲染与翻译

- `MarkdownHtmlPreprocessor` 把常见 README HTML 规范化为 Markdown，再交给 CommonMark/GFM 和 Compose 渲染；`<script>`、`<style>`、`<iframe>` 等整段丢弃。
- 获取 README 时先检查根目录文件，优先简体中文、其次繁体中文，最后回退默认 README；列表刷新不会预取 README。
- 分块翻译按标题和空行切分，代码块与复杂结构保持原文；块状态以内容 hash 索引，未译/翻译中/失败时显示原文。
- AI 分析（速览/翻译）在 README 未加载时先按需抓取 README；README 写入缓存后会用第一张非徽章图片校正仓库封面，没有可用图片时保留现有封面。
- 翻译引擎默认使用本地端侧翻译，可在翻译设置中切换为 AI；本地翻译只处理可翻译文字片段，保留 Markdown/HTML 结构、代码、链接目标与占位符，当前仅支持英文与简体中文互译。
- 点击“译文”前先只读检查当前引擎依赖：AI 需要已配置 API Key，本地需要已下载简体中文语言包。缺少时停留在原文并在 README 下显示原因（缺少 AI Key、缺少本地语言包或两者都缺），不进入译文模式，也不发起分块翻译请求；可用性检查本身异常时放行，由实际翻译请求给出具体错误。该检查按配置判断，不区分 README 是否全部为中文。
- 仓库描述预翻译默认关闭，只翻译 `description`，不写回仓库元数据，也不生成 README 或 AI 速览内容。

## 7. 构建与产物

- Gradle Wrapper 9.3.1，Android Gradle Plugin 9.1.1，Kotlin 2.3.20；Gradle 运行与 Kotlin 工具链均使用 JDK 21（应用字节码目标仍为 Java 17）。
- 容器构建：`docker/Dockerfile` 固定 Android cmdline-tools 24.0、platform 36、build-tools 36.0.0 和 JDK 21；`scripts/container-build.sh` 负责镜像缓存、源码挂载、权限和产物回写。Dockerfile 不复制项目源码，构建上下文仅为 `docker/`；镜像不存在或 Dockerfile 变化时才重建，代码修改不会触发镜像层重建。
- 构建脚本默认读取 `http_proxy` / `https_proxy` / `no_proxy`（以及大写形式），也可用 `GITNOTE_HTTP_PROXY`、`GITNOTE_HTTPS_PROXY`、`GITNOTE_NO_PROXY` 覆盖。代理通过 Docker build args 传给镜像构建步骤，并以环境变量和 Gradle JVM 系统属性传入构建容器；Dockerfile 只声明构建期 `ARG`，不持久化为镜像 `ENV`。`generate-release-keystore.sh` 构建镜像时使用同一组变量。
- 本地配置模板为 `local.properties.example`，实际 `local.properties` 被忽略。`scripts/generate-release-keystore.sh` 使用宿主 `keytool` 或现有构建镜像生成 `.run/gitnote-release.jks` 并写入本地配置，已有密钥库拒绝覆盖。
- Release 构建开启 R8 混淆与资源压缩，规则位于 `app/proguard-rules.pro`；debug 不压缩。`proguard-rules.pro` 保留了所有 `com.google.firebase.components.ComponentRegistrar` 实现类的无参构造函数：Firebase Components 通过反射实例化注册器，`firebase-components` 的 consumer 规则只保留类名，若再删掉构造器，ML Kit 会注册失败并让 `RemoteModelManager.getInstance()` 返回 null。不要移除该规则。
- APK 按 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 拆分并保留 universal 包。`packaging.jniLibs` 只设置不压缩，不使用 `keepDebugSymbols`：AGP 9.1.1 下 `keepDebugSymbols += "**/*.so"` 会让 64 位 split/universal 包漏打 `libtranslate_jni.so`；升级 AGP 后需检查每个 ABI 包都包含该库。
- 原生库由 ML Kit、DataStore、AndroidX 依赖提供，项目本身没有 NDK/CMake 源码。构建时保持 `.so` 不压缩存储。已核对 debug 与 release 的 ABI split 和 universal 包均包含对应 ABI 的 `libtranslate_jni.so`，且 `zipalign -c -P 16` 通过；升级 AGP 后需复核。
- 构建产物位于 `app/build/outputs/`。容器构建不依赖宿主的 `local.properties`；本机构建通过 `ANDROID_HOME` 或本地 `local.properties` 指向 SDK。`local.properties`、`.run/` 等机器级文件不入库。发布签名配置只从未跟踪本地文件或环境变量读取，仓库和镜像不保存相关材料。
- 更新清单地址通过 `GITNOTE_UPDATE_MANIFEST_URL` 环境变量或 `gitnote.updateManifestUrl` Gradle 属性注入 `BuildConfig.UPDATE_MANIFEST_URL`。官方发布流程从同名 GitHub Actions Secret 读取地址。清单是仓库根目录的 `update.json`，包含版本、更新日志、Release 地址和各 ABI APK 的 SHA-256。地址本身是公开 URL，Secret 用于统一管理构建参数。
- `assembleDebug` / `assembleRelease` 完成后输出构建摘要，包含版本、构建类型、签名方式和 GitHub 登录状态。Release 签名配置完整时使用发布密钥库；四项全部留空时使用本机 debug 密钥（产物可直接安装，仅适合本地使用，不代表官方发布签名）；只填写部分项时在配置阶段报错。`gitnote.githubClientId` 为空时摘要提示应用内 GitHub 登录与 Star 不可用。
- GitHub Actions 发布流程位于 `.github/workflows/release.yml`，由 `MAJOR.MINOR.PATCH` 或 `vMAJOR.MINOR.PATCH` 标签触发。流程构建并上传各 ABI 的签名 APK 和 `SHA256SUMS`。GitHub Release 使用注释标签的内容作为版本说明，轻量标签使用 GitHub 生成的说明。`versionName` 来自标签，`versionCode` 按 `major * 10000 + minor * 100 + patch` 覆盖注入。

## 8. 已知限制

- 无跨设备同步、自建后端、Issue/PR/Follow、多账号或后台轮询。
- AI 功能需要用户自备 Key，可能产生费用；真实模型质量取决于服务商。
- ML Kit 本地翻译只支持英文与简体中文，中文语言包依赖 Google Play 服务下载；不支持 Google 服务的设备无法使用本地翻译。
- GitHub Trending 来自网页解析，页面改版可能导致当次刷新失败并保留旧缓存。
- README HTML 只做语义降级：复杂样式、脚本、嵌入内容和部分布局属性不会按浏览器方式渲染。
- 详情页不保存 README 负缓存；无 README 的仓库后续进入时仍会再次检查。
- Release 的 R8 与资源压缩需要设备级冒烟验证；JVM 单测无法覆盖混淆后的全部反射路径。本次已验证 release APK 的安装、启动，以及语言包下载能进入 DownloadManager 阶段且不再因缺少原生库或组件注册失败而立即报错；缺少翻译依赖提示在 debug APK 上实机和自动化测试中验证。测试模拟器对 ML Kit 模型下载返回 `HTTP_DATA_ERROR: unexpected end of stream`（无代理时 `ERR_CONNECTION_CLOSED`），真实语言包下载与 release 端到端翻译仍需在可访问 Google Play 服务的网络环境复测。
- 设备测试需要模拟器或真机，不在基础容器范围内执行。
