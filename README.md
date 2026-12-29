<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" alt="Go Music" width="84" height="84">
</p>

<h1 align="center">Go Music Android</h1>

<p align="center"><strong>虚拟 5.1 沉浸环绕声　·　实时波形与 3D 涟漪　·　双语同步歌词</strong></p>
<p align="center">在一个播放器里搜索 12 个在线音源，听本地音乐和播客。</p>

<p align="center">
  <strong><a href="https://github.com/weiligao666/go-music-dl-android/releases/latest/download/go-music-android.apk">下载正式版 APK</a></strong>　·　<a href="https://github.com/weiligao666/go-music-dl-android/releases/latest">发布说明与校验</a>　·　<a href="#音源能力一览">音源对照表</a>　·　<a href="docs/guide.md">使用指南</a>　·　<a href="CHANGELOG.md">版本记录</a>
</p>

## 播放界面实拍

| 封面与音纹 | 沉浸环绕声 | 同步双语歌词 |
| :---: | :---: | :---: |
| [![封面下的小窗波形与双语字幕](docs/screenshots/player.jpg)](docs/screenshots/player.jpg) | [![原声与虚拟 5.1 对比、声场图和六路实时电平](docs/screenshots/surround.jpg)](docs/screenshots/surround.jpg) | [![全屏显示同步高亮的原文与译文](docs/screenshots/lyrics.jpg)](docs/screenshots/lyrics.jpg) |

截图来自 Android 14 模拟器中运行的 **v1.9.0**，使用本地演示素材。点击图片可放大。下载按钮指向最新正式版，功能差异见[版本记录](CHANGELOG.md)。

### 戴上耳机，切换原声与环绕

播放时点 **5.1 环绕**，或从音质面板进入「A/B 试听与调节」。在同一段声音上来回切换 **A 原声 / B 环绕**，看六路电平实时变化。可选 **沉浸环绕 5.1、人声剧场、现场全景、影院低音 5.1**，强度从 0% 到 100% 可调。虚拟声场最终输出为双声道，适合用普通耳机试听。

### 两种音纹，每种六套风格

| 波形 · 炫彩 | 3D 涟漪 · 科技风 | 六种波形风格 |
| :---: | :---: | :---: |
| [![波形随播放进度显示声音强弱](docs/screenshots/wave.jpg)](docs/screenshots/wave.jpg) | [![可旋转与缩放的立体涟漪](docs/screenshots/ripple.jpg)](docs/screenshots/ripple.jpg) | [![六种波形风格预览](docs/screenshots/styles.jpg)](docs/screenshots/styles.jpg) |

- **波形**把最近几秒的实际音频强弱画成一排柱子，展开后有时间刻度，方便对照鼓点和停顿。
- **3D 涟漪**随声音起伏。[封面小窗](docs/screenshots/compact.jpg)和展开视图都能拖动旋转、双指缩放；展开后可切换俯视或复位。
- 在播放页点「音纹」或「涟漪」，波形和 [3D 涟漪](docs/screenshots/ripple-styles.jpg) 都可选 **蓝白、炫彩、清新、简约、自然风、科技风**。轻点图形即可展开或收起。

### 原文、译文和罗马音一起跟唱

在全屏歌词中切换 **自动 / 逐字 / 逐句**，桌面悬浮歌词同步使用这项设置。选了逐字但缺少逐字时间时，会标明已回退逐句。点「调词」可按曲调整偏移、跨平台换词，或导入本地 LRC、SRT、VTT。

## 音源能力一览

默认搜索前六个平台，其余可在音源筛选中选择。**播放、下载按原平台列出**，不计入从其他平台匹配到的版本。✅ 表示已接入，— 表示未接入。具体曲目是否可用取决于账号、地区和平台返回的内容。

