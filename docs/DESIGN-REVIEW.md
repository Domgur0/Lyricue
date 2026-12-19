# Lyricify-Miuix 架构审查与重构规划

> 方法：codebase-design（深模块 / 接口 / 接缝 / 深度 / leverage / locality）。
> 范围：`lsp/` 整个子系统 + `PlayerHub` 的状态与歌词路径 + 两套悬浮窗（App / SystemUI）。
> 结论先行：**当前 LSP 不是「一个模块」，而是一份被 6 处缓存的广播协议**。主页空、歌词卡住、样式回退都是同一个根因的不同症状。

---

## 1. 现状地图

| 模块 | 接口（调用方必须知道的事） | 实现 | 判定 |
|---|---|---|---|
| `LspModule.Bridge` | 27 个 action/extra 常量；广播是否送达、时机、顺序、订阅状态全由调用方猜 | hook + 序列化 + 心跳 + 广播 + 控制 | 浅接口、隐含协议 |
| `SystemUiOverlay` | 需要知道状态广播、App 前台心跳、外观 prefs、暂停/停止规则 | 窗口生命周期 + 位置时钟 + 歌词索引 + 面板 | 深，但与广播强耦合 |
| `SystemUiCompose` | `Ui` 数据类 + callbacks（约 20 个） | 全部 Compose 渲染 | 接口偏大，但纯 UI 可测 |
| `SystemUiLyrics` | 抓取 + 缓存 + 同时推 SystemUI 和 App | 抓取/缓存/双发 | 职责混杂 |
| `LspPlaybackSource` | `update(json)` / `snapshot()`；调用方要知道 JSON 字段 | 解析 + 单调位置 + 缓存 | 隐藏了 JSON，但**不隐藏传输** |
| `OverlayPrefs` | 外观字段 + 广播解析 + 持久化 | 三合一 | 外观的第三份编解码 |
| `SpotifyOverlay` | 441 行，但仍被 `LspModule` 调用 `onMetadataChanged/onPlaybackStateChanged` | 渲染入口 `attach()` 已无调用方 | **死代码 + 状态残留** |
| `PlayerHub` | 561 行，同时拥有 Spotify API / MediaSession / LSP / 歌词 / 封面 / 主题 | 单一 `when` 选源，无回退 | 上帝对象 |
| `FloatingLyricsService` | 969 行，服务 + Compose UI + 面板 + 设置 UI | 全在一个文件 | 深但不可测 |

---

## 2. 缺陷与症状的对应关系

### 2.1 主页一直空 → 状态传输没有接缝，也没有回退

`PlayerHub.pollOnce()`：

```kotlin
when {
    settings.lspEnabled.value -> LspPlaybackSource.snapshot()
    compat -> mediaSource.snapshot()
    else -> api.currentlyPlaying()
}
```

- LSP 分支是**硬选择**：模块广播一断，track 就是 null，直接落到 `"LSP 模式：在 Spotify 播放歌曲"` 空态；
- 明明同一台设备上 `MediaSession` 还能读到 Spotify 的会话，但 LSP 模式下完全不走；
- 模块侧 `Bridge` 的订阅监听、心跳、广播对象分散在 `LspModule` / `SystemUiBridge` / `SystemUiLyrics`，App 侧还要自己维护 `LspSubscription` 与 `LspStateReceiver`。**没有单一接口负责「给我当前播放状态」**。

### 2.2 前台卡顿 → 位置时钟有 4 份实现

- 模块 `Bridge`: `positionMs + elapsed × speed`（`effectivePosition()`）
- SystemUI `SystemUiOverlay`: 另一份 `estimatedPositionMs()`
- `LspPlaybackSource`: 第三份单调推进
- `PlayerHub.tick()`: 第四份 `track.positionMs + elapsed`

四份时钟各自处理「回退 / seek / 暂停」，阈值不同（800 / 1500 / 无）。任何一处更新节奏不同，渲染层就停在旧行。**位置应该是 `PlaybackSnapshot` 上的一个纯函数，只有一份实现。**

### 2.3 歌词同步/主页歌词 → 两条抓取路径 + 一次性推送

- App 自己 `LyricsRepository` 抓（可能和模块结果不同）；
- 模块 `SystemUiLyrics` 抓完再 `LSP_LYRICS` 推给 App；
- 推送是一次性的，订阅晚到、进程重启、track 先到歌词后到都靠零散的 pending 逻辑兜底；
- `SystemUiBridge.sendLyrics` 与 `sendLyricsToApp` 各自序列化一遍（第三份 codec）。

### 2.4 样式回退 → 外观设置有三份编解码

- `LspOverlaySettings`（App → 模块 JSON）
- `LspOverlayChangeReceiver`（模块 → App 的 key/value）
- `OverlayPrefs`（模块侧 parse + persist）

三处字段名各自硬编码（`fontSize` / `customColor` / `appForeground` / `noBackground`…），漏一个就出现「调完又变回去」。

### 2.5 死代码

`SpotifyOverlay` 的 `attach()` 已无调用方（渲染统一到 SystemUI），但 `LspModule` 仍在喂它 metadata/state，`SpotifyOverlay` 也在维护歌词抓取/位置/面板。删掉它不会减少任何用户可见能力，只会减少 441 行与一份时钟。

---

## 3. 目标设计

### 3.1 新增纯数据模块：`PlaybackSnapshot`

```kotlin
data class PlaybackSnapshot(
    val title: String, val artist: String, val album: String,
    val durationMs: Long, val positionMs: Long,
    val speed: Float, val isPlaying: Boolean,
    val anchorAt: Long,            // elapsedRealtime
) {
    fun positionAt(now: Long): Long          // 单调 + clamp(duration)
    fun isStale(now: Long, ttlMs: Long): Boolean
}

data class LyricsDoc(val title: String, val lines: List<LyricLine>)
fun LyricIndex.indexOf(positionMs: Long): Int
```

接口 2 个函数；**所有位置/回退/seek/索引逻辑集中在这里**，可用纯 JVM 单测覆盖。

### 3.2 Spotify 进程：`LspPublisher`（深模块）

```kotlin
object LspPublisher {
    fun install(app: Context)                       // hook + 订阅监听 + prefs
    fun onMetadata(m: MediaMetadata)
    fun onPlaybackState(s: PlaybackState)
    fun publishLyrics(doc: LyricsDoc)
}
```

隐藏在内部：hook、500ms 心跳、`PlaybackSnapshot` 构建、序列化、两条投递（App receiver / SystemUI）、订阅生命周期、歌词缓存。外部只剩「喂数据」和「装」。

### 3.3 App 进程：`LspStateClient`（深模块）

```kotlin
object LspStateClient {
    val snapshots: StateFlow<PlaybackSnapshot?>
    val lyrics: StateFlow<LyricsDoc?>
    fun start(context: Context)   // 订阅 + 注册 receiver + 心跳
    fun stop(context: Context)
}
```

`PlayerHub` 只依赖 `snapshots/lyrics`，不再碰 `LspProtocol`。`pollOnce` 改成**回退链**：

```
LSP snapshot（新鲜） → MediaSession（有通知权限时） → Spotify API
```

歌词：`LspStateClient.lyrics` 优先；为空则 `LyricsRepository` 抓（保留现有降级链）。

