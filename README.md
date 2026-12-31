# GitNote

GitNote 是一款 Android GitHub 项目发现与阅读应用。你可以浏览开源项目、阅读和翻译 README，并在本机管理收藏与浏览记录。

**[下载 APK](https://github.com/ShiinaMashiro7/GitNote/releases/latest)** · [查看版本说明](https://github.com/ShiinaMashiro7/GitNote/releases)

需要 Android 8.0 或更新版本。大多数手机选 `arm64-v8a`，不确定设备架构时选 `universal`。

## 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/03-detail-readme.png" width="260" alt="项目详情与 README"><br><sub>README 阅读</sub></td>
    <td align="center"><img src="docs/screenshots/04-ai-overview.png" width="260" alt="AI 速览结果"><br><sub>AI 速览</sub></td>
    <td align="center"><img src="docs/screenshots/05-readme-translation.png" width="260" alt="README 译文"><br><sub>README 翻译</sub></td>
  </tr>
</table>

## 功能

- **发现项目** — 浏览 GitHub 趋势和高星仓库，按主题订阅频道，搜索仓库或作者。
- **自定义主题** — 将首页频道栏滑到最右端可添加、移除和排序频道。「我的 → 喜好设置」可独立选择最多 4 个推荐主题，留空时浏览综合结果。自定义主题使用显示名称和英文 GitHub Topic。
- **阅读与翻译** — 原生阅读 README，可按章节翻译，也可为仓库描述显示译文。英文与简体中文离线互译需要先下载简体中文语言包。
- **AI 速览** — 在「AI 服务」配置自己的 OpenAI 兼容端点、模型和 API Key 后，可生成项目速览或使用 AI 翻译。
- **收藏与历史** — 支持本地收藏、更新提醒、浏览历史和隐藏项目。可选连接 GitHub 同步 Star，公开浏览无需登录。
- **应用更新** — 从版本清单读取最新版本和功能日志，支持按设备架构打开 APK 下载。已登录 GitHub 时复用现有授权，未登录时使用缓存和条件请求。

## 从源码构建

安装 Docker 后运行：

```bash
./scripts/container-build.sh debug
```

APK 位于 `app/build/outputs/apk/debug/`。运行 `./scripts/container-build.sh check` 可执行单元测试与 Lint。

[Android 实现与构建说明](docs/ANDROID-IMPLEMENTATION.md) · [本地配置模板](local.properties.example)

## 许可证

[Apache License 2.0](LICENSE) · [版权声明](NOTICE) · [第三方许可证](THIRD_PARTY_NOTICES.md)
