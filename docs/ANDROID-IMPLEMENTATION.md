# GitNote Android 0.3 实现说明

本文记录当前仓库中实际落盘的 Android 实现、关键决策、验证记录与已知限制。产品规则见 `design/docs/product-brief.md`，数据设计见 `design/docs/database/DESIGN.md`，V2 设计见 `design/v2/DESIGN.md`。

## 1. 范围与结构

单 Activity、单 `app` 模块，包名 `com.gitnote.app`，minSdk 26 / compileSdk 36 / targetSdk 36，Kotlin 2.3.20、Compose BOM 2026.03.01、AGP 9.0.1、Gradle Wrapper 9.1.0、JDK 17 目标。

```text
app/src/main/kotlin/com/gitnote/app/
├── GitNoteApplication.kt / MainActivity.kt   进程入口、Coil 单例、单 Activity
├── app/                                        AppContainer、GitNoteApp（根导航）、类型安全路由
├── core/common/                                AppResult/AppError、CacheKeys、TextUtils、FeedQueries、TimeProvider
├── core/model/                                 仓库/README/作者/账号/AI/设置等纯模型
├── core/designsystem/                          V2 主题令牌、39 个 ImageVector 图标、组件、CommonMark 渲染
├── domain/repository/GitNoteRepository.kt      仓库接口 + DemoDataActions
├── data/local/                                 Room 数据库、实体、12 个 DAO、触发器约束、查询常量
├── data/remote/github/                         GitHub REST / Device Flow / ETag 条件请求
├── data/remote/ai/                             OpenAI 兼容 Chat Completions 客户端
├── data/repository/                            DefaultGitNoteRepository、TranslationGuard
├── preferences/                                DataStoreSettingsStore
├── security/                                   AndroidKeystoreSecretStore（AES-256-GCM）
└── feature/                                    onboarding、discover、hot、search、author、detail、library、history、profile、hidden、githubauth、ai
app/src/debug/                                  仅 debug：演示目录/素材、演示数据动作、插画拦截器
app/src/release/                                仅 release：DemoDataProvider=null、无演示拦截器
app/src/sharedTest/                             测试用 FakeGitNoteRepository
```

依赖注入为手写 `AppContainer`（无 Hilt）。`GitNoteApplication.onCreate()` 创建容器并用 `SingletonImageLoader.setSafe` 安装 Coil `ImageLoader`（OkHttp 网络层）；首屏显示前不发起 GitHub/AI 网络请求，启动协程只执行 `ensureInitialized()`（读凭证是否存在、把中断的 Star 标为待重试）。

## 2. 启动与导航

- `GitNoteApp(container)` 观察 `observeSettings()`：`onboardingCompleted=false` 显示 `OnboardingScreen`；完成后进入主导航。`clearPersonalData()` 会清空 DataStore（含 onboarding 标记），因此清除个人数据后自动回到欢迎页。
- 欢迎页“以游客身份开始”只写入 onboarding 完成；“连接 GitHub”在写入后直接打开 `GitHubAuth`。
- Navigation Compose 类型安全路由（`@Serializable` 对象/数据类，见 `AppDestinations.kt`）：`Discover`、`Hot`、`Library`、`Profile` 四个主 tab；`Search(origin)`、`Author(login)`、`Detail(repoId)`、`History`、`HiddenRepos`、`AiSettings`、`GitHubAuth` 全屏子页。
- 根 `Scaffold` 用 `WindowInsets.systemBars` 处理状态栏和导航栏留白；`BottomNavBar` 只在这四个主目的地显示，并自带 `navigationBarsPadding()`。四个 tab 切换使用 `popUpTo(start){saveState=true} + launchSingleTop + restoreState` 保留各自返回栈与滚动状态。
- 全局 `AiQuickSheet` 由根状态 `aiRepoId` 控制，任何页面的 AI 回调都会打开同一个底部抽屉；打开 AI 设置时先关闭抽屉。
- 外部 GitHub 链接只在 `https://` 前缀下交给 `LocalUriHandler`，失败静默忽略；README 链接另经 `MarkdownUrlPolicy` 白名单。

## 3. 功能实现

