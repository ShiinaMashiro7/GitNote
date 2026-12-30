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

- **发现与推荐**：推荐与 6 个主题分类共用本地推荐算法，在 type 限定的候选中按收藏、Star 与浏览画像排序；主页顶部的频道可编辑（“推荐”固定首位，最多再显示 4 个频道），设置里另有独立的“喜好设置”限定“推荐”范围（最多 4 个）；每页 24 条、一次装填 8 页原始候选（192 条）进内存队列、逐页临时拼接，持续追加直到 GitHub 没有下一页，下拉刷新整页恢复为 24 条；支持离线缓存，以及只影响推荐的长按“不感兴趣（可撤销）”。推荐卡片会标出真实的推荐理由。另有仓库与作者搜索、作者主页及其仓库列表。
- **热门榜单**：GitHub Trending 网页榜（今天 / 七天 / 三十天）与按创建时间筛选的升星榜。
- **README 阅读**：CommonMark + GFM 表格/删除线、常见 HTML 语义降级、中文 README 优先，图片和封面通过 jsDelivr 加载。
- **AI 速览**：使用用户自己的 OpenAI 兼容服务；本地结果优先展示，后台核对 README 版本，可手动重新分析并显示 Token/费用用量。
- **翻译**：可按章节懒翻译 README，也可预翻译仓库描述；默认使用 Google ML Kit 本地端侧翻译（英文 ↔ 简体中文），可在设置中切换为 AI 翻译。点击“译文”前会检查当前引擎依赖，缺少 AI Key 或简体中文语言包时直接提示无法翻译并停留在原文。
- **收藏与历史**：本地收藏、GitHub Star、最近看过、隐藏项目和更新提醒。
- **GitHub 账号**：设备码授权（Device Flow），只申请 `public_repo`，访问令牌保存在 Android Keystore 保护的本地存储中。
- **隐私**：无自建后端、无 WebView、无跨设备同步；缓存与个人数据可分别清理。

## 推荐算法

0.0.2 起，“推荐”和“AI 工具 / 效率 / 生活 / 设计 / 开发 / 趣味”使用同一套本地推荐算法。它不调用模型，不接入推荐服务，也不上传画像；所有候选都来自现有的 GitHub Search API。

核心边界只有一条：

> **type 是硬范围，画像只决定这个范围内怎么排序。** 每次请求都必须带 type 对应的 GitHub topic，不会为了凑数去查询无关类型，也不存在没有 type 的“探索查询”。

### 查询范围

每个分类先发送一条基础查询（GitHub Search `GET /search/repositories`，不传 `sort`，使用 GitHub best-match）：

| 分类 | `q` 中的 type 限定 | 最低 Star |
| --- | --- | --- |
| AI 工具 | `topic:ai` | > 200 |
| 效率 | `topic:productivity` | > 100 |
| 生活 | `topic:lifestyle` | 不设下限 |
| 设计 | `topic:design` | > 100 |
| 开发 | `topic:developer-tools` | > 200 |
| 趣味 | `topic:fun` | > 50 |

每条查询都会追加 `archived:false fork:false`。例如 AI 工具实际发送的是：

```text
topic:ai stars:>200 archived:false fork:false
```

“生活”的候选在高星门槛下过少，因此在 type 配置里直接取消了星标下限，而不是运行时改查其他 topic。

“推荐”不是单独的类型，而是**用户画像中出现过的 type 的并集**：某个仓库带有哪些内置 type 的 topic，就把它的信号权重累加给对应 type；只有权重大于 0 的 type 才会进入推荐。自动推断最多取权重最高的 4 个 type；冷启动或信号无法映射到任何内置 type 时，回退到默认 4 个（AI 工具、效率、设计、开发）。设置里“喜好设置”非空时，它直接作为“推荐”的硬范围（最多 4 个），不再看画像类型权重。分类频道只取单个 type，排序仍使用同一份画像。

