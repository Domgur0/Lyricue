package com.domgur0.lyricue.core

import android.util.Log
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Thin OkHttp wrapper shared by every data source. */
object Http {

    private const val TAG = "Lyricue/Http"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String? = execute(Request.Builder().url(url), headers)

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: RequestBody,
    ): String? = execute(Request.Builder().url(url).post(body), headers)

    suspend fun postForm(
        url: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
    ): String? {
        val body = FormBody.Builder().apply {
            form.forEach { (key, value) -> add(key, value) }
        }.build()
        return execute(Request.Builder().url(url).post(body), headers)
    }

    /** Like [postForm] but keeps the HTTP status so callers can react to `invalid_client`. */
    suspend fun postFormDetailed(
        url: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
    ): HttpResult? {
        val body = FormBody.Builder().apply {
            form.forEach { (key, value) -> add(key, value) }
        }.build()
        return executeDetailed(Request.Builder().url(url).post(body), headers)
    }

    data class HttpResult(val code: Int, val body: String) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    /** Generic request for the Spotify Web API (PUT/POST without a body included). */
    suspend fun send(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: RequestBody? = null,
    ): String? = execute(
        Request.Builder().url(url).method(method, body ?: EMPTY_BODY),
        headers,
    )

    private val EMPTY_BODY: RequestBody = ByteArray(0).toRequestBody(null, 0, 0)

    private suspend fun execute(
        builder: Request.Builder,
        headers: Map<String, String>,
    ): String? = withContext(Dispatchers.IO) {
        headers.forEach { (name, value) -> builder.header(name, value) }
        val request = builder.build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    Log.d(TAG, "${request.method} ${request.url} -> ${response.code}")
                    null
                } else {
                    body
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "${request.method} ${request.url} failed: ${e.message}")
            null
        }
    }

    private suspend fun executeDetailed(
        builder: Request.Builder,
        headers: Map<String, String>,
    ): HttpResult? = withContext(Dispatchers.IO) {
        headers.forEach { (name, value) -> builder.header(name, value) }
        val request = builder.build()
        try {
            client.newCall(request).execute().use { response ->
                HttpResult(response.code, response.body.string())
            }
        } catch (e: IOException) {
            Log.w(TAG, "${request.method} ${request.url} failed: ${e.message}")
            null
        }
    }
}