| 页面 | 实现要点 |
| --- | --- |
| 欢迎页 | 保留基线版；游客/连接 GitHub 两个入口；安全区 + 可滚动。 |
| 发现 | 7 个分类（真实 GitHub 查询映射在 `FeedQueries`）；`observeFeed` 按页合成 + `refreshFeed` 写库驱动；双列 `LazyVerticalStaggeredGrid`；每页 24、最多 42 页；下拉 `force=true`；首屏骨架、空/错、离线/过期横幅；卡片可进详情/作者、切收藏、开 AI。列表只加载仓库元数据，不后台预取 README；Screen 用 `PrefetchImagesEffect` 预取封面与作者头像。 |
| 热门 | 4 个时间窗（今日/本周/本月/全部），按创建日期窗口 + 最低 Star 查询后按 Star 降序；双列行优先 + 01/02 排名徽标；**不显示虚假的“期间增长量”**。 |
| 搜索 | 自动聚焦并弹键盘；仓库/作者两种模式；输入 `@login` 提交时切作者并去掉 `@`；最近搜索（最多 10 条，读 `settings.recentSearches`）可逐条新增/清空；分页 24/页；返回回到原页面。 |
| 作者主页 | `fetchAuthor` 独立加载资料（失败不阻塞缓存列表）；`observeAuthorRepos` + `refreshAuthorRepos` 分页；已加载集合上本地排序（最热/最近更新/名称/全部，再点反向，稳定按名称）；语言筛选、作者内搜索、覆盖范围提示（`hasMore` 时提示仅覆盖已加载仓库）。 |
| 项目详情 | 先展示 Room 缓存，再 `refreshRepo`（ETag/304）与 `refreshReadme`；失败但有缓存保留页面并提示 stale；README 用 CommonMark + 纯 Kotlin HTML 预处理器在 Compose 中渲染（常见 HTML、相对图片解析、jsDelivr CDN），并优先加载根目录中文 README（见下）；封面轮播优先 README 第一张非徽章图片（Markdown/HTML、相对路径解析、raw 绝对地址改写 CDN），没有则退回 `coverUrl` 再退回渐变；作者头像使用 `githubAvatarUrl(owner)` 的真实 GitHub 头像（由列表预取）；收藏、隐藏（确认后返回）、Star（未登录跳授权；pending/failed 可重试或取消）、打开 GitHub、AI 速览（README 尚未加载时先自动补拉一次再查缓存/生成）。首次展示非空详情时只调用一次 `onDetailOpened`，登录时 `syncStarStatus`。 |
| 翻译 | 切到“译文”后按分块懒翻译：不整篇请求，滑入可见/预取范围的分块才调用 `translateReadmeBlock`；`blockTranslations` 以块内容 hash 索引，未译/加载/失败继续显示原文，失败块仅点击“重试本段”才重试；成功译文不覆盖原文文件，失败/空输出不缓存；README 换版清空页面状态并取消在途请求（磁盘块缓存按内容 hash 复用）。真实生成（非缓存）成功用小提示展示合计 Token + 服务商返回的 USD 费用，缓存/失败不提示；每个成功分块可各有一条 Toast。 |
| 本地收藏 / GitHub Star | 两个来源独立搜索、排序（本地：收藏时间/更新时间/Star/名称；Star：更新时间/Star/名称，均可反向）与“有更新”筛选；本地收藏无需登录；游客 Star 页显示登录 CTA；进入自动 `refreshUpdates(false)`，Star 登录后 `refreshStarredRepos(false)`，下拉/按钮 `force=true`；失败保留旧数据并提示。刷新时 `PullToRefreshBox` 的默认上中指示器被清空（`indicator = {}`），只在顶栏右上角显示刷新/旋转状态。手动刷新成功且当前来源有更新项目时，重新读取当前来源列表并显示顶部 Snackbar“发现 N 个有更新的项目”；进入页面的自动检查不弹。底部导航“收藏”角标显示收藏 ∪ Star 中有更新的仓库数（同一仓库只计一次），由 `observeLibraryUpdateCount()` 实时派生：打开详情 `markSeen` 后减 1，后续检查到新 commit/README 后加 1；无更新时不显示。 |
| 最近看过 | 时间/查看次数、单条删除、清空确认；`recordHistory=false` 时提示暂停记录；按仓库去重（数据层保证）。 |
| 我的 | 账号头部（游客/已登录）、统计（本地收藏、最近看过、AI 缓存）、AI 累计用量（累计 Token；服务商至少返回过一次费用时显示 USD 累计费用，否则提示未返回）、浏览分组（最近看过/已隐藏/GitHub Star）、AI 服务入口、记录历史开关、debug 构建的调试日志开关（开启后 AI/翻译失败弹 Toast 并写 Logcat；release 不显示）、清理缓存（显示占用统计 + 确认 + 结果）、清除个人数据（二次确认，同时清零 AI 累计用量）、debug 下演示数据载入/清除。 |
| 已隐藏项目 | 观察隐藏列表，逐项“恢复显示”，失败保留并提示可重试；空态/错误态。 |
| GitHub 授权 | Device Flow：说明只申请 `public_repo`；`startDeviceFlow` 后显示 user code（可复制）、倒计时、按服务端间隔轮询；Pending/SlowDown/Success/Denied/Expired/Failure 全覆盖；只打开 https 验证地址（优先 `verificationUriComplete`）；离开页面/`onCleared` 取消轮询；未配置 Client ID 明确提示；已登录显示账号/scopes 并可确认退出。 |
| AI 速览 | 打开时若 README 缺失先自动补拉一次，再查本地缓存，绝不自动生成；显式点“生成速览”才调用；生成中可取消（离开/关闭也取消），取消或失败不写缓存；未配置 Key 引导去设置；结果只读 Markdown 渲染，不触发任何写操作。真实生成（非缓存）成功后用自动消失的小提示显示合计 Token + 服务商返回的 USD 费用；缓存命中、失败、取消不提示。 |
| AI 设置 | Base URL（必须 https、无 query/fragment）、模型名（必填 ≤100；支持手动输入，也可点“获取模型”从列表点选回填）、API Key（密码输入；已保存只显示掩码与“输入新 Key 可替换”，不读回明文）、目标语言 zh-CN/en、保存/移除、成功/错误反馈、隐私说明。 |

所有固定可见文案位于 `res/values/strings_*.xml`（功能各自前缀）；主题与通用组件在 `core/designsystem`。设计系统不使用 WebView，不执行 README/AI 输出中的任何指令或代码。

### README 渲染、图片与封面

- 渲染管线：`MarkdownHtmlPreprocessor.toMarkdown()` 先把 README 的 HTML 规范化为 Markdown，再交给 `GitNoteMarkdownParser` + Compose 渲染。预处理器会保护围栏代码块、行内代码与 `<https://...>`/`<email>` 自动链接，解码命名/数字实体；支持 `p`/`div`/`center`/`align`、`h1`–`h6`、`a`、`img`、`picture`、`br`、`b`/`strong`、`i`/`em`、`del`/`s`/`strike`、`code`/`kbd`、`pre`、`details`/`summary`、`ul`/`ol`/`li`、`blockquote`、`hr`、`table`/`tr`/`td`/`th`、`sub`/`sup`/`span` 等；`script`/`style`/`svg`/`iframe`/`object`/`embed` 等整体丢弃。畸形或未闭合标签按栈容错，不崩溃。
- 图片解析：`ReadmeMedia.resolveImageUrl(rawSrc, baseUrl)` 接受 https、协议相对 `//`、相对路径与根相对路径；拒绝 http/data/javascript/file。`MarkdownView` 新增可选 `baseUrl`，README 原文与译文都传入 `ReadmeMedia.imageBaseUrl(owner, repo, branch)`——即 jsDelivr CDN 根 `https://cdn.jsdelivr.net/gh/{owner}/{repo}@{branch}/`，而非 raw.githubusercontent.com（后者在本环境模拟器 DNS 解析到 127.0.0.1，无法加载）。绝对 `raw.githubusercontent.com` 与 `github.com/{owner}/{repo}/raw|blob/...?raw=true` 图片地址会改写到同一 CDN；AppContainer 的 OkHttp 拦截器对历史缓存中已落库的 raw 地址再做一次兜底改写。
- 封面：`ReadmeMedia.firstCoverImage()` 按出现顺序提取 Markdown `![]()` 与 HTML `<img src>`（跳过围栏/行内代码和徽章类图片，复用 `isBadgeLikeImage` 启发式），返回第一张可解析的非徽章 https 图片；`refreshReadme` 仅在非 null 且变化时更新 `cover_url`，无可用图片时保留现有 `coverUrl`。详情页 `DetailHero` 的轮播使用同一 `ReadmeMedia` 解析。