### 3.4 SystemUI 进程：`OverlayController` + 纯 `OverlayUiState`

```kotlin
class OverlayController(context) {
    fun start(); fun stop()
    val ui: StateFlow<OverlayUiState>   // 面板/锁定/行/翻译/next
}
```

窗口、可见性规则（App 前台 / 停止 / 暂停 / 无后台模式 / 位置时钟）、歌词索引全部收进 controller；`SystemUiCompose` 只做 `OverlayUiState -> UI`，可以用截图测试。

### 3.5 外观：`OverlayAppearance` 单一 codec

```kotlin
data class OverlayAppearance(
    val accent: Int, val fontSize: Int, val lines: Int,
    val secondary: SecondaryMode, val opacity: Float,
    val noBackground: Boolean,
)
object OverlayAppearanceCodec { fun encode(a): String; fun decode(s): Result<OverlayAppearance> }
```

App ↔ 模块双向只走这一份 JSON（含版本号），删掉 `LspOverlayChangeReceiver` 的 key/value 分支与 `OverlayPrefs` 的散字段。

---

## 4. 迁移计划（每步可独立提交、可回滚）

### Phase 1（低风险，先止血）
1. 新建 `PlaybackSnapshot` + `LyricIndex`，补单测（单调、seek、暂停、边界）。
2. `LspPlaybackSource` / `SystemUiOverlay` / `PlayerHub.tick` 改用 `positionAt()`，删各自时钟。
3. `PlayerHub.pollOnce` 加 MediaSession 回退；`LspStateClient` 先做成对 `LspPlaybackSource` 的薄包装。
4. 删除 `SpotifyOverlay` 及 `LspModule` 里对它的调用（441 行）。
   **验证**：K90 上主页不再空；前台播放 10 分钟不出现卡行。

### Phase 2（接缝收敛）
5. 把 `Bridge` 从 `LspModule` 抽出为 `LspPublisher`，接口只留 `install/onMetadata/onPlaybackState/publishLyrics`。
6. App 侧 `LspStateClient` 接管订阅、receiver、心跳；`PlayerHub` 只读 Flow。
7. 歌词统一为 `LyricsDoc` 一条流：模块抓到就 publish，App 订阅立刻补发；App 只在没有时自己抓。
   **验证**：暂停状态打开 App 立即有歌；冷启动、切歌、杀进程重开各测一次。

### Phase 3（外观与渲染）
8. `OverlayAppearance` codec 替换三份编解码；设置页、面板、模块共用。
9. `OverlayController` 接管窗口生命周期与可见性规则；`SystemUiCompose` 变纯 UI。
10. 无后台模式语义收进 controller（`noBackground=false` 时模块只负责拉起 App，不绘制）。
   **验证**：调色/字号/行数后打开 App 不回退；无后台模式开关切换只保留一套悬浮。

### Phase 4（测试与打包）
11. 纯 JVM 测试：`PlaybackSnapshot.positionAt`（回退/seek/暂停/时长 clamp）、`LyricIndex`、`OverlayAppearanceCodec` round-trip。
12. `assembleRelease` + `testDebugUnitTest`；更新 README 架构图。
13. K90 真机验收清单（见下）。

---

## 5. 测试策略

- **单元测试（无需设备）**：位置函数 12 条、索引 6 条、codec 4 条、歌词 pending 合并 4 条。
- **契约测试**：`LspPublisher` 的 JSON 由 `PlaybackSnapshot` 生成，`LspStateClient` 解析同一结构；用同一份 fixture 双向断言，避免字段漏改。
- **渲染回归**：`OverlayUiState` → 截图（`check_design`/`look_design` 的机制可复用到 Compose 预览）。
- **真机矩阵**：K90（Android 15 / KSU / LSPosed）、MuMu（Android 12 / AOSP）。

---

## 6. K90 / KSU 验证方案

现状：`adb devices` 能看到 `eff02ea6`，但 `adb shell` 是 `uid=2000(shell)`，`su` 不在 PATH（KernelSU 的 su 在 `/data/adb/ksu/bin`，shell 无权执行）。

不依赖 root 也能做的验证：

1. `adb logcat -d | grep -E "LyricifyLSP|LSP snapshot|LSP lyrics"`：确认模块是否注入 Spotify、是否在推状态、App 是否收到；
2. `adb exec-out screencap -p`：主页/悬浮窗截图；
3. `adb shell am force-stop com.spotify.music` / `cmd media_session dispatch play|pause`：复现暂停、停止、杀进程场景。

要读 LSPosed 作用域/模块状态时才需要 root。可选路径：

- KernelSU 管理器 → 超级用户 → 给「Shell」授权（部分 KSU 版本叫「允许 ADB shell 使用 root」），之后 `adb shell su -c ...` 可用；
- 或在 KSU 设置里开启「ADB Root」（`adb root` 后 shell 直接是 root）；
- 不能用 root 时，改用 LSPosed 管理器界面确认作用域（Spotify + 系统界面）并重启。

建议验收脚本（无需 root）：

```
adb shell am force-stop com.spotify.music
adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.spotify.music
adb shell cmd media_session dispatch play
sleep 5 && adb shell am start -n com.domgur0.lyricue.debug/com.domgur0.lyricue.MainActivity
sleep 5 && adb exec-out screencap -p > k90_app.png
adb logcat -d | grep -E "LyricifyLSP|LSP snapshot|LSP lyrics" | tail -30
```

---

## 7. 风险与取舍

| 风险 | 缓解 |
|---|---|
| 重构期两套传输并存 | Phase 1 只加回退、不动协议；Phase 2 一次性切换，旧 broadcast 保留一个版本 |
| SystemUI 注入导致系统界面不稳 | controller 内部 try/catch；开关（无后台模式）可退回 App 模式 |
| 外观 codec 迁移丢设置 | 带版本号 + 读取旧 key 迁移一次 |
| KSU 无 root 影响验证 | 先靠 logcat + 截图；root 只用于读 LSPosed DB，不阻塞功能验收 |

---

## 8. 结论

当前问题不是「某个回调没写对」，而是 **LSP 子系统的接缝放错了位置**：状态、位置、歌词、外观都通过广播隐式协议在 5~6 个对象间复制。按上面的重构，把「状态」收敛成 `PlaybackSnapshot` 一个纯数据模块、把传输收敛成 `LspPublisher` / `LspStateClient` 两个深模块、把渲染收敛成 `OverlayController`，三个症状会同时消失，且可以用单测锁住。

---

## 9. Phase 1 实施记录（2026-11-14）

已完成：

1. 新增 `lsp/PlaybackSnapshot.kt`（纯数据 + `positionAt` / `mergedWith` + `LyricIndex`），
   13 条 JVM 单测覆盖：暂停、倍速、时长 clamp、滞后、前后 seek、切歌、索引边界。
2. 四份位置时钟统一到 `PlaybackSnapshot`：
   - `LspPlaybackSource`：改为锚点快照 + `mergedWith`，`snapshot()` 用 `positionAt(now)`；
   - `SystemUiOverlay`：删除本地 `positionMs/speed/positionUpdatedAt` 与二分查找，改用 `clock.positionAt` + `LyricIndex`；
   - `PlayerHub.tick()`：用 `lastAnchor.positionAt(now)`；`applyTrack` 建锚点，`resetTrack` 清空；
   - 模块 `Bridge.effectivePosition()`：用同一个 `PlaybackSnapshot`。
