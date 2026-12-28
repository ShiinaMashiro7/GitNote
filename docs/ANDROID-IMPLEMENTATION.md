# GitNote Android 0.6 实现说明

本文记录当前仓库中实际落盘的 Android 实现、关键决策、验证记录与已知限制。产品规则见 `design/docs/product-brief.md`，数据设计见 `design/docs/database/DESIGN.md`，V2 设计见 `design/v2/DESIGN.md`。

## 1. 范围与结构

单 Activity、单 `app` 模块，包名 `com.gitnote.app`，minSdk 26 / compileSdk 36 / targetSdk 36，Kotlin 2.3.20、Compose BOM 2026.03.01、AGP 9.0.1、Gradle Wrapper 9.1.0、JDK 17 目标。

```text
app/src/main/kotlin/com/gitnote/app/
├── GitNoteApplication.kt / MainActivity.kt   进程入口、Coil 单例、单 Activity
├── app/                                        AppContainer、GitNoteApp（根导航）、类型安全路由
├── core/common/                                AppResult/AppError、CacheKeys、TextUtils、FeedQueries、TimeProvider、DebugLog
├── core/model/                                 仓库/README/作者/账号/AI/设置/翻译语言等纯模型
├── core/network/                               App 内代理配置、校验规则与 DynamicProxySelector
├── core/designsystem/                          V2 主题令牌、39 个 ImageVector 图标、组件、CommonMark 渲染
├── domain/repository/GitNoteRepository.kt      仓库接口 + DemoDataActions
├── data/local/                                 Room 数据库、实体、12 个 DAO、触发器约束、查询常量
├── data/remote/github/                         GitHub REST / Device Flow / ETag 条件请求
├── data/remote/ai/                             OpenAI 兼容 Chat Completions 客户端
├── data/translation/                           ML Kit 本地翻译后端、LocalMarkdownTranslator、语言包管理
├── data/repository/                            DefaultGitNoteRepository、TranslationGuard
├── preferences/                                DataStoreSettingsStore
├── security/                                   AndroidKeystoreSecretStore（AES-256-GCM）
└── feature/                                    onboarding、discover、hot、search、author、detail、library、history、profile、hidden、githubauth、ai、settings（网络/翻译设置）
app/src/debug/                                  仅 debug：演示目录/素材、演示数据动作、插画拦截器
app/src/release/                                仅 release：DemoDataProvider=null、无演示拦截器
app/src/sharedTest/                             测试用 FakeGitNoteRepository
```

依赖注入为手写 `AppContainer`（无 Hilt）。`GitNoteApplication.onCreate()` 创建容器并用 `SingletonImageLoader.setSafe` 安装 Coil `ImageLoader`（OkHttp 网络层）；首屏显示前不发起 GitHub/AI 网络请求，启动协程执行 `ensureInitialized()`（读凭证是否存在、把中断的 Star 标为待重试），并持续观察 `settingsStore.settings`，把 `networkProxyEnabled/Host/Port` 更新到 `@Volatile` 配置供共享 OkHttp 的 `DynamicProxySelector` 读取。

## 2. 启动与导航

- `GitNoteApp(container)` 观察 `observeSettings()`：`onboardingCompleted=false` 显示 `OnboardingScreen`；完成后进入主导航。`clearPersonalData()` 会清空 DataStore（含 onboarding 标记），因此清除个人数据后自动回到欢迎页。
- 欢迎页“以游客身份开始”只写入 onboarding 完成；“连接 GitHub”在写入后直接打开 `GitHubAuth`。
- Navigation Compose 类型安全路由（`@Serializable` 对象/数据类，见 `AppDestinations.kt`）：`Discover`、`Hot`、`Library`、`Profile` 四个主 tab；`Search(origin)`、`Author(login)`、`Detail(repoId)`、`History`、`HiddenRepos`、`AiSettings`、`NetworkSettings`、`TranslationSettings`、`GitHubAuth` 全屏子页。
- 根 `Scaffold` 用 `WindowInsets.systemBars` 处理状态栏和导航栏留白；`BottomNavBar` 只在这四个主目的地显示，并自带 `navigationBarsPadding()`。四个 tab 切换使用 `popUpTo(start){saveState=true} + launchSingleTop + restoreState` 保留各自返回栈与滚动状态。
- 全局 `AiQuickSheet` 由根状态 `aiRepoId` 控制，任何页面的 AI 回调都会打开同一个底部抽屉；打开 AI 设置时先关闭抽屉。
- 外部 GitHub 链接只在 `https://` 前缀下交给 `LocalUriHandler`，失败静默忽略；README 链接另经 `MarkdownUrlPolicy` 白名单。

## 3. 功能实现

| 页面 | 实现要点 |
| --- | --- |
| 欢迎页 | 保留基线版；游客/连接 GitHub 两个入口；安全区 + 可滚动。 |
| 发现 | 7 个分类（真实 GitHub 查询映射在 `FeedQueries`）；`observeFeed` 按页合成 + `refreshFeed` 写库驱动；双列 `LazyVerticalStaggeredGrid`；每页 24、最多 42 页；下拉 `force=true`；首屏骨架、空/错、离线/过期横幅；卡片可进详情/作者、切收藏、开 AI。列表只加载仓库元数据，不后台预取 README；Screen 用 `PrefetchImagesEffect` 预取封面与作者头像。 |
| 热门 | 顶部左侧为时间范围筛选按钮（今天/七天/三十天/总共，点击弹出下拉菜单），其后为“热门（GitHub Trending）”与“搜索热榜”两个来源页签，右侧搜索。默认“热门 → 今天”。**热门**：抓取 `github.com/trending?since=daily|weekly|monthly` 并用 `GitHubTrendingParser` 解析，无分页；**搜索热榜**：保留旧的 4 个 Search API 榜单（按创建日期窗口 + 最低 Star、总 Star 降序），可翻页。Trending 没有“总共”榜；“热门 → 总共”显示说明和切换到“搜索热榜”的按钮，不静默当月榜。双列行优先 + 01/02 排名徽标；**不显示虚假的“期间增长量”**。 |
| 搜索 | 自动聚焦并弹键盘；仓库/作者两种模式；输入 `@login` 提交时切作者并去掉 `@`；最近搜索（最多 10 条，读 `settings.recentSearches`）可逐条新增/清空；分页 24/页；返回回到原页面。 |
| 作者主页 | `fetchAuthor` 独立加载资料（失败不阻塞缓存列表）；`observeAuthorRepos` + `refreshAuthorRepos` 分页；已加载集合上本地排序（最热/最近更新/名称/全部，再点反向，稳定按名称）；语言筛选、作者内搜索、覆盖范围提示（`hasMore` 时提示仅覆盖已加载仓库）。 |
| 项目详情 | 先展示 Room 缓存，再 `refreshRepo`（ETag/304）与 `refreshReadme`；失败但有缓存保留页面并提示 stale；README 用 CommonMark + 纯 Kotlin HTML 预处理器在 Compose 中渲染（常见 HTML、相对图片解析、jsDelivr CDN），并优先加载根目录中文 README（见下）；封面轮播优先 README 第一张非徽章图片（Markdown/HTML、相对路径解析、raw 绝对地址改写 CDN），没有则退回 `coverUrl` 再退回渐变；作者头像使用 `githubAvatarUrl(owner)` 的真实 GitHub 头像（由列表预取）；收藏、隐藏（确认后返回）、Star（未登录跳授权；pending/failed 可重试或取消）、打开 GitHub、AI 速览（README 尚未加载时先自动补拉一次再查缓存/生成）。首次展示非空详情时只调用一次 `onDetailOpened`，登录时 `syncStarStatus`。 |
| 翻译 | 切到“译文”后按分块懒翻译：不整篇请求，滑入可见/预取范围的分块才调用 `translateReadmeBlock`；按 `settings.translationEngine` 分流 AI / 本地（ML Kit）引擎；`blockTranslations` 以块内容 hash 索引，未译/加载/失败继续显示原文，失败块仅点击“重试本段”才重试；成功译文不覆盖原文文件，失败/空输出不缓存；README 换版清空页面状态并取消在途请求（磁盘块缓存按内容 hash 与引擎/模型/provider 维度复用）。仅 AI 引擎真实生成（非缓存）成功才用小提示展示合计 Token + 服务商返回的 USD 费用；本地结果 `billable=false`，成功/缓存均不弹 AI 用量、不计入累计；每个成功 AI 分块可各有一条 Toast。失败时块内展示具体原因（如本地语言包未下载）。 |
| 本地收藏 / GitHub Star | 两个来源独立搜索、排序（本地：收藏时间/更新时间/Star/名称；Star：更新时间/Star/名称，均可反向）与“有更新”筛选；本地收藏无需登录；游客 Star 页显示登录 CTA；进入自动 `refreshUpdates(false)`，Star 登录后 `refreshStarredRepos(false)`，下拉/按钮 `force=true`；失败保留旧数据并提示。刷新时 `PullToRefreshBox` 的默认上中指示器被清空（`indicator = {}`），只在顶栏右上角显示刷新/旋转状态。手动刷新成功且当前来源有更新项目时，重新读取当前来源列表并显示顶部 Snackbar“发现 N 个有更新的项目”；进入页面的自动检查不弹。底部导航“收藏”角标显示收藏 ∪ Star 中有更新的仓库数（同一仓库只计一次），由 `observeLibraryUpdateCount()` 实时派生：打开详情 `markSeen` 后减 1，后续检查到新 commit/README 后加 1；无更新时不显示。 |
| 最近看过 | 时间/查看次数、单条删除、清空确认；`recordHistory=false` 时提示暂停记录；按仓库去重（数据层保证）。 |
| 我的 | 账号头部（游客/已登录）、统计（本地收藏、最近看过、AI 缓存）、AI 累计用量（累计 Token；服务商至少返回过一次费用时显示 USD 累计费用，否则提示未返回）、浏览分组（最近看过/已隐藏/GitHub Star）、AI 服务入口、网络设置入口（显示当前代理或“未启用（跟随系统）”）、翻译设置入口（显示当前引擎与默认语言）、记录历史开关、debug 构建的调试日志开关（开启后 AI/翻译失败弹 Toast 并写 Logcat；release 不显示）、清理缓存（显示占用统计 + 确认 + 结果）、清除个人数据（二次确认，同时清零 AI 累计用量）、debug 下演示数据载入/清除。不再提供 README/图片预加载入口。 |
| 已隐藏项目 | 观察隐藏列表，逐项“恢复显示”，失败保留并提示可重试；空态/错误态。 |
| GitHub 授权 | Device Flow：说明只申请 `public_repo`；`startDeviceFlow` 后显示 user code（可复制）、倒计时、按服务端间隔轮询；Pending/SlowDown/Success/Denied/Expired/Failure 全覆盖；只打开 https 验证地址（优先 `verificationUriComplete`）；离开页面/`onCleared` 取消轮询；未配置 Client ID 明确提示；已登录显示账号/scopes 并可确认退出。 |
| AI 速览 | 打开时若 README 缺失先自动补拉一次，再查本地缓存，绝不自动生成；显式点“生成速览”才调用；生成中可取消（离开/关闭也取消），取消或失败不写缓存；未配置 Key 引导去设置；结果只读 Markdown 渲染，不触发任何写操作。真实生成（非缓存）成功后用自动消失的小提示显示合计 Token + 服务商返回的 USD 费用；缓存命中、失败、取消不提示。 |
| AI 设置 | Base URL（必须 https、无 query/fragment）、模型名（必填 ≤100；支持手动输入，也可点“获取模型”从列表点选回填）、API Key（密码输入；已保存只显示掩码与“输入新 Key 可替换”，不读回明文）、目标语言 zh-CN/en、保存/移除、成功/错误反馈、隐私说明。 |
| 网络设置 | 开关“使用代理”、代理主机、端口、保存；启用时主机会校验为空/协议/路径/空白/非法字符与 IPv4/IPv6 基本格式，端口 1–65535；关闭时总是允许保存以便直接停用。保存后写入 DataStore；AppContainer 的设置观察协程更新动态 `ProxySelector`，不重建 OkHttp。文案明确仅对 App 内 OkHttp（GitHub/AI/图片）生效、不修改系统代理、不支持认证、语言包下载不走此代理。 |
| 翻译设置 | AI/本地引擎单选、全局默认翻译语言（zh-CN/en，与 AI 设置共用 `targetLanguage`）、语言包状态/下载/删除、预翻译仓库描述开关；显示 loading/pending、成功反馈与错误。英文展示为“内置，无需下载”且不提供下载/删除；简体中文包约 30 MB，下载/删除由仓库委托 ML Kit（120 秒超时并复查落盘），完成后刷新已下载集合；任一设置/语言包操作进行中时禁用其它操作；界面展示 Google ML Kit 归属文案与语言包下载不经过 App 代理的说明。 |
| 预翻译仓库描述 | “翻译设置 → 仓库描述”开关默认关闭；开启后由 `observeCards` 在列表被观察且设置开启时为缺译文的卡片后台排队。只翻译 `repo.description`，按当前引擎/目标语言经 `translateRepoDescription` 缓存并生成；译文以 `RepoCard.translatedDescription` 附加到发现/热门/搜索、收藏/Star、作者列表的卡片原描述下方，原描述保持不变。失败每卡只写 Logcat 并冷却 2 分钟；AI/本地缓存均使用 `ai_result_cache.task_kind=meta_translation`，`source_sha` 为描述内容 hash。 |