- 中文 README 优先：`GitHubClient.getReadme` 先请求 `GET /repos/{owner}/{repo}/contents?ref={branch}` 根目录列表，`ReadmePreference.choose` 从 `type=file` 名称中选择：简体中文（`README.zh-CN.md` / `README_CN.md` / `README_zh.md` / `README.chinese.md` 等）> 繁体中文（`README.zh-TW.md` / `README_zh-Hant.md` 等）> 默认 README（Markdown 扩展名优先）；`README.ja.md` 等非中文变体忽略。选中后读取 `/contents/{path}`；根目录无可识别 README、根目录 404 或选中文件 404 时回退旧 `/readme`（保留 `.github/`、`docs/` 等位置）。仅识别根目录下的中文 README。每次根目录/文件/回退响应都会更新 `GitHubClient.coreRateLimitRemaining`（诊断用）。
- README 按需加载：feed/作者页刷新只写仓库元数据，不请求 README；进入详情后 `refreshReadme` 根据 TTL（24 小时）、仓库 `pushedAt` 与 `force` 判断是否抓取，正文写入 `readme_cache`。`ReadmeLocalizedFetchTest` 用 MockWebServer + 内存 Room 直接调用 `refreshReadme`，验证选中根目录 `README.zh-CN.md` 并写入中文正文和 jsDelivr 封面；不再验证 feed 后自动预取。
- 分块懒翻译：`MarkdownTranslationSections.split(markdown)` 把 README 切成有序片段。顶层 ATX 标题（0–3 空格 + `#` + 空白）与行首 HTML `h1`–`h6` 开始新片段，首个标题前的前言独立；围栏代码（```` ``` ```` / `~~~`）、HTML 注释与 `<details>` 内部不切分；超过 `MAX_SECTION_CHARS=6000` 的章节只在结构之外的空行边界切分，单个不可拆块可超过上限；UTF-8 CRLF/CR 归一。`contentHash=sha256Hex(markdown)`，`translatable` 去掉围栏/行内代码、图片、链接目标地址、URL、HTML 注释与标签后判断是否含 `\p{L}`。已知限制：不识别 Setext 标题；跨多行 HTML 标题只按行首识别，行内代码中的 `<details>`/`<!--` 等文本可能被简单状态机误判；超长章节若在宽松列表项之间的空行处切分，可能拆开列表结构；行尾空白（包含两空格的 Markdown 硬换行）会被去掉，多个连续空行折叠为一个。
- 块级缓存与 UI：`GitNoteRepository.translateReadmeBlock(repoId, blockHash, markdown)` 先查 `ai_result_cache`（`task_kind=readme_translation_block`、`readme_sha=NULL`、`source_sha=blockHash` 64 位、独立 prompt 版本 `AI_TRANSLATION_BLOCK_PROMPT_VERSION=1`，缓存键规范串包含 repoId/块 hash/目标语言/provider/baseUrl 指纹/model/prompt/preprocess），命中返回 `cached=true` 且不记用量；未命中才调用 AI，经 `TranslationGuard` 保护代码/内联代码/链接 URL，占位符丢失则失败不缓存；成功 trim 后非空才写缓存并记录用量。分块输入上限 80,000 字符，超过返回校验错误。UI 的 `blockTranslations` 按内容 hash 存 IDLE/LOADING/SUCCESS/ERROR；每个分块是独立 Lazy item，进入组合时触发，失败不自动重试，只有“重试本段”才重试；README SHA 变化时清空内存 Map、取消在途任务与旧用量通知，但磁盘块缓存按内容 hash 可复用。旧 `generateAi(README_TRANSLATION)` 保留为兼容路径，详情页不再调用。
- 图片/头像预取：`PrefetchImagesEffect(urls)` 使用 Coil 单例 `ImageLoader.enqueue`，仅接受 https，`remember` Set 去重，每 16 个 `yield()`；Discover/Hot/Search/Author 传入已加载卡片的 `coverUrl`、`githubAvatarUrl(ownerLogin)`，作者模式传入 `author.avatarUrl`。`githubAvatarUrl` 校验 GitHub login 后生成 `https://github.com/{login}.png?size=200`（重定向到 avatars.githubusercontent.com），详情页作者头像使用同一地址。

## 4. 数据层（Room）

- 数据库 `gitnote.db`，version 1，导出 schema 到 `app/schemas/com.gitnote.app.data.local.GitNoteDatabase/1.json`；11 张业务表：`github_account`、`repo_cache`、`readme_cache`、`search_page_cache`、`search_page_item`、`ai_result_cache`、`local_repo_state`、`repo_note`、`repo_history`、`star_state`、`repo_update_state`。
- 外键：省略级联与 `RESTRICT` 按设计；`readme_cache` 随 `repo_cache` 级联；整篇 README 类 AI 缓存（`readme_summary`/`readme_translation`）通过 `(repo_id, readme_sha)` 组合外键级联，README 换版/删除即失效；`meta_translation` 与 `readme_translation_block` 的 `readme_sha` 为 NULL，不随 README 失效。块缓存以 `source_sha=块内容 hash` 为维度，可跨 README 版本复用，随清理缓存/淘汰策略删除。
- `ai_result_cache` 触发器允许 `readme_summary`、`readme_translation`、`readme_translation_block`、`meta_translation`；块任务要求 `readme_sha IS NULL`、`length(source_sha)=64`、`output_text` 为 1..300000 字符。
- schema.sql 的 CHECK 由 22 个 `BEFORE INSERT/UPDATE` 触发器实现，随 `RoomDatabase.Callback` 在 onCreate/onOpen 安装；`repo_cache.full_name` 用 `COLLATE NOCASE` + 唯一索引保证大小写不敏感唯一。
- 触发器升级：`DatabaseConstraints.install()` 每次先 `DROP TRIGGER IF EXISTS` 再 `CREATE TRIGGER`，不能用 `IF NOT EXISTS` 直接创建——APK 覆盖安装时旧数据库会保留上一版定义，导致新增任务类型（如 `readme_translation_block`）被旧 CHECK 拒绝，表现为 AI 翻译在写缓存时直接失败。`DatabaseConstraintTest.aiResultCache_upgradeFromOldTriggerDefinition_startsAcceptingBlockTask` 先写入旧定义、确认拒绝，再调用 `install()` 并确认可写入，锁定该升级回归。
- 所有 DAO SQL 均避开 SQLite UPSERT 语法（API 26 的系统 SQLite 不支持），upsert 在 DAO 事务内显式 SELECT/INSERT/UPDATE，且不会用 REPLACE 误删 README/AI 缓存。
- 12 个 DAO：`feedDao`、`repoDao`、`readmeDao`、`searchDao`、`aiCacheDao`、`localStateDao`、`noteDao`、`historyDao`、`starDao`、`updateStateDao`、`accountDao`、`maintenanceDao`。
- 设置：DataStore Preferences（`gitnote_settings.preferences_pb`）；最近搜索最多 10 条；AI 默认 `https://api.deepseek.com` / `deepseek-chat` / `zh-CN`。
- 凭证：`AndroidKeystoreSecretStore` 在 AndroidKeyStore 生成不可导出的 AES-256-GCM 主密钥，每次随机 IV，密文/IV 存应用私有 SharedPreferences；损坏条目会被删除；token/Key 不写入数据库、日志、错误文本或 `toString()`。