3. `PlayerHub.pollOnce()` 加回退链：LSP 快照 → 系统 MediaSession（有通知权限时）。
4. 删除 `SpotifyOverlay`（441 行）及其在 `LspModule` 里的状态喂送；`XposedLog` 拆分为独立文件；
   Spotify 媒体卡片的「隐藏歌词」动作新增 `ACTION_SYSTEM_HIDE`，转给 SystemUI 悬浮窗。

编译通过，`testDebugUnitTest` 全绿（新增 13 条 + 原有 12 条）。

K90 真机验证（Android 15 / KSU）：

- LSPosed DB 查询结果：模块 `com.domgur0.lyricue.debug` 已启用（`enabled=1`），
  scope 含 `com.spotify.music` 与 `com.android.systemui`；
- 注入检查：`/proc/<systemui>/maps` 含模块 APK（已注入），**`/proc/<spotify>/maps` 不含**（未注入）；
- 结论：K90 上 Spotify 进程没有加载模块，属于 LSPosed 侧问题，与本次代码无关。
  需要在 LSPosed 管理器里对 Spotify 取消/重新勾选作用域并重启，或确认 Spotify 不是双开/工作资料实例；
  注入恢复后按第 6 节脚本验收。

### Phase 1.5：绕开 Spotify 注入（K90 实测通过）

K90 上 LSPosed 没有把模块注入 Spotify（`/proc/<spotify>/maps` 无模块），但 **SystemUI 已注入**。
SystemUI 持有 `MEDIA_CONTENT_CONTROL` + `INTERNET`，因此新增：

- `SystemMediaSource`：SystemUI 进程内每 500ms 读取 Spotify 的 `MediaSession`（metadata / position / speed），
  归一成 `PlaybackSnapshot`；
- `LocalLyrics`：SystemUI 内直接抓网易云 / LRCLIB / QQ，不再依赖 Spotify 进程；
- 控制按钮优先走 `MediaController.transportControls`（播放/暂停/切歌），媒体卡片动作仍可走广播。

结果（K90 / Android 15 / KSU，Lyricify 进程 force-stop）：

- 桌面可见歌词并随播放前进（两张截图行不同）；
- 点歌词弹出与 App 同款面板；
- 点暂停后 `dumpsys media_session` 出现 `state=PAUSED`，即控制生效；
- 全程 **Spotify 作用域没生效也能用**。

### Phase 1.6：暂停闪烁修复（K90 验证）

现象：暂停 5 秒后窗口被看门狗移除，但 500ms 的 MediaSession 轮询又把窗口建回来，形成「建→删→建」的闪烁。

修复：新增 `pausedHidden` 状态。暂停超过 5 秒后置位并保持隐藏，轮询/广播只会更新数据、不再 `ensureWindow`；
检测到播放恢复（state=3）才清位并重新显示。K90 实测：暂停 8 秒 / 再 3 秒两张截图均无悬浮窗，恢复播放后立即出现。

### Phase 2：接缝收敛（完成）

- 模块侧：`LspModule.Bridge` 抽出为 `lsp/LspPublisher.kt`，接口只剩
  `captureMetadata / captureState / publishLyrics / ensureSubscriptionReceiver`；
  `LspModule` 只负责安装 hook 和转发控制；
- 歌词统一走 `LspPublisher.publishLyrics`（SystemUI 与 App 的投递都由它决定），
  `SystemUiLyrics` 退化为「抓取 + 缓存」，不再直接拼广播；
- App 侧：新增 `lsp/LspStateClient.kt`（`start/stop/onState/onLyrics`），
  `LspStateReceiver`、`MainActivity`、`FloatingLyricsService` 都不再接触 JSON/action 常量。

验证：K90 上重新安装后悬浮歌词正常显示（`The Hour of Scattering`），
`clean testDebugUnitTest` 25 条全绿，Debug/Release 均构建通过。

### Phase 3：外观 codec + 可见性规则 + 长行滚动

- `OverlayAppearance`（含 `of()` 归一化与 JSON 编解码）成为唯一外观格式：
  `LspOverlaySettings` 用它组包，`OverlayPrefs.apply/persist` 用它解析与落盘；
  三个手写 JSON 字段列表合并为一处；
- `OverlayVisibility` 收走三条规则（无后台 + 无 App 窗 + App 不在前台、暂停 5s、8s 看门狗），
  `SystemUiOverlay` 只调用 `canShow()` / `pausedTooLong()` / `stale()`；
- 长歌词行：`Marquee`（纯函数，单测覆盖）+ Compose 实现，
  当前行测量宽度，超过 overlay 宽度时按「本行时长内的进度」从行首滚到行尾，
  不再换行；SystemUI 悬浮窗与 App 悬浮窗都生效，副行/下一行单行显示。
  进度来自当前行到下一行的起始时间，暂停时冻结、恢复后继续。

### Phase 3.1：长行滚动「后半段不显示」修复

根因：`BasicText` 在父约束（视口宽度）下测量，即使 `softWrap=false`，布局节点仍只有一屏宽，
超出部分在节点内部就被裁掉；`offset` 只移动了这个被裁过的节点，所以滚动有、后半段永远看不到。

修复：滚动容器加 `requiredWidth(textWidth + 8dp)`，让节点按整行宽度布局，
父级 `clipToBounds` 只负责露出视口内的片段；SystemUI 与 App 两个悬浮窗同改。

K90 验证：注入/播放长行时，滚动到后段可以看到行尾（`…n't you take my hand?` 的右半部分完整显示），
不再出现「左半段滚走、右半段空白」。

### Phase 3.2：滚过头（最后一个字之后仍有空白）

根因：滚动距离来自「单独测量」的文本宽度，与实际绘制宽度不一致（字体回退/字重差异），
于是 `progress=1` 时仍会多滚一截，露出空白；短行也可能被误判为溢出。

修复：改用 Compose 的真实布局宽度——`horizontalScroll` 的内容由 Compose 以无限宽度测量，
`maxValue` 就是「整行宽度 − 视口」，滚动位置 = `maxValue × progress`，天然夹在 [0, max]，
不可能滚过最后一个字；短行 `maxValue=0`，保持居中。

实测：短行居中不裁切；长行滚到行尾即停。

### Phase 4：收尾验收（K90）

- 设置页在 LSP 模式下新增「通知使用权」入口：主页回退到系统媒体会话需要它；
  未授权时主页会空，授权后即可显示。
- 删除已无调用方的 `Marquee`（滚动改由 `horizontalScroll` 真实布局宽度驱动），
  测试相应回到 30 条。
- K90 验收（Lyricify 进程未启动、Spotify 未被注入）：

| 场景 | 结果 |
|---|---|
| 播放中回桌面 | 悬浮歌词显示，逐行前进 |
| 暂停 8 秒 | 悬浮窗消失，不再闪烁 |
| 恢复播放 3 秒 | 悬浮歌词重新出现 |
| 强制停止 Spotify 10 秒 | 悬浮窗消失 |

### Phase 4.1：主页复用 LSP 歌词

