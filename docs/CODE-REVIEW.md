# 代码审查报告（阶段性，Phase 40 后复审）

> 复审范围：`app/src/main/java`、`AndroidManifest.xml`、`app/build.gradle.kts`、`README.md`、`docs/DESIGN-REVIEW.md`、`EVIDENCE.md`、`P0-EXEC.yml`。
> 复审方式：静态阅读 + 离线单测/构建结果核对。**未做真机动态验证**（ADB 无设备）。
> 结论：P0-1～P0-8、P1-1～P1-7、P2-1～P2-6 已按计划修复；剩余为低风险遗留项与「未真机验证」，可作为**候选正式版**，发布前需完成真机回归与签名。

---

## 一、修复状态总览

| 编号 | 问题 | 状态 | 修复要点 |
|---|---|---|---|
| P0-1 | 广播鉴权 / 固定 token | ✅ 已修复 | `LspToken` 安装时随机 UUID；7 处接收器 `LspToken.matches` 校验；发送方统一 `LspToken.value` |
| P0-2 | 订阅无引用计数 / 租约 | ✅ 已修复 | `LspSubscription` 按 owner（`ui` / `overlay`）引用计数；`LspPublisher` 15s 租约 `bridgeLeaseUntil`；MainActivity 每 2s renew；SystemUI 订阅租约 60s |
| P0-3 | 模式所有权不成立 | ✅ 已修复 | `OverlayVisibility.appOwnsOverlay`；`ensureCompatOverlay` 在 LSP + 无后台返回 false；`LspLaunchActivity` 检查 `overlayEnabled && !noBackground`；SystemUI `canShow` 增加 `noBackground`；`FloatingLyricsService.addOverlay` 不再强制打开开关 |
| P0-4 | 多音乐软件状态覆盖 | ✅ 已修复 | `SystemUiOverlay.onState` 来源权威过滤 + `seq` 去重；`ModuleLyricPublisher` stop 仅归属应用发送；Flyme 模块路径 `force = true` |
| P0-5 | 暂停 30 秒过期 | ✅ 已修复 | `LspPublisher` 暂停 5s 心跳；`LspPlaybackSource` 暂停 120s 才过期（播放 30s）；无 id 清空 trackId |
| P0-6 | 后台唤醒 / 广播风暴 | ✅ 已修复 | 心跳在 NONE/STOPPED 停止；overlay 查询仅 LSP+无后台；`OverlayPrefs.apply` 与 `LspOverlaySettings.push` 对相同 JSON 跳过；诊断仅订阅时发送 |
| P0-7 | 崩溃风险 | ✅ 已修复 | `ArtworkLoader` 捕获 `RuntimeException`；SystemUI 控制统一走广播（无 MediaController 直接调用） |
| P0-8 | 控制会话只绑第一次 / 不重试 | ✅ 已修复 | `LspModule.currentSession`；`registerControlReceiver` 成功才置 `controllerReady`，失败可重试 |
| P1-1 | 通知可靠性与诊断 | ✅ 已修复 | `LockNotifier.update` 返回 Boolean；`LspPublisher` 仅成功或模式关闭时写 `lastOverlaySig`；诊断 detail 带 `areNotificationsEnabled` 与渠道重要性；非归属 cancel 单独原因 |
| P1-2 | 歌词源 / 兼容读取 | ✅ 已修复 | 来源弹层 8 项；cache 统一 `synchronized(cache)`；`MediaSessionPlaybackSource` 过滤本应用与 SystemUI，duration<=0 不夹取；监听缓存同样过滤 |
| P1-3 | Flyme / SuperLyric | ✅ 已修复 | `SuperLyricPublisher` 失败退避 8s、`statusFlow`；Flyme 路径不再设备门控（按用户要求所有设备发 ticker）；模块 Flyme `force = true` |
| P1-4 | 播放控制 / 开关 | ✅ 已修复 | `MediaSessionPlaybackSource.currentController()`；`PlayerHub` 对 MediaSession 实现 toggle/next/previous/seek；App 悬浮面板 `canControl` 含 Spotify/Lsp/MediaSession；`ACTION_STOP` 持久化关闭 |
| P1-5 | 设置状态与范围 | ⚠️ 部分修复 | 权限在 `ON_RESUME` 重算；配置检查按模式区分；Store 字号 12–36；SuperLyric 状态可观察。**模块 `OverlayAppearance.of` 仍为字号 12–32、不透明度 0.2–1，与 Store 12–36 / 0.3–1 不一致** |
| P1-6 | 切歌清理 | ✅ 已修复 | `PlayerHub.applyTrack` 清 `artwork`；`pendingLspLyrics` 为 `Triple(title, lines, artist)`；`LspStateClient` 传递 artist；SystemUI 比较 title/artist/id |
| P1-7 | 敏感信息 | ✅ 已修复 | `allowBackup="false"`；`sp_dc` 使用 `PasswordMask`；导出组件用随机 token 校验 |
| P2-1 | LSP 关闭后模块仍工作 | ✅ 已修复 | `LspPublisher` 各入口检查 `OverlayPrefs.lspEnabled`；关闭时停心跳/轮询并清状态；`SystemUiLyrics.ensure`、`LspModule.onResume` 也检查 |
| P2-2 | 线程可见性 / 抓取重试 | ✅ 已修复 | `LspPublisher` 跨线程字段加 `@Volatile`；`SystemUiLyrics.ensure` 失败时 `key = null` |
| P2-3 | 死代码 / 横向拖动 | ✅ 已修复 | 删除空 `let`、`FloatingLyricsService.mediaSession`、`SystemUiOverlay.sendActive`、`OverlayPrefs.systemOverlayActive`；横向拖动 ±25% 生效；诊断页加「清空诊断」 |
| P2-4 | 媒体卡片「词」文案 | ✅ 已修复 | 文案改为「尝试在系统媒体卡片显示『词』按钮（部分 ROM 不显示）」 |
| P2-5 | 诊断广播唤醒 App | ✅ 已修复 | `LockNotifier.record` 仅在 `LspPublisher.isBridgeActive()` 时广播；新增 `ACTION_QUERY_OVERLAY_DIAG`，诊断页打开时主动查询 |
| P2-6 | 测试覆盖不足 | ⚠️ 部分修复 | 新增 `LspTokenTest`（2）、`LspSubscriptionTest`（1）、`OverlayOwnershipTest`（2）；离线 9 类 44 条通过。仍缺 `LspPublisher` / `SystemUiOverlay` / `LockNotifier` / `PlayerHub` / 媒体会话自过滤的直接单测 |