所有固定可见文案位于 `res/values/strings_*.xml`（功能各自前缀）；主题与通用组件在 `core/designsystem`。设计系统不使用 WebView，不执行 README/AI 输出中的任何指令或代码。

### README 渲染、图片与封面

- 渲染管线：`MarkdownHtmlPreprocessor.toMarkdown()` 先把 README 的 HTML 规范化为 Markdown，再交给 `GitNoteMarkdownParser` + Compose 渲染。预处理器会保护围栏代码块、行内代码与 `<https://...>`/`<email>` 自动链接，解码命名/数字实体；支持 `p`/`div`/`center`/`align`、`h1`–`h6`、`a`、`img`、`picture`、`br`、`b`/`strong`、`i`/`em`、`del`/`s`/`strike`、`code`/`kbd`、`pre`、`details`/`summary`、`ul`/`ol`/`li`、`blockquote`、`hr`、`table`/`tr`/`td`/`th`、`sub`/`sup`/`span` 等；`script`/`style`/`svg`/`iframe`/`object`/`embed` 等整体丢弃。畸形或未闭合标签按栈容错，不崩溃。
- 图片解析：`ReadmeMedia.resolveImageUrl(rawSrc, baseUrl)` 接受 https、协议相对 `//`、相对路径与根相对路径；拒绝 http/data/javascript/file。`MarkdownView` 新增可选 `baseUrl`，README 原文与译文都传入 `ReadmeMedia.imageBaseUrl(owner, repo, branch)`——即 jsDelivr CDN 根 `https://cdn.jsdelivr.net/gh/{owner}/{repo}@{branch}/`，而非 raw.githubusercontent.com（后者在本环境模拟器 DNS 解析到 127.0.0.1，无法加载）。绝对 `raw.githubusercontent.com` 与 `github.com/{owner}/{repo}/raw|blob/...?raw=true` 图片地址会改写到同一 CDN；AppContainer 的 OkHttp 拦截器对历史缓存中已落库的 raw 地址再做一次兜底改写。
- 封面：`ReadmeMedia.firstCoverImage()` 按出现顺序提取 Markdown `![]()` 与 HTML `<img src>`（跳过围栏/行内代码和徽章类图片，复用 `isBadgeLikeImage` 启发式），返回第一张可解析的非徽章 https 图片；`refreshReadme` 仅在非 null 且变化时更新 `cover_url`，无可用图片时保留现有 `coverUrl`。详情页 `DetailHero` 的轮播使用同一 `ReadmeMedia` 解析。

