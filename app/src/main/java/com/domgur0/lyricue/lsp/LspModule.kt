package com.domgur0.lyricue.lsp

import android.app.Activity
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import com.domgur0.lyricue.BuildConfig
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.json.JSONObject

/**
 * LSPosed entry point.
 *
 * Runs inside `com.spotify.music` (and, in debug builds, inside Lyricue itself for
 * testing). It hooks the *framework* media-session classes rather than Spotify's
 * obfuscated player classes, so it keeps working across Spotify versions:
 *
 *  - `MediaSession.setMetadata`     →title / artist / album / duration
 *  - `MediaSession.setPlaybackState`→play state, position, speed
 *
 * The captured snapshot is broadcast to the Lyricue app, which then uses it as its
 * playback source (no Web API, no login, no 1.6 s polling). When Spotify's activity
 * comes to the foreground the module also asks Lyricue to show its floating lyrics,
 * so the user never has to open Lyricue manually.
 */
class LspModule : IXposedHookLoadPackage {

    @Volatile
    private var hooksInstalled = false

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName
        when {
            pkg == LspProtocol.SYSTEMUI_PACKAGE -> {
                log("loaded in $pkg")
                SystemUiOverlay.install(lpparam.classLoader)
            }

            pkg == BuildConfig.APPLICATION_ID || pkg == "android" -> Unit

            else -> {
                // Any scoped music app: wait for Application.onCreate to load prefs,
                // then only hook when LSP mode is actually enabled.
                log("loaded in $pkg")
                hookMusicForeground(pkg, lpparam.classLoader)
            }
        }
    }

    private fun installHooksIfEnabled(classLoader: ClassLoader) {
        if (hooksInstalled) return
        if (!OverlayPrefs.lspEnabled) return
        hooksInstalled = true
        hookMediaSession(classLoader)
    }

    private fun hookMediaSession(classLoader: ClassLoader) {
        val sessionClass = runCatching {
            XposedHelpers.findClass("android.media.session.MediaSession", classLoader)
        }.getOrNull() ?: return

        // Inject lyric actions into Spotify's own PlaybackState so domestic ROM media
        // widgets (HyperOS / ColorOS / Flyme) can render them next to play/pause.
        XposedBridge.hookAllMethods(sessionClass, "setPlaybackState", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val state = param.args.firstOrNull() as? PlaybackState ?: return
                param.args[0] = augmentWithLyricActions(state)
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                val state = param.args.firstOrNull() as? PlaybackState ?: return
                rememberSession(param.thisObject)
                LspPublisher.captureState(state)
            }
        })

        XposedBridge.hookAllMethods(sessionClass, "setMetadata", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val metadata = param.args.firstOrNull() as? MediaMetadata ?: return
                rememberSession(param.thisObject)
                LspPublisher.captureMetadata(metadata)
            }
        })

        hookCallbackStubCustomActions(classLoader)
    }

    /** Adds 锁定歌词 / 解锁歌词 / 隐藏歌词 to whatever state Spotify publishes. */
    private fun augmentWithLyricActions(state: PlaybackState): PlaybackState = runCatching {
        if (!OverlayPrefs.lspEnabled || !OverlayPrefs.cardButton) return state
        // A single "词" action replaces the old lock/unlock/hide trio: icon 0 lets
        // the system card fall back to the label text.
        PlaybackState.Builder(state)
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    LspProtocol.ACTION_TOGGLE_LYRICS,
                    "词",
                    0,
                ).build(),
            )
            .build()
    }.getOrDefault(state)

    /**
     * Spotify's own callback ignores unknown custom actions. Hooking the framework's
     * CallbackStub lets us consume ours without replacing Spotify's callback (which
     * would break its playback controls).
     */
    private fun hookCallbackStubCustomActions(classLoader: ClassLoader) {
        val stub = runCatching {
            XposedHelpers.findClass("android.media.session.MediaSession\$CallbackStub", classLoader)
        }.getOrNull() ?: run {
            log("CallbackStub not found; lyric actions will be display-only")
            return
        }

        XposedBridge.hookAllMethods(stub, "onCustomAction", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val action = param.args.firstOrNull() as? String ?: return
                when (action) {
                    LspProtocol.ACTION_LOCK_LYRICS -> {
                        SystemUiBridge.sendLock(true)
                        param.result = null
                    }

                    LspProtocol.ACTION_UNLOCK_LYRICS -> {
                        SystemUiBridge.sendLock(false)
                        param.result = null
                    }

                    LspProtocol.ACTION_TOGGLE_LYRICS -> {
                        SystemUiBridge.sendToggleLock()
                        param.result = null
                    }

                    LspProtocol.ACTION_HIDE_LYRICS -> {
                        SystemUiBridge.sendHide()
                        param.result = null
                    }
                }
            }
        })
    }

    /** Most recent MediaSession seen in this music-app process. */
    @Volatile
    private var currentSession: MediaSession? = null

    /** Keeps the current session so playback commands from Lyricue can drive it. */
    private fun rememberSession(instance: Any?) {
        val session = instance as? MediaSession ?: return
        currentSession = session
        if (controllerReady) return
        val context = runCatching { android.app.AndroidAppHelper.currentApplication() }.getOrNull()
            ?: return
        OverlayPrefs.install(context)
        if (registerControlReceiver(context)) controllerReady = true
    }

    /** Registers the single control receiver; safe to retry until it succeeds. */
    private fun registerControlReceiver(context: android.content.Context): Boolean {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) {
                if (intent.action != LspProtocol.ACTION_CONTROL) return
                if (!LspToken.matches(intent.getStringExtra(LspProtocol.EXTRA_TOKEN))) return
                val session = currentSession ?: return
                if (!session.isActive) return
                runCatching {
                    val controls = session.controller.transportControls
                    when (intent.getStringExtra(LspProtocol.EXTRA_COMMAND)) {
                        LspProtocol.CMD_TOGGLE -> {
                            val playing = session.controller.playbackState?.state == PlaybackState.STATE_PLAYING
                            if (playing) controls.pause() else controls.play()
                        }

                        LspProtocol.CMD_NEXT -> controls.skipToNext()
                        LspProtocol.CMD_PREVIOUS -> controls.skipToPrevious()
                        LspProtocol.CMD_SEEK ->
                            controls.seekTo(intent.getLongExtra(LspProtocol.EXTRA_POSITION, 0L))
                    }
                }.onFailure { XposedBridge.log("[LyricueLSP] control failed: ${it.message}") }
            }
        }
        val filter = android.content.IntentFilter(LspProtocol.ACTION_CONTROL)
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, android.content.Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            true
        }.onFailure { log("control receiver failed: ${it.message}") }.getOrDefault(false)
    }

    private var controllerReady = false

    private fun hookMusicForeground(pkg: String, classLoader: ClassLoader) {
        // Register the app's subscription listener as early as possible: Spotify may be
        // paused, so no MediaSession callback (and no lazy registration) would happen.
        runCatching {
            XposedBridge.hookAllMethods(
                android.app.Application::class.java,
                "onCreate",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val app = param.thisObject as? android.app.Application ?: return
                        if (app.packageName != pkg) return
                        OverlayPrefs.install(app)
                        OverlayPrefs.addListener {
                            LspPublisher.refreshOverlayFromPrefs(app)
                            installHooksIfEnabled(classLoader)
                        }
                        installHooksIfEnabled(classLoader)
                        LspPublisher.ensureSubscriptionReceiver(app)
                    }
                },
            )
            // 无后台模式关闭时回到 App 悬浮窗：音乐软件一前台就拉起 Lyricue 服务。
            XposedBridge.hookAllMethods(Activity::class.java, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    if (activity.packageName != pkg) return
                    if (!OverlayPrefs.lspEnabled) return
                    if (OverlayPrefs.noBackground) return
                    runCatching {
                        val intent = Intent()
                            .setClassName(BuildConfig.APPLICATION_ID, LspProtocol.LAUNCH_ACTIVITY)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                            .putExtra(LspProtocol.EXTRA_TOKEN, LspToken.value)
                        activity.startActivity(intent)
                    }
                }
            })
        }.onFailure { log("foreground hooks failed: ${it.message}") }
    }

    private fun log(message: String) = XposedBridge.log("[LyricueLSP] $message")

}