---

## 二、遗留问题（低风险 / 待处理）

1. **`compatMode` 固定 true**：`SettingsStore._compatMode = MutableStateFlow(true)`，设置页无开关；所有权通过 `OverlayVisibility.appOwnsOverlay(lspEnabled, noBackground)` 绕开。影响：LSP + 无后台下打开 Lyricify 时，`MainActivity.onStart` 仍会调用 `ensureCompatOverlay`（该函数在 LSP+无后台返回 false，因此不会启动 App 悬浮；但 `compatMode` 语义仍不清晰）。建议后续清理或改为派生值。
2. **范围不一致**：`OverlayAppearance.of` 字号 `12..32`、不透明度 `0.2..1`；`SettingsStore` 字号 `12..36`、不透明度 `0.3..1`。用户设置 33–36sp 或 0.2–0.3 不透明度时，模块侧会被截断。建议统一为同一常量。
3. **未使用协议常量**：`LspProtocol.ACTION_SYSTEM_ACTIVE` / `EXTRA_ACTIVE` 仍保留但无发送/接收方（`sendActive` 已删除）。
4. **真机未验证**：Phase 34–40 的常驻通知 1007、订阅租约、多播放器权威过滤、暂停 120s、Flyme/SuperLyric、控制、诊断查询均未在真机验证。
5. **测试覆盖**：Android 依赖重的类（`LspPublisher`、`SystemUiOverlay`、`LockNotifier`、`PlayerHub`）没有直接单测，目前靠纯逻辑测试 + 静态检查。
6. **发布前置**：Release 未配置签名；仓库无 LICENSE；无 `.git`。
7. **Flyme 门控已移除**：按用户要求所有设备发 ticker（id=1006），非魅族 ROM 上是否滚动由系统决定；`Flyme.isFlyme()` 保留但无调用方。
8. **媒体卡片「词」**：HyperOS 不渲染 `PlaybackState` 自定义动作，设置文案已改为「尝试显示（部分 ROM 不显示）」。
9. **随机 token 为 trust-on-first-use**：token 通过广播下发，同权限应用仍可能截获；彻底隔离需签名级权限（当前 debug/release 包名不同）。

---

## 三、总体结论

- 架构方向正确：`PlaybackSnapshot` / `LyricIndex` 统一时钟，`LspPublisher` / `LspStateClient` 收口，`OverlayAppearance` 统一 codec，通知与诊断链路完整。
- 当前构建与离线单测通过（9 个测试类、44 条、0 failures）；Debug APK 13,028,985 字节，Release unsigned 1,688,871 字节。
- 剩余项均为低风险或发布流程事项；**候选正式版**，发布前需完成：真机回归、统一范围常量、配置签名、补 LICENSE。

---

## 四、历史审查条目（原 Phase 24 时点，保留供参考）

> 以下为早期审查原文，部分条目已在上表修复，以第一节状态为准。