- 中文 README 优先：`GitHubClient.getReadme` 先请求 `GET /repos/{owner}/{repo}/contents?ref={branch}` 根目录列表，`ReadmePreference.choose` 从 `type=file` 名称中选择：简体中文（`README.zh-CN.md` / `README_CN.md` / `README_zh.md` / `README.chinese.md` 等）> 繁体中文（`README.zh-TW.md` / `README_zh-Hant.md` 等）> 默认 README（Markdown 扩展名优先）；`README.ja.md` 等非中文变体忽略。选中后读取 `/contents/{path}`；根目录无可识别 README、根目录 404 或选中文件 404 时回退旧 `/readme`（保留 `.github/`、`docs/` 等位置）。仅识别根目录下的中文 README。
- README 按需加载：feed/作者页刷新只写仓库元数据，不请求 README；进入详情后 `refreshReadme` 根据 TTL（24 小时）、仓库 `pushedAt` 与 `force` 判断是否抓取，正文写入 `readme_cache`。`ReadmeLocalizedFetchTest` 用 MockWebServer + 内存 Room 直接调用 `refreshReadme`，验证选中根目录 `README.zh-CN.md` 并写入中文正文和 jsDelivr 封面；不再验证 feed 后自动预取。
- 分块懒翻译：`MarkdownTranslationSections.split(markdown)` 把 README 切成有序片段。顶层 ATX 标题（0–3 空格 + `#` + 空白）与行首 HTML `h1`–`h6` 开始新片段，首个标题前的前言独立；围栏代码（```` ``` ```` / `~~~`）、HTML 注释与 `<details>` 内部不切分；超过 `MAX_SECTION_CHARS=6000` 的章节只在结构之外的空行边界切分，单个不可拆块可超过上限；UTF-8 CRLF/CR 归一。`contentHash=sha256Hex(markdown)`，`translatable` 去掉围栏/行内代码、图片、链接目标地址、URL、HTML 注释与标签后判断是否含 `\p{L}`。已知限制：不识别 Setext 标题；跨多行 HTML 标题只按行首识别，行内代码中的 `<details>`/`<!--` 等文本可能被简单状态机误判；超长章节若在宽松列表项之间的空行处切分，可能拆开列表结构；行尾空白（包含两空格的 Markdown 硬换行）会被去掉，多个连续空行折叠为一个。
- 块级缓存与 UI：`GitNoteRepository.translateReadmeBlock(repoId, blockHash, markdown)` 先查 `ai_result_cache`（`task_kind=readme_translation_block`、`readme_sha=NULL`、`source_sha=blockHash` 64 位、独立 prompt 版本 `AI_TRANSLATION_BLOCK_PROMPT_VERSION=1`，缓存键规范串包含 repoId/块 hash/目标语言/provider/baseUrl 指纹/model/prompt/preprocess），命中返回 `cached=true` 且不记用量；未命中才调用 AI，经 `TranslationGuard` 保护代码/内联代码/链接 URL，占位符丢失则失败不缓存；成功 trim 后非空才写缓存并记录用量。分块输入上限 80,000 字符，超过返回校验错误。UI 的 `blockTranslations` 按内容 hash 存 IDLE/LOADING/SUCCESS/ERROR；每个分块是独立 Lazy item，进入组合时触发，失败不自动重试，只有“重试本段”才重试；README SHA 变化时清空内存 Map、取消在途任务与旧用量通知，但磁盘块缓存按内容 hash 可复用。旧 `generateAi(README_TRANSLATION)` 保留为兼容路径，详情页不再调用。
- 本地离线翻译：`LocalMarkdownTranslator` 不把整段 Markdown 交给 NMT，而是逐行识别结构后只翻译自然语言文本片段：围栏代码（反引号/波浪线，含 info 校验）、缩进代码块、HTML 注释、`<pre>/<code>/<script>/<style>/<svg>/<textarea>/<plaintext>` 块与原始 HTML 整体跳过；行内代码、图片、链接目标、自动链接、HTML 标签、裸 URL、HTML 实体、`⟦GN:n⟧` 占位符作为不可翻译屏障；支持 ATX 标题（含闭合 #）、列表/任务列表/引用前缀、表格行（单元格文本逐段翻译，分隔行跳过）、链接文字、常见行内强调、Setext 标题文本。`translateTextRun` 按文字脚本拆分“可翻译岛”：目标中文时仅拉丁字母片段交给后端，中文/假名/韩文/西里尔等原样保留；目标英文时仅纯汉字片段交给后端，英文与其他文字保留；若汉字与假名/谚文等第三种文字同处一个空白分隔词（如「こんにちは世界」），整词保留。岛两端的空白与标点保留在岛外，长文本按句末/空白切成 ≤1500 字符分批，中文结果空串拼接、英文结果空格拼接；空译文视为失败。纯目标语言文本不会调用后端；不再因出现非英语脚本而整段跳过或报错（仅有纯汉字的日文词会被当作中文，是此启发式的固有限制）。ML Kit 后端 `MlKitLocalTranslationBackend` 使用 `RemoteModelManager` 管理语言包、按语言对复用并清理 `Translator`；英文是内置模型，`downloadedLanguages()` 会过滤内置英文，中文包下载到应用专属存储。目标中文或从中文翻译时都要求已下载中文语言包；纯代码/已是目标语言片段不检查语言包。`LocalTranslationBackend` 可注入假实现，JVM 测试直接覆盖解析逻辑。本地成功结果 `billable=false`，不累计 AI 用量；块缓存键使用 `provider=local`、`model=mlkit-v1`、固定 endpoint 指纹，与 AI 缓存隔离。下载超时 120 秒后重新检查 `isModelDownloaded`，未完成返回 `AppError.Timeout` 并恢复界面。
- 仓库描述预翻译：`AppSettings.translateRepoDescriptions`（DataStore `translate_repo_descriptions`，默认 false）只影响卡片描述。`observeCards` 统一包装 feed/author/saved/star/hidden 的 `observeFeed` 等流，合并设置、内存译文 Map 与语言包刷新 tick；为 `RepoCard.translatedDescription` 填入与当前描述内容、引擎、目标语言、AI provider/模型/端点/Key 配置签名匹配的译文。后台 `backgroundScope` 用 `translateRepoDescription`：AI 校验 Key/Base URL 后使用专用“只翻译 description”prompt 与工具类 `chat`，成功写 `ai_result_cache` 并累计用量；本地用 `LocalMarkdownTranslator` + 语言包按需检查，`billable=false` 且不计用量。缓存键复用 `meta_translation`，`source_sha=sha256(description)`，不依赖 README；输入上限 2000 字符。失败写调试日志并冷却 2 分钟，成功但译文等于原文也会记录以避免重复请求；语言包下载/删除后清冷却并触发列表重查。译文只用于展示，不写回 `repo_cache.description`，关闭开关不删缓存。
- 图片/头像预取：`PrefetchImagesEffect(urls)` 使用 Coil 单例 `ImageLoader.enqueue`，仅接受 https，`remember` Set 去重，每 16 个 `yield()`；Discover/Hot/Search/Author 传入已加载卡片的 `coverUrl`、`githubAvatarUrl(ownerLogin)`，作者模式传入 `author.avatarUrl`。`githubAvatarUrl` 校验 GitHub login 后生成 `https://github.com/{login}.png?size=200`（重定向到 avatars.githubusercontent.com），详情页作者头像使用同一地址。

## 4. 数据层（Room）

- 数据库 `gitnote.db`，version 1，导出 schema 到 `app/schemas/com.gitnote.app.data.local.GitNoteDatabase/1.json`；11 张业务表：`github_account`、`repo_cache`、`readme_cache`、`search_page_cache`、`search_page_item`、`ai_result_cache`、`local_repo_state`、`repo_note`、`repo_history`、`star_state`、`repo_update_state`。
- 外键：省略级联与 `RESTRICT` 按设计；`readme_cache` 随 `repo_cache` 级联；整篇 README 类 AI 缓存（`readme_summary`/`readme_translation`）通过 `(repo_id, readme_sha)` 组合外键级联，README 换版/删除即失效；`meta_translation` 与 `readme_translation_block` 的 `readme_sha` 为 NULL，不随 README 失效。块缓存以 `source_sha=块内容 hash` 为维度，可跨 README 版本复用，随清理缓存/淘汰策略删除。
- `ai_result_cache` 触发器允许 `readme_summary`、`readme_translation`、`readme_translation_block`、`meta_translation`；块任务要求 `readme_sha IS NULL`、`length(source_sha)=64`、`output_text` 为 1..300000 字符。
- schema.sql 的 CHECK 由 22 个 `BEFORE INSERT/UPDATE` 触发器实现，随 `RoomDatabase.Callback` 在 onCreate/onOpen 安装；`repo_cache.full_name` 用 `COLLATE NOCASE` + 唯一索引保证大小写不敏感唯一。
- 触发器升级：`DatabaseConstraints.install()` 每次先 `DROP TRIGGER IF EXISTS` 再 `CREATE TRIGGER`，不能用 `IF NOT EXISTS` 直接创建——APK 覆盖安装时旧数据库会保留上一版定义，导致新增任务类型（如 `readme_translation_block`）被旧 CHECK 拒绝，表现为 AI 翻译在写缓存时直接失败。`DatabaseConstraintTest.aiResultCache_upgradeFromOldTriggerDefinition_startsAcceptingBlockTask` 先写入旧定义、确认拒绝，再调用 `install()` 并确认可写入，锁定该升级回归。
- 所有 DAO SQL 均避开 SQLite UPSERT 语法（API 26 的系统 SQLite 不支持），upsert 在 DAO 事务内显式 SELECT/INSERT/UPDATE，且不会用 REPLACE 误删 README/AI 缓存。
- 12 个 DAO：`feedDao`、`repoDao`、`readmeDao`、`searchDao`、`aiCacheDao`、`localStateDao`、`noteDao`、`historyDao`、`starDao`、`updateStateDao`、`accountDao`、`maintenanceDao`。
- 设置：DataStore Preferences（`gitnote_settings.preferences_pb`）；最近搜索最多 10 条；AI 默认 `https://api.deepseek.com` / `deepseek-chat` / `zh-CN`；新增 `translation_engine`（`ai`/`local`，默认 `ai`）、`translate_repo_descriptions`（默认 false）、`network_proxy_enabled`（默认 false）、`network_proxy_host`（默认空）、`network_proxy_port`（默认 0）；`targetLanguage` 同时作为全局默认翻译语言（AI 与本地共用）。`clearAll()` 会把这些设置一起复位。
- 凭证：`AndroidKeystoreSecretStore` 在 AndroidKeyStore 生成不可导出的 AES-256-GCM 主密钥，每次随机 IV，密文/IV 存应用私有 SharedPreferences；损坏条目会被删除；token/Key 不写入数据库、日志、错误文本或 `toString()`。

### 缓存键与 TTL

- 搜索/作者页：`CacheKeys.searchCacheKey`（`v1|q=...|page=...|sort=...|per_page=...` 的 SHA-256）；作者页复用 `search_page_cache`，`query_text=author:{lowercase login}`。
- Trending：复用 `search_page_cache`/`search_page_item`，不新增 schema；内部查询文本为 `gitnote:trending:daily|weekly|monthly`，`page=1`、`sort=stars`、`per_page=24`，TTL 与搜索页相同（15 分钟），没有第 2 页；`ALL` 没有对应条目。
- AI 缓存键：任务、仓库、README SHA（README 任务）或来源 SHA（meta）、目标语言、provider、端点指纹、模型、prompt/preprocess 版本；`meta_translation` 的来源是仓库元数据。本地块翻译复用 `readme_translation_block`，以 `provider=local`、`model=mlkit-v1`、`endpointFingerprint=sha256("local://mlkit-translate")`、prompt/preprocess=1 与 AI 键隔离；不写入 `tokens_in/out` 或 AI 用量。
- 默认 TTL/预算见 `StorageDefaults`：搜索页 15 分钟、仓库元数据 30 分钟、README 24 小时、README 200 行/32 MiB、AI 1000 行/48 MiB、更新检查新鲜期 30 分钟/失败冷却 5 分钟、历史 200 条。

