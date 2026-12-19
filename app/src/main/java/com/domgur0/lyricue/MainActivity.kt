package com.domgur0.lyricue

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.domgur0.lyricue.core.PlayerHub
import com.domgur0.lyricue.lsp.LspOverlaySettings
import com.domgur0.lyricue.lsp.LspStateClient
import com.domgur0.lyricue.ui.LyricueApp
import com.domgur0.lyricue.ui.theme.LyricueTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* The foreground services still run without it. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PlayerHub.initialize(applicationContext)
        setContent {
            LyricueTheme {
                LyricueApp()
            }
        }
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("demo", false) == true) {
            PlayerHub.toggleDemo()
        }
        requestNotificationPermission()
        observeOverlaySettings()
    }

    /** Push appearance changes to the module overlays while this screen is alive. */
    private fun observeOverlaySettings() {
        val settings = PlayerHub.settings
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    settings.overlayColor,
                    settings.overlayFontSize,
                    settings.overlayLines,
                    settings.overlaySecondary,
                    settings.overlayOpacity,
                ) { _, _, _, _, _ -> Unit }.collect {
                    if (settings.lspEnabled.value) LspOverlaySettings.push(this@MainActivity)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.flymeEnabled.collect {
                    if (settings.lspEnabled.value) LspOverlaySettings.push(this@MainActivity)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                settings.superLyricEnabled.collect {
                    if (settings.lspEnabled.value) LspOverlaySettings.push(this@MainActivity)
                }
            }
        }
        // Heartbeat so the module knows the app is still visible; if the process dies
        // the flag expires and the system overlay comes back.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    if (settings.lspEnabled.value) {
                        LspOverlaySettings.appForeground = true
                        LspOverlaySettings.push(this@MainActivity, force = true)
                        LspStateClient.renew(this@MainActivity)
                    }
                    kotlinx.coroutines.delay(2_000)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        PlayerHub.addConsumer("ui")
        if (PlayerHub.settings.lspEnabled.value) LspStateClient.start(this, "ui")
        LspOverlaySettings.appForeground = true
        LspOverlaySettings.push(this)
        com.domgur0.lyricue.platform.PublisherLauncher.sync(this)
        // Compatibility mode is the app-drawn window; make sure it is running.
        if (PlayerHub.settings.compatMode.value) {
            com.domgur0.lyricue.overlay.OverlayLauncher.ensureCompatOverlay(this)
        }
    }

    override fun onStop() {
        PlayerHub.removeConsumer("ui")
        if (PlayerHub.settings.lspEnabled.value) LspStateClient.stop(this, "ui")
        LspOverlaySettings.appForeground = false
        LspOverlaySettings.push(this)
        super.onStop()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
