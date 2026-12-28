# GitNote

面向个人使用的 Android GitHub 项目发现应用：双列信息流发现开源项目、看 README、按需用 AI 生成速览、可选 AI 或本地离线翻译，留在本机收藏，并可连接自己的 GitHub 账号给项目加 Star。

当前实现对应 **0.7.2**（`versionName 0.7.2`，`versionCode 9`）；界面以 V2 设计稿为准，产品规则和数据模型来自 V1 产品简报与本地数据库设计。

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
- Google ML Kit Translate 17.0.3（端侧翻译；语言包按需动态下载，不随 APK 打包）。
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

### Release 签名

`assembleRelease` 只有在 `local.properties`（或 Gradle 属性）中提供以下四项时才会产出可安装的已签名 APK；这些值不要提交到仓库：

```properties
gitnote.releaseStoreFile=.run/gitnote-release.jks
gitnote.releaseStorePassword=你的密钥库口令
gitnote.releaseKeyAlias=gitnote
gitnote.releaseKeyPassword=你的密钥口令
```

本交付环境的密钥位于 `.run/gitnote-release.jks`（`.run/` 已被 Git 忽略），口令保存在不入库的 `local.properties`。换机器或重新克隆时必须同时备份这两个文件，否则无法覆盖安装已发布的版本。

签名成功后的产物是 `app/build/outputs/apk/release/app-release.apk`；缺少上述配置时会退回未签名的 `app-release-unsigned.apk`，该包无法安装（安装器可能显示 `PackageInfo` 为空）。安装 release 时如果本机已有 debug 版（签名不同），请先卸载 debug：

```bash
adb -s emulator-5554 install app/build/outputs/apk/release/app-release.apk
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

面向其他用户分发时，只需要发布者创建一次 OAuth App、启用 Device Flow，并把该应用的**公共 Client ID** 打进 APK；每个用户用自己的 GitHub 账号授权，不需要再提供 Client ID/Secret，也不需要自建后端。应用没有 Client Secret，不知道也不保存其他用户的 GitHub 密码。

生成设备码后，应用会自动用系统浏览器打开一次验证地址（优先 `verification_uri_complete`，其中已带用户码）；浏览器未打开时仍保留“复制用户码”“打开 GitHub 授权页”的兜底按钮。授权页始终在 GitHub 官方页面完成，不嵌入 WebView；同一用户码只自动打开一次，避免旋转/重组反复跳转。

如果 OAuth App 使用会过期的用户访问令牌，应用会把 `refresh_token`、访问令牌与刷新令牌的过期时间一并保存在 Android Keystore；访问令牌到期前约 5 分钟会自动刷新并写回新值。刷新令牌已被拒绝时会清理本机 GitHub 凭证；旧的非过期令牌仍按原方式工作。刷新只在需要时自动进行，不会延长或绕过 GitHub 的授权策略。

## 网络设置（App 内 HTTP 代理）

在“我的 → 网络设置”可开启 App 内代理并填写主机与端口（仅支持无认证的 HTTP/HTTPS 代理）。保存后立即对 App 的共享 OkHttp 生效：GitHub REST / Device Flow、AI 请求以及 Coil 图片请求；关闭时跟随系统网络设置。该设置不修改系统代理，也不代理本地翻译语言包下载（由 Google Play 服务 / 系统 DownloadManager 处理）。主机只填域名或 IPv4/IPv6，不含协议与路径；端口范围为 1–65535。设置持久化，App 启动后由 `DynamicProxySelector` 读取最新配置，无需重启。

## AI（BYOK）

在“我的 → AI 服务”填写 Base URL（默认 `https://api.deepseek.com`，必须 HTTPS）、模型名（默认 `deepseek-chat`）与自己的 API Key。Key 只在 Android Keystore 保护的本地存储中加密保存，界面只显示掩码，可移除；AI 只在用户显式点击“开始分析/重新分析”等操作时调用，不自动发送 README，也没有内置免费额度。打开 AI 速览时不再为了查缓存而补拉 README，流程见下节。

点击“获取模型”会用当前 Base URL 和本次输入（或已保存）的 Key 请求 OpenAI 兼容的 `GET /models`，成功后从内嵌列表点选即可回填模型名；服务商不支持该接口或返回空列表时仍可手动填写模型名。获取模型不会保存 Key，也不会发送任何 README 内容；选好模型后仍需点“保存配置”。