## 5. 仓库行为（`DefaultGitNoteRepository`）

- **刷新与离线**：`refreshFeed` 未过期且非 force 直接返回缓存；否则请求 GitHub，成功在事务内写入 repo/readme(无)/搜索结果页并做预算裁剪；失败返回 `AppFailure`，不删除 Room 旧数据（UI 保留旧列表 + stale/offline 提示）。页码上限 42。
- **作者**：`refreshAuthorRepos` 的 STARS 通过 `user:{login} + sort=stars` 搜索，ALL/UPDATED 走用户仓库列表；`observeAuthorRepos` 按 owner 从 `repo_cache` 读取，跨页共享同一仓库缓存。
- **Trending**：`observeTrending(period)` 按内部查询文本观察第 1 页缓存；`refreshTrending(period, force)` 在 `feedLocks` 内按 TTL 返回缓存，或调用 `github.getTrending` 后在事务中写 `repo_cache` 并原子替换 `search_page_cache`/`search_page_item`。已有仓库只覆盖 fullName/owner/name、description、language、总 Star、Fork、htmlUrl，保留 defaultBranch、coverUrl、topics、license、pushedAt、createdAt、etag、fetchedAt 等完整字段；新仓库写占位摘要（`defaultBranch=main`、无封面、`fetchedAt=0`），打开详情时 `refreshRepo` 因超过 30 分钟 TTL 自动补拉完整 `/repos/{owner}/{repo}`。`ALL` 返回 `Validation` 且不发请求；解析失败/网络错误不清旧缓存。Trending 页面无分页，`PageResult.hasMore=false`。
- **详情与 README**：`refreshRepo` 带 ETag 条件请求，304 只更新 fetchedAt/etag；`refreshReadme` 同 SHA 只更新元数据、换 SHA 走 `saveReadme` 级联旧 AI 缓存、404 删除旧 README；`GitHubClient.getReadme` 优先根目录中文 README（回退 `/readme`）；封面取 README 中第一张非徽章图片（Markdown/HTML `<img>`，相对路径按 `imageBaseUrl` 解析，跳过代码块与徽章；绝对 raw 地址经解析/拦截器改写到 jsDelivr），仅当有可用图片且与当前 `cover_url` 不同时更新，无图时保持原值。
- **Star**：每个仓库一把 `Mutex`；`setStar` 先本地 pending（`beginStarChange`），再调用 GitHub `PUT/DELETE /user/starred/{owner}/{repo}`，成功确认、失败保留 failed+短错误并允许重试/取消；进程重启后 `ensureInitialized` 把遗留 pending 标为 `interrupted`。`refreshStarredRepos` 全部分页成功才事务 upsert+确认+对账，失败不写同步标记、不删除本地星标。`syncStarStatus(repoId)` 用于详情页登录态校准。
- **更新检查**：`refreshUpdates(force)` 对收藏或 Star 的仓库检查默认分支最新 commit 与 README 元数据；首次成功写入基线，之后 SHA 不同即为“有更新”；commit 与 README 都成功才应用检查结果；force 忽略新鲜期/冷却；默认每批 20 条。打开详情（`onDetailOpened`）把 latest 标为 seen。底部“收藏”角标由 `LIBRARY_UPDATE_COUNT_QUERY` 统计 `repo_update_state` 中同时满足“已成功检查、latest 与 seen 不同、且在收藏或已确认 Star 中”的仓库数，同一仓库只计一次；因此打开一条更新后角标 -1，之后检测到新 SHA 时自动 +1。
- **AI**：Key 直接读 SecretStore；未配置返回 `NoAiKey`；`validateBaseUrl` 要求 https（测试可放宽）；整篇输入截断到 80,000 字符，分块超限则拒绝；整篇与分块翻译都先经 `TranslationGuard` 保护围栏代码块、行内代码与链接 URL，模型必须原样保留占位符，否则译文无效且不缓存；只有完整成功且非空的结果才写 `ai_result_cache`；取消不写缓存。
- **AI 速览自动补拉 README 与用量提示**：`generateAi` 在校验 Key/Base URL 后、计算缓存键前，若任务是 `README_SUMMARY`/`README_TRANSLATION` 且 `readme_cache` 无行，则调用 `refreshReadme(repoId, force=false)`：失败原样返回（离线/超时/限流/未授权等），成功但没有 README 返回 `AppError.Validation(AppError.README_MISSING)`，`aiErrorText` 显示“该仓库没有可用的 README，无法生成速览。”。`findCachedAi(README_SUMMARY)` 同样先补拉一次，避免 AI 速览打开时因 README 未加载直接进入失败态导致无法点击生成。真实生成成功（非缓存）后，AI 速览与分块翻译的用量改用系统 Toast 自动展示并清空一次性通知；Toast 显示合计 Token 与（若服务商返回）USD 费用，字段缺失时不显示；缓存/失败/取消不显示。不再有需要点击确认的 AlertDialog。旧整篇翻译的 `usageNotice` 状态机仍保留在 AI 速览/详情 ViewModel 中，供 Toast 消费。
- **翻译引擎分流与本地语言包**：`translateReadmeBlock` 在 `aiLocks` 内先读取设置；`translationEngine=LOCAL` 时走本地分支：不读取 AI Key、不校验 Base URL、不弹用量；未命中本地缓存时用 `LocalMarkdownTranslator` 只翻译需要的片段；首次真正需要翻译时才通过后端检查所需语言包（英文内置，当前 en↔zh 需要简体中文包），缺失返回 `Validation("本地语言包未下载，请先在“翻译设置”中下载简体中文语言包")`。翻译成功 trim 后写 `ai_result_cache`（`provider=local` 等），缓存写失败只忽略（仍返回译文）；返回 `AiResult(..., cached=命中, billable=false)`。AI 分支保持 Key/Base URL 校验、占位符保护和用量累计。`localLanguagePackStates()` 返回后端已下载集合（过滤内置英文）；`downloadLocalLanguagePack/deleteLocalLanguagePack` 校验支持语言并拒绝内置英文，委托后端并映射超时/网络/ML Kit 错误。
- **缓存/数据边界**：`clearCaches` 清搜索页/README/AI/无引用仓库缓存并清理内存+磁盘图片缓存，保留收藏、隐藏、历史、Star、设置与凭证；`clearPersonalData` 清凭证、全部设置、全部个人数据（收藏/隐藏/历史/备注/Star 状态/更新状态/账号/AI 缓存等）与图片缓存；`cacheStats` 汇总行数、占用与数据库文件大小。

## 6. 网络层

- **GitHubClient**（OkHttp + kotlinx.serialization）：搜索仓库/用户、用户资料、用户仓库、仓库详情（含 ETag 条件请求）、按 ID 取仓库、README（根目录中文优先级 + `/readme` 回退，404→无 README，base64 解码）、最新 commit（404/409→null）、Star 状态/加星/取消星、Star 分页列表、登录用户与账号、Trending 网页抓取。`getTrending(period)` 使用独立构造参数 `webBaseUrl`（默认 `https://github.com`），请求 `/trending?since=daily|weekly|monthly`，只带 `Accept: text/html,application/xhtml+xml` 与 User-Agent，不带 API Accept、`X-GitHub-Api-Version` 或 Authorization，也不读取 token；非 2xx 复用现有错误映射，HTML 解析不到任何仓库时返回 `Validation`（保留旧缓存）。匿名 REST 请求不带 Authorization；有 token 时带；需要登录的接口在无 token 时直接返回 `Unauthorized` 不发请求。错误映射为 `AppError`（离线/超时/取消/401/404/403 限流含 reset/5xx/未知），错误详情脱敏且不包含 token/请求头/响应正文。
- **GitHubAuthClient**：Device Flow（`POST /login/device/code`，只含 `client_id` 与 `scope=public_repo`，无 `client_secret`；轮询 `POST /login/oauth/access_token`），映射 Pending/SlowDown/Authorized/Denied/Expired；结果 `Authorized.toString()` 脱敏 token。
- **AiClient**：OpenAI 兼容 `/chat/completions`（非流式）；Base URL 规范化与校验；错误映射与脱敏；`chat()` 支持取消；测试用 MockWebServer 覆盖。除 `usage.prompt_tokens` / `completion_tokens` 外，还解析部分服务商（OpenRouter 等）返回的 `usage.cost` 到 `AiResponse.costUsd`（USD）；未返回为 null，不估算。
- **模型列表**：`AiClient.listModels(baseUrl, apiKey)` 请求 `GET {normalizeBaseUrl}/models`（Bearer Key、`Accept: application/json`），依次兼容 OpenAI `{data:[{id}]}`、`{models:[{id|name}]}` 与顶层数组；去空、去超长（>100）及含空白/控制字符的项，去重并最多保留 300 个；错误复用 `mapHttpError` 且对 Key 脱敏。仓库 `fetchAiModels` 要求 https，并优先使用本次新输入的 Key，否则回退已保存的 Key。获取模型不保存 Key、不产生 AI 生成缓存。
- **App 内动态代理**：`core/network/NetworkProxy.kt` 定义 `NetworkProxyConfig`、`NetworkProxyRules`、`DynamicProxySelector`。`AppContainer` 的共享 `OkHttpClient`（GitHubClient、GitHubAuthClient、AiClient、Coil OkHttp fetcher 共用）配置 `.proxySelector(DynamicProxySelector { networkProxyConfig })`；启用且配置合法时返回 `Proxy(HTTP, InetSocketAddress.createUnresolved(host, port))`，否则委托创建时捕获的系统默认 `ProxySelector`（无系统代理时 `NO_PROXY`）。`AppContainer` 启动时在 IO 协程中持续观察设置并更新 volatile 配置，保存后无需重建客户端。代理只支持 host/port、无认证；不修改系统代理，不用于 ML Kit 模型下载。主机校验拒绝协议前缀/路径/空白/用户信息等，端口必须 1–65535；不预做 DNS 解析。
- 应用只声明 `INTERNET`；`usesCleartextTraffic=false`；未引入 WebView；HTTP 客户端由 AppContainer 统一配置 User-Agent 与超时。

