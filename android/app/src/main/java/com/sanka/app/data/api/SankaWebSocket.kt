package com.sanka.app.data.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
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

class SankaWebSocket(
    private val scope: CoroutineScope
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private val _events = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<RealtimeEvent> = _events

    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var activeBaseUrl: String = ""
    private var activeToken: String = ""
    private var shouldRun = false

    fun connect(baseUrl: String, accessToken: String) {
        if (baseUrl.isBlank() || accessToken.isBlank()) return
        activeBaseUrl = baseUrl.trimEnd('/')
        activeToken = accessToken
        shouldRun = true
        openSocket()
    }

    fun disconnect() {
        shouldRun = false
        reconnectJob?.cancel()
        socket?.close(1000, "client disconnect")
        socket = null
    }

    private fun openSocket() {
        socket?.cancel()
        val wsUrl = activeBaseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/api/v1/ws"

        val req = Request.Builder()
            .url(wsUrl)
            .addHeader("Authorization", "Bearer $activeToken")
            .build()

        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = json.decodeFromString<JsonObject>(text)
                    val type = obj["type"]?.jsonPrimitive?.content ?: return
                    val payload = obj["payload"]?.toString() ?: "{}"
                    _events.tryEmit(RealtimeEvent(type, payload))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (!shouldRun) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(4000)
            if (shouldRun) openSocket()
        }
    }
}
