# Lyricue · Miuix

用 **Kotlin + Jetpack Compose + [Miuix](https://github.com/compose-miuix-ui/miuix)** 重写的实时歌词 App。它读取音乐软件的播放状态并显示同步歌词；同一个 APK 同时是 LSPosed 模块，可在被勾选的音乐软件与 SystemUI 进程内注入播放状态读取和系统级悬浮歌词。

> 原项目：[Domgur0/Lyricify-Lyrics-Helper](https://github.com/Domgur0/Lyricify-Lyrics-Helper) → `Lyricify.Lyrics.App`（.NET MAUI，C# + XAML）。本项目是 Kotlin / Compose 重写，并增加了 LSPosed、SystemUI 悬浮、Flyme / SuperLyric 集成与通知诊断。

> 版本 2.0.0（versionCode 2）。Debug 包 applicationId 为 `com.domgur0.lyricue.debug`，可与正式版共存。

---

## 当前状态

- **已验证**：9 个测试类共 44 条离线单测通过（0 failures）；`assembleDebug assembleRelease` 构建成功。
- **产物**：Debug APK 13,028,985 字节；Release unsigned 1,688,871 字节（**未签名**）。
- **未真机验证**：Phase 34–40 的常驻音乐软件通知（id=1007）、订阅租约、多播放器权威过滤、暂停 120s、Flyme / SuperLyric、兼容模式播放控制、诊断查询。
- 历史验证（Phase 1–33）记录在 [docs/DESIGN-REVIEW.md](docs/DESIGN-REVIEW.md)。
- 最新阶段性代码审查见 [docs/CODE-REVIEW.md](docs/CODE-REVIEW.md)。

---

## 功能概览

- **歌词页**：正在播放卡片、封面、进度、当前行高亮、翻译 / 罗马音、跟随封面取色。
- **兼容模式**：通过「通知使用权」读取系统 MediaSession，支持任意音乐软件；无需 root / LSPosed。
- **LSP 精准模式**：LSPosed 模块 hook 被作用域勾选的音乐软件的 MediaSession，读取播放状态；勾选 SystemUI 后可绘制系统级悬浮歌词。
- **悬浮歌词**：App 自绘（`FloatingLyricsService`）与 SystemUI 绘制（`SystemUiOverlay`）两套实现；支持样式同步、锁定（点击穿透）、隐藏、暂停自动收起、长行滚动、横向微调（±25% 窗口宽度）。
- **音乐软件通知**：LSP + 无后台时由当前播放归属的音乐软件发送常驻通知（id=1007），提供显示 / 锁定 / 解锁 / 隐藏动作。
- **通知诊断**：设置 → 悬浮歌词 → 通知诊断，查看 SystemUI 状态与最近一次通知尝试；支持复制与清空。
- **Flyme 状态栏歌词**：`FlymeTicker`，通知 id=1006；**不再按设备门控，所有设备都发送 ticker 通知**。
- **SuperLyric**：`SuperLyricPublisher`，通过 `super_lyric` Binder 推送行级歌词；连接失败退避 8 秒。
- **歌词源**：Spotify 官方、网易云、QQ 音乐、LRCLIB、Musixmatch、AMLL / Melisma、Spicy Lyrics（来源弹层 8 项）。
- **繁简搜索变体**：标题与作者分别生成原文 / ICU 简体转换结果后再搜索。

---

## 三种模式与作用域配置

| 模式 | 判定 | 播放源 | 悬浮歌词 | Flyme / SuperLyric 发送者 | 作用域 / 权限 |
|---|---|---|---|---|---|
| **兼容** | LSP 关闭（`compatMode` 代码中固定 true，设置页无开关） | 系统 MediaSession；需要通知使用权；应用白名单为空表示全部应用 | App `FloatingLyricsService`；需要悬浮窗权限；LSP 关闭时 SystemUI 不绘制 | App `LyricsPublisherService`（Flyme 通知在 Lyricue 包内，SuperLyric 走 Binder） | 通知使用权、悬浮窗权限、Android 13+ 建议授予通知权限；「魅族歌词支持」只勾 Lyricue |
| **LSP（有后台，无后台模式关）** | LSP 开 + 无后台关 | 模块状态优先；模块状态缺失且已授权通知使用权时回退系统 MediaSession | App `FloatingLyricsService`；模块在音乐软件前台通过 `LspLaunchActivity` 拉起；需要悬浮窗权限；App 前台或 App 悬浮运行时 SystemUI 隐藏 | App `LyricsPublisherService` | LSPosed：对应音乐软件 +（可选）SystemUI；Flyme / SuperLyric 由 App 发送时作用域覆盖 Lyricue |
| **LSP + 无后台** | LSP 开 + 无后台开 | 模块状态（`LspPublisher`）推送给 SystemUI 与 App；SystemUI 不再自己轮询 MediaSession | SystemUI `SystemUiOverlay`（`TYPE_APPLICATION_OVERLAY`）；需勾选 SystemUI；锁定 = 点击穿透；无右上角恢复按钮；恢复依赖音乐软件通知 1007 | 模块内 `ModuleLyricPublisher`（在音乐软件进程发 Flyme ticker / SuperLyric；App 服务不启动） | LSPosed：对应音乐软件 + SystemUI；Flyme 的「魅族歌词支持」只勾该音乐软件；App 不要求运行 |

### 当前实现注意

- `noBackground` 控制模块是否拉起 App 服务，以及 Flyme / SuperLyric 由谁发送；SystemUI 是否绘制还取决于 `lspEnabled`、`overlayEnabled`、SystemUI 作用域、App 前台 / App 悬浮状态。
- `OverlayVisibility.appOwnsOverlay(lspEnabled, noBackground)` 统一所有权：兼容 / LSP 有后台 → App 画；LSP 无后台 → SystemUI 画。`MainActivity.onStart` 仍会调用 `ensureCompatOverlay`，但它在 LSP + 无后台时直接返回 false，不会启动 App 悬浮。
- `LspLaunchActivity` 在 `noBackground=false` 时由模块调用，用于拉起 App 悬浮服务，并检查 `overlayEnabled`。
- 兼容模式下 App UI / 悬浮面板已通过 `MediaController` 支持上一首 / 播放 / 下一首 / seek；App 悬浮面板的 `canControl` 覆盖 Spotify / Lsp / MediaSession。
- 只勾选音乐软件、不勾选 SystemUI 时，模块不会在音乐软件界面内绘制歌词；要有系统级悬浮需勾选 SystemUI，或让 App 自绘。
- SystemUI 已精简：不再轮询 MediaSession、不抓歌词、不做 200ms 高频刷新，只接收模块推送并绘制窗口。

---

## 安装与权限

### 构建产物

- `dist/Lyricue-2.0.0-debug.apk`：可安装，包名带 `.debug`。
- `dist/Lyricue-2.0.0-release-unsigned.apk`：R8 + 资源压缩后的**未签名**包，需要自行签名后安装。

### 兼容模式（无需 root / LSPosed）

1. 安装 APK。
2. 授予「通知使用权」（系统设置 → 通知使用权 → Lyricue）。
3. 授予「显示在其他应用上层」（系统设置 → 应用 → 特殊权限）。
4. Android 13+ 建议授予通知权限。
5. 打开 App，首次运行会自动开启悬浮歌词并启动 `FloatingLyricsService`。

### LSP 模式

1. 在 LSPosed 管理器中启用 Lyricue 模块。
2. 作用域勾选需要支持的音乐软件（例如 Spotify、网易云）。
3. 需要系统级悬浮时，额外勾选「系统界面」（`com.android.systemui`）。
4. 重启音乐软件或重启手机，让模块注入生效。
5. 打开 LSP 精准模式；无后台模式默认开启。

> Debug 包与正式包 applicationId 不同，LSPosed 作用域、魅族歌词支持 / SuperLyric 的作用域要对应实际安装包。

### Spotify 账号（可选）

- 仅在使用 Spotify Web API 播放源或 Spotify 官方歌词时需要。
- 在 [Spotify Dashboard](https://developer.spotify.com/dashboard) 创建应用，Redirect URI 配置为 `lyricify://callback`。
- 设置 → 系统集成 → Spotify 账号：填写 Client ID，可选填写 Client Secret。
- `sp_dc` 可选，用于 Spotify 官方歌词；等同于登录凭证，只保存在本机，输入框已掩码。
- LSP 模式不依赖 Spotify Web API 登录。

---

## 使用说明

### 歌词页

- 顶部正在播放卡片：封面、歌曲名、歌手、来源标记、进度、播放 / 暂停、上一首 / 下一首。
- 歌词列表：当前行高亮，点击某行可跳转（兼容模式通过 `MediaController.seekTo`，LSP 通过模块广播）。
- 无曲目时歌词区空白；有曲目但无歌词时显示「歌名 - 歌手」；搜索歌词时也显示「歌名 - 歌手」。
- 跟随封面取色只影响 App 主题，不影响悬浮歌词颜色。

### 设置页分组

- **配置检查**：按当前模式检查必需权限（兼容需通知使用权；LSP 无后台不要求通知使用权 / 悬浮窗权限）。
- **播放与歌词**：LSP 精准模式、无后台模式、媒体卡片「词」按钮、歌词来源（8 项）、应用白名单。
- **悬浮歌词**：显示悬浮歌词、样式、通知诊断（仅 LSP 模式显示）。
- **外观**：主题、跟随封面取色、歌词字号。
- **系统集成**：Spotify 账号、通知使用权、Flyme 状态栏歌词、SuperLyric 集成（状态实时刷新）、Spicy Lyrics 密钥。
- **关于**：版本、歌词数据、GitHub、演示模式（仅 Debug）。

### 悬浮歌词

- 点歌词打开控制面板；面板包含锁定、上一首、播放 / 暂停、下一首、歌词设置。
- 歌词设置：颜色预设 / 自定义颜色、字号、显示行数（1–3 行）、副行（翻译 / 罗马音 / 关闭）。
- 锁定后窗口为 `FLAG_NOT_TOUCHABLE`，点击穿透；解锁入口见通知或面板。
- App 悬浮在暂停约 3 秒后隐藏，SystemUI 悬浮在暂停约 5 秒后隐藏；恢复播放后重新出现。
- 长歌词单行滚动，滚动在行时长约 80% 处完成；暂停时冻结；SystemUI 的滚动由 Compose 内部按帧推进。
- 悬浮开关关闭后不会自动重新打开（首次运行自动开启一次）；App 通知的「隐藏」会持久化关闭开关。
- 当前没有右上角「解锁 / 显示歌词」悬浮小按钮；恢复入口是音乐软件通知 1007 或 App 通知 1001。

### 媒体卡片「词」按钮

- 模块会向 `PlaybackState` 注入名为「词」的自定义动作（`LSP_TOGGLE`）。
- **HyperOS 媒体卡片不渲染该自定义动作**；部分 ROM 或 `dumpsys media_session` 可见。
- 设置页文案为「尝试在系统媒体卡片显示『词』按钮（部分 ROM 不显示）」，开关只控制是否注入。

---

## Flyme 与 SuperLyric

### Flyme 状态栏歌词

- 实现：`FlymeTicker`，通知 id=1006，渠道 `lyricify_overlay`，flags `FLAG_ALWAYS_SHOW_TICKER | FLAG_ONLY_UPDATE_TICKER`，ticker 文本为当前歌词行，contentTitle / contentText 为歌曲名。
- **不做设备门控**：所有设备开启后都会发送 ticker 通知；非魅族 ROM 上是否滚动显示由系统决定（通常表现为普通通知）。
- App 路径：`LyricsPublisherService` 每 2 秒强制重发当前行，便于模块晚挂载时收到。
- 模块路径：`ModuleLyricPublisher` 在音乐软件进程内发送，同样 `force = true`。
- 模块路径使用通知 id=1006，可能与音乐软件自身通知 id 冲突，导致通知互相覆盖。
- 「魅族歌词支持」作用域：
  - 兼容 / LSP 有后台：只勾 Lyricue。
  - LSP + 无后台：只勾当前音乐软件。

### SuperLyric

- 实现：`SuperLyricPublisher`，通过 `android.os.ServiceManager` 获取 `super_lyric` Binder，手写 AIDL 事务，推送 `text / start / end`，暂停 / 停止时发送 stop。
- 连接失败后退避 8 秒；状态通过 `statusFlow` 在设置页实时显示。
- App 路径：`LyricsPublisherService` 观察 `PlayerHub.state` 推送。
- 模块路径：`ModuleLyricPublisher` 在音乐软件进程内推送。
- 当前未真机验证；`ServiceManager` 反射在部分 ROM 上可能被隐藏 API 限制拦截，失败会静默降级。
- 作用域：与 Flyme 类似，App 发送时覆盖 Lyricue；LSP + 无后台时覆盖音乐软件。

---

## 歌词源

| Provider | 使用方 | 鉴权 / 条件 | 说明 |
|---|---|---|---|
| Spotify 官方 | 仅 App | `sp_dc` + Spotify track id | 非公开接口；仅行级时间轴；失败回退 |
| 网易云 | App、模块、SystemUI | 无 | 搜索 + 歌词；支持翻译和罗马音 |
| QQ 音乐 | App、模块、SystemUI | 无 | 搜索 + 歌词 / 翻译 |
| LRCLIB | App、模块、SystemUI | 无 | exact / search；仅同步歌词 |
| Musixmatch | 仅 App | 访客 token | 搜索 + 字幕；网络验证不完整 |
| AMLL / Melisma 曲库 | 仅 App | 需要 Spotify ID | TTML DB `?format=lrc`；行级 |
| Spicy Lyrics | 仅 App | `sl_pk_` 客户端密钥 | 搜索 + 歌词；需自行申请密钥 |

### 自动顺序

- App：Spotify（有 `sp_dc`）→ 网易云 → QQ → LRCLIB → Musixmatch → AMLL → Spicy（有密钥）。
- 模块 / SystemUI：网易云 → LRCLIB → QQ（不含 Spotify / Musixmatch / AMLL / Spicy）。

### 当前限制

- `LyricsRepository` 是「变体外层、providers 内层」：先对所有 provider 试原变体，再试下一个变体。
- 模块 / SystemUI 不读取 App 的歌词来源设置，固定使用网易云 / LRCLIB / QQ。
- 抓取失败后 `SystemUiLyrics` 会清空 key，下次可重试。
- 模块和 SystemUI 不再各自抓取（SystemUI 已删除 `LocalLyrics`，只接收模块推送）。
- `QueryVariants` 不用于按 ID 查询的 Spotify 官方和 AMLL。

### 繁简搜索变体

- 实现：`QueryVariants.of`。
- 标题和作者分别生成原文与 ICU `Traditional-Simplified` 转换结果。
- 顺序：原/原 → 原/简 → 简/原 → 简/简，去重后最多 4 个。
- 应用于 App 的 `LyricsRepository` 与音乐软件进程的 `SystemUiLyrics`。
- ICU 不可用时自动退回原文。

---

## 音乐软件通知与诊断

### 通知 ID 一览

| ID | 发送方 | 渠道 | 说明 |
|---|---|---|---|
| 1001 | Lyricue App | `lyricify_overlay` | `FloatingLyricsService` 前台通知；动作：锁定 / 解锁、隐藏 |
| 1005 | Lyricue App | `lyricify_overlay` | `LyricsPublisherService` 前台通知（Flyme / SuperLyric 推送时） |
| 1006 | App 或音乐软件 | `lyricify_overlay` | Flyme ticker 通知；App 路径在 Lyricue 包，模块路径在音乐软件包 |
| 1007 | 播放归属音乐软件 | `lyricify_overlay` | `LockNotifier` 常驻低优先级通知，LSP + 无后台时使用 |

### 音乐软件通知 1007

- 发送条件：`packageName == sourcePackage` 且 `lspEnabled && noBackground && overlayEnabled`。
- 状态来源：SystemUI 的 `shown = root != null && !hidden`。
- 动作：
  - 未显示：标题「悬浮歌词未显示」，动作「显示歌词」。
  - 显示中：标题「悬浮歌词显示中」，动作「锁定 / 隐藏」。
  - 已锁定：标题「悬浮歌词已锁定」，动作「解锁 / 隐藏」。
- 只有当前播放归属包名的音乐软件发通知；其余已注入的音乐软件会取消通知。
- 音乐软件启动后主动查询 SystemUI，并每 5 秒查询一次；SystemUI 应答时同时下发当前外观 / 模式设置。
- SystemUI 每 1.5 秒兜底同步状态；窗口创建 / 移除、锁定 / 解锁、隐藏 / 显示、暂停自动收起时也会立即广播。
- 通知失败不提前消费签名，下次状态变化可重试。

### 诊断

- 入口：设置 → 悬浮歌词 → 通知诊断（仅 LSP 模式显示）。
- 内容：SystemUI 最近状态、最近一次音乐软件通知尝试（包名、shown / locked / hidden、sourcePackage、lsp / noBackground / overlayEnabled、result、detail）、最近事件。
- detail 包含 `areNotificationsEnabled` 与渠道重要性。
- 支持「复制诊断信息」与「清空诊断」。
- 打开诊断页时主动向模块查询缓冲诊断；模块仅在 App 订阅（`LspPublisher.isBridgeActive()`）时广播诊断，避免无后台唤醒 App。
- LSP 日志包含 `[LyricueLSP] notify ...`。

### 写实限制

- 1007 通知可能因音乐软件通知权限 / 渠道被拦截、作用域或状态不匹配、SystemUI 未响应、App 悬浮接管等原因不显示。
- 诊断中的 `posted` 只表示 `NotificationManager.notify()` 未抛异常，不代表通知实际可见。
- 诊断弹层打开期间不会自动刷新，需要关闭重开。
- 随机 token 为 trust-on-first-use：通过广播下发，同权限应用仍可能截获。

---

## 架构

```
app/src/main/java/com/lyricify/lyrics/miuix/
├─ LyricueApplication.kt          进程入口：Context 与 PlayerHub 初始化
├─ MainActivity.kt                 edge-to-edge + Compose 根，前后台订阅与外观推送
├─ auth/SpotifyCallbackActivity.kt   lyricify://callback 深链 → 换 token
├─ core/
│  ├─ PlayerHub.kt                 进程级状态源：轮询、当前行、歌词、播放控制
│  ├─ SettingsStore.kt             全部偏好（StateFlow）
│  ├─ Http.kt                      OkHttp 封装
│  ├─ ArtworkLoader.kt             封面下载 + 主色提取
│  ├─ AppContextHolder.kt          应用 Context
│  └─ NotificationAccess.kt        通知使用权 / 悬浮窗权限
├─ data/
│  ├─ model/Models.kt              Track / LyricLine / Lyrics / TrackQuery
│  ├─ spotify/                     SpotifyAuth、SpotifyApi、SpotifyTotp
│  └─ lyrics/                      LrcParser、TextMatch、QueryVariants、LyricsRepository、providers/
├─ playback/MediaSessionPlaybackSource.kt   兼容模式读取系统媒体会话
├─ platform/
│  ├─ MediaSessionListenerService.kt        通知监听（媒体会话缓存）
│  ├─ FlymeTicker.kt                        Flyme 状态栏 ticker
│  ├─ Flyme.kt                              Flyme 设备判断（保留，无调用方）
│  ├─ SuperLyricPublisher.kt                SuperLyric Binder 桥
│  ├─ LyricsPublisherService.kt             Flyme / SuperLyric 常驻前台服务
│  └─ PublisherLauncher.kt                  决定由 App 还是模块发送
├─ lsp/
│  ├─ LspModule.kt              LSPosed 入口：hook MediaSession、注入动作、控制转发
│  ├─ LspPublisher.kt           音乐软件进程内的状态 / 心跳 / 广播出口
│  ├─ LspToken.kt               随机 token 与校验
│  ├─ SystemUiOverlay.kt        SystemUI 侧系统级歌词窗口 + 控制面板
│  ├─ SystemUiCompose.kt        Compose 版歌词 UI
│  ├─ SystemUiBridge.kt         音乐软件 → SystemUI → App 的广播通道
│  ├─ SystemUiLyrics.kt         音乐软件进程内抓歌词
│  ├─ OverlayPrefs.kt           模块缓存的外观 / 模式设置
│  ├─ OverlayAppearance.kt      外观 codec
│  ├─ OverlayVisibility.kt      悬浮可见性与所有权规则
│  ├─ OverlayNotificationRules.kt 通知动作规则
│  ├─ LockNotifier.kt           音乐软件通知 1007
│  ├─ OverlayDiagnostics.kt     通知诊断记录与格式化
│  ├─ ModuleLyricPublisher.kt   模块侧 Flyme / SuperLyric 推送
│  ├─ LspProtocol.kt            广播协议
│  ├─ LspPlaybackSource.kt      模块推来的播放状态
│  ├─ LspSubscription.kt        订阅 / 退订（owner 引用计数）
│  ├─ LspStateClient.kt         App 侧状态 / 歌词解析入口
│  ├─ LspStateReceiver.kt       接收状态 / 歌词 / 诊断广播
│  ├─ LspOverlayChangeReceiver.kt 模块面板修改回传 App
│  ├─ LspOverlaySettings.kt     App 外观 / 模式推送
│  ├─ LspLaunchActivity.kt      noBackground=false 时由模块拉起 App 悬浮服务
│  └─ PlaybackSnapshot.kt       位置时钟 + LyricIndex
├─ overlay/
│  ├─ FloatingLyricsService.kt   兼容 / 有后台模式的 App 自绘悬浮窗
│  ├─ OverlayLauncher.kt         启动 / 停止 App 悬浮
│  └─ OverlayLifecycleOwner.kt   Service 里给 Compose 用的 Lifecycle
└─ ui/
   ├─ LyricueApp.kt              Scaffold + NavigationBar + 弹层
   ├─ LyricsScreen.kt             正在播放卡片 + 歌词列表
   ├─ SettingsScreen.kt           分组设置页 + 诊断弹层
   ├─ sheets/Sheets.kt            账号 / 单选 / 白名单 / 取色
   ├─ components/                 封面、分组、占位态、色板
   └─ theme/LyricueTheme.kt      ThemeController + 封面取色
```

### 数据流

- 兼容模式：系统 MediaSession → `MediaSessionListenerService` / `MediaSessionPlaybackSource` → `PlayerHub` → UI / `FloatingLyricsService` / `LyricsPublisherService`。
- LSP 模式：音乐软件 MediaSession hooks → `LspPublisher` → `SystemUiBridge` → SystemUI `SystemUiOverlay`；同时 `LspStateReceiver` → `LspStateClient` → `PlayerHub`。
- 歌词：`PlayerHub` → `LyricsRepository` → providers；模块使用 `SystemUiLyrics`，SystemUI 只接收模块推送的歌词。

---

## 构建

### 环境

| 工具 | 版本 |
|---|---|
| JDK | 21 |
| Android SDK | compileSdk 37.2，targetSdk 36，minSdk 26 |
| Gradle | 9.7.1 |
| AGP | 9.4.1 |
| Kotlin | 2.4.20 |
| Compose BOM | 2026.09.00 |
| Miuix | 0.9.4（`miuix-ui-android` / `miuix-preference-android` / `miuix-icons-android`） |
| OkHttp | 5.5.1 |
| kotlinx.serialization | 1.13.0 |
| Xposed API | `de.robv.android.xposed:api:82`（`compileOnly`，不打进 APK） |

### 命令

```bash
# local.properties 写入你的 SDK 路径
# sdk.dir=C\:\\path\\to\\android-sdk

./gradlew assembleDebug
./gradlew assembleRelease
./gradlew testDebugUnitTest
```

- Debug APK：`app/build/outputs/apk/debug/app-debug.apk`。
- Release APK：R8 + 资源压缩，需要自行配置签名；当前 `dist/Lyricue-2.0.0-release-unsigned.apk` 未签名。
- 当前 `dist` 产物：
  - Debug：13,028,985 bytes。
  - Release unsigned：1,688,871 bytes。

### 测试

- 离线 9 个测试类共 44 条：
  - `LyricsLogicTest` 11
  - `PlaybackSnapshotTest` 13
  - `OverlayAppearanceTest` 6
  - `OverlayDiagnosticsTest` 3
  - `OverlayNotificationRulesTest` 4
  - `OverlayOwnershipTest` 2
  - `QueryVariantsTest` 2
  - `LspTokenTest` 2
  - `LspSubscriptionTest` 1
- 网络测试 3 条：
  - `QqProviderNetworkTest` 1 条（不跳过）
  - `NewProvidersNetworkTest` 2 条（离线时跳过）
- `P0-EXEC.yml` / `EVIDENCE.md` 记录了测试、构建和静态检查结果；不包含真机验证。

---

## 发布正式版需要什么操作

1. **生成签名 keystore**（只做一次，妥善备份）：

   ```bash
   keytool -genkeypair -v -keystore lyricify-release.jks -alias lyricify \
     -keyalg RSA -keysize 2048 -validity 10000
   ```

2. **在 `app/build.gradle.kts` 配置 signingConfigs**（或用环境变量/`gradle.properties`，不要把密码提交到仓库）：

   ```kotlin
   android {
       signingConfigs {
           create("release") {
               storeFile = file(System.getenv("LYRICIFY_KEYSTORE") ?: "lyricify-release.jks")
               storePassword = System.getenv("LYRICIFY_STORE_PASSWORD")
               keyAlias = System.getenv("LYRICIFY_KEY_ALIAS")
               keyPassword = System.getenv("LYRICIFY_KEY_PASSWORD")
           }
       }
       buildTypes {
           release {
               signingConfig = signingConfigs.getByName("release")
           }
       }
   }
   ```

3. **更新版本号**：`versionCode` 递增，`versionName` 改为正式版本（当前 2.0.0 / 2）。

4. **构建**：`./gradlew clean assembleRelease`，产物在 `app/build/outputs/apk/release/app-release.apk`。

5. **校验签名**：`apksigner verify --verbose app/build/outputs/apk/release/app-release.apk`，确认 v2/v3 签名通过。

6. **确认发布配置**：
   - `AndroidManifest.xml`：`allowBackup="false"`、组件 exported 与随机 token 校验、LSPosed 入口（`xposed_init`）。
   - `app/proguard-rules.pro`：保留 `LspModule` / `LspProtocol` 规则。
   - 应用名、图标、`applicationId`（正式包 `com.domgur0.lyricue`）。
   - 补 `LICENSE` 文件（原项目与 Miuix 为 Apache-2.0）。
   - 填写 CHANGELOG / 发布说明。

7. **真机回归清单**（发布前必须，当前尚未完成）：
   - 三种模式（兼容 / LSP 有后台 / LSP 无后台）悬浮歌词显示与所有权；
   - 通知 1007 的显示 / 锁定 / 解锁 / 隐藏；
   - 暂停 30 秒后曲目保留、多播放器切换、播放控制；
   - Flyme ticker（非魅族设备也应发通知）、SuperLyric；
   - 诊断页查询与清空、兼容模式控制。

8. **上传分发**：GitHub Release（附带 APK 与校验和）或应用商店；LSPosed 模块需在 README / Release 说明中注明作用域与 Debug/Release 包名差异。

---

## 常见问题与限制

### 媒体卡片「词」按钮不显示

- HyperOS 媒体卡片不渲染 `PlaybackState` 自定义动作；只有部分 ROM 或 `dumpsys media_session` 可见。
- 恢复悬浮歌词请使用音乐软件通知 1007、App 通知 1001 或悬浮面板。

### 音乐软件通知 1007 偶发不显示

- 检查 LSP 模式、无后台模式、悬浮歌词总开关、LSPosed 作用域、当前播放归属包名、音乐软件通知权限与渠道。
- 打开设置 → 悬浮歌词 → 通知诊断查看最近一次通知尝试的 result / detail；也可以看 logcat 中的 `[LyricueLSP] notify ...`。
- `posted` 不代表通知可见；如果 result 为 skipped，检查 owner / mode gate；failed 检查异常信息。
- 诊断弹层不会自动刷新；关闭重开后查看。

### Flyme 状态栏歌词

- 不做设备门控：所有设备开启后都会发送 ticker 通知（id=1006）；非魅族 ROM 上是否滚动显示由系统决定，可能只是普通通知。
- 模块路径通知 id=1006 可能与音乐软件自身通知冲突。

### SuperLyric

- 需要安装对应模块并配置作用域；当前未真机验证。
- `ServiceManager` 反射可能被隐藏 API 限制拦截，失败会静默降级。
- 连接失败后退避 8 秒，设置页状态实时显示。

### LSP 暂停后状态

- 模块暂停时每 5 秒心跳；`LspPlaybackSource` 暂停状态 120 秒才过期（播放仍 30 秒）。超过 120 秒无心跳仍可能清空。

### 多音乐软件同时活跃

- SystemUI 有来源权威过滤与 `seq` 去重：非播放来源 5 秒内不能覆盖当前播放来源。但仍建议同一时间只保留一个活跃播放器。

### 其他限制

- 没有逐字 / 音节高亮（Spicy 音节会合并为行）。
- 没有酷狗 KRC。
- 没有 iOS。
- Spotify 官方歌词依赖 `sp_dc` 和私有接口，可能失效；`sp_dc` 等同于登录凭证，只保存在本机。
- 模块 `OverlayAppearance.of` 字号上限 32、不透明度下限 0.2，与 Store 的 12–36 / 0.3–1 存在不一致（见 [docs/CODE-REVIEW.md](docs/CODE-REVIEW.md)）。
- 本仓库当前没有 LICENSE 文件；原项目和 Miuix 为 Apache-2.0，发布前应补齐 LICENSE。

---

## License

原项目与本次重构遵循 Apache License 2.0；Miuix 亦为 Apache-2.0。当前仓库未包含 LICENSE 文件，分发前请补充。

## 参考

- [上游项目](https://github.com/Domgur0/Lyricify-Lyrics-Helper)
- [Miuix](https://github.com/compose-miuix-ui/miuix)
- [架构审查与历史验证记录](docs/DESIGN-REVIEW.md)
- [阶段性代码审查](docs/CODE-REVIEW.md)
- [阶段证据](EVIDENCE.md)
- [P0 检查记录](P0-EXEC.yml)

### 项目改名与包名（Phase 41）

- 应用显示名改为 **Lyricue**；正式版包名 `com.domgur0.lyricue`，Debug 为 `com.domgur0.lyricue.debug`。
- 源码目录迁移到 `com/domgur0/lyricue`，xposed_init、主题名、日志标签、User-Agent、通知文案同步改名。
- 上游项目名与 `lyricify://callback` 回调 scheme、通知渠道 ID 保持不变。