当前的查询策略是**每个 type 只发它的基础查询**，画像只参与排序，不额外拼接 `language:` / 主题交叉查询。这样可以避免画像条件让查询过窄，把本来有内容的 type 误判为稀疏；后续如需扩展查询变体，也应先看基础查询的可用候选。

### 本地画像

画像在每次新建推荐会话时从本机数据即时计算，不单独落库，也不会上传。原始信号本身已经持久化：收藏、GitHub Star 和浏览历史保存在 Room，“不感兴趣”的仓库 ID 保存在 DataStore Preferences。

| 信号 | 权重 |
| --- | --- |
| 本地收藏 | `4.0` |
| GitHub Star | `3.0` |
| 浏览历史 | `(1 + min(ln(1 + viewCount), 1.5)) × 0.5^(距上次浏览天数 / 30)` |
| 明确“不感兴趣” | `-0.75`（负向信号） |

同一仓库同时命中多项信号会累加；浏览历史超过约 30 天权重减半，只作为弱信号。隐藏仓库和“不感兴趣”的仓库不进入画像的正向信号，也不会被推荐；后者的主题、语言与 type 还会以 `-0.75` 的轻微负向权重参与聚合，多次拒绝相似项目会逐步降低同类内容的权重。若某个 type 的净权重不再为正，它会退出“推荐”的范围（分类 tab 仍可直接查看），但不会删除任何收藏、Star 或历史。

从带权信号里提取：

- **主题**：仓库的 `topics` 按信号权重累加，取权重最高的 8 个；
- **语言**：仓库的主要语言按权重累加，取最高的 3 种；
- **type**：仓库的 topic 命中内置 type 的 topic（如 `android` 不会命中内置 type，`ai` 会命中 AI 工具），累加权重。

信号来源目前是收藏、已同步的 GitHub Star、浏览历史，以及明确“不感兴趣”带来的负向信号；最近搜索词和备注不参与画像。设置里“喜好设置”选择的类型不改变画像权重，只作为“推荐”的候选范围；主页顶部频道数组只控制 tab 的可见性和顺序，不参与任何推荐计算。自定义 topic 尚未作为画像输入。

### 排序公式

对每个 type 的候选池分别排序。各分量都限制在 `0..1`：

```text
topicScore      = clamp(候选命中的画像 topic 权重和 / (画像最高 topic 权重 × 3), 0, 1)
languageScore   = clamp(候选语言权重 / 画像最高语言权重, 0, 1)
qualityScore    = ln(1 + stars) / ln(1 + 1,000,000)
freshnessScore  = 0.5^(max(now - pushedAt, 0) / 180 天)
```

有画像信号时：

```text
score = 0.50 * topicScore + 0.25 * languageScore
      + 0.15 * qualityScore + 0.10 * freshnessScore
```

冷启动没有信号时：

```text
score = 0.65 * qualityScore + 0.35 * freshnessScore
```

因此主题匹配优先于语言匹配，语言匹配优先于总星数；主题与语言权重按画像内最高权重归一化，星数不会绝对主导。每次新建会话还会把**上一轮会话展示过的仓库**作为降权项传入，这些候选不直接排除，但得分减 `0.45`，让新会话优先出现新内容；同一会话内的后续分页则直接排除本会话已展示过的仓库。

进入排序前会做这些过滤：只接受 `repo.id > 0`、未归档；排除已收藏、已 Star、已隐藏、已明确“不感兴趣”；按 `repo.id` 去重（不使用仓库名，仓库会改名）。候选少于 24 条时不会补入无关类型，宁可推荐页内容少一些。

### 固定条数、缓存优先与批取数（持续加载）

发现页每张卡片在写入 Room 前先经过画像排序；界面每页固定展示 24 条，取数按“批”进行以控制接口调用：