每次真实生成（非缓存）成功后，应用会在屏幕下方显示一条自动消失的小提示（系统 Toast），无需点击：简单显示本次合计 Token（输入 + 输出）；如果服务商在响应 `usage.cost` 中返回费用（例如 OpenRouter），还会显示 USD 费用，未返回的字段不显示，两者都没有时提示“服务商未返回用量信息”，不套用可能过时的本地价格表。缓存命中、失败或取消不显示提示，也没有本次消耗。按章节懒翻译时每个成功翻译的分块可能各显示一条提示，多个分块几乎同时完成时可能快速连续出现或互相覆盖。“我的 → AI 累计用量”会累计真实调用返回的 Token 与费用（只统计服务商返回了 `usage` 的部分）；清理缓存不会清零，清除个人数据会清零。

Debug 构建在“我的 → 偏好设置”提供“调试日志”开关：开启后，AI 速览或分块翻译失败会弹出包含失败原因的 Toast，并同时写入 Logcat（标签 `GitNoteDebug`）；翻译成功等普通信息只写 Logcat。开关会持久保存，下次启动仍生效；release 构建不显示入口，也不会输出这些日志。


选择“本地翻译”时不会显示 AI 用量提示，本地结果也不累计 Token/费用，不计入“AI 累计用量”。

## AI 速览：本地优先与新鲜度提示

AI 速览是独立的全屏页面，发现、热门、搜索、作者、收藏与详情页的 AI 入口都导航到这里，返回后回到来源位置。

- **本地优先，打开即显示**：打开时只读取当前目标语言下本机最新的一份速览，不等待 README 网络请求。本地有就立即展示；本地没有则显示空态和“开始分析”，不会自动调用付费 AI。只有用户显式点击“开始分析”才会请求模型。
- **后台只核对 README 原文和生成配置**：页面显示本地结果后，后台比较生成时的 `readme_sha` 与本机/远端当前 README 原文的 SHA，并比较模型、目标语言、provider、端点和 Prompt 版本。远端核对通过轻量 README 元数据接口只取文件 SHA，不下载正文；通常一次根目录 contents 请求（或回退一次 `/readme`），同一仓库 10 分钟内复用结果，重复进入不会反复消耗配额。这里比较的是 README 原文版本，不比较 AI 摘要正文。
- **三种结论**：README SHA 相同且配置一致 → 不显示警告；README 变化 → 顶部黄色“可能过期”标识和提示条，说明当前速览基于旧版 README；仅模型/语言/服务配置变化 → 黄色“旧配置”提示；README 无法核对（离线、限流、超时等）→ 中性“待确认”和“重试检查”，不会误报为过期。若新 README 对应当前配置已经存在本地缓存，会直接换成那份较新的速览并清除警告。
- **重新分析**：警告提示条和页面底部都提供“重新分析”；调用模型可能产生 Token 费用的说明只在过期提示条旁显示，页面底部只保留按钮。它会强制刷新 README，再用当前配置重新调用 AI 并绕过旧缓存；旧结果在请求期间保持显示。成功后替换结果并清除警告；失败时保留旧结果，提示错误，且不会把不确定的状态标成“已是最新”。
- **不需要改数据库结构**：继续复用 `ai_result_cache` 中的 `readme_sha`、模型、语言、provider、端点、Prompt 版本和生成时间。README 换版时旧的 README 级 AI 缓存按既有外键策略级联清理；重新分析期间页面在内存中保留旧结果供继续阅读。

## 翻译引擎与离线语言包

“我的 → 翻译设置”提供：

- **AI 翻译**（默认）：沿用现有 AI 服务配置，质量更高，但需要网络与 API Key，可能较慢并产生费用。
- **本地翻译**：使用 Google ML Kit 端侧翻译（`com.google.mlkit:translate` 17.0.3），下载语言包后可在离线状态翻译；目前只支持英文与简体中文互译，适合快速浏览 README，不能替代 AI 的复杂语境与术语能力。本地翻译不需要 AI Key；结果标记为不可计费，不弹用量提示、不累计 AI 用量。本地块缓存使用独立的 `provider=local` / `model=mlkit-v1` 缓存空间，与 AI 缓存互不覆盖。