## 7. 隐私与安全配置

- `android:allowBackup="false"`、`fullBackupContent="false"`、`dataExtractionRules` 中 cloud-backup 与 device-transfer 全部域排除；无导出 Activity（只有 launcher）；`data_extraction_rules.xml` 与 backup 规则不包含任何数据库/偏好。
- 日志仅用于启动初始化失败的类名，不打印 token/Key/README/Prompt/响应正文。
- 所有外部链接受 https/白名单限制；AI 输出与 README 仅作为文本渲染；无动态代码执行、无隐式写操作。
- README 图片走 jsDelivr 第三方 CDN（`cdn.jsdelivr.net`）；请求只带 User-Agent 与图片 URL，不携带 GitHub Token、AI Key 或本地数据。
- AI 累计用量以 `ai_total_tokens`、`ai_total_cost_micros`、`ai_cost_reported` 保存在本机 DataStore，仅在真实非缓存 AI 调用成功且服务商返回了 `usage` 时累加；只保存数字，不保存 Prompt/响应/Key，不随日志输出；清除个人数据时与设置一起复位。
- Debug 日志：`AppSettings.debugLoggingEnabled`（DataStore key `debug_logging_enabled`，默认关闭）只在 debug 构建的“我的 → 偏好设置”显示。应用根观察设置后调用 `DebugLog.setEnabled`（`BuildConfig.DEBUG` 为 false 时永远关闭），并向 `DebugLog` 注入 `Log.d("GitNoteDebug", …)`；`DebugLog.event` 同时通过 `SharedFlow` 触发系统 Toast。AI 速览缓存检查/生成失败、分块翻译失败/空输出会发出带 `AppError.debugSummary()` 的事件（HTTP 状态、校验/触发器原因、错误 cause 等）；翻译成功/缓存命中只写 Logcat。日志与 Toast 在输出前会脱敏 `Bearer`/`api_key` 等凭证片段；不记录 Prompt、README 原文或 Key。
- 本地翻译：README 文本在设备上交给 Google ML Kit 处理，不上传 App 后端；仅语言包下载/模型管理会与 Google Play 服务/Google 模型分发服务通信。语言包与本地缓存保存在应用私有存储；清除个人数据会清 AI 缓存（含本地块缓存）与设置，但 ML Kit 已下载模型由系统和 Google 服务管理，应用不负责删除；卸载应用会移除。
- 网络代理：`network_proxy_*` 只保存用户填写的代理主机/端口与开关，属于普通 DataStore 设置；当前不保存代理用户名/密码，也不修改系统代理；代理设置变化仅影响本 App 的 OkHttp 请求。ML Kit 语言包下载由系统 DownloadManager 处理，不走此代理。
- 作者头像/封面预取请求只带 User-Agent，URL 为 `github.com/{login}.png` 或图片地址，不携带 Token/Key；头像会重定向到 `avatars.githubusercontent.com`。

## 8. 演示数据（仅 debug）

- `app/src/debug/assets/demo_catalog.json` 来自 V2 原型（8 位作者、14 个项目、README 片段、标签、Star 数）；对应插画资源 `app/src/debug/res/drawable-nodpi/demo_art_*.png` 仅在 debug 打包。
- `DebugDemoDataActions` 用固定 ID 区间 `9_000_000_001..9_000_000_099` 写入：仓库、README、发现 7 分类页、热门 4 时间榜页、本地收藏（V2 初始顺序）、最近看过（V2 初始计数/时间）、更新追踪（构造 4 个“有更新”）。README 的 `content_sha` 用 SHA-256 前 40 位；封面 URL 为 `https://demo.gitnote.invalid/demo_art_*.png`，仅 debug 的 `DemoArtInterceptor` 从本地 drawable 返回，不发真实网络。
- 不写入账号/Star，不写最近搜索；演示仓库在“我的”中可一键清除。清除只删除演示 ID 区间及引用它们的搜索页缓存、README/AI 缓存、历史、更新与本地状态，不触碰用户真实数据；`clearDemoData()` 幂等。
- Release 源集提供 `DemoDataProvider=null` 与空 `DemoArtSupport`；release 构建无演示入口、无演示素材、无拦截器。

## 9. 验证记录

> 以下为本次 0.6 交付时的实际执行结果；真实 OAuth、真实 AI 成功路径与真实 ML Kit 模型下载需要外部凭据/网络，未在本次环境中全部实机验证（见第 10 节）。0.6 移除了设置中的 README/图片预加载入口与仓库层实现；热门页的 Trending 网页抓取、时间筛选、Trending/搜索热榜切换、Trending 的“总共”说明与搜索热榜“总共”兼容在模拟器实测；触底分页回跳由 JVM 回归测试覆盖，搜索热榜今日榜在模拟器连续翻到第 3 页且停留在原位置。仓库描述预翻译仍由 ViewModel/JVM/设备测试覆盖，模拟器因无 AI Key 且中文语言包下载失败仍未看到真实 AI/本地译文。