| 平台 | 单曲搜索 | 播放 | 下载 | 歌单 | 专辑 | 手动换源 | 原平台歌词 |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| 网易云音乐 | ✅ | ✅ | ✅ | 搜索 | 搜索 | ✅ | ✅ |
| QQ 音乐 | ✅ | ✅ | ✅ | 搜索 | 搜索 | ✅ | ✅ |
| 酷狗音乐 | ✅ | ✅ | ✅ | 搜索 | 搜索 | ✅ | ✅ |
| 酷我音乐 | ✅ | ✅ | ✅ | 搜索 | 搜索 | ✅ | ✅ |
| 咪咕音乐 | ✅ | ✅ | ✅ | 搜索 | 搜索 | ✅ | ✅ |
| Bilibili | 视频 | 音频 | 音频 | 合集 / 分 P | 合集 / 分 P | ✅ | — |
| 汽水音乐 | ✅ | ✅ | ✅ | 搜索 | 搜索 | ✅ | ✅ |
| 5sing | ✅ | ✅ | ✅ | 公开列表筛选 | 仅链接 | ✅ | ✅ |
| 千千音乐 | ✅ | ✅ | ✅ | 仅链接 | 搜索 | ✅ | ✅ |
| Jamendo | ✅ | ✅ | 按曲目授权 | 搜索¹ | 搜索¹ | ✅ | ✅ |
| JOOX | ✅ | ✅ | ✅ | 编辑歌单搜索 | 搜索 | ✅ | ✅ |
| Apple Music | ✅ | 仅试听 | 仅试听片段² | 榜单 / 链接 | 搜索 | 试听源 | — |

- **Apple Music**：可筛选中国区公开歌单榜单，或粘贴公开歌单链接。开启自动跨平台换源后，播放或下载时可尝试匹配其他平台的完整录音。没有原平台歌词时，仍可跨平台匹配或导入本地歌词。
- **¹ Jamendo**：配置 `client_id` 后支持目录搜索；未配置时可筛选精选歌单、从网页曲目结果中聚合部分专辑。能播放的曲目不一定允许下载。
- **² 试听片段**：默认不保存。可在「设置 → 音质下载」开启「允许下载试听片段」。[查看播放、下载与换源说明](docs/guide.md#播放与下载)

## 开始使用

支持 **Android 8.0 及以上**。在手机上下载并打开 `go-music-android.apk` 即可安装。已安装 v1.8.5 或更高正式版时，可在「设置 → 版本更新」中检查更新。

**增量更新**：装好 v1.9.0 后，应用会优先下载匹配当前安装包的差分文件，合成并校验完整 APK。没有匹配的补丁时直接下载完整包。手动安装始终选 `.apk`，不用下载 `.gmpatch`。[了解升级方式](docs/guide.md#安装与更新)

> **从 v1.8.4 或更早版本升级？** 自 v1.8.5 起应用包名发生了变化。请先在旧版导出备份，再按[迁移步骤](docs/guide.md#旧版迁移)导入新版，确认歌单和收藏后再移除旧版。

## 常用功能

| 想做什么 | 从哪里开始 |
| --- | --- |
| 找歌、听相似歌曲 | 播放页右上角搜索；从左下角播放模式开启「心动模式」。 |
| 看双语歌词 | 打开「全屏歌词」切换译文或罗马音，用「调词」调整时间或更换歌词。 |
| 在其他应用上方看歌词 | 在「设置 → 桌面歌词」开启悬浮歌词，切回桌面查看。 |
| 离线听歌 | 在「下载」中管理下载任务和本地音频，按网络类型设置音质。 |
| 听英文播客 | 在「发现 → 英文播客」选择节目或添加 RSS 订阅。 |
| 整理曲库 | 在「音乐库」管理收藏和自建歌单，通过 JSON 或 WebDAV 备份。 |

## 文档与反馈

- [使用指南](docs/guide.md) · [歌词与翻译](docs/guide.md#歌词与翻译) · [桌面歌词](docs/guide.md#桌面歌词) · [备份与恢复](docs/guide.md#备份与恢复)
- [从源码构建](docs/build.md) · [签名校验](docs/build.md#校验正式包) · [代码导航](docs/build.md#代码导航)
- [反馈问题](https://github.com/weiligao666/go-music-dl-android/issues) · 请附上应用版本、设备型号和复现步骤，歌词问题请注明音源与播放时间。
