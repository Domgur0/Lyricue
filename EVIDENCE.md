# EVIDENCE — P2-1～P2-6 修复

## FACT（✅可命令）
- F1 (P2-1): `LspPublisher` 在 `publish/ensureHeartbeat/captureMetadata/captureState/heartbeat/overlayStatePoller` 入口检查 `OverlayPrefs.lspEnabled`；`refreshOverlayFromPrefs` 关闭时停止心跳/轮询并清空状态；`SystemUiLyrics.ensure` 与 `LspModule` onResume 也检查。
- F2 (P2-2): `LspPublisher` 跨线程字段加 `@Volatile`；`SystemUiLyrics.ensure` 抓取失败时 `key = null`，下次可重试。
- F3 (P2-3): 删除空 `let`、`FloatingLyricsService.mediaSession`、`SystemUiOverlay.sendActive`、`OverlayPrefs.systemOverlayActive`；`applyHorizontalPosition` 不再强制清零，横向拖动限制 ±25% 宽度；诊断页新增「清空诊断」。
- F4 (P2-4): 设置页文案为「尝试在系统媒体卡片显示『词』按钮（部分 ROM 不显示）」。
- F5 (P2-5): `LockNotifier.record` 仅在 `LspPublisher.isBridgeActive()` 时广播诊断；新增 `ACTION_QUERY_OVERLAY_DIAG` 与 `SystemUiBridge.queryDiagFromModules`；`NotifyDiagSheet` 打开时主动查询。
- F6 (P2-6): 新增 `LspTokenTest`（2 条）、`LspSubscriptionTest`（1 条）；离线 9 个测试类 44 条全部通过（0 failures）；`assembleDebug assembleRelease` BUILD SUCCESSFUL；Debug 13,028,985 字节，Release unsigned 1,688,871 字节。

## EDGE（已知）
- E1: 真机验证未进行（ADB 无设备）。
- E2: 横向拖动限制在 ±25% 窗口宽度，具体手感需真机确认。
