package com.domgur0.lyricue.lsp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * Music-app-side notification for the system overlay (LSP + no-background mode).
 *
 * It is posted from inside whichever music app the module is scoped to, so the
 * user can show / lock / hide the desktop lyrics without opening Lyricue.
 * The notification is persistent while LSP no-background mode is active and its
 * actions follow the real overlay state:
 *  - overlay not showing      -> 显示悬浮歌词
 *  - overlay showing          -> 锁定 / 解锁 + 隐藏
 */
internal object LockNotifier {

    private const val ID = 1007
    private const val CHANNEL = "lyricify_overlay"

    fun cancel(context: Context, reason: String = "not playback owner or mode off") {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.cancel(ID) }
        record(
            context,
            OverlayDiag(
                at = System.currentTimeMillis(),
                kind = "notify",
                packageName = context.packageName,
                sourcePackage = OverlayPrefs.notificationSourcePackage,
                lspEnabled = OverlayPrefs.lspEnabled,
                noBackground = OverlayPrefs.noBackground,
                overlayEnabled = OverlayPrefs.overlayEnabled,
                result = "cancelled",
                detail = reason,
            ),
        )
        XposedLog.log("notify cancelled pkg=${context.packageName} src=${OverlayPrefs.notificationSourcePackage}")
    }

    fun update(context: Context, shown: Boolean, locked: Boolean, hidden: Boolean): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val wanted = OverlayNotificationRules.shouldNotify(
            packageName = context.packageName,
            sourcePackage = OverlayPrefs.notificationSourcePackage,
            lspEnabled = OverlayPrefs.lspEnabled,
            noBackground = OverlayPrefs.noBackground,
            overlayEnabled = OverlayPrefs.overlayEnabled,
        )
        if (!wanted) {
            runCatching { manager.cancel(ID) }
            record(
                context,
                OverlayDiag(
                    at = System.currentTimeMillis(),
                    kind = "notify",
                    packageName = context.packageName,
                    shown = shown,
                    locked = locked,
                    hidden = hidden,
                    sourcePackage = OverlayPrefs.notificationSourcePackage,
                    lspEnabled = OverlayPrefs.lspEnabled,
                    noBackground = OverlayPrefs.noBackground,
                    overlayEnabled = OverlayPrefs.overlayEnabled,
                    result = "skipped",
                    detail = "owner/mode gate",
                ),
            )
            XposedLog.log(
                "notify skipped pkg=${context.packageName} src=${OverlayPrefs.notificationSourcePackage} " +
                    "lsp=${OverlayPrefs.lspEnabled} noBg=${OverlayPrefs.noBackground} overlay=${OverlayPrefs.overlayEnabled}",
            )
            return false
        }
        ensureChannel(manager)

        val icon = android.graphics.drawable.Icon.createWithResource(
            context,
            android.R.drawable.ic_media_play,
        )

        val title: String
        val text: String
        val actions = ArrayList<Notification.Action>()

        val spec = OverlayNotificationRules.spec(shown, locked, hidden)
        title = spec.title
        text = spec.text
        spec.actions.forEach { action ->
            actions += when (action) {
                OverlayNotificationRules.Action.SHOW ->
                    action(context, icon, "显示歌词", LspProtocol.ACTION_SYSTEM_SHOW, 1010)
                OverlayNotificationRules.Action.LOCK ->
                    action(context, icon, "锁定", LspProtocol.ACTION_SYSTEM_LOCK, 1007, locked = true)
                OverlayNotificationRules.Action.UNLOCK ->
                    action(context, icon, "解锁", LspProtocol.ACTION_SYSTEM_LOCK, 1008, locked = false)
                OverlayNotificationRules.Action.HIDE ->
                    action(context, icon, "隐藏", LspProtocol.ACTION_SYSTEM_HIDE, 1009)
            }
        }

        val notification = Notification.Builder(context, CHANNEL)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .apply {
                actions.forEach { addAction(it) }
            }
            .build()
        val posted = runCatching { manager.notify(ID, notification) }
        val ok = posted.isSuccess
        val enabled = runCatching { manager.areNotificationsEnabled() }.getOrDefault(false)
        val channel = runCatching { manager.getNotificationChannel(CHANNEL) }.getOrNull()
        val channelImportance = channel?.importance ?: NotificationManager.IMPORTANCE_NONE
        record(
            context,
            OverlayDiag(
                at = System.currentTimeMillis(),
                kind = "notify",
                packageName = context.packageName,
                shown = shown,
                locked = locked,
                hidden = hidden,
                sourcePackage = OverlayPrefs.notificationSourcePackage,
                lspEnabled = OverlayPrefs.lspEnabled,
                noBackground = OverlayPrefs.noBackground,
                overlayEnabled = OverlayPrefs.overlayEnabled,
                result = if (ok) "posted" else "failed",
                detail = (posted.exceptionOrNull()?.message ?: title) +
                    " enabled=$enabled channelImportance=$channelImportance",
            ),
        )
        XposedLog.log(
            "notify ${if (ok) "posted" else "failed"} pkg=${context.packageName} " +
                "shown=$shown locked=$locked hidden=$hidden enabled=$enabled " +
                "channel=$channelImportance err=${posted.exceptionOrNull()?.message}",
        )
        return ok
    }

    private fun action(
        context: Context,
        icon: android.graphics.drawable.Icon,
        label: String,
        action: String,
        requestCode: Int,
        locked: Boolean? = null,
    ): Notification.Action {
        val intent = Intent(action)
            .setPackage(LspProtocol.SYSTEMUI_PACKAGE)
            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
        if (locked != null) intent.putExtra(LspProtocol.EXTRA_LOCKED, locked)
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(icon, label, pending).build()
    }

    private fun record(context: Context, diag: OverlayDiag) {
        OverlayDiagnostics.record(diag)
        // Never wake the app in no-background mode: only push while it is subscribed.
        if (LspPublisher.isBridgeActive()) {
            SystemUiBridge.sendNotifyDiag(context, diag)
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "悬浮歌词", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "显示、锁定或隐藏悬浮歌词" },
        )
    }
}