“默认翻译语言”是全局设置（简体中文 `zh-CN` / English `en`），AI 速览、AI 翻译与本地翻译共用；它也是 AI 设置页里的“目标语言”（同一项设置，两处修改等价）。本地翻译当前只支持英文与简体中文互译。

在“翻译设置 → 离线语言包”可查看、下载、删除简体中文语言包。按 ML Kit 官方说明：

- **英文是内置模型**，无需下载、也不能删除；界面显示“内置，无需下载”。
- **简体中文语言包**由 Google Play 服务按需下载，约 30 MB，模型保存在应用专属存储，卸载应用时移除；下载后无需联网即可翻译。翻译到中文或从中文翻译时使用该模型。
- 语言包下载由 Google Play 服务 / 系统 DownloadManager 处理，**不经过 App 内的 HTTP 代理设置**；设备缺少 Google Play 服务或无法访问 Google 模型服务时，语言包下载与本地翻译不可用。
- 下载超时/失败后界面会恢复并允许重试（实现为 120 秒超时，超时后再检查是否已落盘），不会无限停在“下载中”。
- 需遵守 Google ML Kit / Cloud Translation 的归属要求；界面展示“本地翻译使用 Google ML Kit，译文由 Google 提供”。

本地翻译不把整段 Markdown 交给 NMT：`LocalMarkdownTranslator` 逐行/逐片段处理。围栏代码、缩进代码、HTML 注释与原始块保持原文；行内代码、图片、链接目标、HTML 标签、URL、HTML 实体等作为结构屏障，只翻译自然语言文本片段，再按原结构拼回；支持标题、列表、引用、表格单元格、链接文字与常见行内强调。长文本按句/空白分批（约 1500 字符）送入 ML Kit。**目标中文时只翻译段落中的拉丁字母片段**，中文及日文假名、韩文、俄文等其他文字原样保留；**目标英文时只翻译纯中文（汉字）片段**，英文与其他文字保留；如果汉字与假名/谚文等混在同一个以空白分隔的词中（如「こんにちは世界」），整个词保留，避免把日文汉字当中文翻译。仅在实际需要翻译文本时才检查语言包，因此纯代码、纯目标语言或只含其他文字的片段不需要语言包。

### 预翻译仓库描述

“翻译设置 → 仓库描述”提供“预翻译仓库描述”开关，默认关闭。开启后，列表（发现、热门、搜索、收藏、Star、作者页、历史记录、已隐藏项目）会在**原描述下方**显示译文，原描述保持不变；只翻译仓库的 `description`，不会翻译仓库名，也不会预生成 README 翻译、AI 速览或详情页其他内容。使用当前翻译引擎（AI / 本地）与全局默认语言。

- AI 模式会为每个新描述调用一次 AI，可能产生 Token 费用；未配置 AI Key 时不会发起请求。同一描述 + 目标语言 + 端点/模型/provider + Prompt 版本的结果会写入 `ai_result_cache`（`task_kind=meta_translation`，`source_sha` 为描述内容 hash），命中缓存不重复计费。后台自动翻译失败只写日志（不逐卡弹 Toast），2 分钟内不重复尝试。
- 本地模式不需要 AI Key，使用 ML Kit 与当前语言包；翻译成中文或从中文翻译前需要简体中文语言包。描述中混有其他语言时按上面的片段规则处理，只翻译可翻译片段。
- 开关关闭后不再翻译，已有内存/磁盘缓存保留；引擎、目标语言、模型、端点或 Key 配置变化后旧译文不会误显示，会按新配置重新翻译。清理缓存/个人数据会丢弃内存译文并清空缓存。
- 卡片译文来自仓库后台观察流，不阻塞首屏；若当前页面没有可翻译片段或缺少 AI Key/语言包，则保持仅显示原描述。

## 热门页：仓库趋势榜与区间涨星榜

热门页顶部左侧是时间范围筛选按钮（今天 / 七天 / 三十天 / 总共），其后是“仓库趋势榜”（GitHub Trending）与“区间涨星榜”（原有 Search API 榜单）两个来源页签，右侧是搜索入口。默认打开“仓库趋势榜 → 今天”。