### 缓存键与 TTL

- 搜索/作者页：`CacheKeys.searchCacheKey`（`v1|q=...|page=...|sort=...|per_page=...` 的 SHA-256）；作者页复用 `search_page_cache`，`query_text=author:{lowercase login}`。
- AI 缓存键：任务、仓库、README SHA（README 任务）或来源 SHA（meta）、目标语言、provider、端点指纹、模型、prompt/preprocess 版本；`meta_translation` 的来源是仓库元数据。
- 默认 TTL/预算见 `StorageDefaults`：搜索页 15 分钟、仓库元数据 30 分钟、README 24 小时、README 200 行/32 MiB、AI 1000 行/48 MiB、更新检查新鲜期 30 分钟/失败冷却 5 分钟、历史 200 条。

## 5. 仓库行为（`DefaultGitNoteRepository`）

- **刷新与离线**：`refreshFeed` 未过期且非 force 直接返回缓存；否则请求 GitHub，成功在事务内写入 repo/readme(无)/搜索结果页并做预算裁剪；失败返回 `AppFailure`，不删除 Room 旧数据（UI 保留旧列表 + stale/offline 提示）。页码上限 42。
- **作者**：`refreshAuthorRepos` 的 STARS 通过 `user:{login} + sort=stars` 搜索，ALL/UPDATED 走用户仓库列表；`observeAuthorRepos` 按 owner 从 `repo_cache` 读取，跨页共享同一仓库缓存。
- **详情与 README**：`refreshRepo` 带 ETag 条件请求，304 只更新 fetchedAt/etag；`refreshReadme` 同 SHA 只更新元数据、换 SHA 走 `saveReadme` 级联旧 AI 缓存、404 删除旧 README；`GitHubClient.getReadme` 优先根目录中文 README（回退 `/readme`）；封面取 README 中第一张非徽章图片（Markdown/HTML `<img>`，相对路径按 `imageBaseUrl` 解析，跳过代码块与徽章；绝对 raw 地址经解析/拦截器改写到 jsDelivr），仅当有可用图片且与当前 `cover_url` 不同时更新，无图时保持原值。
- **Star**：每个仓库一把 `Mutex`；`setStar` 先本地 pending（`beginStarChange`），再调用 GitHub `PUT/DELETE /user/starred/{owner}/{repo}`，成功确认、失败保留 failed+短错误并允许重试/取消；进程重启后 `ensureInitialized` 把遗留 pending 标为 `interrupted`。`refreshStarredRepos` 全部分页成功才事务 upsert+确认+对账，失败不写同步标记、不删除本地星标。`syncStarStatus(repoId)` 用于详情页登录态校准。
- **更新检查**：`refreshUpdates(force)` 对收藏或 Star 的仓库检查默认分支最新 commit 与 README 元数据；首次成功写入基线，之后 SHA 不同即为“有更新”；commit 与 README 都成功才应用检查结果；force 忽略新鲜期/冷却；默认每批 20 条。打开详情（`onDetailOpened`）把 latest 标为 seen。底部“收藏”角标由 `LIBRARY_UPDATE_COUNT_QUERY` 统计 `repo_update_state` 中同时满足“已成功检查、latest 与 seen 不同、且在收藏或已确认 Star 中”的仓库数，同一仓库只计一次；因此打开一条更新后角标 -1，之后检测到新 SHA 时自动 +1。
- **AI**：Key 直接读 SecretStore；未配置返回 `NoAiKey`；`validateBaseUrl` 要求 https（测试可放宽）；整篇输入截断到 80,000 字符，分块超限则拒绝；整篇与分块翻译都先经 `TranslationGuard` 保护围栏代码块、行内代码与链接 URL，模型必须原样保留占位符，否则译文无效且不缓存；只有完整成功且非空的结果才写 `ai_result_cache`；取消不写缓存。
- **AI 速览自动补拉 README 与用量提示**：`generateAi` 在校验 Key/Base URL 后、计算缓存键前，若任务是 `README_SUMMARY`/`README_TRANSLATION` 且 `readme_cache` 无行，则调用 `refreshReadme(repoId, force=false)`：失败原样返回（离线/超时/限流/未授权等），成功但没有 README 返回 `AppError.Validation(AppError.README_MISSING)`，`aiErrorText` 显示“该仓库没有可用的 README，无法生成速览。”。`findCachedAi(README_SUMMARY)` 同样先补拉一次，避免 AI 速览打开时因 README 未加载直接进入失败态导致无法点击生成。真实生成成功（非缓存）后，AI 速览与分块翻译的用量改用系统 Toast 自动展示并清空一次性通知；Toast 显示合计 Token 与（若服务商返回）USD 费用，字段缺失时不显示；缓存/失败/取消不显示。不再有需要点击确认的 AlertDialog。旧整篇翻译的 `usageNotice` 状态机仍保留在 AI 速览/详情 ViewModel 中，供 Toast 消费。
- **缓存/数据边界**：`clearCaches` 清搜索页/README/AI/无引用仓库缓存并清理内存+磁盘图片缓存，保留收藏、隐藏、历史、Star、设置与凭证；`clearPersonalData` 清凭证、全部设置、全部个人数据（收藏/隐藏/历史/备注/Star 状态/更新状态/账号/AI 缓存等）与图片缓存；`cacheStats` 汇总行数、占用与数据库文件大小。

## 6. 网络层

