# GitNote

GitNote 是一款 Android GitHub 项目发现与阅读应用。它提供主题频道、仓库与作者搜索、README 阅读、AI 速览、README 翻译、本地收藏、浏览历史、GitHub Star 同步和版本更新提示。

- [下载最新版本](https://github.com/ShiinaMashiro7/GitNote/releases/latest)
- [查看全部版本说明](https://github.com/ShiinaMashiro7/GitNote/releases)
- [Android 实现说明](docs/ANDROID-IMPLEMENTATION.md)

最低支持 Android 8.0。大多数手机选择 `arm64-v8a`，无法确认架构时选择 `universal`。

## 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/01-discover.png" width="260" alt="发现页"><br><sub>发现页</sub></td>
    <td align="center"><img src="docs/screenshots/02-hot.png" width="260" alt="热门页"><br><sub>热门榜单</sub></td>
    <td align="center"><img src="docs/screenshots/03-detail-readme.png" width="260" alt="README 阅读"><br><sub>README 阅读</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/04-ai-overview.png" width="260" alt="AI 速览"><br><sub>AI 速览</sub></td>
    <td align="center"><img src="docs/screenshots/05-readme-translation.png" width="260" alt="README 翻译"><br><sub>README 翻译</sub></td>
    <td align="center"><img src="docs/screenshots/06-profile.png" width="260" alt="我的页面"><br><sub>我的页面</sub></td>
  </tr>
</table>

## 功能

### 发现与主题

- 发现页包含推荐页和可编辑的主题频道。
- 当前内置 27 个主题，每个主题绑定一个英文 GitHub Topic。
- 主题名称可以显示中文，自定义主题需要填写英文 Topic 才能用于 GitHub 搜索。
- 首页频道和「我的 → 喜好设置」共用主题目录，但分别保存两个有序数组。
- 首页频道可以显示任意数量，推荐喜好最多选择 4 个。
- 频道栏滑到最右侧后，可以通过三横线入口添加、删除和拖动排序。
- 标签编辑器支持自定义中文名称、英文 Topic 和翻译按钮。

### 仓库浏览

- 每页最多展示 24 个仓库。
- 下拉刷新使用候选队列中的下一组仓库，并替换当前列表后回到顶部。
- 滑动到列表底部时一次最多追加一页，继续加载需要新的滑动或点击页脚按钮。
- 切换频道会保留当前频道的已加载页面和候选队列。
- 发现页右下角提供回到顶部按钮。
- 发现卡片支持长按隐藏，隐藏记录与详情页的隐藏操作共用。
- 已隐藏仓库可以在「我的 → 已隐藏项目」中恢复。

### 热门、搜索与作者

- 热门页提供 GitHub Trending 的今天、七天和三十天榜单。
- 另有高星仓库榜，按创建时间过滤后按总 Star 排序。
- 搜索支持仓库和作者，保留最近搜索记录。
- 作者页支持仓库排序、语言筛选和作者内搜索。

### README、AI 与翻译

- README 使用 CommonMark、GFM 和 Compose 原生渲染。
- 获取 README 时优先简体中文，其次繁体中文，最后回退默认 README。
- 图片和封面使用安全的 HTTPS 地址，并将 GitHub 图片地址转换为 jsDelivr CDN。
- AI 速览使用用户自己的 OpenAI 兼容服务，可配置端点、模型和 API Key。
- README 翻译支持按章节懒翻译，失败章节只在用户点击重试时再次请求。
- 本地翻译使用 Google ML Kit，支持英文和简体中文互译。
- 使用本地翻译前需要下载简体中文语言包。
- 点击「译文」前会检查 AI Key 或本地语言包，缺少依赖时停留在原文并显示明确提示。
- 仓库描述翻译默认关闭，只翻译 description，不修改仓库数据。

### 收藏、账号与隐私

- 收藏、浏览历史、隐藏项目和搜索记录保存在本机。
- 可选使用 GitHub Device Flow 登录，同步公开仓库 Star。
- GitHub Token、刷新 Token 和 AI API Key 保存在 Android Keystore 中。
- 应用没有自建后端、WebView、跨设备同步、多账号和后台轮询。
- 清理缓存保留收藏、历史、隐藏、Star、设置和凭证。清除个人数据会清除这些数据并退出账号。

## 发现页取数与推荐逻辑

当前版本已经移除了内置标签的 Star 门槛、自动猜测喜好、本地画像排序和推荐理由。标签只负责确定 GitHub 查询范围，GitHub 返回顺序就是候选顺序。

### 查询规则

普通主题频道使用该主题绑定的英文 Topic：

```text
topic:<english-topic> archived:false fork:false
```

例如设计主题的查询是：

```text
topic:design archived:false fork:false
```

推荐页有两种情况：

- 设置里选择了喜好时，只查询选中的 Topic，最多 4 个。
- 喜好为空时使用综合查询 `archived:false fork:false`，不再从收藏、Star 或浏览记录自动猜主题。

每个查询使用 GitHub Search 的 `best-match` 顺序。程序只会过滤无效仓库、归档仓库、已收藏仓库、已 Star 仓库和隐藏仓库，不会额外加入无关主题，也不会设置标签专属的 Star 下限。

### 候选队列

- 一次装填最多 8 页原始候选，总目标为 192 条。
- 推荐选择多个 Topic 时，24 条页面配额按选择数量均分。
- 某个 Topic 候选不足时，使用其他已选 Topic 的剩余候选补齐。
- 候选队列有剩余时，加载下一页和下拉刷新都优先使用内存内容。
- 队列耗尽后才继续请求对应查询的下一页。
- GitHub Search 单个查询最多读取前 1000 条结果。
- 所有查询都耗尽后，尾页才允许少于 24 条。

### 缓存与进程重启

- 每个频道的 Room 页面独立缓存，界面按页订阅。
- 加载更多只新增新页面的订阅，不替换已经显示的前缀页面。
- 下拉刷新成功后只保留第一页，并丢弃旧的后续页缓存。
- 进程重启只复用有效的第一页缓存。后续页面重新请求，并排除已经展示的仓库。
- 已隐藏仓库会从缓存页面中过滤，旧版本保存的「不感兴趣」记录会在启动时迁移为隐藏记录。

### 主题编辑数据

主页频道和推荐喜好使用两组独立数组：

- `homeChannels` 保存主页顶部显示的频道和顺序。
- `selectedInterests` 保存推荐页使用的 Topic，最多 4 个。
- `customTags` 保存自定义标签目录，包含中文显示名称和英文 Topic。
- 推荐页留空表示综合查询，不会自动推断兴趣。

## 项目结构

```text
app/src/main/kotlin/com/gitnote/app/
├── app/                          AppContainer、根导航、类型安全路由
├── core/common/                  AppResult、AppError、缓存键、查询规则
├── core/model/                   仓库、README、作者、账号、AI、设置模型
├── core/network/                 HTTP 代理与网络规则
├── core/designsystem/            Compose 主题、组件、Markdown 渲染
├── core/update/                  更新清单模型和更新检查器
├── domain/repository/            GitNoteRepository 接口
├── data/local/                   Room 数据库、DAO、缓存和更新状态
├── data/remote/github/           GitHub REST、Device Flow、Trending
├── data/remote/ai/               OpenAI 兼容客户端
├── data/translation/             ML Kit 和 Markdown 翻译器
├── data/repository/              DefaultGitNoteRepository
├── preferences/                  DataStore 设置存储
├── security/                     Android Keystore 凭证存储
└── feature/                      各页面、ViewModel 和 UI 状态
```

项目使用手写 `AppContainer`，没有引入 Hilt。应用采用单 Activity、单 `app` 模块和 Navigation Compose 类型安全路由。

## 从源码构建

### 容器构建

安装 Docker 后可以直接构建，不需要宿主机安装 JDK 或 Android SDK：

```bash
# Debug APK
./scripts/container-build.sh debug

# 本地签名 Release APK
./scripts/container-build.sh release

# JVM 单元测试
./scripts/container-build.sh test

# Android Lint
./scripts/container-build.sh lint

# 测试与 Lint
./scripts/container-build.sh check

# 执行任意 Gradle 参数
./scripts/container-build.sh gradle :app:assembleDebug --info
```

产物位于 `app/build/outputs/`。Debug 和 Release 都会生成 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 和 `universal` APK。

容器固定使用 Android platform 36、build-tools 36.0.0 和 JDK 21。应用字节码目标为 Java 17。

### 本机配置

复制配置模板：

```bash
cp local.properties.example local.properties
```

常用配置如下：

| 配置 | 作用 |
| --- | --- |
| `sdk.dir` | 本机 Android SDK 路径 |
| `gitnote.githubClientId` | GitHub Device Flow 的公开 Client ID |
| `gitnote.versionName` | 本地构建的版本名称 |
| `gitnote.versionCode` | 本地构建的版本号 |
| `gitnote.updateManifestUrl` | 应用更新清单地址 |
| `gitnote.releaseStoreFile` | Release 签名密钥库路径 |
| `gitnote.releaseStorePassword` | Release 密钥库口令 |
| `gitnote.releaseKeyAlias` | Release 密钥别名 |
| `gitnote.releaseKeyPassword` | Release 密钥口令 |

`local.properties` 已被 Git 忽略，不应提交。容器构建也可以使用环境变量覆盖配置。

```bash
GITNOTE_VERSION_NAME=0.0.3 \
GITNOTE_VERSION_CODE=3 \
./scripts/container-build.sh release
```

### 更新清单

根目录的 [`update.json`](update.json) 保存当前版本、更新日志、Release 地址、各 ABI 下载地址和 SHA-256。应用通过 `BuildConfig.UPDATE_MANIFEST_URL` 读取它。

构建时可以使用：

```bash
GITNOTE_UPDATE_MANIFEST_URL=https://raw.githubusercontent.com/ShiinaMashiro7/GitNote/main/update.json
```

也可以在 `local.properties` 中配置：

```properties
gitnote.updateManifestUrl=https://raw.githubusercontent.com/ShiinaMashiro7/GitNote/main/update.json
```

应用启动时会后台检查一次更新，默认 12 小时内不重复请求。已登录 GitHub 时复用现有 Token，未登录时使用匿名请求、ETag 和本地缓存。更新页面按设备 ABI 选择 APK，找不到匹配包时使用 universal。

### GitHub Actions

`.github/workflows/release.yml` 支持 `MAJOR.MINOR.PATCH` 和 `vMAJOR.MINOR.PATCH` 标签。官方 Release 构建需要以下 Repository Secrets：

- `GITNOTE_RELEASE_KEYSTORE_BASE64`
- `GITNOTE_RELEASE_STORE_PASSWORD`
- `GITNOTE_RELEASE_KEY_ALIAS`
- `GITNOTE_RELEASE_KEY_PASSWORD`
- `GITNOTE_GITHUB_CLIENT_ID`
- `GITNOTE_UPDATE_MANIFEST_URL`

`GITNOTE_UPDATE_MANIFEST_URL` 是公开地址，但通过 Secret 统一注入官方构建参数。

## 测试

JVM 单元测试：

```bash
./gradlew :app:testDebugUnitTest
```

Android 仪器测试需要模拟器或真机：

```bash
./gradlew :app:connectedDebugAndroidTest
```

Lint：

```bash
./gradlew :app:lintDebug
```

容器构建、JVM 测试、Lint 和 APK 打包可以在容器内完成。设备测试需要单独连接模拟器或真机。

## 发布流程

使用本地发布密钥库时，可以按下面流程发布：

```bash
# 1. 在 local.properties 设置版本
# gitnote.versionName=0.0.3
# gitnote.versionCode=3

# 2. 构建 Release APK
./scripts/container-build.sh release

# 3. 校验签名、对齐和 SHA-256
# 4. 更新 update.json
# 5. 提交 main、创建注释标签并上传 Release
```

正式 APK 必须使用与已发布版本一致的 Release 签名，否则 Android 无法覆盖安装旧版本。下载页建议同时提供各 ABI 包和 universal 包，并上传 `SHA256SUMS`。

## 已知限制

- 没有跨设备同步、自建后端、Issue、Pull Request、Follow、多账号和后台轮询。
- AI 功能需要用户自备 API Key，可能产生服务商费用。
- ML Kit 本地翻译依赖 Google Play 服务，不支持 Google 服务的设备无法下载语言包。
- GitHub Trending 使用网页解析，GitHub 页面改版可能导致当次刷新失败。
- Android 不允许应用静默安装 APK，下载更新后仍由系统安装器请求用户确认。
- 更新清单和 Release APK 需要发布者手动同步版本号、下载地址和 SHA-256。

## 许可证

- [Apache License 2.0](LICENSE)
- [版权声明](NOTICE)
- [第三方许可证](THIRD_PARTY_NOTICES.md)
