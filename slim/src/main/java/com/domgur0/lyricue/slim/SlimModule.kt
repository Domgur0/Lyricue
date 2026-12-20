package com.domgur0.lyricue.slim

import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * LSPatch/LSPosed entry point for the slim build.
 *
 * It only hooks the framework's MediaSession methods inside the target music app,
 * so it works with any player and needs no Lyricue app process, no UI and no
 * overlay permission. Playback is captured here and forwarded straight to Flyme
 * (ticker notification) and SuperLyric (Binder) by [SlimPublisher].
 */
class SlimModule : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        if (pkg == "android" || pkg == "com.android.systemui") return
        if (pkg == BuildConfig.APPLICATION_ID) return
        SlimPublisher.log("loaded in $pkg")
        runCatching { hookMediaSession(lpparam.classLoader) }
            .onFailure { SlimPublisher.log("hook failed in $pkg: ${it.message}") }
    }

    private fun hookMediaSession(classLoader: ClassLoader) {
        val sessionClass = runCatching {
            XposedHelpers.findClass("android.media.session.MediaSession", classLoader)
        }.getOrNull() ?: run {
            SlimPublisher.log("MediaSession class not found")
            return
        }

        XposedBridge.hookAllMethods(sessionClass, "setPlaybackState", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val state = param.args.firstOrNull() as? PlaybackState ?: return
                SlimPublisher.captureState(state)
            }
        })

        XposedBridge.hookAllMethods(sessionClass, "setMetadata", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val metadata = param.args.firstOrNull() as? MediaMetadata ?: return
                SlimPublisher.captureMetadata(metadata)
            }
        })
    }
}
