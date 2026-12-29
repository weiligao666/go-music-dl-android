# 从源码构建

[返回首页](../README.md) · [使用指南](guide.md) · [版本记录](../CHANGELOG.md)

只想安装应用？直接下载 [GitHub Releases 正式版](https://github.com/weiligao666/go-music-dl-android/releases/latest)，无需配置开发环境。

## 准备环境

项目使用 Kotlin、Jetpack Compose、Material 3 和 Media3。建议按 [Android CI](../.github/workflows/ci.yml) 的版本配置环境：

| 组件 | 配置 |
| --- | --- |
| JDK | 21，设置 `JAVA_HOME`；Java 源码兼容级别为 17 |
| Android SDK | Platform 36.1、Build Tools 36.1.0、Platform Tools |
| Gradle | 仓库自带 [Wrapper](../gradle/wrapper/gradle-wrapper.properties)，无需全局安装 |
| 运行设备 | Android 8.0（API 26）及以上 |

用 Android Studio 打开仓库根目录，或将 `ANDROID_HOME` 指向本机 Android SDK。也可以在根目录的 `local.properties` 中指定 `sdk.dir`。以下命令均在仓库根目录执行。

## 测试与调试包

**Windows PowerShell**

```powershell
.\gradlew.bat testDebugUnitTest lintDebug lintVitalRelease assembleDebug --console=plain
```

**macOS / Linux**

```bash
sh ./gradlew testDebugUnitTest lintDebug lintVitalRelease assembleDebug --console=plain
```

| 内容 | 输出位置 |
| --- | --- |
| 单元测试报告 | `app/build/reports/tests/testDebugUnitTest/index.html` |
| Debug Lint | `app/build/reports/lint-results-debug.html` |
| 调试包 | `app/build/outputs/apk/debug/app-debug.apk` |
| Release 包 | `app/build/outputs/apk/release/app-release.apk` |

## Release 构建与签名

把上面的 `assembleDebug` 替换为 `assembleRelease` 即可本地构建 Release。构建任务只生成本地文件，不会上传到 GitHub。

**Release 构建类型不等于正式签名。** [应用构建脚本](../app/build.gradle.kts) 在 `app/gomusicdl-release.jks` 缺失时使用调试签名。自编译包与正式包签名不同时，Android 会阻止覆盖安装。建议在模拟器或独立测试设备上试装。

若使用自己的签名库，将其放到上述路径。在仓库根目录的 `keystore.properties` 中提供以下属性，或设置对应的环境变量。属性文件优先。签名库和凭据只保存在本地，不要提交到 Git。

| 本地属性 | 环境变量 | 缺省值 |
| --- | --- | --- |
| `storePassword` | `GOMUSICDL_STORE_PASS` | 使用签名库时必填 |
| `keyAlias` | `GOMUSICDL_KEY_ALIAS` | `gomusicdl` |
| `keyPassword` | `GOMUSICDL_KEY_PASS` | 同 `storePassword` |

### 校验正式包

使用 Android SDK Build Tools 的 `apksigner` 检查签名。以下示例在下载目录运行，假设已将 Build Tools 加入 `PATH`：

```powershell
apksigner verify --verbose --print-certs go-music-android.apk
Get-FileHash .\go-music-android.apk -Algorithm SHA256
```

- **签名证书 SHA-256**：`cd5ab8bd70805b2d01feed8fd197591787cbd7ae44d63048296b211649fc5d00`。
- **APK 文件 SHA-256**：逐版变化，请与[对应发布页](https://github.com/weiligao666/go-music-dl-android/releases)内的文件摘要比对，不要与证书指纹混用。

## 增量更新

始终发布完整的 `go-music-android.apk`，不要用补丁替代它。[增量工作流](../.github/workflows/delta.yml)会在正式 Release 发布后，从最近 100 个版本中选择版本号低于目标的最新稳定版，校验两份 APK 的 GitHub 摘要，生成、回放并上传补丁。云端签名流程会复用同一工作流；本地签名后手动发布也能触发，无需上传签名密钥。若附件上传失败，完整包仍可使用，可从 Actions 中指定已发布的标签重试。

本地验证使用 Python 3.10 或更高版本，无需额外依赖。用两个**实际签名发布的 APK**，不要拿重新构建的旧包替代基准包：

```bash
python -B -m unittest discover -s tools -v
python tools/make_delta.py previous.apk go-music-android.apk build/delta
```

生成器将补丁命名为 `go-music-android-from-<旧包 SHA-256>.gmpatch`。只有回放结果与新版逐字节一致且节省至少 10% 时才会输出。客户端根据已安装 APK 的实际摘要选择补丁，不按版本号猜测。`GMDIFF01` 采用 zlib 压缩，按大端序写入文件标识、两个 32 字节原始摘要、4 字节目标长度及 COPY / ADD 指令。单个 APK 上限为 128 MiB，指令数上限为 65,536。校验失败或没有匹配补丁时使用完整 APK。

## 代码导航

| 路径 | 职责 |
| --- | --- |
| [engine](../app/src/main/java/com/gomusicdl/android/engine) | 音源适配、搜索、推荐与歌词解析 |
| [player](../app/src/main/java/com/gomusicdl/android/player) | Media3 服务、播放队列、音效与桌面歌词 |
| [data](../app/src/main/java/com/gomusicdl/android/data) | 曲库、下载、设置、备份与应用更新 |
| [ui](../app/src/main/java/com/gomusicdl/android/ui) | Compose 页面、组件和界面状态 |
| [model](../app/src/main/java/com/gomusicdl/android/model) | 曲目、歌词、播放与设置模型 |
| [单元测试](../app/src/test/java/com/gomusicdl/android) | 本地 JVM 测试 |

## 维护版本记录

首页始终链接到最新正式版。每次发布后，在[版本记录](../CHANGELOG.md)对应系列最上方增加一行，写明版本链接、发布日期和用户可见的变化。完整说明、迁移步骤和文件摘要放在该版本的发布页。

- 安装包名为 `com.gomusic.android`，源码命名空间仍是 `com.gomusicdl.android`。两者用途不同。
- [应用内更新器](../app/src/main/java/com/gomusicdl/android/data/AppUpdater.kt)依赖 `weiligao666/go-music-dl-android` 和附件名 `go-music-android.apk`。发布说明中请先写 APK SHA-256，再写签名证书 SHA-256，便于旧版客户端正确识别文件摘要。
- [CI 工作流](../.github/workflows/ci.yml)负责主分支与拉取请求的检查；[发布工作流](../.github/workflows/release.yml)由 `v*` 标签或手动触发，缺少云端签名配置时跳过发布。二者用途不同。
