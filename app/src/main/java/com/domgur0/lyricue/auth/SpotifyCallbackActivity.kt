package com.domgur0.lyricue.auth

import android.app.Activity
import android.os.Bundle
import com.domgur0.lyricue.core.PlayerHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Receives `lyricify://callback?code=...` from the browser after Spotify sign-in,
 * exchanges the code for tokens, then closes itself.
 */
class SpotifyCallbackActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerHub.initialize(applicationContext)

        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }

        scope.launch {
            val ok = runCatching { PlayerHub.auth.handleCallback(uri) }.getOrDefault(false)
            PlayerHub.auth.refreshState()
            if (ok) PlayerHub.refreshNow()
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