- **类型数上限 4**：设置里喜好非空时，只取选中的类型（最多 4 个）；未设置时按画像推断，取权重最高的前 4 个；冷启动用默认 4 个（AI 工具、效率、设计、开发）。因此“推荐”每页最多向 4 个 type 发请求。
- **每页配额均分**：每页 24 条按 type 数量分。n=1 → 24，n=2 → 12，n=3 → 8，n=4 → 6；余数按 type 顺序各加 1。配额始终按页生效，不跨页累计权重、也不按画像给 type 加权；某个 type 稀疏时用其他已选 type 的剩余候选补齐，补不满就继续取，直到凑满 24 条或所有 type 都真正取完。
- **8 页原始候选队列（临时拼接）**：一次装填 8 页配额：每个 type 取 `每页配额 × 8` 条原始候选，共 192 条（n=4 时每类 48 条、4 个请求；n=2 每类 96 条、2 个请求；n=1 每类 192 条超过 `per_page` 上限 100，拆成两次 96 条请求）。每次需要展示一页时，再从队列里按配额/画像排序临时拼出 24 条；队列装填时不预先组装页面。
- **进入与追加**：进入时先装填 8 页队列并取 1 页展示为 24 条，队列剩 7 页；每次上滑触底只取 1 页追加（24 → 48 → 72…），队列剩 6、5… 页；队列 8 页全部消耗后，继续触发才重新装填 8 页，并仍只取 1 页追加。队列非空时，加载更多和下拉刷新都不联网。
- **一手势一触发**：底部加载由触底锁控制——开始新的一次拖动/惯性滑动后才允许自动加载，到达底部最多加载一页；追加新页会让列表变长、`nearBottom` 变成 false，但这不会重新武装，所以同一次滑动即使继续滑过新追加的 24 条再次到底，也不会自动连加。加载完成后必须等本次滑动结束、下一次手势开始，才允许加载下一页。内容不足一屏时页脚保留“加载更多”按钮作为手动兜底。
- **下拉刷新**：从队列取下一组 24 条（差异项）**替换**整个主页，列表回到正好 24 条并滚动到顶部，同时重置触底锁；不追加到旧列表。队列为空时先装填 8 页再取一页；只有当前会话所有 type 的候选与后续页全部用完，才重建会话、重新读取收藏/Star/历史计算画像，受 10 秒冷却限制。成功后提示“已刷新”。
- **不设累计上限**：不再有 16 页 / 384 条限制，列表可一直追加，直到 GitHub 各 type 没有下一页；实际天花板是 GitHub Search 每个查询前 1000 条（4 个 type 约 4000 条）。内部仅有 168 页安全保护，正常使用到不了。只有所有 type 都耗尽时最后一页才允许少于 24 条，并在页脚显示“已经到底了”。
- **切 tab 保留**：每个频道 tab 在 ViewModel 内存中保存已加载页数、列表和是否还有更多；切走再回来直接恢复，候选队列（在仓库层按 tab 保存）继续使用，不会清空重取。首次访问的 tab 才走第 1 页加载。
- **增量订阅**：当前 tab 的每一页单独订阅 Room；加载更多只新增新一页的订阅并把该页 24 条追加到列表，不重新订阅 1..N 页，也不整表替换。下拉刷新成功只保留第 1 页，并取消第 2..N 页的订阅、丢弃旧页数据，列表严格回到 24 条。
- **旧页失效**：下拉刷新把新一页写回第 1 页后，刷新前的第 2..N 页磁盘缓存不能在后续加载更多时被命中，必须从当前队列临时拼接；已经展示的前缀页也不会被新的取数覆盖。
- **排序**：每个 type 内部按画像分数排序后取本页配额；主题 0.50、语言 0.25、质量 0.15、新鲜度 0.10，冷启动时质量 0.65、新鲜度 0.35，上一轮会话展示过的仓库减 0.45。不是先把所有候选取回后按总分全局排名，而是每次从队列临时拼页时流式排序。
- **候选不足**：某个 type 某次取回可用候选少于本次请求量（过滤已收藏/Star/隐藏/归档/重复后），或 GitHub 已没有下一页，就在当前会话标记该 type 为 exhausted。本页不足 24 条时继续从其他未耗尽 type 装填/补齐，绝不请求无关 type；只有所有 type 都耗尽才允许尾页少于 24 条。
- **进程重启**：内存队列丢失后，如果磁盘页缓存仍有效则只复用第 1 页（不联网），并按持久化的“不感兴趣”剔除已拒绝仓库、补算推荐理由；继续加载更多时不会读取刷新前留下的第 2..N 页，而是从请求的新一页开始新建续接会话（排除已展示仓库），只写新页、不重写已经展示的第 1..N 页。这样既不会混入旧批次，也不会在追加时把用户正在看的列表整体替换、跳回顶部。
- 页面上不再有“换一批”按钮和顶部排序说明；上滑到底加载更多，下拉刷新整页回到 24 条。