- **GitHubClient**（OkHttp + kotlinx.serialization）：搜索仓库/用户、用户资料、用户仓库、仓库详情（含 ETag 条件请求）、按 ID 取仓库、README（根目录中文优先级 + `/readme` 回退，404→无 README，base64 解码）、最新 commit（404/409→null）、Star 状态/加星/取消星、Star 分页列表、登录用户与账号。`getReadme` 响应后维护 `coreRateLimitRemaining`（诊断用，不再用于预取限速）。匿名请求不带 Authorization；有 token 时带；需要登录的接口在无 token 时直接返回 `Unauthorized` 不发请求。错误映射为 `AppError`（离线/超时/取消/401/404/403 限流含 reset/5xx/未知），错误详情脱敏且不包含 token/请求头/响应正文。
- **GitHubAuthClient**：Device Flow（`POST /login/device/code`，只含 `client_id` 与 `scope=public_repo`，无 `client_secret`；轮询 `POST /login/oauth/access_token`），映射 Pending/SlowDown/Authorized/Denied/Expired；结果 `Authorized.toString()` 脱敏 token。
- **AiClient**：OpenAI 兼容 `/chat/completions`（非流式）；Base URL 规范化与校验；错误映射与脱敏；`chat()` 支持取消；测试用 MockWebServer 覆盖。除 `usage.prompt_tokens` / `completion_tokens` 外，还解析部分服务商（OpenRouter 等）返回的 `usage.cost` 到 `AiResponse.costUsd`（USD）；未返回为 null，不估算。
- **模型列表**：`AiClient.listModels(baseUrl, apiKey)` 请求 `GET {normalizeBaseUrl}/models`（Bearer Key、`Accept: application/json`），依次兼容 OpenAI `{data:[{id}]}`、`{models:[{id|name}]}` 与顶层数组；去空、去超长（>100）及含空白/控制字符的项，去重并最多保留 300 个；错误复用 `mapHttpError` 且对 Key 脱敏。仓库 `fetchAiModels` 要求 https，并优先使用本次新输入的 Key，否则回退已保存的 Key。获取模型不保存 Key、不产生 AI 生成缓存。
- 应用只声明 `INTERNET`；`usesCleartextTraffic=false`；未引入 WebView；HTTP 客户端由 AppContainer 统一配置 User-Agent 与超时。

## 7. 隐私与安全配置

- `android:allowBackup="false"`、`fullBackupContent="false"`、`dataExtractionRules` 中 cloud-backup 与 device-transfer 全部域排除；无导出 Activity（只有 launcher）；`data_extraction_rules.xml` 与 backup 规则不包含任何数据库/偏好。
- 日志仅用于启动初始化失败的类名，不打印 token/Key/README/Prompt/响应正文。
- 所有外部链接受 https/白名单限制；AI 输出与 README 仅作为文本渲染；无动态代码执行、无隐式写操作。
- README 图片走 jsDelivr 第三方 CDN（`cdn.jsdelivr.net`）；请求只带 User-Agent 与图片 URL，不携带 GitHub Token、AI Key 或本地数据。
- AI 累计用量以 `ai_total_tokens`、`ai_total_cost_micros`、`ai_cost_reported` 保存在本机 DataStore，仅在真实非缓存 AI 调用成功且服务商返回了 `usage` 时累加；只保存数字，不保存 Prompt/响应/Key，不随日志输出；清除个人数据时与设置一起复位。
- Debug 日志：`AppSettings.debugLoggingEnabled`（DataStore key `debug_logging_enabled`，默认关闭）只在 debug 构建的“我的 → 偏好设置”显示。应用根观察设置后调用 `DebugLog.setEnabled`（`BuildConfig.DEBUG` 为 false 时永远关闭），并向 `DebugLog` 注入 `Log.d("GitNoteDebug", …)`；`DebugLog.event` 同时通过 `SharedFlow` 触发系统 Toast。AI 速览缓存检查/生成失败、分块翻译失败/空输出会发出带 `AppError.debugSummary()` 的事件（HTTP 状态、校验/触发器原因、错误 cause 等）；翻译成功/缓存命中只写 Logcat。日志与 Toast 在输出前会脱敏 `Bearer`/`api_key` 等凭证片段；不记录 Prompt、README 原文或 Key。
- 作者头像/封面预取请求只带 User-Agent，URL 为 `github.com/{login}.png` 或图片地址，不携带 Token/Key；头像会重定向到 `avatars.githubusercontent.com`。

## 8. 演示数据（仅 debug）

- `app/src/debug/assets/demo_catalog.json` 来自 V2 原型（8 位作者、14 个项目、README 片段、标签、Star 数）；对应插画资源 `app/src/debug/res/drawable-nodpi/demo_art_*.png` 仅在 debug 打包。
- `DebugDemoDataActions` 用固定 ID 区间 `9_000_000_001..9_000_000_099` 写入：仓库、README、发现 7 分类页、热门 4 时间榜页、本地收藏（V2 初始顺序）、最近看过（V2 初始计数/时间）、更新追踪（构造 4 个“有更新”）。README 的 `content_sha` 用 SHA-256 前 40 位；封面 URL 为 `https://demo.gitnote.invalid/demo_art_*.png`，仅 debug 的 `DemoArtInterceptor` 从本地 drawable 返回，不发真实网络。
- 不写入账号/Star，不写最近搜索；演示仓库在“我的”中可一键清除。清除只删除演示 ID 区间及引用它们的搜索页缓存、README/AI 缓存、历史、更新与本地状态，不触碰用户真实数据；`clearDemoData()` 幂等。
- Release 源集提供 `DemoDataProvider=null` 与空 `DemoArtSupport`；release 构建无演示入口、无演示素材、无拦截器。

## 9. 验证记录

> 以下为本次交付时的实际执行结果；真实 OAuth 与真实 AI 生成需要用户自己的凭据，未在本次环境中实机验证（见第 10 节）。AI 模型列表已用公开 `/models` 端点做过模拟器实测；AI 费用字段、用量文案、自动补拉 README 与调试日志由 MockWebServer/ViewModel 单测及设备测试覆盖；真实 AI 成功后的系统 Toast 未用有效 Key 实机验证。