主页此前在 Spotify 未注入时拿不到曲目（通知使用权未授权就空）。现在 SystemUI 侧
（已经能读 MediaSession、也已经抓到歌词）把状态与歌词转发给 App：

- App 订阅时同时发给 Spotify 和 SystemUI；SystemUI 记录订阅窗口（15 秒）；
- 每条 MediaSession 快照（约 1 秒一次）转成与模块相同格式的 `LSP_STATE`，显式发到
  `LspStateReceiver`；歌词抓到后发 `LSP_LYRICS`；
- App 侧 `LspStateClient` 无需改动，主页直接显示曲目 + 歌词（来源标记 LSP）。

结果：**不需要通知使用权、也不需要 Spotify 注入**，主页就能显示 LSP 歌词。

### Phase 5：更多歌词源

- **Musixmatch**：桌面 Web API，`token.get` 取访客 token → `macro.search` 选曲 →
  `track.subtitle.get` 取 LRC；无需用户账号。
- **Spicy Lyrics**：`api.spicylyrics.org`，需要用户在 developers.spicylyrics.org 申请
  `sl_pk_…` 客户端密钥；设置页新增「Spicy Lyrics 密钥」入口，为空时该源休眠。
- **AMLL TTML DB（Melisma 使用的曲库）**：`amll-ttml-db.stevexmh.net/{platform}/{id}?format=lrc`，
  曲目带 Spotify ID 时查询（Melisma 本身是 App，没有公开歌词 API，它聚合的正是 AMLL 曲库）。

`自动` 顺序：Spotify（有 sp_dc）→ 网易云 → QQ → LRCLIB → Musixmatch → AMLL → Spicy（有密钥）。
手动选择里也加入了这三个源。

验证：AMLL 的实时测试通过；Musixmatch 在本机开发环境被网络拦截（`token.get` 无响应），
需在手机上实测；Spicy 未配置密钥时按设计跳过。

### Phase 6：四个回归修复（K90 实测）

1. **主页无封面**：SystemUI 转发的状态 JSON 现在带 `artUrl`（把 Spotify 的
   `content://…spotify:image:<id>` 还原成 `https://i.scdn.co/image/<id>`），App 正常加载封面。
2. **歌词一段时间后消失**：`loadLyrics()` 的异步结果不再覆盖已到位的 LSP 歌词
   （provider 慢/返回空时以前会把 LSP 词清空）。
3. **关闭无后台模式后悬浮不显示**：SystemUI 悬浮窗不再要求 `noBackground`；
   该开关只决定「不启动 App」，渲染仍由 SystemUI 完成。
4. **关闭悬浮歌词无效**：外观载荷新增 `overlayEnabled`，`canShow()` 以它为准；
   App 的悬浮歌词开关关掉后 2 秒内系统悬浮窗消失（K90 用广播验证）。

验收截图：`app-lsp-cover.png`（主页封面 + LSP 歌词）。

### Phase 7：关闭 LSP 后仍显示歌词 / 兼容模式（无 root）

1. 外观载荷新增 `lspEnabled`；关闭 LSP 后 SystemUI 悬浮窗立刻满足不了 `canShow()` 而隐藏
   （K90：桌面实测无悬浮窗）。
2. 关闭 LSP 时 `PlayerHub.onLspDisabled()` 清空推送的曲目/歌词，不再残留上一首的 LSP 数据。
3. 兼容模式加权限闸门：`MediaSessionListenerService.onListenerDisconnected()` 清空会话缓存；
   没有通知使用权时不再读缓存会话。无权限时主页显示「等待系统媒体 / 兼容模式需要通知使用权」，
   不再出现「没权限却有歌词」。
4. 授予通知使用权后，兼容模式在**无 root、无 LSP** 下正常显示曲目、封面与歌词
   （来源标记「系统媒体」）。

K90 验收：`compat-no-permission.png`、`compat-with-permission.png`。

### Phase 8：兼容模式桌面悬浮

兼容模式的悬浮歌词改由 **SystemUI** 渲染（与 LSP 同一条 MediaSession 路径），不再依赖 App 的
`FloatingLyricsService`：

- 外观载荷新增 `compatMode`；`canShow()` 条件变为
  `overlayEnabled && (lspEnabled || compatMode) && !appOverlayRunning && !appForeground`；
- 因此「LSP 关 + 兼容开」时桌面有悬浮歌词，「两个都关」时没有；
- App 的悬浮开关启动服务不再被 `canDrawOverlays()` 误判拦死（部分 ROM appops 已允许但该 API 仍返回 false），
  失败时由服务自身回滚。

K90 实测：LSP 关闭、兼容模式开启（无 root），Spotify 前台/桌面都有悬浮歌词（`compat-overlay.png`）。

### Phase 9：兼容模式 = App 自绘，全设备可用（最终语义）

- SystemUI 悬浮窗只服务 LSP 模式（`canShow = overlayEnabled && lspEnabled && …`），兼容模式不再借道 SystemUI；
- 兼容模式一律由 App 的 `FloatingLyricsService` 绘制：
  - 打开 App 时 `MainActivity.onStart` 自动 `OverlayLauncher.ensureCompatOverlay()`；
  - 打开「兼容模式」开关时同样自动启动；
  - 关闭兼容模式时停止服务；
- 所需权限只有两个：通知使用权（读 MediaSession）、显示在其他应用上层（画窗）；
- 悬浮开关不再被 `canDrawOverlays()` 误报拦死，窗口创建失败会回滚开关状态。

K90（LSP 关闭、无 root）实测：打开 App 后自动出现 App 悬浮窗，桌面可见歌词（`compat-overlay.png`）。

### Phase 10：滚动提前收尾 + 逐帧平滑

- `ScrollTiming.progress()`：滚动速度是歌词行时长的 1.25 倍，
  **最后一行字在行时长的 80% 处就完全露出**，留 20% 时间阅读，不再「刚看到最后一个字就切走」；
- 平滑：每次进度更新（约 200–300ms）不再直接 `scrollTo`，而是用 `withFrameNanos`
  在 260ms 内逐帧线性插值到目标位置，视觉上连续滚动；
- 新增单测：10 秒行在 8 秒完成、边界 clamp。

### Phase 11：设置页信息架构重排

按「用户意图」重组，行数从约 30 降到 18：

1. **配置检查**置顶：正常显示「一切正常 · 当前模式」；异常（通知权限/悬浮窗权限/LSP 未连接）
   点击直接跳到对应修复入口，LSP 问题弹出排查步骤；
2. **播放与歌词**合并：兼容模式 / LSP 精准模式 / 无后台（仅 LSP 下）/ 歌词来源；
3. **悬浮歌词**移到外观上方：总开关 + 「样式」子页（字号、不透明度、颜色、行数、副行）；
4. **外观**只保留主题、跟随封面取色、歌词字号；
5. **系统集成**：通知使用权（唯一入口）、应用白名单、Spicy 密钥、Flyme、SuperLyric；
6. App 自身界面在前台时，App 悬浮窗自动隐藏，避免盖住设置页。

### Phase 12：设置页精简（按反馈）

