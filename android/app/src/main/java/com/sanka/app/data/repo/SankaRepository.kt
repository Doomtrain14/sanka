package com.sanka.app.data.repo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.sanka.app.data.api.RealtimeEvent
import com.sanka.app.data.api.SankaApi
import com.sanka.app.data.api.SankaWebSocket
import com.sanka.app.data.local.OfflineLocationQueue
import com.sanka.app.data.local.SessionStore
import com.sanka.app.data.model.*
import com.sanka.app.service.LocationForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Returns true when the server responded with HTTP 402 (subscription upgrade required). */
fun Throwable.isUpgradeRequired(): Boolean = this is HttpException && code() == 402

/** Turns Retrofit/network failures into the server's human-readable `{"error": "..."}` message. */
fun Throwable.apiMessage(fallback: String = "Something went wrong"): String {
    if (this is HttpException) {
        if (code() == 401 && response()?.raw()?.request?.header("Authorization") != null) {
            return "Your session expired. Please sign in again."
        }
        val body = runCatching { response()?.errorBody()?.string() }.getOrNull()
        val parsed = body?.let {
            runCatching {
                Json.parseToJsonElement(it).jsonObject["error"]?.jsonPrimitive?.content
            }.getOrNull()
        }
        if (!parsed.isNullOrBlank()) return parsed.replaceFirstChar { c -> c.uppercase() }
        return "$fallback (HTTP ${code()})"
    }
    if (this is IOException) return "Can't reach the Sanka server. Check your connection."
    return localizedMessage?.takeIf { it.isNotBlank() } ?: fallback
}

