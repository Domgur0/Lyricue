# Lyricue

Lyricue 是一款为 Android 设计的实时歌词应用：读取音乐软件的播放状态，在应用内和桌面上同步显示歌词，并支持 Flyme 状态栏歌词与 SuperLyric。

它使用 **Kotlin + Jetpack Compose +** [**Miuix**](https://github.com/compose-miuix-ui/miuix) 编写，外观遵循 HyperOS 风格。同一个 APK 也可以作为 **LSPosed 模块**使用，为任意被勾选的音乐软件提供更精准的播放状态读取。

## 功能

* 实时同步歌词，支持翻译与罗马音
* 跟随封面取色，适配浅色 / 深色主题
* 桌面悬浮歌词：锁定（点击穿透）、隐藏、暂停自动收起、长句滚动
* 兼容模式：无需 root / LSPosed，通过系统媒体会话读取任意音乐软件
* LSP 精准模式：通过 LSPosed 模块读取音乐软件内部播放状态，并可在无后台模式下由系统界面绘制悬浮歌词
* Flyme 状态栏歌词
* SuperLyric 集成
* 多个歌词源：Spotify 官方、网易云、QQ 音乐、LRCLIB、Musixmatch、AMLL / Melisma、Spicy Lyrics
* 繁简搜索变体，提高繁体歌名 / 作者名的命中率
* 通知诊断：查看悬浮歌词通知的状态与失败原因

## 安装

从 [Releases](https://github.com/Domgur0/Lyricue/releases) 下载 APK 安装。

* **正式版**：包名 `com.domgur0.lyricue`
* **Debug 版**：包名 `com.domgur0.lyricue.debug`，可与正式版共存，供开发调试使用

> 首次使用需要授予必要的权限（见下文）。LSP 模式还需要安装并启用 LSPosed。

## 模式说明

|模式|适用情况|播放状态来源|悬浮歌词|需要 LSPosed|
|-|-|-|-|-|
|兼容模式|不想 root / 没有 LSPosed|系统媒体会话（需通知使用权）|App 自行绘制|否|
|LSP 精准模式（有后台）|已安装 LSPosed，希望更精准|模块读取音乐软件播放状态|App 自行绘制|是|
|LSP 精准模式（无后台）|已安装 LSPosed，且不希望 App 常驻后台|模块读取音乐软件播放状态|SystemUI 绘制|是|

### 兼容模式

1. 安装并打开 Lyricue
2. 授予「通知使用权」：系统设置 → 通知使用权 → Lyricue
3. 授予「显示在其他应用上层」：系统设置 → 应用 → 特殊权限
4. Android 13 及以上建议授予通知权限
5. 打开任意音乐软件播放歌曲即可

应用白名单为空时表示读取全部应用；可以在设置里只保留需要的音乐软件。

### LSP 模式

1. 安装并启用 LSPosed
2. 在 LSPosed 管理器中启用 Lyricue 模块
3. 作用域勾选要支持的音乐软件（例如 Spotify、网易云音乐）
4. 如需系统级悬浮歌词（LSP 无后台模式），额外勾选「系统界面」（`com.android.systemui`）
5. 重启音乐软件或重启手机，使模块生效
6. 打开 Lyricue，在设置中开启「LSP 精准模式」

「无后台模式」开启时，悬浮歌词由 SystemUI 绘制，App 无需保持运行；关闭时由 App 自行绘制。

## 使用指南

### 歌词页

* 顶部显示正在播放卡片：封面、歌名、歌手、来源、进度与播放控制
* 歌词列表当前行高亮，点击可跳转进度
* 没有识别到歌曲时歌词区保持空白；有歌曲但暂无歌词时显示「歌名 - 歌手」

### 悬浮歌词

* 点击歌词打开控制面板：锁定、上一首、播放 / 暂停、下一首、歌词设置
* 可设置颜色、字号、显示行数（1–3 行）、副行（翻译 / 罗马音 / 关闭）
* 锁定后窗口点击穿透；隐藏后通过通知恢复
* 暂停一段时间后自动收起，恢复播放后重新出现
* 长句自动滚动，暂停时冻结
* 悬浮开关关闭后不会自动重新打开（首次运行会自动开启一次）

### 媒体卡片「词」按钮

部分 ROM 会在系统媒体卡片上显示 Lyricue 注入的「词」按钮，点击可切换悬浮歌词的锁定状态。该功能依赖系统对媒体自定义动作的支持，**部分 ROM 不显示**，此时请使用通知栏的锁定 / 隐藏按钮。

### Flyme 状态栏歌词

开启后，Lyricue 会发送带有 ticker 文本的通知（通知 ID 1006），供「魅族歌词支持」等模块读取并显示在状态栏。该通知不区分设备型号：非魅族设备上它通常显示为一条普通通知，是否滚动显示由系统决定。

如果使用「魅族歌词支持」模块：

* 兼容模式 / LSP 有后台：作用域只勾选 Lyricue
* LSP 无后台：作用域只勾选当前音乐软件

### SuperLyric

Lyricue 通过 Binder 向 SuperLyric 模块推送行级歌词。需要在设置中开启「SuperLyric 集成」，并在 SuperLyric 中配置好对应作用域。

### 歌词源

可在设置中手动选择，或使用自动模式依次尝试：

Spotify 官方 → 网易云 → QQ 音乐 → LRCLIB → Musixmatch → AMLL / Melisma → Spicy Lyrics

* Spotify 官方歌词需要 `sp\_dc`
* Spicy Lyrics 需要自己的客户端密钥
* AMLL / Melisma 需要 Spotify 曲目 ID

模块内（LSP 模式）使用网易云 / LRCLIB / QQ 三个来源。

### 通知诊断

如果悬浮歌词通知没有出现，可以在设置 → 悬浮歌词 → 通知诊断中查看当前状态和最近一次通知尝试的结果，并复制诊断信息用于排查。

## 常见问题

**为什么媒体卡片上没有「词」按钮？**
部分 ROM 不渲染媒体卡片自定义动作。请改用通知栏的锁定 / 隐藏按钮。

**为什么状态栏歌词没有滚动？**
Flyme 状态栏歌词依赖系统的 ticker 支持。非魅族系统上它可能只是一条普通通知。

**需要登录 Spotify 吗？**
不需要。Spotify 账号仅在使用 Spotify 官方歌词源或 Web API 播放控制时需要。

**悬浮歌词显示在哪个屏幕？**
兼容模式与 LSP 有后台模式由 App 绘制；LSP 无后台模式由系统界面绘制。

## 构建

### 环境

* JDK 21
* Android SDK：compileSdk 37.2 / targetSdk 36 / minSdk 26
* Gradle 9.7.1
* Kotlin 2.4.20

在 `local.properties` 中配置 SDK 路径后：

```bash
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew testDebugUnitTest
```

* Debug APK：`app/build/outputs/apk/debug/app-debug.apk`
* Release APK：`app/build/outputs/apk/release/`，正式发布需要配置签名后构建
* 精简版（LSPatch 模块）：`slim/build/outputs/apk/release/slim-release.apk`（配置签名后）或 `slim-release-unsigned.apk`（未配置签名）
* 联网测试（Musixmatch / AMLL / QQ）默认跳过；需要真实联网验证时设置环境变量 `LYRICUE_LIVE_TESTS=1` 再运行 `./gradlew testDebugUnitTest`

### LSPatch 精简版

`slim` 模块只做一件事：通过 LSPatch 嵌入音乐软件，把当前歌词发送到 **Flyme 状态栏**和 **SuperLyric**。它没有界面、没有 Activity / Service，也不画悬浮歌词，因此不需要悬浮窗权限，也不需要安装完整的 Lyricue。

构建：

```bash
./gradlew :slim:assembleRelease
```

用 LSPatch 嵌入到目标音乐软件（如 Spotify）：

```bash
java -jar lspatch.jar <音乐软件.apk> --embed slim/build/outputs/apk/release/slim-release.apk
```

slim 与正式版共用同一组签名 Secrets（下面「自动发布」一节列出的四个变量），不需要新增 Secret；未配置时产物为 `slim-release-unsigned.apk`，LSPatch 同样可以嵌入。

注意：

* 精简版默认开启 LSP 模式、Flyme 状态栏歌词和 SuperLyric，没有设置项；
* 音乐软件需要本身具备网络权限（歌词源为网易云 / LRCLIB / QQ）；
* Flyme 状态栏歌词依赖系统 ticker 支持，非魅族设备上可能只显示为普通通知；
* SuperLyric 需要已安装其模块；不可用时静默跳过；
* 精简版不需要悬浮窗权限，也无法替音乐软件申请该权限：权限声明属于目标 APK 的 manifest，授权由系统按包名 / UID 控制，必须由用户在系统设置中手动开启。

#### 可选：给目标 APK 添加悬浮窗权限声明

如果想让被注入的音乐软件自己具备悬浮窗权限（例如为了以后由音乐软件进程画窗），可以修改它的 manifest 后重新签名。仅适合个人使用，修改第三方 APK 可能触发签名或完整性校验，请不要分发修改后的 APK。

1. 反编译目标 APK：
   ```bash
   apktool d target.apk -o target
   ```
2. 在 `target/AndroidManifest.xml` 的 `<manifest>` 内加入：
   ```xml
   <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
   ```
3. 重新打包：
   ```bash
   apktool b target -o target-mod.apk
   ```
4. 用 `apksigner` 重新签名（可以使用自己的 keystore，例如正式版那把）：
   ```bash
   apksigner sign --ks lyricue-release.jks --ks-key-alias lyricue \
     --out target-signed.apk target-mod.apk
   ```
5. 用 LSPatch 嵌入 slim：
   ```bash
   java -jar lspatch.jar target-signed.apk --embed slim-release.apk
   ```
6. 安装 patched APK。签名与原版不同，通常需要先卸载原版（会丢失应用数据）；安装后在「系统设置 → 应用 → 特殊权限 → 显示在其他应用上层」中手动开启权限。精简版检测到「已声明但未授权」时，会在播放开始时打开一次该授权页面。

说明：`apktool` 需自行安装；`apksigner` 在 Android SDK 的 `build-tools/<版本>/` 下。split APK（base + config）需要更复杂的处理，通常只修改 base 或先合并。

### 自动发布（GitHub Actions）

仓库自带三个 workflow（在 Actions 左侧各显示一个条目）：

- **Release**（`.github/workflows/release.yml`，push `v*` 标签或手动触发）：
  - `test`：运行单元测试并上传测试报告 Artifact；
  - `release`（仅 `v*` 标签）：构建不带 `-canary` 的正式版与 slim，上传 `lyricue-release`、`lyricue-slim`，校验后创建 GitHub Release，附件为已签名的 `app-release.apk` 和 `slim-release.apk`。手动触发只跑 `test`，不创建 Release。
- **Canary**（`.github/workflows/canary.yml`，push `main` 或手动触发）：运行单元测试，构建金丝雀版正式 APK 与 slim（`versionName` 带 `-canary` 后缀，如 `2.0.6-canary`），上传 `lyricue-canary-release`、`lyricue-canary-slim` 和测试报告，**不创建 Release**。
- **Debug**（`.github/workflows/debug.yml`，push `main` 或手动触发）：构建 Debug APK，上传 Artifact `lyricue-debug`。

金丝雀版与正式版包名相同、可互相覆盖安装；版本名后缀 `-canary` 用于区分，保留正式版请先备份。

Release 签名使用仓库 Secrets（Settings → Secrets and variables → Actions），正式版、金丝雀版与 slim 共用：

- `LYRICUE_KEYSTORE_BASE64`：keystore 文件的 Base64
- `LYRICUE_KEYSTORE_PASSWORD`
- `LYRICUE_KEY_ALIAS`
- `LYRICUE_KEY_PASSWORD`

未配置这些 Secrets 时不会产出已签名 APK，Artifact 上传步骤会失败并提示配置 Secrets；tag 发布也会在「Verify release APKs」步骤失败，不会把 unsigned 包发到 Release。

## 项目结构

```
app/src/main/java/com/domgur0/lyricue/
├─ core/       播放状态、设置、网络与封面
├─ data/       数据模型、Spotify、歌词解析与歌词源
├─ playback/   系统媒体会话读取
├─ platform/   通知监听、Flyme、SuperLyric 等服务
├─ lsp/        LSPosed 模块、SystemUI 悬浮层、通知与诊断
├─ overlay/    App 自绘悬浮歌词
└─ ui/         Compose 界面（歌词页、设置页、弹层）
```

## 贡献

欢迎提交 Issue 和 Pull Request。提交前请确保：

* `./gradlew testDebugUnitTest` 通过
* `./gradlew assembleDebug` 可以正常构建

## 致谢

* [Miuix](https://github.com/compose-miuix-ui/miuix) — HyperOS 风格 Compose 组件
* [Lyricify-Lyrics-Helper](https://github.com/Domgur0/Lyricify-Lyrics-Helper) — 原项目与歌词源参考
* [LyricProvider](https://github.com/Domgur0/LyricProvider) — 魅族歌词模块参考

## License

本项目基于 [Apache License 2.0](LICENSE) 发布。

## 已知限制

* 暂无逐字 / 音节级高亮
* 不支持酷狗 KRC 格式
* Spotify 官方歌词依赖非公开接口，可能失效
* 媒体卡片「词」按钮在部分 ROM 上不显示
* Flyme 状态栏歌词的滚动效果依赖系统支持