| 验证项 | 命令/方式 | 结果 |
| --- | --- | --- |
| 主源码编译 | `./gradlew :app:compileDebugKotlin` | 通过 |
| Debug 构建 | `./gradlew :app:assembleDebug` | 通过（生成 `app/build/outputs/apk/debug/app-debug.apk`） |
| JVM 单元测试 | `./gradlew :app:testDebugUnitTest` | 通过：535 tests / 0 failures / 0 errors / 0 skipped（本轮新增 DebugLogTest 2、LibraryViewModelTest 顶部更新提示 2 项、ProfileViewModelTest 调试开关 2 项；保留 MarkdownTranslationSectionsTest 22、CacheKeys 块缓存键/规范串、DetailViewModelTest 懒翻译 7 组、ReadmePreferenceTest 9、GitHubClient README 本地化与回退、AiClient usage.cost、AiUsageFormatTest 6、AI 用量状态/VM 等） |
| Lint | `./gradlew :app:lintDebug` | 通过：0 error / 71 warning（以未使用资源、依赖有更新版本提示等为主） |
| Release 构建 | `./gradlew :app:assembleRelease` | 通过（生成 `app/build/outputs/apk/release/app-release-unsigned.apk`，未签名；release 无演示数据入口；`versionName 0.3.0` / `versionCode 3`） |
| 设备测试 | `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` | 通过：74 tests / 0 failures / 0 errors / 0 skipped（11 个测试类：约束、schema、收藏、历史/备注、维护、README/AI 缓存、搜索缓存、设置/密钥、Star 状态机、更新状态，以及 `ReadmeLocalizedFetchTest` 4 项；本轮新增旧触发器升级回归、调试日志设置持久化测试） |
| 覆盖升级触发器修复（设备测试 + 模拟器演练） | `DatabaseConstraintTest.aiResultCache_upgradeFromOldTriggerDefinition_startsAcceptingBlockTask`；模拟器将现有数据库的 `trg_ai_result_cache_insert/update` 改成旧定义（不含 `readme_translation_block`）后启动 0.3.0 | 通过：仪器测试先写入旧触发器并确认块任务被拒绝，调用 `DatabaseConstraints.install()` 后同一 INSERT 成功；模拟器启动前两个触发器均 `has_block=False`，启动 0.3.0 后均为 `has_block=True`，证明覆盖安装会重建约束规则。 |
| 收藏页刷新 UI / 顶部提示（自动化 + 模拟器） | `LibraryViewModelTest` 新增 2 项；演示数据下手动刷新 | 通过：JVM 验证手动刷新只统计当前来源有更新数（SAVED 2 个，不混入 Star 的 1 个），产生 `UpdatesAvailable(2)`，`onNoticeShown()` 清空；进入页面的自动检查不弹。模拟器手动刷新时截图仅右上角出现旋转进度（`32-library-refreshing-top-only.png`），中间无第二个加载标志。**匿名 GitHub core=0 导致 `refreshUpdates` 失败，未实机看到顶部成功提示 Snackbar**；其状态与文案逻辑由单测覆盖。 |
| Debug 日志开关（模拟器实测） | “我的 → 偏好设置”开启“调试日志”；演示数据 `Daylight` 切入“译文”（无 AI Key） | 通过：debug 下显示开关并持久化（偏好文件 `debug_logging_enabled=true`）；开启时出现“调试日志：已开启…”Toast，Logcat 记录 `D GitNoteDebug: W/调试日志…`；翻译失败时同时出现“翻译失败：块 5993827c：尚未配置 AI Key（NoAiKey）”Toast 和 `W/翻译失败` 日志。Release 由 `BuildConfig.DEBUG` 隐藏入口并强制关闭日志，未实机安装未签名 release；路径由代码条件保证。 |
| README HTML 渲染与封面（模拟器实测） | 搜索 `awesome` 打开 `sindresorhus/awesome` 详情 | 通过：原生 HTML（`<div align="center">`、`<picture>`、`<h2>`、`<sub>`/`<sup>`、`<br>`、`<hr>`、`<p>`、`<b>`、`<a>`、`<img>`）渲染为标题/粗体/链接/图片，无原始标签、无仅含反斜杠的行；相对图片 `media/logo.svg` 与赞助商 logo 经 jsDelivr 加载成功；封面轮播 `1/3` 显示 README 首图，搜索卡片 `awesome` 也显示该 logo；没有 README 图片的 `awesomeWM` 仍为渐变 + 首字母兜底。 |
| AI 获取模型（模拟器实测） | AI 设置：无 Key 点击 / OpenRouter `/models` / 点选回填 | 通过：无 Key 点击提示“请先填写 API Key”且不发请求；`https://openrouter.ai/api/v1` + 占位 Key 成功获取并展示 496 个中的前 300 个模型；点选 `tencent/hy4.1-flash` 后模型字段自动回填、列表收起；`api.deepseek.com` / `api.openai.com/v1` 在本环境请求超时或失败，界面显示“网络不可用，请检查网络连接后重试。”（环境网络问题，未保存任何 Key）。 |
| 收藏更新角标（模拟器实测） | 载入演示数据 → 进入收藏 → 打开一条有更新的项目再返回 | 通过：底部角标显示“3 项有更新”，与收藏列表“有更新 3”一致；打开 `Daylight` 详情返回后底部变为“2 项有更新”、列表变为“有更新 2”，该行红点消失。收藏与 Star 并集计数、已读 -1、新更新 +1 由 `UpdateStateTest.libraryBadge_countsUpdatedSavedAndStarredReposOnce_andTracksSeenAndNewUpdates` 覆盖。 |
| README 中文优先与按需加载（仪器测试） | `ReadmeLocalizedFetchTest`（MockWebServer + 内存 Room，4 项） | 通过：① 直接调用 `refreshReadme` 时先请求根目录 contents 再请求 `README.zh-CN.md`（共 2 次请求），`readme_path=README.zh-CN.md`、正文为中文、封面更新为 `https://cdn.jsdelivr.net/gh/octocat/hello-world@main/images/cover.png`；② `findCachedAi(README_SUMMARY)` 在无 README 时先补拉（根目录 contents → 中文文件）并写入 README，随后同一仓库的预置缓存命中且不再请求 GitHub；③ 根目录 `[]` 与 `/readme` 均 404 时返回 `Validation(README_MISSING)` 而不是 Timeout/“尚未加载”；④ `generateAi` 在 Key 校验后先补拉，无 README 时直接返回 `README_MISSING`，不进入缓存/AI 请求。JVM `ReadmePreferenceTest` 9 项与 `GitHubClientRepoTest` 覆盖命名优先级、回退与错误不吞。 |
| 分块懒翻译（自动化） | `MarkdownTranslationSectionsTest` / `CacheKeysTest` / `DetailViewModelTest` / `DatabaseConstraintTest` | 通过：分块器 22 项覆盖 ATX/HTML 标题、0–3 空格与 4 空格缩进、围栏/HTML 注释/details 内不切分、超长章节在空行切分且可还原、表格/紧邻列表/长代码块不被拆、`translatable`、内容 hash 与 CRLF 稳定；块缓存键规范串及维度敏感性；详情页 7 组场景覆盖切译文不自动请求、可见触发一次、重复可见/来回切换不重复、缓存不提示、非缓存成功设置 Toast 通知并 dismiss 保留译文、失败仅显式重试、空输出为错误、README 换版/删除清空状态与取消在途；数据库触发器允许块任务并拒绝非法 `readme_sha`/`source_sha`/输出长度。 |
| 全面屏返回手势（模拟器实测） | 手势导航模式下在详情页从左缘按下、拖动并保持后松手（`input motionevent`） | 通过：按住拖动期间仍停留在详情页（未提前返回），松手后返回上一页；合并 Manifest 为 `enableOnBackInvokedCallback="false"`。小米真机未直接测试，建议用户复测。 |
| AI 用量与费用（自动化） | `AiClientTest` / `AiStateReducerTest` / `AiQuickViewModelTest` / `DetailViewModelTest` / `AiUsageFormatTest` / `SettingsAndSecretsTest` | 通过：解析 `usage.cost`（负数/非有限值忽略）；AI 速览真实生成（非缓存）设置 `usageNotice`、缓存/失败/取消不设置、dismiss 清空且保留结果；懒翻译仅非缓存成功设置通知，README 变化不残留旧通知；`recordAiUsage` 累加 Token 与微美元费用并区分“未返回费用”与“费用为 0”；格式化千分位与 USD。UI 已改为 `AiUsageToastEffect` 调系统 Toast（`LENGTH_SHORT` 自动消失、展示后立即清空通知、无确认按钮）。**未用真实有效 Key 做 Toast 视觉验收**（环境无可用 Key），且未加 Compose UI 仪器测试；详见第 10 节。 |
| 模拟器人工验收 | `gitnote_api37`（Pixel 4a，API 37，KVM） | 全程点检通过；截图见 `artifacts/screenshots/`；范围见下 |
| 真实 GitHub 公开读取（模拟器） | 匿名访问 | 发现 7 分类、热门 4 榜、搜索 `kotlin`（仓库/作者模式）均返回真实 GitHub 数据并渲染；随后共享出口 IP 的匿名 core API 配额用尽（core 0/60、search 仍正常），作者资料/作者仓库请求按设计降级：保留已有缓存并显示失败/过期提示，未崩溃 |