- **仓库趋势榜（GitHub Trending）**：请求 `https://github.com/trending?since=daily|weekly|monthly`，解析页面中的仓库条目（仓库名、描述、语言、总 Star、Fork 和“Built by X stars today/this week/this month”）。GitHub 没有官方 Trending API，因此这是对网页 HTML 的解析：榜单没有分页，条目数量由 GitHub 页面决定；页面结构变化时本次刷新返回失败并保留已缓存榜单。新出现的仓库只写入页面摘要，打开详情时再补拉完整 REST 元数据；已有仓库保留封面、默认分支、ETag 等完整字段。
- **区间涨星榜**：界面标签由“搜索热榜”改名而来，数据查询口径保持不变：今天/七天/三十天分别筛选创建时间在最近窗口内、且总 Star 超过阈值的仓库，再按当前总 Star 降序；总共为 `stars:>1000`。每页 24 条，可继续翻页。它实际仍是“新建窗口 + 总 Star”榜，不表示区间内新增 Star，也不等同于 GitHub Trending；如果要让榜单内容严格符合“区间涨星”，需要另行更换数据源或查询口径。
- **总共范围**：GitHub Trending 只有每日/每周/每月，没有“总共”榜。在“仓库趋势榜”来源选“总共”时会显示说明，并提供“切换到区间涨星榜”的入口，不会把总共静默成月榜；“区间涨星榜”的总共继续使用旧的 `stars:>1000` 查询。
- Trending 网页请求不携带 API Accept、`X-GitHub-Api-Version` 或 GitHub token，也不额外逐仓库调用 REST API；匿名访问的是 `github.com/trending` 页面。
- 加载更多不会跳回顶部：加载下一页时不再用 `onStart` 发出空列表占位；已有卡片在新页数据到达前保持显示，列表与滚动位置不会被空态销毁重建。发现页和搜索页的同一问题一并修复。

## README 展示与封面

- 详情页 README 由原生 Compose 渲染（CommonMark + GFM 表格/删除线），并用纯 Kotlin 预处理器支持常见 README HTML：`<p>`/`<div>`/`<center>`、`<h1>`–`<h6>`、`<a>`、`<img>`、`<picture>`、`<details>`/`<summary>`、`<br>`、`<b>`/`<strong>`、`<i>`/`<em>`、`<code>`/`<pre>`、列表、表格、引用、`<hr>` 等；`<script>`/`<style>`/`<svg>`/`<iframe>` 等整段丢弃，不执行脚本、不使用 WebView。居中/宽度/颜色等排版属性会简化为常规文本流，HTML 只做语义降级。
- README 中的相对图片地址与 GitHub raw 绝对图片地址统一解析到 jsDelivr CDN（`https://cdn.jsdelivr.net/gh/{owner}/{repo}@{branch}/{path}`），因为 `raw.githubusercontent.com` 在部分网络会被 DNS 污染或阻断（本环境模拟器解析到 127.0.0.1）。已缓存的历史 raw 封面地址也会在图片请求时自动改写到 CDN。非 https 或加载失败的图片回退 alt 文本，不影响正文阅读。
- 仓库封面：README 加载并写入缓存时，优先使用其中第一张**非徽章**图片更新封面——Markdown `![]()` 或 HTML `<img>` 按出现顺序提取，相对路径自动解析，代码块/行内代码内的图片不计入；`shields.io`、badgen、codecov、GitHub workflow 等徽章会跳过。列表不会后台预取 README，因此尚未打开过的仓库卡片先显示渐变 + 首字母占位；打开详情加载 README 后，封面会随缓存更新。README 没有可用图片时保持原逻辑（`coverUrl` 为空则用渐变 + 首字母兜底）。
- 中文 README 优先：获取 README 时先读取仓库根目录文件列表，优先选择简体中文版（`README.zh-CN.md`、`README_CN.md`、`README_zh.md`、`README_zh-CN.md` 等），其次繁体中文版（`README.zh-TW.md`、`README_zh-Hant.md` 等），最后才是默认 README（`README.md` 等）；`README.ja.md` 等非中文语言变体忽略。根目录没有可识别 README 时回退 GitHub `/readme` 接口，保留 `.github/`、`docs/` 等位置；仅根目录中的中文 README 会被自动识别。
- README 按需加载：列表只取仓库元数据，不后台预取 README；进入详情时调用 `refreshReadme`（无缓存、超过 24 小时或仓库有更新时抓取），正文写入 `readme_cache`（最多 300,000 字符 / 512 KiB），不保存 README 的原始 URL（图片地址在渲染时由 `owner/repo/branch` 解析）。AI 速览页面只读本地已生成的速览，不会为了打开页面而补拉 README；只有用户点击“开始分析”时，若 README 尚未加载才会先补拉一次，随后计算缓存键或生成。重新分析会强制刷新 README，再用当前配置绕过缓存重新生成。
- 译文按章节懒翻译：切到“译文”后不整篇请求，只对滑入可见/预取范围的分块逐块调用当前引擎（AI 或本地）；已译分块按内容 hash 与引擎/模型/provider 等维度缓存，未译/翻译中/失败时继续显示原文；失败块只有点击“重试本段”才重新请求。AI 引擎通过占位符保护代码块、行内代码与链接地址；本地引擎只把自然语言片段交给 NMT，Markdown/HTML 结构与其余内容按原样保留（详见上节）；超长章节只在结构之外的空行拆分（目标上限约 6000 字，单个不可拆块可超过）。README 换版时页面上的旧译文状态清空并取消在途块请求，内容未变的块可复用磁盘缓存。
- 图片预加载：列表加载后用 Coil 预取封面和作者头像（`https://github.com/{login}.png`，重定向到 GitHub 头像服务）；详情页作者头像使用同一地址，列表里的作者页与作者搜索结果也会预取已显示的头像。