- 兼容模式成为默认且唯一基线，设置里不再提供开关（LSP 只切换数据来源）；
- 「账户」分组取消，Spotify 账号移入「系统集成」首位；
- 应用白名单移到「播放与歌词」内（歌词来源下方）；
- 「系统集成」顺序：Spotify 账号 → 通知使用权 → Flyme → SuperLyric → Spicy 密钥（最末）；
- 悬浮歌词/样式等底部弹层移出 LazyColumn，改为外层 Box 承载，打开更快。

### Phase 13：Track ID 补全 + 系统歌词模块实测

- 兼容模式：从 `MediaMetadata.MEDIA_ID`（`spotify:track:<id>`）解析 track id；
- LSP：模块把 `MEDIA_ID` 写进状态 JSON 的 `id`，App 侧 `LspPlaybackSource` 读取；
- SystemUI 转发：JSON 同样带 `id`，主页在无登录时也能用 AMLL/Melisma 源。

K90 实测（2026-11-14）：

| 模块 | LSPosed 状态 | 结果 |
|---|---|---|
| SuperLyric (`com.hchen.superlyric`) | 已启用，作用域 网易云 + system | `service list` 无 `super_lyric`；App 推送状态「未连接」 |
| 词幕 Lyricon fork (`io.github.kifranei.lyricon.fork`) | 已启用，作用域 SystemUI | 不消费本 App 的数据，无接入点 |
| 魅族歌词获取 (`io.github.proify.lyricon.meizuprovider`) | 已启用，作用域 网易云 | 只为网易云提供歌词，Spotify 不适用 |
| Flyme 提示条 | — | HyperOS 无 Flyme ticker，开关不会产生可见效果 |

SuperLyric 4.x 仍保留 `super_lyric` 服务名（另加 `super_lyric.v4` 帧接口）。
当前 binder 缺失，可能是启用作用域后未重启；重启后再验证。

### Phase 14：SuperLyric 停止、兼容悬浮暂停隐藏、通知抢占

1. **SuperLyric / Flyme 停止**：
   - App 侧 `LyricsPublisherService` 在暂停/停止时清空 Flyme 提示条并 `sendStop`；
   - LSP 侧 `ModuleLyricPublisher.publish(..., isPlaying)` 同样在暂停时停止发布并 `sendStop`。
2. **兼容模式暂停隐藏**：`FloatingLyricsService` 的可见性循环加入播放状态：
   暂停超过 3 秒隐藏窗口，恢复播放立即显示；App 前台/无曲目时也隐藏。
3. **通知抢占**：删除 Lyricify 自建的 `MediaSession("LyricifyOverlay")`，不再和 Spotify
   抢系统媒体卡片；锁定/隐藏操作保留在悬浮窗面板与自身前台通知的动作里。
   K90 实测 `dumpsys media_session` 已无 LyricifyOverlay，暂停 5 秒悬浮窗消失、恢复后出现。

### Phase 15：集成排查结论（K90）

1. **App 启动闪退**：crash buffer 显示 ART 原生 abort：
   `Check failed: code != nullptr java.lang.Class.getDeclaredField`，栈里有 LSPosed 的
   `MethodHookParam.proceed/proceedWith` 帧，属于反复覆盖安装后的 ART/JIT 状态问题。
   执行 `cmd package compile -m speed -f com.domgur0.lyricue.debug` 后启动恢复正常。
2. **通知栏**：Spotify 自身就会发两条通知（`id=1006` 与媒体通知 `2131430228`，都是
   `pkg=com.spotify.music`），不是 Lyricify 发的；Lyricify 已删除自建 MediaSession，
   只剩一条前台通知。Flyme 提示条现在只在 Flyme 系统上发布，HyperOS 不再多出一条歌曲名通知。
3. **SuperLyric / Flyme 停止**：App 与 LSP 两条推送路径都在暂停/停止时发送 stop。
4. **魅族歌词获取 / 词幕**：手机上的 meizuprovider 作用域是网易云，词幕作用域是 SystemUI；
   若要让它们服务于 Spotify，链路应是「Lyricify → SuperLyric Binder → 词幕」，
   而不是 Flyme 通知。

### Phase 16：魅族歌词通知按原版实现（两条路分开）

- **SuperLyric**：保持独立，走 `super_lyric` Binder 推送；
- **魅族歌词 / 词幕**：只发 Flyme 风格通知，由「魅族歌词支持」LSP 模块 hook 本 App 的通知后转发给词幕。
  通知按 Moriafly 文档实现：
  - `setTicker(当前歌词)`，每句一条通知，复用同一个 ID（1006）与 `lyricify_overlay` 渠道；
  - flags `FLAG_ALWAYS_SHOW_TICKER(0x1000000) | FLAG_ONLY_UPDATE_TICKER(0x2000000)`；
  - `extras["ticker_icon"]`（小图标）与 `extras["ticker_icon_switch"]=false`；
  - 同一句歌词不重复 notify，规避系统 1 秒更新限流；
  - 暂停/停止时取消通知。
- 关键修正：移除了 Spotify 进程里的 `ModuleLyricPublisher`。之前 Flyme 通知是在 Spotify 进程里发的，
  `pkg` 变成 `com.spotify.music`，既让 Spotify 看起来有两条通知，也绕过了「魅族歌词支持」对本 App 的 hook。
  现在通知一律由 Lyricify 自己发送。

### Phase 17：歌曲识别回退 + 白名单置顶

1. **识别不到歌曲**：通知监听服务重新绑定后，`MediaSessionListenerService.sessions` 缓存可能是空的，
   主页就一直「等待系统媒体」。现在 `MediaSessionPlaybackSource` 在缓存为空时直接用
   `MediaSessionManager.getActiveSessions(ComponentName(...))` 查询，不再受缓存状态影响。
2. **应用白名单置顶**：已选应用排在列表最前（同组内按名称排序），搜索时也保持置顶。

### Phase 18：Flyme 通知与老版本逐字段对齐

用正在运行的老版本（`com.lyricify.lyrics.app`）做了对比：

| 字段 | 老版本 | 我们的旧实现 | 现在的实现 |
|---|---|---|---|
| 通知 ID / 渠道 | 1006 / lyricify_overlay | 同 | 同 |
| flags | `ONGOING_EVENT | 0x03000000` | 同 | 同 |
| tickerText | 当前歌词 | 同 | 同 |
| contentTitle/Text | 歌曲名 | 同 | 同 |
| extras | 只有系统标准字段 | **多了 ticker_icon / ticker_icon_switch** | 已删除，和旧版一致 |

结论：旧版能显示而我们不能，最可疑的差异就是多出来的两个 extras。「魅族歌词支持」读取时若按宿主资源解析
`ticker_icon` 失败，可能直接放弃这次通知。已删除 extras，其余字段与旧版逐项一致。

### Phase 19：Flyme 通知心跳（解决「先在网易云播一次才生效」）

现象：必须先让网易云播放、触发「魅族歌词支持」初始化，再回到 Spotify，我们的通知才会被转发。

处理：`LyricsPublisherService` 新增 2 秒心跳——只要 Flyme 开关开启且正在播放，就用当前歌词
强制重发一次 ticker 通知（`force = true`，不受「同句不重复」限制）。这样即使模块晚挂载，
也会在 2 秒内收到一条新的 ticker 事件，不必再依赖网易云“预热”。
通知 ID / 渠道 / flags 不变，仍在系统限流（约 1 秒）之上。

### Phase 20：按 LyricProvider 源码修「网易云预热」