| 验证项 | 命令/方式 | 结果 |
| --- | --- | --- |
| 主源码编译 | `./gradlew :app:compileDebugKotlin` | 通过 |
| Debug 构建 | `./gradlew :app:assembleDebug` | 通过（生成 `app/build/outputs/apk/debug/app-debug.apk`，91,432,275 字节；引入 ML Kit 后含 4 个 ABI 的 `libtranslate_jni.so`，体积显著增加，见第 10 节） |
| JVM 单元测试 | `./gradlew :app:testDebugUnitTest` | 通过：588 tests / 0 failures / 0 errors / 0 skipped。相对 0.5 的 576 项：新增 15 项（`GitHubTrendingParserTest` 4、`GitHubClientTrendingTest` 4、`HotViewModelTest` +5、`DiscoverViewModelTest` +1、`SearchViewModelTest` +1），移除 3 项（Profile 预加载 2、README core 限流诊断 1），净增 12 项。`HotViewModelTest` 现为 16 项，覆盖 Trending 默认/周期/ALL/来源切换/刷新失败/回跳回归；保留描述预翻译、本地混合语言与其余 0.4/0.5 测试 |
| Lint | `./gradlew :app:lintDebug` | 通过：0 error / 71 warning（以未使用资源、依赖有更新版本提示等为主；未新增 warning） |
| Release 构建 | `./gradlew :app:assembleRelease` | 通过（生成 `app/build/outputs/apk/release/app-release-unsigned.apk`，76,045,485 字节，未签名；release 无演示数据入口；`versionName 0.6.0` / `versionCode 6`） |
| 设备测试 | `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` | 通过：84 tests / 0 failures / 0 errors / 0 skipped（0.6 移除 `ReadmePreloadRepositoryTest` 4 项；新增 `TrendingRepositoryTest` 3 项：Trending 落库与已有/新仓库元数据策略、TTL 缓存与过期重取、ALL 校验与解析失败保留旧缓存；其余保留 0.5 的描述翻译、设置持久化、约束/DB/缓存/更新等测试） |
| 覆盖升级触发器修复（设备测试 + 模拟器演练） | `DatabaseConstraintTest.aiResultCache_upgradeFromOldTriggerDefinition_startsAcceptingBlockTask`；模拟器将现有数据库的 `trg_ai_result_cache_insert/update` 改成旧定义（不含 `readme_translation_block`）后启动 0.3.0 | 通过：仪器测试先写入旧触发器并确认块任务被拒绝，调用 `DatabaseConstraints.install()` 后同一 INSERT 成功；模拟器启动前两个触发器均 `has_block=False`，启动 0.3.0 后均为 `has_block=True`，证明覆盖安装会重建约束规则。 |
| 收藏页刷新 UI / 顶部提示（自动化 + 模拟器） | `LibraryViewModelTest` 新增 2 项；演示数据下手动刷新 | 通过：JVM 验证手动刷新只统计当前来源有更新数（SAVED 2 个，不混入 Star 的 1 个），产生 `UpdatesAvailable(2)`，`onNoticeShown()` 清空；进入页面的自动检查不弹。模拟器手动刷新时截图仅右上角出现旋转进度（`32-library-refreshing-top-only.png`），中间无第二个加载标志。**匿名 GitHub core=0 导致 `refreshUpdates` 失败，未实机看到顶部成功提示 Snackbar**；其状态与文案逻辑由单测覆盖。 |
| Debug 日志开关（模拟器实测） | “我的 → 偏好设置”开启“调试日志”；演示数据 `Daylight` 切入“译文”（无 AI Key） | 通过：debug 下显示开关并持久化（偏好文件 `debug_logging_enabled=true`）；开启时出现“调试日志：已开启…”Toast，Logcat 记录 `D GitNoteDebug: W/调试日志…`；翻译失败时同时出现“翻译失败：块 5993827c：尚未配置 AI Key（NoAiKey）”Toast 和 `W/翻译失败` 日志。Release 由 `BuildConfig.DEBUG` 隐藏入口并强制关闭日志，未实机安装未签名 release；路径由代码条件保证。 |
| README HTML 渲染与封面（模拟器实测） | 搜索 `awesome` 打开 `sindresorhus/awesome` 详情 | 通过：原生 HTML（`<div align="center">`、`<picture>`、`<h2>`、`<sub>`/`<sup>`、`<br>`、`<hr>`、`<p>`、`<b>`、`<a>`、`<img>`）渲染为标题/粗体/链接/图片，无原始标签、无仅含反斜杠的行；相对图片 `media/logo.svg` 与赞助商 logo 经 jsDelivr 加载成功；封面轮播 `1/3` 显示 README 首图，搜索卡片 `awesome` 也显示该 logo；没有 README 图片的 `awesomeWM` 仍为渐变 + 首字母兜底。 |
| AI 获取模型（模拟器实测） | AI 设置：无 Key 点击 / OpenRouter `/models` / 点选回填 | 通过：无 Key 点击提示“请先填写 API Key”且不发请求；`https://openrouter.ai/api/v1` + 占位 Key 成功获取并展示 496 个中的前 300 个模型；点选 `tencent/hy4.1-flash` 后模型字段自动回填、列表收起；`api.deepseek.com` / `api.openai.com/v1` 在本环境请求超时或失败，界面显示“网络不可用，请检查网络连接后重试。”（环境网络问题，未保存任何 Key）。 |
| 收藏更新角标（模拟器实测） | 载入演示数据 → 进入收藏 → 打开一条有更新的项目再返回 | 通过：底部角标显示“3 项有更新”，与收藏列表“有更新 3”一致；打开 `Daylight` 详情返回后底部变为“2 项有更新”、列表变为“有更新 2”，该行红点消失。收藏与 Star 并集计数、已读 -1、新更新 +1 由 `UpdateStateTest.libraryBadge_countsUpdatedSavedAndStarredReposOnce_andTracksSeenAndNewUpdates` 覆盖。 |
| README 中文优先与按需加载（仪器测试） | `ReadmeLocalizedFetchTest`（MockWebServer + 内存 Room，4 项） | 通过：① 直接调用 `refreshReadme` 时先请求根目录 contents 再请求 `README.zh-CN.md`（共 2 次请求），`readme_path=README.zh-CN.md`、正文为中文、封面更新为 `https://cdn.jsdelivr.net/gh/octocat/hello-world@main/images/cover.png`；② `findCachedAi(README_SUMMARY)` 在无 README 时先补拉（根目录 contents → 中文文件）并写入 README，随后同一仓库的预置缓存命中且不再请求 GitHub；③ 根目录 `[]` 与 `/readme` 均 404 时返回 `Validation(README_MISSING)` 而不是 Timeout/“尚未加载”；④ `generateAi` 在 Key 校验后先补拉，无 README 时直接返回 `README_MISSING`，不进入缓存/AI 请求。JVM `ReadmePreferenceTest` 9 项与 `GitHubClientRepoTest` 覆盖命名优先级、回退与错误不吞。 |
| 分块懒翻译（自动化） | `MarkdownTranslationSectionsTest` / `CacheKeysTest` / `DetailViewModelTest` / `DatabaseConstraintTest` | 通过：分块器 22 项覆盖 ATX/HTML 标题、0–3 空格与 4 空格缩进、围栏/HTML 注释/details 内不切分、超长章节在空行切分且可还原、表格/紧邻列表/长代码块不被拆、`translatable`、内容 hash 与 CRLF 稳定；块缓存键规范串及维度敏感性；详情页场景覆盖切译文不自动请求、可见触发一次、重复可见/来回切换不重复、缓存不提示、AI 非缓存成功设置 Toast 通知并 dismiss 保留译文、本地 `billable=false` 不弹用量、失败仅显式重试、空输出为错误、README 换版/删除清空状态与取消在途；数据库触发器允许块任务并拒绝非法 `readme_sha`/`source_sha`/输出长度。 |
| 网络设置（JVM + 设备 + 模拟器） | `NetworkProxyTest` / `NetworkSettingsViewModelTest` / `SettingsAndSecretsTest`；模拟器“我的 → 网络设置”保存 `192.168.72.1:7890` | 通过：规则覆盖合法/非法主机与端口、IPv6、IPv4/域名、禁用/启用动态切换与系统回退；ViewModel 覆盖回填写入、必填校验、主机裁剪、端口仅数字/最多 5 位、关闭时直接保存、仓库失败回显；DataStore 覆盖 `network_proxy_enabled/host/port` 写入与跨实例持久化。模拟器保存后顶部提示“代理设置已保存，后续网络请求会使用 192.168.72.1:7890”，偏好文件可见三个 key，返回“我的”入口显示“HTTP 代理 192.168.72.1:7890”。**未用外部抓包验证实际请求出口**；动态 `ProxySelector` 单元测试覆盖选路逻辑。 |
| 翻译设置 / 本地翻译（JVM + 设备 + 模拟器） | `LocalMarkdownTranslatorTest` / `TranslationSettingsViewModelTest` / `LocalTranslationRepositoryTest` / `DetailViewModelTest`；模拟器“我的 → 翻译设置” | 通过：本地解析器 11 项覆盖代码围栏/缩进代码/HTML 注释/HTML 标签、行内代码/图片/链接 URL/表格/标题闭合 #/列表/任务列表、纯目标语言跳过、混合段落只翻译英文（目标中文）或纯中文（目标英文）、日文假名/韩文/俄文保留、长文本分批（≤1500）、后端失败/空输出；ViewModel 13 项覆盖加载、切换引擎/目标语言、描述开关成功/失败、拒绝不支持语言、下载/删除、失败恢复、内置英文拒绝、忙时互斥、状态读取失败；设备仓库 7 项覆盖无 AI Key 本地翻译、缓存命中不重复调用后端、本地 `billable=false` 且不记 AI 用量、纯中文无需语言包、缺失 pack 明确报错、zh→en 同样要求中文包、切回 AI 仍要求 Key、语言包状态/下载/删除及内置英文拒绝、描述翻译仅处理 description 并缓存/缺包报错、Feed 观察自动生成卡片译文。模拟器：切换“本地翻译”并写入偏好（`translation_engine=local`）、切换默认语言 English 并写入 `ai_target_language=en`、中文包显示未下载/English 显示“内置，无需下载”；`Daylight` 切“译文”时显示“本段翻译失败 / 本地语言包未下载，请先在‘翻译设置’中下载简体中文语言包”，不再出现 `NoAiKey`。**真实 ML Kit 模型下载/本地译文未成功**：模拟器点击下载后系统 DownloadManager 反复 `HTTP_DATA_ERROR: connection closed`，ML Kit 内部偏好一直停在 `downloading_model_id_...:en_zh`，无模型落盘；120 秒超时分支未等到最终返回。Release 包不依赖本地模型资源，模型由 Google 服务动态下载。 |
| 0.5 描述预翻译 / 本地混合语言（自动化，保留回归） | `TranslationSettingsViewModelTest` 描述开关、`LocalMarkdownTranslatorTest` 混合语言、`LocalTranslationRepositoryTest` 描述翻译/自动附加、`SettingsAndSecretsTest` | 通过：描述开关反馈/回滚/持久化；AI 与本地描述翻译只处理 `description`、缓存命中不重复调用、本地 `billable=false` 不计用量、缺中文包明确报错、Feed 观察自动附加译文；本地混合语言只翻译目标脚本片段。0.6 移除了 0.5 的 README/图片预加载功能与其测试。 |
| 0.6 热门双模式 / Trending 抓取 / 分页回跳修复（自动化 + 模拟器） | `GitHubTrendingParserTest` 4 项、`GitHubClientTrendingTest` 4 项、`HotViewModelTest` 16 项、`TrendingRepositoryTest` 3 项、Discover/Search 各 1 项回跳回归；模拟器热门页与“我的” | 通过：解析真实页面结构（含 SVG 计数、HTML 实体、无 ID/畸形条目跳过）；网页请求带 HTML Accept/User-Agent、不带 API 版本头/Authorization/token；ALL 不发请求；失败保留旧缓存。设备验证已有仓库保留默认分支/封面/ETag/fetchedAt，新仓库 `fetchedAt=0` 并在打开详情时补拉 REST；TTL 内不重复请求、过期后重取；解析失败不清榜。JVM 验证页签/筛选切换、周期请求、ALL 说明态、来源切换与分页不再出现瞬间空列表。模拟器：“热门→今天”加载真实 Trending（`43-hot-trending-today.png`），筛选菜单四项（`45-hot-period-filter-menu.png`），七天/三十天切换成功，“热门→总共”显示说明与切换按钮（`46-trending-all-explanation.png`），搜索热榜总共/今天使用旧查询，今日榜连续加载到第 3 页且保持在底部位置（`44-hot-loadmore-keeps-position.png`），“我的”页不再有“内容预加载”入口。 |
| 全面屏返回手势（模拟器实测） | 手势导航模式下在详情页从左缘按下、拖动并保持后松手（`input motionevent`） | 通过：按住拖动期间仍停留在详情页（未提前返回），松手后返回上一页；合并 Manifest 为 `enableOnBackInvokedCallback="false"`。小米真机未直接测试，建议用户复测。 |
| AI 用量与费用（自动化） | `AiClientTest` / `AiStateReducerTest` / `AiQuickViewModelTest` / `DetailViewModelTest` / `AiUsageFormatTest` / `SettingsAndSecretsTest` | 通过：解析 `usage.cost`（负数/非有限值忽略）；AI 速览真实生成（非缓存）设置 `usageNotice`、缓存/失败/取消不设置、dismiss 清空且保留结果；懒翻译仅非缓存成功设置通知，README 变化不残留旧通知；`recordAiUsage` 累加 Token 与微美元费用并区分“未返回费用”与“费用为 0”；格式化千分位与 USD。UI 已改为 `AiUsageToastEffect` 调系统 Toast（`LENGTH_SHORT` 自动消失、展示后立即清空通知、无确认按钮）。**未用真实有效 Key 做 Toast 视觉验收**（环境无可用 Key），且未加 Compose UI 仪器测试；详见第 10 节。 |
| 模拟器人工验收 | `gitnote_api37`（Pixel 4a，API 37，KVM） | 全程点检通过；截图见 `artifacts/screenshots/`；范围见下 |
| 真实 GitHub 公开读取（模拟器） | 匿名访问 | 发现 7 分类、热门 4 榜、搜索 `kotlin`（仓库/作者模式）均返回真实 GitHub 数据并渲染；随后共享出口 IP 的匿名 core API 配额用尽（core 0/60、search 仍正常），作者资料/作者仓库请求按设计降级：保留已有缓存并显示失败/过期提示，未崩溃 |

