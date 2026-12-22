package com.sanka.app.data.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

data class RealtimeEvent(
    val type: String,
    val rawPayload: String
)

/**
 * Process-wide realtime connection. Every (re)connect reads the current access token, a rejected
 * handshake asks the repository to refresh the session first, and reconnects back off up to 30s.
 * A synthetic [EVENT_CONNECTED] event is emitted after each successful connect so listeners can
 * catch up on anything missed while offline.
 */
class SankaWebSocket(
    private val scope: CoroutineScope,
    private val tokenProvider: () -> String?,
    private val deviceIdProvider: () -> String? = { null },
    private val onAuthRejected: suspend () -> Unit
) {
    companion object {
        const val EVENT_CONNECTED = "ws.connected"
    }

    private val client = OkHttpClient.Builder()
        // The server pings every 30 s (foreground) / 3 min (background); 4 min is a dead-socket safety net
        // that avoids waking the cellular modem unnecessarily.
        .pingInterval(240, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private val _events = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 128)
    val events: SharedFlow<RealtimeEvent> = _events

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private var socket: WebSocket? = null
    /** The app isn't on screen: the server then skips live map traffic (see [setBackground]). */
    @Volatile
    private var background = true
    @Volatile
    private var networkAvailable = true
    private var reconnectJob: Job? = null
    private var activeBaseUrl: String = ""
    @Volatile
    private var shouldRun = false
    private var attempt = 0

    @Synchronized
    fun connect(baseUrl: String) {
        if (baseUrl.isBlank() || tokenProvider().isNullOrBlank()) return
        val normalized = baseUrl.trimEnd('/')
        if (shouldRun && normalized == activeBaseUrl && socket != null) return
        activeBaseUrl = normalized
        shouldRun = true
        attempt = 0
        openSocket()
    }

    /** Forces a fresh connection (e.g. after the app returns to the foreground). */
    @Synchronized
    fun reconnectNow() {
        if (!shouldRun) return
        if (_connected.value) return
        reconnectJob?.cancel()
        attempt = 0
        openSocket()
    }

    /**
     * Tells the server whether the app is on screen. In the background it stops sending other
     * members' moves and battery changes, which would otherwise wake the radio all day; chats and
     * alerts still arrive.
     */
    @Synchronized
    fun setBackground(inBackground: Boolean) {
        if (background == inBackground) return
        background = inBackground
        if (_connected.value) socket?.let(::sendPresence)
    }

    private fun sendPresence(ws: WebSocket) {
        val state = if (background) "background" else "foreground"
        ws.send("""{"type":"presence","payload":{"state":"$state"}}""")
    }

    @Synchronized
    fun disconnect() {
        shouldRun = false
        reconnectJob?.cancel()
        socket?.close(1000, "client disconnect")
        socket = null
        _connected.value = false
    }

    @Synchronized
    private fun openSocket() {
        val token = tokenProvider()
        if (token.isNullOrBlank() || activeBaseUrl.isBlank()) return
        socket?.cancel()
        val wsUrl = activeBaseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/api/v1/ws"

        val req = Request.Builder()
            .url(wsUrl)
            .addHeader("Authorization", "Bearer $token")
            .apply {
                deviceIdProvider()?.takeIf { it.isNotBlank() }?.let { addHeader("X-Sanka-Device-ID", it) }
            }
            .build()

        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== socket) return
                attempt = 0
                sendPresence(webSocket)
                _connected.value = true
                _events.tryEmit(RealtimeEvent(EVENT_CONNECTED, "{}"))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = json.decodeFromString<JsonObject>(text)
                    val type = obj["type"]?.jsonPrimitive?.content ?: return
                    val payload = obj["payload"]?.toString() ?: "{}"
                    _events.tryEmit(RealtimeEvent(type, payload))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== socket) return
                _connected.value = false
                scheduleReconnect(authRejected = false)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== socket) return
                _connected.value = false
                scheduleReconnect(authRejected = response?.code == 401)
            }
        })
    }

    /** Pauses reconnect attempts while offline and reconnects right away once connectivity returns. */
    @Synchronized
    fun setNetworkAvailable(online: Boolean) {
        if (networkAvailable == online) return
        networkAvailable = online
        if (!online) {
            reconnectJob?.cancel()
        } else if (shouldRun && !_connected.value) {
            reconnectJob?.cancel()
            attempt = 0
            openSocket()
        }
    }

    private fun scheduleReconnect(authRejected: Boolean) {
        if (!shouldRun || !networkAvailable) return
        reconnectJob?.cancel()
        val maxWait = if (background) 120_000L else 30_000L
        val waitMs = (2_000L shl attempt.coerceAtMost(6)).coerceAtMost(maxWait)
        attempt++
        reconnectJob = scope.launch(Dispatchers.IO) {
            if (authRejected) runCatching { onAuthRejected() }
            delay(waitMs)
            if (shouldRun && networkAvailable) openSocket()
        }
    }
}