源码（Domgur0/LyricProvider，`share/meizu-provider`）显示「魅族歌词支持」做两件事：

1. hook `NotificationManager.notify(String,int,Notification)`，从 **tickerText** 取歌词，
   再调用 `provider.player.sendText(...)`；
2. hook `MediaSession.setPlaybackState`，把播放状态喂给 `provider.player`，
   Lyricon/词幕据此把 provider 绑定到一个媒体会话。

第二阶段解释了「先播网易云再切回 Spotify」：我们之前为了解决通知抢占删掉了自建 MediaSession，
模块拿不到我们的播放状态，Lyricon 里没有可绑定的 player；网易云播放时创建了 MediaSession，
模块先绑到网易云，切回 Spotify 后 notification ticker 才有落点。

修复：`LyricsPublisherService` 增加一个**不激活的** MediaSession（`isActive = false`）：
按曲目更新 metadata 与 `setPlaybackState(PLAYING/PAUSED, position, speed)`，
只供模块 hook 读取，不进入系统媒体卡片、不参与通知抢占。

### Phase 21：悬浮歌词开关被强制打开

原因：兼容模式在每次打开 App 时调用 `OverlayLauncher.ensureCompatOverlay()`，其中无条件
`setOverlayEnabled(true)` 并启动服务，用户关掉的开关被重新打开。

修复：新增持久化标记 `overlay_configured`。

- 首次运行（未标记）：自动开启一次并写入标记；
- 之后：完全尊重 `overlay_enabled`，关闭状态在重启 App 后保持；
- 用户手动切换（开或关）都会写入该标记。

K90 验证：写入 `overlay_enabled=false` + `overlay_configured=true` 后启动 App，
`FloatingLyricsService` 不再启动，开关保持关闭。

### Phase 22：启用被动 MediaSession

按建议把 `LyricsPublisherService` 的 MediaSession 改为 `isActive = true`：
它属于 Lyricify 自己的进程，不注入 Spotify，之前的通知抢占根因（模块在 Spotify 内再造会话）已消除。

已确认系统里存在 `LyricifyPublisher` 会话，且与 Spotify 的会话并存。
仍需真机验证：重启后不打开网易云，直接 Spotify 播放，看词幕是否显示。

### Phase 23：双发送者按模式分流

| 模式 | 魅族通知 / SuperLyric 发送者 | 通知 pkg | 「魅族歌词支持」作用域 |
|---|---|---|---|
| 兼容模式 | Lyricify App（LyricsPublisherService） | Lyricify | 只勾 Lyricify |
| LSP + 有后台 | Lyricify App | Lyricify | 只勾 Lyricify |
| LSP + 无后台 | 注入 Spotify 的模块（ModuleLyricPublisher） | Spotify | 只勾 Spotify |

实现：

- 恢复 `ModuleLyricPublisher`，但只在 `lspEnabled && noBackground` 时工作，
  在 Spotify 进程内发 Flyme ticker 并推 SuperLyric；
- 新增 `PublisherLauncher`：`appSenderNeeded = (flyme||superLyric) && !(lsp && noBackground)`，
  LSP/无后台开关变化、App 启动时都会同步启停 App 侧发送服务；
- 设置里 Flyme 开关的副标题会按当前模式提示该勾哪一边的作用域。

### Phase 24：通用化措辞 + LSP 无后台卡第一句

1. UI 文案从「Spotify」改为「音乐软件」（账号/登录/官方歌词等确实只属于 Spotify 的保留）：
   - 兼容模式说明、LSP 说明、空状态提示、LSP 排查步骤、无后台发送者提示。
2. 卡第一句根因：模块的 `ModuleLyricPublisher` 收到的是 `positionMs`（`PlaybackState` 的锚点值，
   心跳时不变），`indexAt` 永远命中第一句，ticker 又被「同句不重复」拦住。
   改为传 `effectivePosition()`（随心跳推进的实时位置），行索引才会前进。
   注意 LSP 模块当前仍只处理 Spotify 包名，若要 LSP 支持所有音乐软件，需要下一步把模块
   变成包名无关（hook 任意作用域应用 + 控制广播不带 setPackage）。

### Phase 25：LSP 模块通用化（任意音乐软件）

- `LspModule.handleLoadPackage` 不再只认 Spotify：除 SystemUI 与自身外，任意被作用域勾选的音乐应用都会
  hook `MediaSession.setMetadata/setPlaybackState`、安装设置接收器、在应用前台拉起 Lyricify；
- 控制/订阅广播去掉 `setPackage("com.spotify.music")`，改为**隐式广播**：
  - 播放/暂停/切歌：所有已 hook 的应用都收到，但只有 `MediaSession.isActive` 的那个执行；
  - 订阅：所有应用都会开始/停止向 App 推状态；
  - 外观设置：所有应用 + SystemUI 都收到；
- 所有动态接收器在 Android 13+ 以 `RECEIVER_EXPORTED` 注册，隐式广播才能送达；
- `LspPublisher` 心跳只在 `STATE_PLAYING` 时发布，避免暂停的后台音乐应用覆盖正在播放的应用状态；
- 文案/提示同步改为「音乐软件」，LSP 作用域需勾选对应音乐应用（推荐作用域列表没变的仍可手动添加）。

### Phase 26：繁简搜索变体 + 未找到时显示曲目

- 新增 `QueryVariants`：标题、作者分别生成「原文」与「ICU Traditional-Simplified 转换后」两种形式，
  按 原/原 → 原/简 → 简/原 → 简/简 的顺序尝试（去重后最多 4 个变体）；
- 应用于三处抓词：App 的 `LyricsRepository`、Spotify 进程的 `SystemUiLyrics`、SystemUI 的 `LocalLyrics`；
- 全部失败时，主页提示改为 `未找到《歌名》的歌词 · 作者`，不再只显示「未找到歌词」；
- ICU 不可用时自动退回原文，不影响搜索。

单测覆盖变体顺序与去重。

### Phase 27：搜索/未找到时只显示「歌名 - 作者」

- 搜索中：`LoadingLyrics` 的文案从「正在寻找歌词…」改为当前曲目 `歌名 - 作者`；
- 未找到（含纯音乐）：`CenteredMessage` 标题显示 `歌名 - 作者`，不再显示「未找到歌词」长句；
- `PlayerHub` 的 message 同步为 `歌名 - 作者`；
- 作者为空时只显示歌名，没有曲目时显示「未在播放」。

### Phase 28：无曲目时不显示占位

- `LyricsScreen` 在没有曲目时直接渲染空白，不再显示「等待播放 / 还没有连接 Spotify / 未在播放」等占位；
- `PlayerHub` 的兜底 message 由「未在播放」改为空字符串；
- 有曲目但无歌词时仍显示「歌名 - 作者」。

### Phase 29：媒体卡片「词」按钮 + 面板点击收起

1. LSP 模式不再向 PlaybackState 注入「锁定/解锁/隐藏」三个动作，改为一个名为 **「词」** 的自定义动作
   （icon = 0，交给系统卡片回退显示文字）。点击通过 `CallbackStub.onCustomAction` 拦截，
   广播给 SystemUI 切换悬浮窗锁定状态。
   - 设置页新增开关「媒体卡片「词」按钮」（仅 LSP 模式显示），默认开；
   - 开关随外观载荷下发到模块（`cardButton`）。
