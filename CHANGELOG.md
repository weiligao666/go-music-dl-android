# 版本记录

[返回首页](README.md) · [最新正式版](https://github.com/weiligao666/go-music-dl-android/releases/latest) · [所有发布包](https://github.com/weiligao666/go-music-dl-android/releases)

点击版本号查看完整说明和安装包。日期按 GitHub 发布时刻（UTC）列出。跨过 v1.8.5 升级时，请先看[旧版迁移](docs/guide.md#旧版迁移)。

## [v1.9.1](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.9.1) · 2026-12-30

- **音纹波形稳定滚动**：波形柱按媒体时间锚定，逐帧平滑左移，不再随 40 ms 重分组出现原地跳动或受新鼓点影响而整体缩放。
- **跨平台逐字歌词与模拟逐字**：原平台仅有逐句歌词时，在自动/逐字模式下自动于后台匹配同版本录音的跨平台原生逐字时间，保留原译文与罗马音；无可用原生逐字时间时提供平滑模拟逐字并标注「模拟逐字」，切回「逐句」即恢复整句高亮。
- **下载音质选择弹窗**：点击下载时弹出当前曲目可选音质与预估体积，支持按曲手动挑选并记住选择。
- **起播速度优化**：优化多源起播竞速与本地离线曲目匹配，减少切歌等待时间。

## [v1.9.0](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.9.0) · 2026-12-29

- **增量更新**：安装本版后，后续更新可优先下载匹配的补丁，校验还原后的正式 APK，失败自动回退完整包。旧版首次升级仍走完整包。
- **播放恢复**：修正清空队列时媒体会话可能上报冲突状态引发的闪退。开启自动跨平台换源后，在线歌曲持续缓冲或发生网络读错时会尝试匹配同一录音并从原进度续播，尊重手动选源。
- **播放可视化**：封面小窗和展开视图均可拖动旋转、双指缩放 3D 涟漪。六种波形突出短促峰值和强弱变化，不改变音量。
- **歌曲分享与详情**：生成黑胶风格分享海报，支持二维码与系统分享。详情页可查看音源、码率、格式和体积，也可另存音频副本。平台链接保留在分享内容中。
- **歌词与字幕**：应用内和桌面歌词共用自动、逐字、逐句三种高亮设置。逐字时间缺失时回退逐句。改进多音源译文、罗马音与原文对齐，支持从「调词」导入 LRC、SRT、VTT。
- **本地与离线**：播放缓存上限新增 4、8、16、32 GB。支持多关键词搜索本地音频、解析 WAV 时长与导出副本。优先使用本地已下载音频，跨源匹配核对歌名、歌手、版本和时长，区分试听片段与完整录音。
- **曲库与账号**：支持导出、合并音乐库 JSON 和双向补齐 Jamendo 收藏。切换账号时清理旧播放链接缓存。

## 1.8 · 播放与播客

| 版本 | 发布日期 | 主要变化 |
| --- | --- | --- |
| [v1.8.9](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.9) | 2026-12-25 | 播放队列可单独排序、拖动，不影响原歌单；改进检查更新时的跳转处理。 |
| [v1.8.8](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.8) | 2026-12-25 | 本地音频移入「下载」，支持单曲和批量删除。 |
| [v1.8.7](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.7) | 2026-12-24 | 修复多音源解析，改进跨源音质选择和下载完整性检查。 |
| [v1.8.6](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.6) | 2026-12-24 | 增加首次权限引导和启动自动播放；悬浮歌词仅在应用外显示。 |
| [v1.8.5](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.5) | 2026-12-24 | **更换安装包名**，启用电蓝声波图标和矢量开屏动画。 |
| [v1.8.4](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.4) | 2026-12-24 | 优化播客加载，增加 TED 双语字幕和 Podcasting 2.0 字幕支持。 |
| [v1.8.3](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.3) | 2026-12-23 | 英文播客支持中英对照，先显示原文再补充翻译。 |
| [v1.8.2](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.2) | 2026-12-23 | 增加英文播客、Apple Podcasts 搜索、RSS 订阅和同步字幕。 |
| [v1.8.1](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.1) | 2026-12-23 | 启动进入全屏播放页，搜索移到右上角，底部保留四个入口。 |
| [v1.8.0](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.8.0) | 2026-12-23 | 更新界面、深浅配色和大屏布局，增加大按键运动模式。 |

## 1.7 · 车载、音效与稳定性

| 版本 | 发布日期 | 主要变化 |
| --- | --- | --- |
| [v1.7.5](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.5) | 2026-12-19 | 修复多平台搜索、专辑详情和播放来源解析。 |
| [v1.7.4](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.4) | 2026-12-18 | 统一环绕声面板和音效控件的配色。 |
| [v1.7.3](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.3) | 2026-12-18 | 精简播放页顶部标签，保留常用操作。 |
| [v1.7.2](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.2) | 2026-12-18 | 增加本地虚拟 5.1 环绕声、声场预设和原声对比。 |
| [v1.7.1](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.1) | 2026-12-18 | 改进后台播放和车载体验，支持断点续传和歌词自由浏览。 |
| [v1.7.0](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.0) | 2026-12-18 | 曲库迁移至 SQLite，增加 Android Auto、双栏布局和运行诊断。 |

## 1.6 · 离线播放与备份

| 版本 | 发布日期 | 主要变化 |
| --- | --- | --- |
| [v1.6.3](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.6.3) | 2026-12-18 | 支持从 GitHub 检查更新、校验并安装新版本。 |
| [v1.6.2](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.6.2) | 2026-12-07 | 区分偏好音质和实际播放音质。 |
| [v1.6.1](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.6.1) | 2026-12-06 | 恢复桌面歌词独立双行开关和封面下的下一句预览。 |
| [v1.6.0](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.6.0) | 2026-12-06 | 增加歌单批量管理、离线优先、JSON 与 WebDAV 备份、歌词调节和均衡器。 |

## 1.5 · 歌单与桌面歌词

| 版本 | 发布日期 | 主要变化 |
| --- | --- | --- |
| [v1.5.10](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.5.10) | 2026-12-05 | 统计本机收听时长，支持汇总四个平台的收听记录。 |
| [v1.5.9](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.5.9) | 2026-12-04 | 增加平台歌单绑定和自定义名称，修复歌单详情页导航。 |
| [v1.5.2](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.5.2) | 2026-12-03 | 支持媒体卡片控制桌面歌词、歌单排序和自定义开屏。 |
| [v1.5.0](https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.5.0) | 2026-12-02 | 增加心动模式，更新启动动画和悬浮窗授权流程。 |
