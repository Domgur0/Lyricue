package com.domgur0.lyricue.data.spotify

import android.net.Uri
import android.util.Base64
import android.util.Log
import com.domgur0.lyricue.core.Http
import com.domgur0.lyricue.core.SettingsStore
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Spotify Authorization Code + PKCE flow.
 *
 * No client secret is stored: PKCE is proof enough for a public client, which is
 * exactly what a mobile app is. Tokens live in [SettingsStore] and are refreshed
 * lazily before every API call.
 */
class SpotifyAuth(private val settings: SettingsStore) {

    data class State(
        val configured: Boolean = false,
        val loggedIn: Boolean = false,
        val clientId: String = "",
        val redirectUri: String = SettingsStore.DEFAULT_REDIRECT_URI,
        val expiresAt: Long = 0L,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(readState())
    val state: StateFlow<State> = _state.asStateFlow()

    private var codeVerifier: String? = null
    private var pendingState: String? = null

    private val json = Json { ignoreUnknownKeys = true }

    fun refreshState() {
        _state.value = readState()
    }

    fun setError(message: String?) {
        _state.value = _state.value.copy(error = message)
    }

    /** Builds the authorize URL and remembers the PKCE verifier + state. */
    fun createAuthorizeUrl(): String {
        val clientId = settings.clientId.value.trim()
        require(clientId.isNotEmpty()) { "请先在设置中填写 Spotify Client ID" }
        val redirectUri = settings.redirectUri.value

        val verifier = randomUrlSafe(48)
        val expected = randomUrlSafe(16)
        codeVerifier = verifier
        pendingState = expected

        return Uri.Builder()
            .scheme("https")
            .authority("accounts.spotify.com")
            .appendPath("authorize")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("state", expected)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", codeChallenge(verifier))
            .build()
            .toString()
    }

    /** Handles the `lyricify://callback?...` redirect. Returns false on a state mismatch. */
    suspend fun handleCallback(uri: Uri): Boolean {
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            setError("授权被取消：$error")
            return false
        }
        val code = uri.getQueryParameter("code") ?: return false
        val returnedState = uri.getQueryParameter("state")
        val verifier = codeVerifier

        if (verifier == null || pendingState == null || returnedState != pendingState) {
            setError("授权状态校验失败，请重试")
            return false
        }

        codeVerifier = null
        pendingState = null

        val result = Http.postFormDetailed(
            url = TOKEN_URL,
            form = mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to settings.redirectUri.value,
                "client_id" to settings.clientId.value,
                "code_verifier" to verifier,
            ),
            headers = clientAuthHeaders(),
        )
        return applyTokenResponse(result)
    }

    /** Returns a valid access token, refreshing it when it is about to expire. */
    suspend fun accessToken(): String? {
        val token = settings.accessToken
        val expiresAt = settings.tokenExpiresAt
        if (!token.isNullOrBlank() && System.currentTimeMillis() < expiresAt - 60_000L) {
            return token
        }
        val refresh = settings.refreshToken ?: return null
        val result = Http.postFormDetailed(
            url = TOKEN_URL,
            form = mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to refresh,
                "client_id" to settings.clientId.value,
            ),
            headers = clientAuthHeaders(),
        )
        return if (applyTokenResponse(result, refresh = true)) settings.accessToken else null
    }

    fun signOut() {
        settings.clearTokens()
        refreshState()
    }

    /**
     * Optional HTTP Basic header for confidential-client style registrations.
     * PKCE still runs alongside it; the secret only adds client authentication.
     */
    private fun clientAuthHeaders(): Map<String, String> {
        val secret = settings.clientSecret.value
        if (secret.isBlank()) return emptyMap()
        val raw = "${settings.clientId.value}:$secret"
        val encoded = Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return mapOf("Authorization" to "Basic $encoded")
    }

    private fun applyTokenResponse(result: Http.HttpResult?, refresh: Boolean = false): Boolean {
        val body = result?.body
        if (result == null || !result.isSuccessful) {
            setError(describeFailure(body, refresh))
            return false
        }
        val node = body?.let {
            runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull()
        }
        val accessToken = node?.string("access_token")
        if (node == null || accessToken.isNullOrBlank()) {
            setError(describeFailure(body, refresh))
            return false
        }
        val expiresIn = node.string("expires_in")?.toLongOrNull() ?: 3600L
        settings.accessToken = accessToken
        node.string("refresh_token")?.takeIf { it.isNotBlank() }?.let { settings.refreshToken = it }
        settings.tokenExpiresAt = System.currentTimeMillis() + expiresIn * 1000L
        refreshState()
        return true
    }

    /** Turns a Spotify error body into something actionable in the settings sheet. */
    private fun describeFailure(body: String?, refresh: Boolean): String = when {
        body == null -> "网络错误，请检查网络连接"
        body.contains("invalid_client") ->
            "Spotify 拒绝客户端认证：请检查 Client Secret（若应用不需要，可留空改用 PKCE）"
        body.contains("invalid_grant") ->
            if (refresh) "登录已过期，请重新登录" else "授权码已失效，请重新登录"
        body.contains("invalid_request") -> "请求被拒绝：请确认 Redirect URI 与后台登记完全一致"
        else -> "登录失败：${body.take(160)}"
    }

    private fun readState(): State {
        val loggedIn = !settings.refreshToken.isNullOrBlank()
        return State(
            configured = settings.clientId.value.isNotBlank(),
            loggedIn = loggedIn,
            clientId = settings.clientId.value,
            redirectUri = settings.redirectUri.value,
            expiresAt = settings.tokenExpiresAt,
            error = _stateOrNull()?.error,
        )
    }

    private fun _stateOrNull(): State? = runCatching { _state.value }.getOrNull()

    private fun JsonObject.string(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun codeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private companion object {
        const val TAG = "Lyricue/Auth"
        const val TOKEN_URL = "https://accounts.spotify.com/api/token"
        const val SCOPES = "user-read-playback-state user-modify-playback-state"
    }
}