2. 悬浮歌词面板点空白处收起：App 悬浮窗在 Panel/Settings 模式下，点击空白区域调用
   `onClosePanel()`，不再只能点小叉。

### Phase 30：锁定/隐藏后的「解锁」「显示歌词」小按钮

LSP + 无后台时 App 不运行，锁定后歌词窗口是触摸穿透的，隐藏后窗口也移除了，没有入口能恢复。
HyperOS 媒体卡片又不渲染我们注入的 custom actions（dumpsys 里能看到动作，卡片上不显示），
所以改为 SystemUI 悬浮层自带一个常驻小按钮：

- 锁定状态 → 右上角显示「解锁」，点击 `setLocked(false)`；
- 隐藏状态 → 显示「显示歌词」，点击清除 hidden 并重建窗口；
- 正常显示时按钮自动移除；
- 按钮是独立的 `TYPE_APPLICATION_OVERLAY` 小窗，锁定时仍然可点，位置右上角（y=180dp）。

### Phase 31：由音乐软件发「悬浮歌词」状态通知

LSP + 无后台时 App 不运行，锁定/隐藏后需要一个音乐软件进程里的入口：

- SystemUI 悬浮层在锁定/隐藏/恢复时广播 `ACTION_OVERLAY_STATE`（带 locked / hidden）；
- 音乐软件进程内的模块收到后，用**音乐软件自己的 NotificationManager** 发一条常驻低优先级通知
  （id=1007，渠道 lyricify_overlay）：
  - 锁定：标题「悬浮歌词已锁定」，动作「解锁」；
  - 隐藏：标题「悬浮歌词已隐藏」，动作「显示悬浮歌词」；
  - 恢复正常：自动取消通知；
- 动作是发往 SystemUI 的广播（`ACTION_SYSTEM_TOGGLE` / `ACTION_SYSTEM_SHOW`），
  由 SystemUI 模块执行，不依赖 App 进程；
- 通知出现在音乐软件名下（如 Spotify），不会和魅族 ticker 的 1006 冲突。

### Phase 32：移除右上角小按钮

Phase 30 的「解锁 / 显示歌词」悬浮小按钮会破坏全屏观感，已删除（字段、更新调用、窗口构建全部移除）。
锁定/隐藏后的恢复入口只保留 Phase 31 的「音乐软件通知」。

### Phase 33：悬浮歌词通知的可靠性修补

审查后补了两处：模块进程启动晚于锁定/隐藏时会收不到状态、通知就不出现。

- 音乐软件进程注册接收器后，主动向 SystemUI 发 `ACTION_QUERY_OVERLAY_STATE` 查询当前 locked/hidden；
- SystemUI 收到后立即回发 `ACTION_OVERLAY_STATE`；
- 悬浮层在锁定/隐藏期间每 2 秒重发一次状态（窗口可见时的 tick 循环内）。

### Phase 34：悬浮歌词通知常驻并按可见性切换动作

问题：音乐软件通知只在锁定/隐藏时出现，且动作固定，桌面歌词因暂停、超时、App 前台等被收起后没有入口恢复。

实现：

- SystemUI 统一以 `shown = root != null && !hidden` 作为「桌面悬浮歌词是否显示」的真实状态；
- `ACTION_OVERLAY_STATE` 增加 `shown` 与 `sourcePackage`；窗口创建/移除、锁定/解锁、隐藏/显示、暂停自动收起、超时收起、App 前台或兼容悬浮窗接管时都会立即广播，并每 1.5 秒兜底同步；
- 音乐软件进程收到状态后更新 `LockNotifier`（id=1007，渠道 `lyricify_overlay`，常驻低优先级）：
  - 未显示 → 「显示歌词」；
  - 显示中 → 「锁定」「隐藏」；
  - 已锁定 → 「解锁」「隐藏」；
- 只有当前播放来源包名对应的音乐软件发通知，其余已注入的音乐软件自动取消，避免多播放器各发一条；
- 音乐软件启动时主动查询 SystemUI，并每 5 秒查询一次；SystemUI 应答时同时下发当前外观/模式设置，避免 App 关闭后模块沿用旧缓存；
- 「显示歌词」设置 `forcedShow`，暂停自动收起逻辑在用户手动显示后不再立即移除，播放恢复时复位；
- 修复 `ACTION_SYSTEM_LOCK` 默认值（缺省为 true），并让 `SystemMediaSource` 从任意音乐软件的活跃会话读取，不再只认 Spotify；
- `sendActive` 改为隐式广播，覆盖所有已勾选作用域的音乐软件。

### Phase 35：悬浮歌词通知诊断能力

问题：音乐软件通知仍可能完全不出现，之前 `notify()` 的失败被 `runCatching` 吞掉，也没有记录为什么跳过（包名/开关/未收到状态）。

实现：

- `OverlayDiag` / `OverlayDiagnostics`：记录 SystemUI 上报的状态与音乐软件每次通知尝试（包名、shown/locked/hidden、sourcePackage、三个开关、result=posted/skipped/failed/cancelled、异常信息），App 端保留最近 40 条；
- `LockNotifier` 每次 update/cancel 记录诊断并写 Xposed 日志；`notify()` 失败不再静默；
- `LspPublisher`：接收器注册失败可重试（仅注册成功才置 `subscriptionRegistered = true`），记录注册结果、收到状态广播、刷新跳过原因；`currentApplication()` 为空时下次心跳重试；
- `SystemUiOverlay`：每次状态广播记录 shown/locked/hidden/sourcePackage，并向 App 发送 SystemUI 诊断快照；
- `OverlayPrefs`：外观变化回调拆成 `onChange` + `addListener` 列表，音乐软件的监听不再覆盖 SystemUI 的刷新回调；
- 设置页「悬浮歌词」下新增「通知诊断」入口：显示 SystemUI 状态、音乐软件最近一次通知尝试与最近事件，支持「复制诊断信息」到剪贴板；
- 新增 `OverlayDiagnosticsTest`（3 条）与既有 `OverlayNotificationRulesTest`（4 条）。

### Phase 36：精简 SystemUI Hook

背景：Hook 系统界面后系统界面卡顿。审查发现 SystemUI 进程里的 `SystemMediaSource` 每 500ms 调 `getActiveSessions(null)`，`LocalLyrics` 在 SystemUI 抓歌词，`ticker` 每 200ms 更新 Compose，1.5s 广播状态并带诊断广播，`removeWindow()` 在无窗口时也重复广播。

改动：

- 删除 `SystemMediaSource.kt` 与 `LocalLyrics.kt`；SystemUI 不再轮询 MediaSession，也不再抓歌词，只接收音乐软件模块推送的状态/歌词；
- `SystemUiOverlay.ticker` 从 200ms 改为 1000ms，仅做暂停自动收起与行切换检查；无窗口时停止 ticker 与 staleCheck；
- `pushCompose()` 只在行索引、标题、歌词文本、样式、锁定、播放状态、面板模式变化时更新；相同内容跳过；
- 滚动进度改由 `SystemUiCompose.ScrollingLyric` 内部按帧推进（`lineStartMs/lineEndMs/positionMs/speed`），SystemUI 服务不再每 200ms 推一次进度；
- `broadcastOverlayState` 去掉 1.5s 兜底与每次广播附带的诊断广播；诊断仅在 App 订阅时发送；`removeWindow()` 幂等，无窗口直接返回；
- 控制命令不再用 SystemUI 里的 MediaController，统一广播给音乐软件模块处理。

