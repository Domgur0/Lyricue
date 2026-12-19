package com.domgur0.lyricue.platform

import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * Bridges lyrics to the SuperLyric Xposed module.
 *
 * The module exposes `super_lyric` through the system Binder registry, not as a
 * normal Android Service, so there is nothing to bind to: the service handle is
 * fetched from `android.os.ServiceManager` and the AIDL transactions are written by
 * hand. The wire format mirrors the upstream
 * [SuperLyricApi](https://github.com/HChenX/SuperLyricApi) `ISuperLyricManager`:
 * only `text/start/end` per line are needed, syllables are omitted (the module
 * renders line-level lyrics fine).
 *
 * Everything is best-effort: when the module is absent or the platform blocks
 * `ServiceManager` reflection, [connect] simply returns false.
 */
class SuperLyricPublisher {

    private var binder: IBinder? = null
    private var registered = false
    private var lastLineIndex = -2
    private var lastFailAt = 0L

    fun connect(): Boolean {
        if (registered) return true
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastFailAt != 0L && now - lastFailAt < CONNECT_RETRY_MS) return false
        binder = serviceBinder() ?: run {
            lastFailAt = now
            updateStatus("未找到 super_lyric 服务")
            return false
        }
        val ok = transact(TRANSACTION_REGISTER) { }
        registered = ok
        if (!ok) lastFailAt = now
        updateStatus(if (ok) "已连接" else "注册失败")
        if (ok) lastLineIndex = -2
        return ok
    }

    fun disconnect() {
        if (registered) transact(TRANSACTION_UNREGISTER) { }
        registered = false
        binder = null
        lastFailAt = 0L
        updateStatus("未连接")
    }

    fun send(
        lineIndex: Int,
        text: String,
        startMs: Long,
        endMs: Long,
        title: String,
        artist: String,
    ) {
        if (!registered || lineIndex == lastLineIndex) return
        lastLineIndex = lineIndex
        transact(TRANSACTION_SEND_LYRIC) { data ->
            data.writeInt(1) // non-null SuperLyricData
            data.writeString(title)
            data.writeString(artist)
            data.writeString(null) // album
            writeLine(data, text, startMs, endMs)
            data.writeString(null) // secondary line
            data.writeString(null) // translation
            writeTrailing(data)
        }
    }

    fun sendStop(title: String, artist: String) {
        if (!registered) return
        lastLineIndex = -2
        transact(TRANSACTION_SEND_STOP) { data ->
            data.writeInt(1)
            data.writeString(title)
            data.writeString(artist)
            data.writeString(null) // album
            data.writeString(null) // lyric
            data.writeString(null) // secondary
            data.writeString(null) // translation
            writeTrailing(data)
        }
    }

    // ── Parcel helpers ───────────────────────────────────────────────────────

    private fun writeLine(data: Parcel, text: String, startMs: Long, endMs: Long) {
        data.writeString(LINE_CLASS_NAME)
        data.writeString(text)
        data.writeInt(-1) // no syllable array
        data.writeLong(startMs)
        data.writeLong(endMs)
        data.writeLong(0L) // deprecated delay field, still part of the parcel
    }

    private fun writeTrailing(data: Parcel) {
        data.writeString(null) // mediaMetadata
        data.writeString(null) // playbackState
        data.writeString(null) // base64Icon
        data.writeInt(-1) // null Bundle
    }

    private fun transact(code: Int, write: (Parcel) -> Unit): Boolean {
        val binder = binder ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            write(data)
            binder.transact(code, data, reply, 0)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "transaction $code failed: ${e.message}")
            false
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun serviceBinder(): IBinder? = runCatching {
        val clazz = Class.forName("android.os.ServiceManager")
        val method = clazz.getMethod("getService", String::class.java)
        method.invoke(null, SERVICE_NAME) as? IBinder
    }.onFailure {
        Log.i(TAG, "ServiceManager unavailable: ${it.message}")
    }.getOrNull()

    companion object {
        private const val CONNECT_RETRY_MS = 8_000L

        /** Observable status for the settings UI. */
        val statusFlow = kotlinx.coroutines.flow.MutableStateFlow("未连接")
        var status: String
            get() = statusFlow.value
            private set(value) { statusFlow.value = value }

        private fun updateStatus(value: String) { statusFlow.value = value }

        private const val TAG = "Lyricue/SuperLyric"
        const val SERVICE_NAME = "super_lyric"
        const val DESCRIPTOR = "com.hchen.superlyricapi.ISuperLyricManager"
        const val LINE_CLASS_NAME = "com.hchen.superlyricapi.SuperLyricLine"

        const val TRANSACTION_REGISTER = 1
        const val TRANSACTION_UNREGISTER = 2
        const val TRANSACTION_SEND_LYRIC = 4
        const val TRANSACTION_SEND_STOP = 5
    }
}