模拟器验收覆盖：首次欢迎页 → 游客进入发现（演示数据 7 分类/真实 feed）→ 热门页与排名（0.6 起为 Trending/搜索热榜双来源，见下方 0.6）→ 搜索（最近搜索/作者模式/分页、真实 `awesome` 搜索及 README 封面）→ 详情（真实 `sindresorhus/awesome` README HTML 渲染与图片、封面轮播、作者头像、收藏、隐藏、AI 抽屉/未配置 Key 提示）→ 演示数据 `Daylight` 的 README 懒翻译：切入“译文”后只显示逐块提示与原文，首屏分块触发后显示“本段翻译失败 / 尚未配置 AI Key / 重试本段”，继续滚动才出现后续分块的状态与失败提示，未整篇加载 → 本地收藏排序筛选、手动刷新只保留右上角进度（`32-library-refreshing-top-only.png`）→ GitHub Star 游客 CTA → 最近看过 → 我的（统计、AI 累计用量分区、debug 调试日志开关及开启/失败 Toast+Logcat、设置、演示数据、清理缓存/个人数据确认、GitHub 授权未配置 Client ID 提示、AI 设置表单与获取模型）→ 作者主页（排序/筛选）→ 0.3.0 覆盖升级演练：旧触发器启动后重建为允许 `readme_translation_block` → 0.4.0：网络设置保存代理并回显到“我的”（`33-network-settings.png`、`34-network-proxy-saved.png`）→ 翻译设置展示引擎/全局语言/语言包（`35-translation-settings.png`），切换本地翻译与英文目标并持久化（`36-translation-local-selected.png`、`37-translation-english-selected.png`）→ 演示数据 `Daylight` 在本地引擎下显示语言包缺失错误（`38-local-pack-missing-error.png`）→ 0.5.0：进入翻译设置打开“预翻译仓库描述”，出现“仓库描述预翻译已开启”反馈（`42-translate-repo-descriptions-toggle.png`），DataStore 写入 `translate_repo_descriptions=true`，关闭后写回 `false`。→ 0.6.0：热门页默认“热门 → 今天”加载真实 GitHub Trending 仓库与总 Star（`43-hot-trending-today.png`）；点击筛选按钮展开今天/七天/三十天/总共（`45-hot-period-filter-menu.png`），七天与三十天切换后榜单变化；“热门 → 总共”显示 GitHub Trending 无该榜的说明和切换按钮（`46-trending-all-explanation.png`），点击后切到搜索热榜并加载旧的 `stars:>1000` 查询；“搜索热榜 → 今天”连续触底加载到第 3 页，屏幕停留在此前位置并显示第 42 名之后的卡片（`44-hot-loadmore-keeps-position.png`）；“我的”页滚动检查确认“内容预加载”分区与按钮已消失。自动化覆盖以列出的测试为准；未加入 Compose UI 仪器测试，界面观感、TalkBack 与键盘行为只做了模拟器人工抽查。**0.4 验收时匿名 GitHub core 配额曾为 0；0.5/0.6 验收时仍无有效 AI Key 且中文语言包下载失败，因此未在模拟器看到真实 AI/本地译文、真实用量 Toast 与顶部“发现更新”Snackbar 成功路径**，相关逻辑由 MockWebServer 设备测试与 ViewModel 单测覆盖；调试失败 Toast 已实测。截图见 `artifacts/screenshots/`（`20-awesome-detail-top.png`、`21-awesome-readme-html.png`、`22-search-cover-from-readme.png`、`23-ai-models-list.png`、`24-ai-model-selected.png`、`25-ai-models-need-key.png`、`26-library-update-badge-3.png`、`27-library-update-badge-2.png`、`28-profile-ai-usage.png`、`29-lazy-translation-no-key.png`、`30-debug-log-toggle.png`、`31-debug-translation-error-toast.png`、`32-library-refreshing-top-only.png`、`33-network-settings.png`、`34-network-proxy-saved.png`、`35-translation-settings.png`、`36-translation-local-selected.png`、`37-translation-english-selected.png`、`38-local-pack-missing-error.png`、`42-translate-repo-descriptions-toggle.png`、`43-hot-trending-today.png`、`44-hot-loadmore-keeps-position.png`、`45-hot-period-filter-menu.png`、`46-trending-all-explanation.png`）。

## 10. 已知限制与未验证项