### 推荐理由标签

发现页每张卡片的封面左上角会显示一个浅色理由标签，文案只复述排序里真正命中的依据，不使用“与你收藏相似”这类无依据的说法：

1. 命中最强的正向 topic 权重：直接显示主题标签 `X`（如 `AI`、`Android`、`机器学习`）；
2. 没有主题匹配但命中正向语言权重：直接显示语言标签 `Kotlin`、`Python`；
3. 只命中分类：直接显示来源分类（`AI 工具`、`效率`、`设计` 等）；冷启动没有画像时，“推荐”里来自哪个 type 就显示该分类；
4. 以上都没有：`探索发现`（冷启动下按质量与新鲜度排序）。

只使用正权重：被“不感兴趣”拉成负权重的主题/语言不会成为理由。理由与卡片一起由仓库层生成；搜索、热门、收藏、Star 等列表不显示推荐标签。标签只存在内存中，进程重启后从磁盘页缓存恢复卡片时会按当前画像重新计算，不额外持久化。

### 主页频道与设置里的“喜好设置”（两套独立的有序数组）

主页和设置维护两套互不影响的有序数组，共用同一个**上下穿梭框**编辑器 [CategoryPickerDialog.kt](app/src/main/kotlin/com/gitnote/app/core/designsystem/components/CategoryPickerDialog.kt)：

- 上半区“已选”：一个一个竖排的标签，按当前数组顺序显示；**点击标签移回下方待选区**；
- 下半区“可添加”：未选标签竖排，点击“添加”移到上方末尾；达到上限后整块置灰不可点；
- **按住已选标签拖动可调整顺序**（有触感反馈，松手即更新草稿，点“保存”才持久化）；
- 已选数量显示“已选 n/上限”，达到上限时提示“最多选择 N 个”；
- 保留“恢复默认/恢复自动”和取消/保存；仓库层/存储层会再次做去重、过滤“推荐”、数量上限校验。

**主页频道数组**（`homeChannels`，DataStore 键 `home_channels_json`）

- 控制主页顶部显示哪些频道、按什么顺序显示；**“推荐”永远固定第一位，不可删除，也不存入这个数组**。
- 最多 **4 个**频道（加上“推荐”共 5 个），不能含“推荐”、不允许重复；有序，可在穿梭框里按住拖动排序。
- 主页 tab 栏最后方是“编辑”入口（滑到 tab 栏末尾即可看到）；点开“编辑频道”可添加、移除、拖动排序、恢复默认。默认频道是 AI 工具、效率、设计、开发；显式清空后主页只保留“推荐”（`[]` 会持久化为空数组，不会回退默认）。
- 只改 UI 的 tab 可见性/顺序，不改变推荐范围、排序或缓存；在主页“推荐”页编辑频道不触发重新取数。如果正在浏览的频道被移除，会切回“推荐”。

**设置里的喜好数组**（字段 `selectedInterests`，DataStore 键 `selected_interests_json`）