## 收藏与更新提醒

- 底部导航“收藏”的角标表示**本地收藏或 GitHub Star 中有更新的仓库数量**（同一仓库只计一次）；没有更新时不显示。
- 打开一条有更新的仓库详情后，该仓库标记为已读，角标自动减 1，列表中的“有更新”红点也同步消失；之后更新检查发现新的 commit 或 README 变化时会重新标记为有更新，角标再加 1。
- 更新检查在进入/刷新收藏页时进行（受 30 分钟新鲜期限制）；首次检查只建立基线，不会把所有项目都标成“有更新”。
- 收藏页刷新时只在顶栏右上角显示加载状态；下拉刷新仍可用，但中间不再重复显示加载标志。手动刷新成功且当前来源存在“有更新”项目时，顶部会短暂提示“发现 N 个有更新的项目”；进入页面的自动检查不弹这个提示。

## 返回手势

- 已显式关闭 Android 的预测性返回预览（`android:enableOnBackInvokedCallback="false"`）：从屏幕边缘滑动时，松手后才执行返回，不会在拖动过程中提前切页，以兼容小米等系统的全面屏手势。返回键、抽屉与对话框仍走原有返回逻辑。

## 离线与演示数据

- 真实数据来自 GitHub；打开过的信息流、仓库、README 与成功生成的 AI 结果会缓存到 Room，离线时继续显示最近缓存，并标注缓存/离线状态。
- 清理缓存不会删除本地收藏、隐藏、历史、Star 状态与设置；清除个人数据会删除本地用户数据、设置、凭证和图片缓存。
- **Release 构建不内置虚构业务数据。** Debug 构建在“我的”里提供“载入演示数据/清除演示数据”入口，使用 V2 原型的 14 个样例项目，便于无网络/无凭据时查看全部界面状态。
- 本地翻译的语言包保存在应用专属存储，清除缓存不会删除语言包；清理缓存会清除本地/AI 译文缓存，但保留语言包与设置。卸载应用会移除语言包。

## 数据与隐私

- 云备份与设备迁移已关闭；Manifest 只申请 `INTERNET`，禁止明文 HTTP。
- 本地数据表与约束见数据库设计；清理缓存与个人数据的边界由测试守护。
- Token/Key、README 原文与 Prompt 不写入日志；AI 输出只作为文本渲染，不执行其中任何内容，也不能触发 Star 等写操作。
- README 图片由 jsDelivr（`cdn.jsdelivr.net`）第三方 CDN 提供；应用只向该 CDN 发起图片 GET 请求，不发送 Key、Token 或本地数据。
- 本地翻译在设备上完成，不上传 README 文本；仅下载语言包时与 Google Play 服务 / Google 模型分发服务通信。使用 AI 翻译时，README 文本按 AI 既有规则发送给用户配置的服务商。
- 网络设置里的代理主机/端口作为普通设置项保存在本机，仅用于本 App 的 OkHttp 请求；不支持代理认证，不影响系统代理。
- 当前版本不提供跨设备同步、自建后端、Git 客户端操作、Issue/PR/Follow、多账号或后台轮询。