1. **真实 OAuth 未实机验证**：默认构建的 `GITHUB_CLIENT_ID` 为空，未配置真实 OAuth App Client ID；Device Flow 的 HTTP 交互与状态机由 MockWebServer/JVM 测试覆盖，模拟器验证了“未配置”提示路径。配置方法见 README；真实授权/Star 写入需要用户提供自己的 Client ID 后再验证。
2. **真实 AI 生成未实机验证**：没有可用的第三方 API Key；AiClient 的对话、usage/cost 与模型列表以 MockWebServer 测试覆盖协议、错误映射、脱敏与取消；UI 覆盖缓存/未配置/生成/取消/失败路径，演示数据不含 AI 缓存。真实模型输出质量、延迟与真实费用账单未验收。模型列表成功路径已用 OpenRouter 公开 `/models` 端点（占位 Key 可返回 200）在模拟器实测获取 300 项并点选回填；DeepSeek/OpenAI 的 `/models` 在本环境网络请求失败，未验证其真实响应。
3. **真实 GitHub 公开读取的覆盖范围**：模拟器已实际成功加载发现/搜索（Search API）结果、GitHub Trending 热榜与搜索热榜结果，并成功打开真实仓库 `sindresorhus/awesome` 的详情与 README（HTML 渲染、相对图片、封面加载均通过）。验收期间共享出口 IP 的匿名 core API（60 次/小时）配额曾被其他使用者耗尽，导致作者资料 `GET /users/{login}` 与按 id 取仓库等请求返回 403；应用按设计显示“作者资料获取失败，仍显示已缓存仓库 / 内容可能不是最新”并保留缓存，没有崩溃。配置个人 GitHub Token 可提高配额。
4. **“全部”作者排序**：`AUTHOR_REPOS_QUERY` 在非 updated 排序固定按 Star 降序，因此“全部”与“最热”在已加载集合上可能一致；这是数据层查询语义，未改 schema。
5. **搜索/作者缓存复用同一张表**：作者页数据以 `author:{login}` 作为 query_text 存于 `search_page_cache`；作者页排序在本地对已加载仓库完成，不承诺对 GitHub 全量结果排序（UI 有覆盖提示）。
6. **无 Compose UI 仪器测试**：功能正确性由 JVM 单测（ViewModel/状态/纯函数，含 FakeGitNoteRepository）与数据库仪器测试（约束、触发器、DAO 状态机、清理边界）分层覆盖；UI 交互只在模拟器人工抽查。旋转/配置变更时 GitHub 轮询会按设计取消并回到待连接状态；AI 生成中旋转也会取消（需要重新点击生成）。
7. **API 兼容取舍**：Navigation 2.9.8 / Coil 3.4.0 / OkHttp 4.12.0 是为 compileSdk 36 + AGP 9.0.1 选择的稳定组合；更高版本要求 compileSdk 37/AGP 9.1+，未采用。
8. **演示数据是虚构的**：仅 debug 可选，不代表真实 GitHub 数据；其“有更新”等状态为展示用构造值；演示 GitHub 链接的仓库并不存在。
9. **无跨设备同步/自建后端/Git 操作/Issue/PR/Follow/多账号/WorkManager 后台轮询**：与当前版本的非目标一致。
10. **未做 R8 混淆**：release 构建 `isMinifyEnabled=false`（与当前基线一致）；如需发布商店版本应再启用并验证。
11. **README 本地化与按需加载的取舍**：仅自动识别仓库根目录的中文 README（`README.zh-CN.md`/`README_CN.md`/`README_zh.md` 等）；`docs/zh-CN/README.md`、`.github/README.zh-CN.md` 等子目录位置不识别，会回退默认 `/readme`。每次获取会额外请求一次根目录 contents（有中文时再请求文件）。列表刷新不自动抓取 README，设置中也没有手动预加载入口；封面只在打开详情或 AI 补拉并加载 README 后出现。进入详情或打开 AI 速览且 README 缺失时才按需请求，避免首屏消耗匿名 GitHub core 配额（60 次/小时）。磁盘没有 README 的负缓存，无 README 的仓库在下次详情/AI 入口仍会重试。
12. **费用只展示服务商返回值**：仅当响应 `usage.cost` 存在时在 Toast 显示费用并累计（OpenRouter 等），单位 USD；DeepSeek 等不返回该字段的服务商只显示 Token，不使用本地价格表，也不做汇率换算。缓存命中、失败、取消不显示用量 Toast、不计入累计；若服务商完全不返回 `usage`，Toast 说明“服务商未返回用量信息”，累计 Token 也不会增加。“我的”页在从未收到费用时显示“服务商未返回费用信息”。
13. **全面屏返回采用“松手后返回”而非预测性预览**：为避免小米等系统上拖动过程中提前切页，Manifest 显式设置 `android:enableOnBackInvokedCallback="false"`，会同时关闭 Android 15+ 的预测性返回（实时预览）动画；返回键/手势在松手时提交。已在 API 37 手势导航模拟器中按住拖动再松手验证，小米真机仍需复测。
14. **作者头像与图片预取**：头像地址 `https://github.com/{login}.png?size=200` 依赖 GitHub 重定向到 `avatars.githubusercontent.com`；若网络阻断则回退渐变+首字母。`PrefetchImagesEffect` 只预取已加载列表的图片，离开页面后未入队的请求不再执行；Coil 预取未指定统一尺寸，内存缓存命中可能受展示尺寸影响。
15. **版本**：`versionName` 升至 `0.6.0`、`versionCode` 升至 `6`；未改动数据库 schema（仍为 version 1）。此前 0.3.0 已修复覆盖安装后旧 `ai_result_cache` 触发器拒绝块翻译缓存的问题（安装时先删后建）；0.4.0 新增 ML Kit 依赖、网络代理设置与翻译设置；0.5.0 新增描述预翻译与本地混合语言修复，并曾加入 README/图片预加载；0.6.0 移除了设置中的预加载入口、仓库层实现、候选查询、图片预取注入和 DataStore 开关以外的相关死代码，新增 GitHub Trending 网页抓取与热门页双来源（不新增表结构/设置）。
16. **按章节懒翻译的取舍**：分块是启发式（不识别 Setext 标题、跨行 HTML 标题只按行首、超长列表/表格可能被空行切开、单个不可拆块可超过 6000 字）；分块翻译缺少整篇上下文，术语可能不统一；每个分块成功都可能触发一条自动消失的 Toast，多个块几乎同时完成时提示可能快速连续出现或互相覆盖；分块请求会重复 system prompt，完整滑完可能比整篇翻译消耗更多 token。块缓存按内容 hash 复用，README 小改时只需重译变化块。未用真实 Key 验证译文质量、实际费用与 Toast 视觉。
17. **README HTML 仅做语义降级**：`align`/`center` 不居中，`width`/`height`/`style`/`class` 忽略；`sub`/`sup`/`u`/`mark` 仅保留纯文本；`details` 始终展开；不渲染 `input` 复选框；`<picture>` 只用 `<img>`、不按暗色模式选 `<source>`；表格忽略 `colspan`/`rowspan`，无 `<th>` 时首行提升为表头，内嵌围栏代码块会退化；复杂错位标签按栈就近回退，不等同于 HTML5 解析器。命名实体表为常用子集（约 175 个），未知实体原样保留。
18. **图片 CDN 与性能取舍**：README 图片与封面走第三方 jsDelivr CDN，受其可用性/限流影响；>20 MB 的单文件或特殊仓库可能无法由 jsDelivr 提供，此时图片回退 alt 或渐变，不影响正文。463 KB 的 README 预处理在 JVM 约 0.4 s，低端真机可能有一次性可感知耗时（结果按 markdown 文本 remember）。
19. **获取模型的限制**：仅支持 OpenAI 兼容的 `GET /models`，需要服务商实现该端点；返回项需为字符串 id/name，非标准形状会被忽略；最多展示 300 个模型；获取列表会使用占位/无效 Key 时由服务端决定是否 401；点选模型只回填表单，仍需点“保存配置”。

20. **本地翻译（ML Kit）范围与验收限制**：当前本地翻译只支持英文与简体中文互译，质量低于 AI，适合快速浏览；不含整篇上下文，术语可能不统一；Markdown 结构由启发式解析器保护（围栏/HTML 注释/常见行内结构有测试，但复杂 HTML、缩进代码与嵌套列表仍可能误判）。混合段落现在只翻译目标源语言片段，但纯汉字、无假名的日文词仍会被视为中文；其他文字中的英文片段可以翻译，其他文字本身保留。语言包动态下载依赖 Google Play 服务/模型分发服务与设备网络；本环境模拟器点击下载中文包后，系统 DownloadManager 多次返回 `HTTP_DATA_ERROR: connection closed`（`DownloadManager` 日志），模型未落盘，**真实语言包下载成功、真实 ML Kit 译文与离线翻译未实机验证**。已验证：JVM 的 `LocalMarkdownTranslatorTest`（结构保护、方向、分批、错误）、`NetworkSettingsViewModelTest`、`TranslationSettingsViewModelTest`；设备测试 `LocalTranslationRepositoryTest`（无 Key 本地翻译、缓存/用量隔离、语言包按需检查与 zh→en 方向）和扩展后的 `SettingsAndSecretsTest`；模拟器上“本地翻译”分流会显示“本地语言包未下载…”而不是 `NoAiKey`。下载任务已加 120 秒超时并复查落盘；超时后返回 `AppError.Timeout`，但本环境未等待完整 120 秒做超时实机验收。
21. **App 内代理的验证边界**：已通过 `NetworkProxyTest`（校验规则、启用/关闭/回退、动态读取）、`NetworkSettingsViewModelTest`、`SettingsAndSecretsTest` 持久化与模拟器保存/回显验证；未对外部抓包逐项确认 GitHub/AI/图片三类请求在真实代理下的出口，也不支持需要认证的代理（407）。关闭时依赖系统默认 `ProxySelector`（与改造前行为一致），若设备/网络设置了系统代理则可能跟随；本地语言包下载不经过该代理。
22. **APK 体积**：引入 ML Kit 后 debug APK 从约 26.7 MB 增至约 91.4 MB（0.6.0 为 91,432,275 字节；release 未签名 76,045,485 字节），主要来自 `libtranslate_jni.so` 的 4 个 ABI（解压约 62 MB，其中 x86_64 约 17.4 MB、x86 约 17.3 MB、arm64-v8a 约 16.4 MB、armeabi-v7a 约 11.6 MB）。本次未调整打包策略（未启用 ABI splits/App Bundle/abiFilters），以保持单一 APK 可同时在模拟器与真机安装验收；发布到应用商店时应考虑 App Bundle 或 ABI splits。
23. **GitHub Trending 网页解析的边界**：GitHub 没有官方 Trending API，当前通过解析 `https://github.com/trending?since=daily|weekly|monthly` 的 HTML 获取榜单。页面没有分页、条目数量不固定、粒度只有每日/每周/每月；解析器依赖 `article` 结构、h2 内的 `/owner/repo` 链接和内嵌的 `record_id`/`repository_id`，缺失仓库 ID 的条目会被跳过。页面改版导致解析不到仓库、HTTP 非 2xx 或网络错误时本次刷新失败并保留旧缓存，但不会自动监测或修复页面结构变化。Trending 只提供摘要：新仓库写入占位元数据（`fetchedAt=0`），打开详情时再请求 REST 补全；已有仓库只更新仓库摘要字段（名称、描述、语言、总 Star、Fork），保留封面、默认分支、ETag 等完整元数据。期间新增 Star 已解析进模型但当前卡片只展示总 Star；“总共”没有 Trending 榜单，由 UI 明确说明。Trending 网页请求不占 REST 的 search/core 配额，但打开仓库详情、使用搜索热榜和 Star/更新检查仍会消耗对应 GitHub API 配额。
24. **描述预翻译的边界**：默认关闭；只翻译 `repo.description`，不翻译仓库名、README、AI 速览或详情页其他内容。AI 模式会为每个新描述真实调用模型并可能产生费用；本地模式依赖中文语言包，且只支持英文↔简体中文片段。后台译文按描述内容 + 引擎/目标语言/模型/端点/Key 配置签名缓存于内存与 `ai_result_cache`（`meta_translation`），应用重启后首次观察列表会重新检查缓存；没有持久化失败任务，失败后冷却 2 分钟再重试（语言包下载/删除会清冷却）。卡片译文只显示在原描述下方，不写回 `repo_cache`。模拟器因无 AI Key 且中文语言包下载失败，未展示真实译文；仅验证开关、反馈与持久化，实际翻译/缓存/自动附加由 JVM 与设备测试覆盖。
## 11. 构建与测试

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug :app:assembleRelease
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
```

构建机需 JDK 17+（本次 JDK 21）、Android SDK platform 36 / build-tools；Gradle Wrapper 9.1.0。访问 Maven 需要网络或用户级 Gradle 代理配置（不要提交代理凭据到仓库）。未配置 `gitnote.githubClientId` 时应用会明确提示无法连接 GitHub。