- “我的”页偏好设置区新增“喜好设置”入口；点开同一个穿梭框（有序、最多 **4 个**，空表示自动推断），同样支持点击穿梭与按住拖动排序，顺序会持久化。
- 非空时是“推荐”的类型硬范围：只在这些类型里取候选；类型顺序沿用用户排序（类型迭代/配额余数与回退时按该顺序），但**当前类型之间仍然均分配额**，不按排序加权；画像权重仍决定同一类型内的排序/理由。为空时按画像自动推断（最多前 4 个 type；冷启动默认 4 个）。
- 只作用于“推荐”；直接点任一频道仍按该频道类型浏览，不受喜好限制。保存后丢弃旧推荐会话和“推荐”旧磁盘页缓存；当前停在“推荐”会立即重建第 1 页；停在频道 tab 时不会打断当前页面，下次回到“推荐”再强制重建。
- 退出登录、清理缓存不会清空频道/喜好；清除个人数据会同时清空两者（频道恢复默认、喜好恢复自动）。未知/损坏的存储值会被忽略，数量超限时由仓库层/存储层统一截断并去重。

### 仓库卡片交互：无三点，长按弹框

- 发现页（推荐与各频道）卡片封面上不再显示“更多（三点）”按钮；封面、标题/描述区域支持**长按**。
- 长按后弹出“不再推荐这个仓库？”确认框，显示仓库名，操作是“不感兴趣”或“取消”；确认后走原有负反馈流程，并在底部 Snackbar 提供“撤销”。
- 作者、书签、AI 速览仍是独立点击区域，长按它们不会误触弹框；搜索、热门、收藏、Star 等其他列表目前不提供长按不感兴趣操作。

### 稀疏与异常

- 每个 type 取回一页后，先过滤已收藏、已 Star、已隐藏、归档和会话内重复的仓库。**可用候选少于该 type 本次请求配额，或 GitHub 已没有下一页**，就把该 type 在当前会话标记为 exhausted：不再翻它的下一页，也不会继续为它发画像变体查询（当前版本本来也没有变体查询）。分类页因此会自然停在“内容较少”的结果上。
- 0 条结果是空状态，不是错误；例如一个不存在的 topic 也可能返回 HTTP 200 和 0 条。
- `incomplete_results=true` 不视为稀疏：本次刷新/加载更多按失败处理并保留旧列表，等待用户重试。
- GitHub 的 403/429 仍映射为现有的 `RateLimited`：保留已缓存内容并给出重试入口。客户端只额外对手动新会话做 10 秒冷却，没有按 tab 分别计数。

### 当前版本的边界

画像只使用本机收藏、GitHub Star、浏览历史和“不感兴趣”负反馈；设置里的“喜好设置”只限定“推荐”的候选类型，不改变画像权重；主页频道数组只控制 tab，不参与推荐计算。自定义 topic / 自定义频道名称尚未实现。推荐理由只是卡片上的短标签，没有单独的“为什么推荐”详情页。画像不持久化成单独的表，而是由这些已持久化的原始数据即时计算。推荐没有接入 AI、外部推荐服务或用户上传的兴趣词。

## 技术栈

- 单 Activity、单 `app` 模块，`com.gitnote.app`，minSdk 26 / compileSdk 36 / targetSdk 36。
- Kotlin 2.3.20、Jetpack Compose、Material 3、Navigation Compose。
- Room 2.8.5 + KSP、DataStore Preferences。
- OkHttp、kotlinx.serialization、Coil、CommonMark、Google ML Kit Translate。
- Gradle Wrapper 9.3.1、Android Gradle Plugin 9.1.1、JDK 21（Gradle 运行时与 Kotlin 工具链，应用字节码目标为 Java 17）。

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