### Phase 37：修复全部 P0（P0-1～P0-8）

- P0-1：新增 `LspToken`，App 安装时生成随机 token 存入 `SettingsStore.lspToken`；模块进程通过 `ACTION_OVERLAY_SETTINGS` 首次接收并保存到自己的 SharedPreferences；所有接收器（SystemUI/OverlayPrefs/LspPublisher/LspStateReceiver/LspOverlayChangeReceiver/LspLaunchActivity/LspModule 控制）统一 `LspToken.matches` 校验。
- P0-2：`LspSubscription` 改为按 owner 的引用计数（ui / overlay），只有最后一个 owner 退订才发 UNSUBSCRIBE；`LspPublisher` 改为 15 秒租约 `bridgeLeaseUntil`；App 在 2 秒心跳里续期；SystemUI 订阅租约延长到 60 秒。
- P0-3：新增 `OverlayVisibility.appOwnsOverlay`；`ensureCompatOverlay` 在 LSP + 无后台时直接返回 false；`LspLaunchActivity` 检查 `overlayEnabled && !noBackground`；`FloatingLyricsService.addOverlay` 成功不再强制打开开关；SystemUI `canShow` 增加 `noBackground` 条件。
- P0-4：`SystemUiOverlay.onState` 增加来源权威过滤与 seq 去重（非播放来源在 5 秒内不能覆盖当前播放来源）；`ModuleLyricPublisher` 的 stop 仅由播放归属应用发送；Flyme 模块路径改为 `force = true` 重发。
- P0-5：`LspPublisher` 暂停时每 5 秒重发心跳；`LspPlaybackSource` 暂停状态 120 秒才过期，播放状态仍 30 秒；切歌时无 id 会清空旧 trackId。
- P0-6：模块心跳在 NONE/STOPPED 停止；overlay 状态查询仅在 LSP + 无后台；`OverlayPrefs.apply` 与 `LspOverlaySettings.push` 对相同内容跳过；诊断只在 App 订阅时发送。
- P0-7：`ArtworkLoader` 捕获 `RuntimeException`；SystemUI 控制命令统一走广播，不再直接操作 MediaController。
- P0-8：`LspModule` 用 `currentSession` 记录当前会话，`registerControlReceiver` 成功才置 `controllerReady`，失败可重试。

### Phase 38：修复全部 P1（P1-1～P1-7）

- P1-1：`LockNotifier.update` 返回 Boolean；`LspPublisher` 仅在发送成功后记录 `lastOverlaySig`，失败保留旧签名下次重试；诊断 detail 增加 `areNotificationsEnabled` 与渠道重要性；非归属应用 cancel 不再覆盖发送者记录。
- P1-2：来源弹层补齐 8 项与枚举 ordinal 对齐；`LyricsRepository` cache 统一用 `synchronized(cache)`；`MediaSessionPlaybackSource` 过滤本应用与 SystemUI，duration<=0 时不做上界夹取；`MediaSessionListenerService` 缓存同样过滤。
- P1-3：`SuperLyricPublisher.connect` 失败后退避 8 秒；状态改为 `statusFlow`（StateFlow）；Flyme ticker 在 App 与模块路径都按 `Flyme.isFlyme()` 门控；模块 Flyme 路径 `force = true`。
- P1-4：`MediaSessionPlaybackSource` 暴露 `currentController()`；`PlayerHub` 对 MediaSession 来源实现 toggle/next/previous/seek；App 悬浮面板对 Spotify/Lsp/MediaSession 都显示控制；`ACTION_STOP` 持久化关闭悬浮开关。
- P1-5：设置页权限状态在 ON_RESUME 重新计算，配置检查按模式区分必需权限；字号范围统一 12–36；`SuperLyricPublisher.statusFlow` 在设置页 collect。
- P1-6：`PlayerHub.applyTrack` 切歌清空 `artwork`；`pendingLspLyrics` 改为 `Triple(title, lines, artist)`，仅 title+artist 都匹配才复用；`LspStateClient` 传递 artist。
- P1-7：`AndroidManifest.xml` 设 `android:allowBackup="false"`；`sp_dc` 已使用 `PasswordMask`。

### Phase 39：Flyme 通知不再按设备门控

用户要求：开启 Flyme 状态栏歌词后，非魅族设备也要发送 ticker 通知。

- `LyricsPublisherService`：2 秒 force 心跳与逐行发布都不再检查 `Flyme.isFlyme()`；
- `ModuleLyricPublisher`：LSP + 无后台路径同样不再检查 `Flyme.isFlyme()`；
- 通知字段不变：id=1006、渠道 `lyricify_overlay`、ticker 为当前歌词、flags `FLAG_ALWAYS_SHOW_TICKER | FLAG_ONLY_UPDATE_TICKER`；
- 非魅族 ROM 上表现为普通通知，是否滚动由系统决定。

### Phase 40：修复 P2-1～P2-6

- P2-1：`LspPublisher` 在 `publish/ensureHeartbeat/captureMetadata/captureState/overlayStatePoller` 入口检查 `OverlayPrefs.lspEnabled`；关闭时停止心跳与轮询并清空状态；`SystemUiLyrics.ensure` 也检查；`LspModule` 的 `Activity.onResume` hook 增加 `lspEnabled` 检查。
- P2-2：`LspPublisher` 跨线程字段加 `@Volatile`；`SystemUiLyrics.ensure` 抓取失败时清空 `key`，下次可重试。
- P2-3：删除 `LspPublisher` 空 `let`、`FloatingLyricsService.mediaSession` 字段、`SystemUiOverlay.sendActive` 与 `OverlayPrefs.systemOverlayActive`；`FloatingLyricsService.applyHorizontalPosition` 不再强制 `horizontalOffset = 0`，横向拖动真正生效并限制在 ±25% 宽度；诊断页新增「清空诊断」。
- P2-4：设置页文案改为「尝试在系统媒体卡片显示『词』按钮（部分 ROM 不显示）」。
- P2-5：`LockNotifier.record` 仅在 `LspPublisher.isBridgeActive()` 时广播诊断；新增 `ACTION_QUERY_OVERLAY_DIAG`，App 打开诊断页时主动查询，模块回传缓冲诊断，不再无后台唤醒 App。
- P2-6：新增 `LspTokenTest`（2 条）与 `LspSubscriptionTest`（1 条），离线测试 9 个类 44 条全部通过。

### Phase 41：改名 Lyricue 与包名迁移

- namespace / applicationId：`com.domgur0.lyricue`（Debug 后缀 `.debug`）。
- 全项目替换包名 307 个文件；源码与测试目录迁移到 `com/domgur0/lyricue`。
- 显示名、主题、Application/App/Theme 类名、xposed_init、日志标签、User-Agent 改为 Lyricue；上游项目名、`lyricify://callback` scheme、通知渠道 ID 保持不变。
- dist 产物改名为 `Lyricue-2.0.0-debug.apk` / `Lyricue-2.0.0-release-unsigned.apk`。