模拟器验收覆盖：首次欢迎页 → 游客进入发现（演示数据 7 分类/真实 feed）→ 热门 4 榜与排名 → 搜索（最近搜索/作者模式/分页、真实 `awesome` 搜索及 README 封面）→ 详情（真实 `sindresorhus/awesome` README HTML 渲染与图片、封面轮播、作者头像、收藏、隐藏、AI 抽屉/未配置 Key 提示）→ 演示数据 `Daylight` 的 README 懒翻译：切入“译文”后只显示逐块提示与原文，首屏分块触发后显示“本段翻译失败 / 尚未配置 AI Key / 重试本段”，继续滚动才出现后续分块的状态与失败提示，未整篇加载 → 本地收藏排序筛选、手动刷新只保留右上角进度（`32-library-refreshing-top-only.png`）→ GitHub Star 游客 CTA → 最近看过 → 我的（统计、AI 累计用量分区、debug 调试日志开关及开启/失败 Toast+Logcat、设置、演示数据、清理缓存/个人数据确认、GitHub 授权未配置 Client ID 提示、AI 设置表单与获取模型）→ 作者主页（排序/筛选）→ 0.3.0 覆盖升级演练：旧触发器启动后重建为允许 `readme_translation_block`。自动化覆盖以列出的测试为准；未加入 Compose UI 仪器测试，界面观感、TalkBack 与键盘行为只做了模拟器人工抽查。**本轮因匿名 GitHub core 配额为 0 且无有效 AI Key，未在模拟器实测 README 自动补拉成功路径、真实译文/真实用量 Toast 与顶部“发现更新”Snackbar 成功路径**，相关逻辑由 MockWebServer 设备测试与 ViewModel 单测覆盖；调试失败 Toast 已实测。截图见 `artifacts/screenshots/`（`20-awesome-detail-top.png`、`21-awesome-readme-html.png`、`22-search-cover-from-readme.png`、`23-ai-models-list.png`、`24-ai-model-selected.png`、`25-ai-models-need-key.png`、`26-library-update-badge-3.png`、`27-library-update-badge-2.png`、`28-profile-ai-usage.png`、`29-lazy-translation-no-key.png`、`30-debug-log-toggle.png`、`31-debug-translation-error-toast.png`、`32-library-refreshing-top-only.png`）。

## 10. 已知限制与未验证项