镜像固定 Android cmdline-tools 24.0、platform 36、build-tools 36.0.0 和 JDK 21。宿主的 Android SDK 配置不会覆盖容器内路径，也不会写回宿主文件；镜像中不包含任何配置值或密钥材料。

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

需要 JDK 21（Gradle 运行时与 Kotlin 工具链；应用仍按 Java 17 字节码编译），以及 Android SDK platform 36、build-tools 36.0.0。Android SDK 路径通过 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 或本地 `local.properties` 的 `sdk.dir` 指定。

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleRelease
```

## 测试

- JVM 单元测试：`./gradlew :app:testDebugUnitTest`，覆盖仓库、缓存、网络解析、翻译、状态机与 ViewModel。
- 数据库 / 仓库仪器测试：`./gradlew :app:connectedDebugAndroidTest`，需要已连接的模拟器或真机。
  - 仓库测试用本地 `MockWebServer` 校验推荐固定 24 条、缓存复用、旧分页失效、兴趣范围、Star 全量同步与设置持久化；debug 构建通过 `src/debug/res/xml/network_security_config_debug.xml` 只对 `localhost` / `127.0.0.1` / `10.0.2.2` 放开明文 HTTP，release 仍为 `usesCleartextTraffic=false`。
  - 设置类仪器测试会在测试设备上重置应用的本地设置（包括首次启动引导）；真机/模拟器调试数据请用独立设备或测试后重新设置。
- 容器负责编译、JVM 测试、lint 和打包；设备测试需要模拟器或真机环境。

## 文档

- [Android 实现说明](docs/ANDROID-IMPLEMENTATION.md)：模块结构、数据层、网络与构建约定。
- README 展示用的实机截图位于 [`docs/screenshots/`](docs/screenshots/)；产品设计稿、参考 demo 等本地素材不进入版本库。

## 许可证

除另有说明外，本仓库中的项目源代码、文档、图标与截图采用 [Apache License 2.0](LICENSE) 授权，Copyright 2026 ShiinaMashiro7。

- [LICENSE](LICENSE)：Apache-2.0 完整文本
- [NOTICE](NOTICE)：项目版权与归属声明
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)：主要第三方依赖及其许可证；其中 Google ML Kit Translate 适用 Google 的 ML Kit Terms of Service，不属于 Apache-2.0 授权范围。

## 版本更新列表

- **0.0.2**：新增本地个性化推荐算法。推荐与六个分类统一使用 type 限定查询，按收藏、Star、浏览历史及“不感兴趣”反馈排序；移除顶部说明与“换一批”，每次推荐只取固定的 24 条并缓存优先，下拉刷新取下一批；主页顶部 tab 末尾新增“编辑频道”入口，设置新增独立的“喜好设置”，两者复用同一个上下穿梭框并分别维护有序频道数组与喜好数组（各最多 4 个，支持点击穿梭、按住拖动排序）；推荐冷启动/自动推断最多使用 4 个 type；进入时一次装填 8 页原始候选（192 条）进内存队列，每次临时拼接一页 24 条，上滑一次只追加一页，下拉刷新整页恢复为 24 条并回顶部，切 tab 保留队列与已加载页；仓库卡片移除三点按钮，改为长按弹框确认“不感兴趣”；卡片增加主题/语言/分类/探索等真实推荐理由标签；统一“不感兴趣”菜单、刷新成功等 Snackbar 的浅色主题；“不感兴趣”可撤销并持久化，进程重启后仍从缓存中过滤。修复登录 GitHub 后 Star 列表超过 24 个时同步失败的问题；修复加载更多时列表被整体替换/跳回顶部：触底锁改为一次手势最多自动加载一页，加载更多只增量订阅并追加新页，刷新只保留第 1 页，进程重启或会话续接不再混入旧批次页面、也不重写已展示的页。
- **0.0.1**：初始版本，支持 GitHub 项目发现与搜索、README 阅读、AI 速览与翻译、收藏 / Star / 历史记录等基础功能。