class SankaRepository(context: Context) {
    private val appContext = context.applicationContext
    val store = SessionStore(appContext)
    val offlineQueue = OfflineLocationQueue(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val webSocket = SankaWebSocket(
        scope,
        tokenProvider = { store.accessToken },
        deviceIdProvider = { store.deviceId },
        onAuthRejected = { refreshSessionQuietly() }
    )
    val realtimeEvents: SharedFlow<RealtimeEvent> = webSocket.events
    private val handlingRefreshIds = HashSet<String>()

    init {
        scope.launch {
            webSocket.events.collect { ev ->
                if (ev.type == "location.request") {
                    val reqId = runCatching {
                        json.parseToJsonElement(ev.rawPayload).jsonObject["request_id"]?.jsonPrimitive?.content
                    }.getOrNull()
                    if (!reqId.isNullOrBlank()) answerLocationRequest(reqId)
                }
            }
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val refreshLock = Any()
    private val flushMutex = Mutex()
    private val _sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when the server rejects the stored refresh token, so the UI can ask the user to sign in again. */
    val sessionExpired: SharedFlow<Unit> = _sessionExpired

    private sealed interface RefreshOutcome {
        data class Success(val pair: TokenPairResponse) : RefreshOutcome
        data object Rejected : RefreshOutcome
        data object Unreachable : RefreshOutcome
    }

    @Volatile
    private var cachedBaseUrl: String = ""
    @Volatile
    private var cachedApi: SankaApi? = null

    fun normalizeServerUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun apiFor(baseUrl: String = store.serverUrl): SankaApi {
        val normalized = normalizeServerUrl(baseUrl)
        require(normalized.isNotBlank()) { "Server URL is required" }

        val existing = cachedApi
        if (existing != null && cachedBaseUrl == normalized) {
            return existing
        }

        val authInterceptor = Interceptor { chain ->
            val token = store.accessToken
            val req = if (!token.isNullOrBlank()) {
                chain.request().newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
            } else {
                chain.request()
            }
            chain.proceed(req)
        }

        val tokenAuthenticator = Authenticator { _: Route?, response: Response ->
            if (response.request.header("X-Sanka-Retried") != null) return@Authenticator null
            val refresh = store.refreshToken
            if (refresh.isNullOrBlank()) {
                if (!store.accessToken.isNullOrBlank()) _sessionExpired.tryEmit(Unit)
                return@Authenticator null
            }
            synchronized(refreshLock) {
                val currentAccess = store.accessToken
                val reqAuth = response.request.header("Authorization")
                if (!currentAccess.isNullOrBlank() && reqAuth != "Bearer $currentAccess") {
                    return@Authenticator response.request.newBuilder()
                        .header("Authorization", "Bearer $currentAccess")
                        .header("X-Sanka-Retried", "1")
                        .build()
                }
                val refreshed = when (val outcome = performBlockingRefresh(normalized, store.refreshToken ?: refresh)) {
                    is RefreshOutcome.Success -> outcome.pair
                    RefreshOutcome.Rejected -> {
                        // The server no longer honours this session (revoked, expired, or account disabled).
                        _sessionExpired.tryEmit(Unit)
                        return@Authenticator null
                    }
                    RefreshOutcome.Unreachable -> return@Authenticator null
                }
                store.accessToken = refreshed.accessToken
                store.refreshToken = refreshed.refreshToken
                store.saveUser(refreshed.user)
                response.request.newBuilder()
                    .header("Authorization", "Bearer ${refreshed.accessToken}")
                    .header("X-Sanka-Retried", "1")
                    .build()
            }
        }

        val httpCache = okhttp3.Cache(java.io.File(appContext.cacheDir, "sanka_http_cache"), 64L * 1024 * 1024)
        val client = OkHttpClient.Builder()
            .cache(httpCache)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(authInterceptor)
            .authenticator(tokenAuthenticator)
            .build()

        val created = Retrofit.Builder()
            .baseUrl("$normalized/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SankaApi::class.java)

        cachedBaseUrl = normalized
        cachedApi = created
        return created
    }

    private fun performBlockingRefresh(baseUrl: String, refreshToken: String): RefreshOutcome {
        return runCatching {
            val bareClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).build()
            val payload = json.encodeToString(
                RefreshRequest.serializer(),
                RefreshRequest(refreshToken = refreshToken, deviceId = store.deviceId)
            )
            val req = Request.Builder()
                .url("$baseUrl/api/v1/auth/refresh")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            bareClient.newCall(req).execute().use { resp ->
                when {
                    resp.code == 401 || resp.code == 403 -> RefreshOutcome.Rejected
                    !resp.isSuccessful -> RefreshOutcome.Unreachable
                    else -> {
                        val body = resp.body?.string() ?: return@use RefreshOutcome.Unreachable
                        RefreshOutcome.Success(json.decodeFromString<TokenPairResponse>(body))
                    }
                }
            }
        }.getOrDefault(RefreshOutcome.Unreachable)
    }

    fun persistAuth(serverUrl: String, pair: TokenPairResponse) {
        val norm = normalizeServerUrl(serverUrl)
        store.serverUrl = norm
        store.accessToken = pair.accessToken
        store.refreshToken = pair.refreshToken
        store.saveUser(pair.user)
        webSocket.connect(norm)
    }

    fun connectRealtimeIfAuthenticated() {
        val url = store.serverUrl
        val tok = store.accessToken
        if (url.isNotBlank() && !tok.isNullOrBlank()) {
            webSocket.connect(url)
        }
    }

    /** Any authenticated call lets the OkHttp authenticator rotate an expired access token. */
    private suspend fun refreshSessionQuietly() {
        if (store.serverUrl.isBlank() || store.refreshToken.isNullOrBlank()) return
        runCatching { apiFor().getMe() }
    }

    suspend fun logout() {
        if (store.allowLocationRequests && store.serverUrl.isNotBlank() && !store.accessToken.isNullOrBlank()) {
            runCatching { apiFor().unregisterLocationRefresh(mapOf("device_id" to store.deviceId)) }
        }
        val refresh = store.refreshToken
        if (!refresh.isNullOrBlank() && store.serverUrl.isNotBlank()) {
            runCatching { apiFor().logout(mapOf("refresh_token" to refresh)) }
        }
        endLocalSession()
    }

    /** Drops the local session without calling the server (used when the server already rejected it). */
    fun endLocalSession() {
        webSocket.disconnect()
        store.clearSession()
    }

    suspend fun enqueueAndFlushLocation(point: PointInputDto, device: DeviceStatus) {
        offlineQueue.enqueue(point)
        flushLocationQueue(device)
    }

    /**
     * Sends the oldest queued points (up to 100). Returns how many left the queue: 0 when there was
     * nothing to send, -1 when the upload failed (offline) and they stay queued for next time. The
     * server may drop some as noise; they still count as delivered.
     */
    suspend fun flushLocationQueue(device: DeviceStatus? = null): Int = flushMutex.withLock {
        if (store.serverUrl.isBlank() || store.accessToken.isNullOrBlank()) return 0
        val batch = offlineQueue.peekBatch(100)
        if (batch.isEmpty()) return 0
        return runCatching {
            apiFor().uploadLocationBatch(LocationBatchRequest(points = batch.map { it.point }, device = device))
            offlineQueue.deleteUpTo(batch.last().rowId)
            batch.size
        }.getOrDefault(-1)
    }

    fun canAnswerLocationRequests(): Boolean {
        val base = normalizeServerUrl(store.serverUrl)
        if (!base.startsWith("https://") || store.accessToken.isNullOrBlank() || !store.trackingEnabled) return false
        val fine = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val bg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else true
        return fine && bg
    }

    suspend fun syncLocationRefreshRegistration(enabled: Boolean): Boolean {
        if (!enabled || !canAnswerLocationRequests()) {
            store.allowLocationRequests = false
            store.locationRefreshCredential = null
            if (store.serverUrl.isNotBlank() && !store.accessToken.isNullOrBlank()) {
                runCatching { apiFor().unregisterLocationRefresh(mapOf("device_id" to store.deviceId)) }
            }
            return false
        }
        val credential = store.locationRefreshCredential?.takeIf { it.length == 64 } ?: run {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            bytes.joinToString("") { "%02x".format(it) }.also { store.locationRefreshCredential = it }
        }
        return runCatching {
            apiFor().registerLocationRefresh(mapOf("device_id" to store.deviceId, "credential" to credential))
            store.allowLocationRequests = true
            true
        }.getOrDefault(false)
    }

    @Serializable
    private data class RefreshBatteryPayload(
        val battery_level: Int,
        val is_charging: Boolean,
        val recorded_at: String
    )

    @Serializable
    private data class RefreshReportPayload(
        val request_id: String,
        val point: PointInputDto? = null,
        val battery: RefreshBatteryPayload? = null
    )

    private suspend fun answerLocationRequest(requestId: String) {
        if (!store.allowLocationRequests || !canAnswerLocationRequests()) return
        val credential = store.locationRefreshCredential?.takeIf { it.length == 64 } ?: return
        val user = store.loadUser()
        if (user?.globalSharingEnabled == false) return
        val pausedUntil = user?.sharingPausedUntil?.let(::parseServerInstant)
        if (pausedUntil != null && pausedUntil.isAfter(Instant.now())) return
        synchronized(handlingRefreshIds) {
            if (!handlingRefreshIds.add(requestId)) return
        }
        try {
            val base = normalizeServerUrl(store.serverUrl)
            if (!base.startsWith("https://")) return
            val directClient = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

            fun postReport(action: String, report: RefreshReportPayload): Boolean = runCatching {
                val body = json.encodeToString(RefreshReportPayload.serializer(), report)
                    .toRequestBody("application/json".toMediaType())
                val req = Request.Builder()
                    .url("$base/api/v1/location-refresh/$action")
                    .header("Authorization", "Bearer $credential")
                    .post(body)
                    .build()
                directClient.newCall(req).execute().use { it.code == 200 }
            }.getOrDefault(false)

            if (!postReport("check", RefreshReportPayload(request_id = requestId))) return
            if (!store.allowLocationRequests || !canAnswerLocationRequests()) return

            val loc = withTimeoutOrNull(10_000L) {
                suspendCancellableCoroutine<android.location.Location?> { cont ->
                    val cts = CancellationTokenSource()
                    cont.invokeOnCancellation { cts.cancel() }
                    try {
                        LocationServices.getFusedLocationProviderClient(appContext)
                            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                            .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                    } catch (_: SecurityException) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
            val nowMs = System.currentTimeMillis()
            val point = loc?.takeIf {
                val maxAcc = if (!it.hasSpeed() || it.speed < 1.2f) 200f else 120f
                it.accuracy in 0.1f..maxAcc && it.time >= nowMs - 14_000L && it.time <= nowMs + 5_000L
            }?.let { fix ->
                val speed = if (fix.hasSpeed()) fix.speed.toDouble().coerceAtLeast(0.0) else 0.0
                val act = if (fix.hasSpeed()) LocationForegroundService.classifyActivityFromSpeed(speed) else "unknown"
                PointInputDto(
                    latitude = fix.latitude,
                    longitude = fix.longitude,
                    accuracyM = fix.accuracy.toDouble(),
                    altitudeM = fix.altitude,
                    speedMps = speed,
                    headingDeg = if (fix.hasBearing()) fix.bearing.toDouble().coerceAtLeast(0.0) else 0.0,
                    activityType = act,
                    activityConfidence = if (act == "unknown") "low" else "medium",
                    recordedAt = Instant.ofEpochMilli(fix.time).toString()
                )
            }
            val bm = appContext.getSystemService(BatteryManager::class.java)
            val battLevel = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            val battery = if (battLevel in 0..100) {
                RefreshBatteryPayload(
                    battery_level = battLevel,
                    is_charging = bm?.isCharging == true,
                    recorded_at = Instant.now().toString()
                )
            } else null

            if (point != null || battery != null) {
                postReport("respond", RefreshReportPayload(request_id = requestId, point = point, battery = battery))
            }
        } finally {
            synchronized(handlingRefreshIds) { handlingRefreshIds.remove(requestId) }
        }
    }
}