1. **真实 OAuth 未实机验证**：默认构建的 `GITHUB_CLIENT_ID` 为空，未配置真实 OAuth App Client ID；Device Flow 的 HTTP 交互与状态机由 MockWebServer/JVM 测试覆盖，模拟器验证了“未配置”提示路径。配置方法见 README；真实授权/Star 写入需要用户提供自己的 Client ID 后再验证。
2. **真实 AI 生成未实机验证**：没有可用的第三方 API Key；AiClient 的对话、usage/cost 与模型列表以 MockWebServer 测试覆盖协议、错误映射、脱敏与取消；UI 覆盖缓存/未配置/生成/取消/失败路径，演示数据不含 AI 缓存。真实模型输出质量、延迟与真实费用账单未验收。模型列表成功路径已用 OpenRouter 公开 `/models` 端点（占位 Key 可返回 200）在模拟器实测获取 300 项并点选回填；DeepSeek/OpenAI 的 `/models` 在本环境网络请求失败，未验证其真实响应。
3. **真实 GitHub 公开读取的覆盖范围**：模拟器已实际成功加载发现/热门/搜索（Search API）结果，并成功打开真实仓库 `sindresorhus/awesome` 的详情与 README（HTML 渲染、相对图片、封面加载均通过）。验收期间共享出口 IP 的匿名 core API（60 次/小时）配额曾被其他使用者耗尽，导致作者资料 `GET /users/{login}` 与按 id 取仓库等请求返回 403；应用按设计显示“作者资料获取失败，仍显示已缓存仓库 / 内容可能不是最新”并保留缓存，没有崩溃。配置个人 GitHub Token 可提高配额。
4. **“全部”作者排序**：`AUTHOR_REPOS_QUERY` 在非 updated 排序固定按 Star 降序，因此“全部”与“最热”在已加载集合上可能一致；这是数据层查询语义，未改 schema。
5. **搜索/作者缓存复用同一张表**：作者页数据以 `author:{login}` 作为 query_text 存于 `search_page_cache`；作者页排序在本地对已加载仓库完成，不承诺对 GitHub 全量结果排序（UI 有覆盖提示）。
6. **无 Compose UI 仪器测试**：功能正确性由 JVM 单测（ViewModel/状态/纯函数，含 FakeGitNoteRepository）与数据库仪器测试（约束、触发器、DAO 状态机、清理边界）分层覆盖；UI 交互只在模拟器人工抽查。旋转/配置变更时 GitHub 轮询会按设计取消并回到待连接状态；AI 生成中旋转也会取消（需要重新点击生成）。
7. **API 兼容取舍**：Navigation 2.9.8 / Coil 3.4.0 / OkHttp 4.12.0 是为 compileSdk 36 + AGP 9.0.1 选择的稳定组合；更高版本要求 compileSdk 37/AGP 9.1+，未采用。
8. **演示数据是虚构的**：仅 debug 可选，不代表真实 GitHub 数据；其“有更新”等状态为展示用构造值；演示 GitHub 链接的仓库并不存在。
9. **无跨设备同步/自建后端/Git 操作/Issue/PR/Follow/多账号/WorkManager 后台轮询**：与当前版本的非目标一致。
10. **未做 R8 混淆**：release 构建 `isMinifyEnabled=false`（与当前基线一致）；如需发布商店版本应再启用并验证。
11. **README 本地化与按需加载的取舍**：仅自动识别仓库根目录的中文 README（`README.zh-CN.md`/`README_CN.md`/`README_zh.md` 等）；`docs/zh-CN/README.md`、`.github/README.zh-CN.md` 等子目录位置不识别，会回退默认 `/readme`。每次获取会额外请求一次根目录 contents（有中文时再请求文件）。已移除后台批量预取：列表不加载正文，README 封面在打开详情/补拉前不会出现在卡片上（显示渐变 + 首字母）；进入详情或打开 AI 速览且 README 缺失时才按需请求，避免首屏消耗匿名 GitHub core 配额（60 次/小时）。没有负缓存：无 README 的仓库在显式重试或再次打开 AI 速览时会再次尝试。
12. **费用只展示服务商返回值**：仅当响应 `usage.cost` 存在时在 Toast 显示费用并累计（OpenRouter 等），单位 USD；DeepSeek 等不返回该字段的服务商只显示 Token，不使用本地价格表，也不做汇率换算。缓存命中、失败、取消不显示用量 Toast、不计入累计；若服务商完全不返回 `usage`，Toast 说明“服务商未返回用量信息”，累计 Token 也不会增加。“我的”页在从未收到费用时显示“服务商未返回费用信息”。
13. **全面屏返回采用“松手后返回”而非预测性预览**：为避免小米等系统上拖动过程中提前切页，Manifest 显式设置 `android:enableOnBackInvokedCallback="false"`，会同时关闭 Android 15+ 的预测性返回（实时预览）动画；返回键/手势在松手时提交。已在 API 37 手势导航模拟器中按住拖动再松手验证，小米真机仍需复测。
14. **作者头像与图片预取**：头像地址 `https://github.com/{login}.png?size=200` 依赖 GitHub 重定向到 `avatars.githubusercontent.com`；若网络阻断则回退渐变+首字母。`PrefetchImagesEffect` 只预取已加载列表的图片，离开页面后未入队的请求不再执行；Coil 预取未指定统一尺寸，内存缓存命中可能受展示尺寸影响。
15. **版本**：`versionName` 升至 `0.3.0`、`versionCode` 升至 `3`；未改动数据库 schema（仍为 version 1），但放宽了 `ai_result_cache` 触发器以允许 `readme_translation_block` 与空 `readme_sha`；安装触发器改为先删后建，修复覆盖安装后旧版触发器拒绝块翻译缓存的问题。
16. **按章节懒翻译的取舍**：分块是启发式（不识别 Setext 标题、跨行 HTML 标题只按行首、超长列表/表格可能被空行切开、单个不可拆块可超过 6000 字）；分块翻译缺少整篇上下文，术语可能不统一；每个分块成功都可能触发一条自动消失的 Toast，多个块几乎同时完成时提示可能快速连续出现或互相覆盖；分块请求会重复 system prompt，完整滑完可能比整篇翻译消耗更多 token。块缓存按内容 hash 复用，README 小改时只需重译变化块。未用真实 Key 验证译文质量、实际费用与 Toast 视觉。
17. **README HTML 仅做语义降级**：`align`/`center` 不居中，`width`/`height`/`style`/`class` 忽略；`sub`/`sup`/`u`/`mark` 仅保留纯文本；`details` 始终展开；不渲染 `input` 复选框；`<picture>` 只用 `<img>`、不按暗色模式选 `<source>`；表格忽略 `colspan`/`rowspan`，无 `<th>` 时首行提升为表头，内嵌围栏代码块会退化；复杂错位标签按栈就近回退，不等同于 HTML5 解析器。命名实体表为常用子集（约 175 个），未知实体原样保留。
18. **图片 CDN 与性能取舍**：README 图片与封面走第三方 jsDelivr CDN，受其可用性/限流影响；>20 MB 的单文件或特殊仓库可能无法由 jsDelivr 提供，此时图片回退 alt 或渐变，不影响正文。463 KB 的 README 预处理在 JVM 约 0.4 s，低端真机可能有一次性可感知耗时（结果按 markdown 文本 remember）。
19. **获取模型的限制**：仅支持 OpenAI 兼容的 `GET /models`，需要服务商实现该端点；返回项需为字符串 id/name，非标准形状会被忽略；最多展示 300 个模型；获取列表会使用占位/无效 Key 时由服务端决定是否 401；点选模型只回填表单，仍需点“保存配置”。

## 11. 构建与测试

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug :app:assembleRelease
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
```

构建机需 JDK 17+（本次 JDK 21）、Android SDK platform 36 / build-tools；Gradle Wrapper 9.1.0。访问 Maven 需要网络或用户级 Gradle 代理配置（不要提交代理凭据到仓库）。未配置 `gitnote.githubClientId` 时应用会明确提示无法连接 GitHub。
