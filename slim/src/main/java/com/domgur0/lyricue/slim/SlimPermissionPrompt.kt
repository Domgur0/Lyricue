package com.domgur0.lyricue.slim

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * The target music app usually does not declare SYSTEM_ALERT_WINDOW, so it cannot
 * appear in the system "display over other apps" list. When it does declare the
 * permission but the user has not granted it, open the system page once so the
 * user can enable it manually (the module itself can never grant it).
 *
 * The slim build does not draw an overlay itself; this is only a convenience for
 * target apps that already support floating windows.
 */
internal object SlimPermissionPrompt {

    private const val PREFS = "lyricue_slim"
    private const val KEY_PROMPTED = "overlay_prompted"
    private var checked = false

    fun maybePrompt(context: Context) {
        if (checked) return
        checked = true
        val declared = runCatching {
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_PERMISSIONS,
            )
            info.requestedPermissions?.contains(Manifest.permission.SYSTEM_ALERT_WINDOW) == true
        }.getOrDefault(false)
        if (!declared) {
            SlimPublisher.log("overlay permission not declared by ${context.packageName}; skip prompt")
            return
        }
        val granted = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        if (granted) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PROMPTED, false)) return
        prefs.edit().putBoolean(KEY_PROMPTED, true).apply()
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            SlimPublisher.log("opened overlay permission page for ${context.packageName}")
        }.onFailure {
            SlimPublisher.log("cannot open overlay permission page: ${it.message}")
        }
    }
}
