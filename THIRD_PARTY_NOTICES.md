# 第三方声明

GitNote 使用下列主要第三方组件。每个组件仍按其自身许可证授权；本仓库的 Apache-2.0 许可证不改变这些条款。完整版权声明、许可证和 NOTICE 文本以各依赖制品内附带的文件及其上游仓库为准。

## 运行时依赖

| 组件 | 版本 | 许可证 | 项目主页 |
| --- | --- | --- | --- |
| AndroidX / Jetpack（Core、Lifecycle、Activity、Compose、Navigation、Room、DataStore） | Core 1.18.0、Lifecycle 2.10.0、Activity 1.13.0、Compose BOM 2026.03.01、Navigation 2.9.8、Room 2.8.5、DataStore 1.3.0 | Apache-2.0 | <https://developer.android.com/jetpack/androidx> |
| Kotlin | 2.3.20 | Apache-2.0 | <https://kotlinlang.org/> |
| kotlinx.coroutines | 1.10.2 | Apache-2.0 | <https://github.com/Kotlin/kotlinx.coroutines> |
| kotlinx.serialization | 1.13.0 | Apache-2.0 | <https://github.com/Kotlin/kotlinx.serialization> |
| OkHttp | 4.12.0 | Apache-2.0 | <https://github.com/square/okhttp> |
| Coil | 3.4.0 | Apache-2.0 | <https://github.com/coil-kt/coil> |
| CommonMark Java（含 GFM 扩展） | 0.33.0 | BSD-2-Clause | <https://github.com/commonmark/commonmark-java> |
| Google ML Kit Translate | 17.0.3 | [ML Kit Terms of Service](https://developers.google.com/ml-kit/terms) | <https://developers.google.com/ml-kit> |

## 说明

- **ML Kit Translate 不是 Apache-2.0 软件**，而是 Google 的专有 SDK，按 Google ML Kit Terms of Service 使用；应用内本地翻译还依赖 Google Play 服务。本仓库的 Apache-2.0 许可证不授予 ML Kit 或 Google Play 服务的任何权利。
- CommonMark Java 使用 BSD-2-Clause 许可证，其再分发需保留版权声明和免责声明。
- 仅供测试使用的依赖（包括 JUnit、Turbine、OkHttp MockWebServer 与 AndroidX Test）不随 APK 分发；其许可证以各自项目为准。
- 版本以 [`gradle/libs.versions.toml`](gradle/libs.versions.toml) 为准；依赖升级时应同步检查本文件。
- `LICENSE` 包含 Apache License 2.0 的完整文本。第三方组件附带的 `NOTICE` 或其他归属声明应以原样保留。
