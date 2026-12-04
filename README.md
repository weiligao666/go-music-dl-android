# Go Music Android (v1.5.7)

基于 Windows 桌面端 `music-dl-desktop.exe`（`go-music-dl v1.0.15` + `music-lib`）核心协议与功能架构，使用 **Kotlin + Jetpack Compose + Material 3 + Media3 (ExoPlayer)** 原生构建的 Android 手机端多平台音乐搜索、试听与下载软件。

## 下载安装
- **正式版安装包**：到 [Releases](https://github.com/weiligao666/go-music-dl-android/releases) 下载 `go-music-dl-android.apk`（Release + R8 代码/资源裁剪 + ART Baseline Profile + v2 正式签名，支持 Android 8.0+ / API 26+）。
- **Gradle Release 输出路径**：`app/build/outputs/apk/release/app-release.apk`
- **升级**：延用 v1.1.0 起的 Release 签名，可覆盖安装；v1.0.0 Debug 的签名不同。
- **图标未刷新**：小米／澎湃 OS 覆盖安装或切换图标后，桌面可能需 2～5 秒刷新；首次从 v1.5.0/v1.5.1 升级到双入口别名架构时，若原桌面图标消失，从应用抽屉/桌尾重新拖出即可。

## 桌面歌词：首次设置与日常控制
1. 打开 Go Music → **设置 → 桌面歌词权限 → 设置悬浮窗权限**。
2. 点 **去开启悬浮窗**。如果系统打开的是应用列表，选 **Go Music**，允许「显示在其他应用上层」或「显示悬浮窗」，然后返回。应用会重新检查权限并开启歌词。
3. 找不到入口时，点向导中的 **打开应用信息**。小米／澎湃 OS 的部分版本可在应用信息的「其他权限」中找「显示悬浮窗」，也可以在系统设置内搜索「悬浮窗」。

- **应用通知是可选的**，用于下载进度和权限提醒，不影响悬浮窗显示。播放后，下拉通知栏并展开媒体卡片。首次点「词」后，可点卡片封面／歌名或临时提醒进入同一授权向导。
- **悬浮歌词被系统回收后的恢复**：小米／澎湃 OS 省电策略或内存紧张会回收后台服务，悬浮窗随之消失。v1.5.4 起以窗口是否真正挂载（`ATTACHED`）为准：窗口丢失且仍在播放时自动重挂一次；挂载失败或超时会在设置页显示「重试显示桌面歌词」，不再出现通知/设置显示已开启但屏幕没有歌词的状态。
- **媒体卡片「词」四态循环**：每次点击按 **显示歌词 → 锁定歌词（触摸穿透）→ 取消锁定 → 取消显示歌词** 循环往复，不再额外发送锁定常驻通知；也可随时在歌词控制栏点右上角「×」关闭。
- **播放意外中断与曲末自动暂停**：v1.5.4 起支持在线音源过期/切网原进度单次重解析与 `WAKE_MODE_NETWORK` 息屏保活；v1.5.5 修复歌曲播到结尾时因进入 `STATE_ENDED` 导致前台服务（FGS）和唤醒锁瞬间释放、后台切下一首触发 `ForegroundServiceStartNotAllowedException` 的问题（单曲/单曲队列原生 `REPEAT_MODE_ONE`、曲末提前 25 秒预载无缝衔接、切歌期 FGS 与唤醒锁保护及曲末 EOF/416/短时提示音容错）；v1.5.6 进一步加入息屏低频轮询与悬浮窗暂停重绘、轻量进度持久化、进度条松手定位、通知卡片/蓝牙耳机冷启动或失效链接一键重解析、暂停态划掉最近任务清理，以及设置页省电策略检测与全局错误轻提示。
- **启动闪退（v1.5.3 回归）**：开屏动图 `AnimatedImageDrawable` 在离开页面时先 `stop()` 再注销动画回调，Android 平台在执行已投递的动画结束回调时会对已置空的回调表取迭代器而抛 `NullPointerException`，导致启动约 1 秒后闪退／只剩桌面歌词。v1.5.4 不再注册动画结束回调，改为固定时长兜底，闪退消失。
- **图标与启动封面自定义**：在 **设置 → 图标与启动封面** 中内置 **猫耳少女 / 猫耳少年** 两套自适应图标与 24 帧 WebP 启动动图，支持一键套系联动切换、桌面图标与启动封面独立混搭，启动封面还支持从系统相册自选静态图或动图（PNG / JPG / WebP / GIF）并实时「预览开屏」。
- **歌单歌曲排序**：打开任意歌单（自建歌单 / 我喜欢 / 最近播放 / 在线歌单与榜单），点击右上角 **排序** 可一键按歌名（中文拼音 A→Z / Z→A）、歌手、专辑、时长、音乐平台、倒序或随机打乱排序，也可进入「手动调整顺序」通过右侧手柄拖拽或置顶/上移/下移自由排布；本地歌单与我喜欢会自动持久化保存。

## 心动模式
- 播放一首歌，打开全屏播放页，点左下角的播放模式按钮，选 **心动模式**。当前歌曲不会被打断，匹配的歌曲进入待播队列。
- 推荐优先采用音乐源提供的相似歌曲；音乐源未提供结果时，按歌手等可用信息寻找。收藏和近期收听用于本地筛选，屏蔽跨平台的同曲和近期重复。
- 切到其他模式时保留当前歌曲及进度，恢复原播放队列。没有匹配时保留可用待播歌曲，不用无关热歌补位。推荐受曲库和音源可用性影响。

## 已有功能
1. **网易云同款「桌面悬浮逐字歌词」与全场景歌词显示**：
   - 支持系统级悬浮窗歌词（`TYPE_APPLICATION_OVERLAY`），切出软件在手机桌面、微信、浏览器、游戏上方均可实时显示。
   - 硬件加速像素级卡拉 OK 逐字推进 + 深色圆角描边，亮色/深色壁纸均清晰锐利，超长歌词自动平滑跟随滚动。
   - 双行显示（优先显示双语翻译，否则自动预览下一句歌词）。
   - 上下拖动自动记忆位置；锁定后可在通知栏解锁。App 内的迷你播放器仍显示当前歌词。
1. **极致轻量化与流畅度（20.03 MB → 3.37 MB）**：启用 R8 代码混淆/裁剪、资源压缩与 ART Baseline Profile 编译，DEX 体积缩减 86%，冷启动与 Compose 长列表滑动帧率大幅提升。
2. **流式磁盘下载与前台保活**：
   - 全链路 32~64 KB 分块流式下载与咪咕 Z3D 流式解密，下载 100MB+ 母带 FLAC 零内存峰值。
   - 独立 `DownloadForegroundService` (`dataSync`) 后台进度通知栏保活 + 一键全部取消。
   - 下载历史持久化、重启自动恢复记录、一键重试全部失败任务、同名音频自动检测跳过。
3. **原生音频封面与标签内嵌**：
   - 纯 Kotlin 流式写入 **MP3 (ID3v2.3)**、**FLAC (VorbisComment + PICTURE)**、**M4A (`ilst` + `stco/co64` 偏移修正)**，自动内嵌歌名、歌手、专辑、高清封面与同步歌词。
   - 支持选择 `Music/GoMusicDL` 或 `Download/GoMusicDL`（后者在 Android 10+ 支持音频与 `.lrc` 歌词同目录存放）。
4. **边听边存与播放断点续播**：
   - ExoPlayer 256 MB LRU 磁盘缓存（`SimpleCache`），完整试听过的歌曲点击下载直接从缓存秒存、免二次流量。
   - 按 URL/域名隔离防盗链请求头，快速切歌零串扰。
   - 播放队列、当前进度、播放模式与倍速自动持久化，杀进程重启秒恢复上次播放位置。
5. **播放页质感与多页加载**：
   - 封面主色调动态提取 + 柔和模糊氛围背景（Android 12+ 实时高斯模糊 + 全版本双色渐变过渡）。
   - 支持 **卡拉 OK 逐字推进歌词**（60ms 高频流畅刷新）与双语对照。
   - 搜索结果（单曲/歌单/专辑）与发现页分类歌单均支持全平台多页上拉无限加载。
6. **12 平台曲库直连与手机端内置网页登录**：
   - 网易云、QQ、酷狗、酷我、咪咕、Bilibili、汽水、5sing、千千、Jamendo、JOOX、Apple Music。
   - **v1.5.7 新增全平台内置「网页登录」**：在 **设置 → 多平台账号登录** 点击「登录」即可在内置 WebView 中通过手机号验证码、账密或拉起本机 QQ/微信快捷授权完成登录，登录成功后自动读取并保存登录态（含 `HttpOnly` Cookie）并关闭页面，自动拦截音乐客户端劫持跳转与下载弹窗，同时保留扫码与手动 Cookie 入口；支持短链自动跳转解析、其他 App 分享直达与 WebDAV 流式同步。

## 从源码构建
环境要求：JDK 17+（推荐 21）、Android SDK Platform 36.1、Build Tools 36.1.0、Gradle 9.5.1。

```bash
# 1. 指定 SDK 路径（local.properties 已被 gitignore）
echo 'sdk.dir=/path/to/Android/Sdk' > local.properties

# 2. 单元测试 + Release 打包
./gradlew testDebugUnitTest assembleRelease
```

Windows PowerShell 示例：

```powershell
$env:JAVA_HOME = 'C:\path	o\jdk-21'
$env:ANDROID_HOME = 'C:\path	o\Android\Sdk'
.\gradlew.bat testDebugUnitTest assembleRelease --no-daemon
```

## 签名
仓库不含 `gomusicdl-release.jks`。需要正式签名时，把它放到 `app/` 下，并在项目根目录新建 `keystore.properties`（已被 gitignore）：

```properties
storePassword=你的密钥库口令
keyAlias=gomusicdl
keyPassword=你的密钥口令
```

也可以用环境变量 `GOMUSICDL_STORE_PASS` / `GOMUSICDL_KEY_ALIAS` / `GOMUSICDL_KEY_PASS`。没有密钥库时 Release 自动退回 debug 签名，方便自己编译试装。

## 目录结构
```
app/src/main/java/com/gomusicdl/android/
├─ engine/      # 12 个平台的协议适配、聚合搜索、心动模式推荐、歌词与加解密
├─ data/        # 下载队列、本地曲库、标签写入、设置持久化
├─ player/      # Media3 播放服务、播放控制、悬浮歌词、心动队列
└─ ui/          # Compose 界面：搜索、发现、下载、音乐库、设置、播放页
```
