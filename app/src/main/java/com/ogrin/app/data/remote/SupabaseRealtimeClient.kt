package com.ogrin.app.data.remote

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Supabase Realtime Phoenix Channel (vsn=1.0.0) WebSocket client.
 *
 * Manages:
 * - Authenticated `phx_join` for user-scoped Postgres Changes and private unread broadcasts
 * - Periodic Phoenix heartbeat
 * - In-band `access_token` pushes whenever the Supabase JWT rotates
 * - Exponential-backoff automatic reconnect while online & authenticated
 */
class SupabaseRealtimeClient(
    private val supabase: SupabaseRestClient,
    private val tokenProvider: suspend () -> Pair<String, String>?,
    private val onPostgresChange: suspend (
        ownerUserId: String,
        table: String,
        eventType: String,
        record: JsonObject?,
        oldRecord: JsonObject?
    ) -> Unit,
    private val onBroadcastEvent: suspend (
        ownerUserId: String,
        topic: String,
        event: String,
        payload: JsonObject?
    ) -> Unit = { _, _, _, _ -> },
    private val isOnline: () -> Boolean = { true },
    private val heartbeatIntervalMs: Long = 25_000L,
    private val reconnectBaseDelayMs: Long = 1_000L,
    dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val refCounter = AtomicInteger(1)
    private val connectionEpoch = AtomicLong(0L)
    private val stateLock = Any()

    @Volatile
    private var desiredUserId: String? = null

    @Volatile
    private var currentAccessToken: String = ""

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var heartbeatJob: Job? = null

    @Volatile
    private var reconnectJob: Job? = null

    @Volatile
    private var reconnectAttempt: Int = 0

    @Volatile
    private var isConnected: Boolean = false

    val activeUserId: String?
        get() = desiredUserId

    fun dbTopic(userId: String): String = "realtime:ogrin-db-$userId"
    fun unreadTopic(userId: String): String = "realtime:unread:$userId"

    fun connect(userId: String, accessToken: String) {
        if (!supabase.isConfigured || userId.isBlank() || accessToken.isBlank() || !isOnline()) return

        var shouldOpen = false
        synchronized(stateLock) {
            if (desiredUserId == userId && webSocket != null) {
                if (currentAccessToken != accessToken) {
                    currentAccessToken = accessToken
                    if (isConnected) {
                        sendAccessTokenLocked(userId, accessToken)
                    }
                }
                return
            }
            closeSocketLocked("switch_or_reconnect")
            desiredUserId = userId
            currentAccessToken = accessToken
            reconnectAttempt = 0
            shouldOpen = true
        }

        if (shouldOpen) {
            openWebSocket(userId, accessToken)
        }
    }

    fun updateAccessToken(userId: String, accessToken: String) {
        if (accessToken.isBlank()) return
        synchronized(stateLock) {
            if (desiredUserId != userId) return
            if (currentAccessToken == accessToken) return
            currentAccessToken = accessToken
            if (isConnected && webSocket != null) {
                sendAccessTokenLocked(userId, accessToken)
            }
        }
    }

    fun disconnect() {
        synchronized(stateLock) {
            desiredUserId = null
            currentAccessToken = ""
            reconnectAttempt = 0
            closeSocketLocked("client_disconnect")
        }
    }

    fun shutdown() {
        disconnect()
        scope.cancel()
    }

    private fun openWebSocket(userId: String, accessToken: String) {
        val encodedKey = runCatching { URLEncoder.encode(supabase.publishableKey, "UTF-8") }
            .getOrDefault(supabase.publishableKey)
        val url = "${supabase.wsBaseUrl}/realtime/v1/websocket?apikey=$encodedKey&vsn=1.0.0"
        val request = Request.Builder().url(url).build()
        val epoch = connectionEpoch.incrementAndGet()

        val ws = supabase.client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val activeToken: String
                synchronized(stateLock) {
                    if (connectionEpoch.get() != epoch || desiredUserId != userId) {
                        runCatching { webSocket.close(1000, "stale") }
                        return
                    }
                    isConnected = true
                    reconnectAttempt = 0
                    activeToken = currentAccessToken.ifBlank { accessToken }
                }
                sendJoinFrames(webSocket, userId, activeToken)
                startHeartbeat(webSocket, epoch, userId)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (connectionEpoch.get() != epoch || desiredUserId != userId) return
                handleIncomingText(userId, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(code, reason) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleSocketDrop(epoch, userId)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleSocketDrop(epoch, userId)
            }
        })

        synchronized(stateLock) {
            if (connectionEpoch.get() == epoch && desiredUserId == userId) {
                webSocket = ws
            } else {
                runCatching { ws.close(1000, "superseded") }
            }
        }
    }

    private fun closeSocketLocked(reason: String) {
        connectionEpoch.incrementAndGet()
        isConnected = false
        heartbeatJob?.cancel()
        heartbeatJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        val existing = webSocket
        webSocket = null
        if (existing != null) {
            runCatching { existing.close(1000, reason) }
        }
    }

    private fun handleSocketDrop(epoch: Long, userId: String) {
        var shouldReconnect = false
        synchronized(stateLock) {
            if (connectionEpoch.get() != epoch) return
            isConnected = false
            heartbeatJob?.cancel()
            heartbeatJob = null
            webSocket = null
            shouldReconnect = desiredUserId == userId && supabase.isConfigured && isOnline()
        }
        if (shouldReconnect) {
            scheduleReconnect(userId)
        }
    }

    private fun scheduleReconnect(userId: String) {
        synchronized(stateLock) {
            if (desiredUserId != userId || reconnectJob?.isActive == true) return
            val attempt = reconnectAttempt.coerceAtMost(5)
            reconnectAttempt++
            val backoffMs = (reconnectBaseDelayMs * (1L shl attempt)).coerceAtMost(30_000L)
            reconnectJob = scope.launch {
                delay(backoffMs)
                if (!isActive || desiredUserId != userId || !isOnline()) return@launch
                val fresh = tokenProvider()
                if (fresh != null && fresh.first == userId && desiredUserId == userId) {
                    synchronized(stateLock) {
                        currentAccessToken = fresh.second
                    }
                    openWebSocket(userId, fresh.second)
                }
            }
        }
    }

    private fun startHeartbeat(ws: WebSocket, epoch: Long, userId: String) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && connectionEpoch.get() == epoch && desiredUserId == userId) {
                delay(heartbeatIntervalMs)
                if (connectionEpoch.get() != epoch || desiredUserId != userId) break
                val frame = buildJsonObject {
                    put("topic", "phoenix")
                    put("event", "heartbeat")
                    putJsonObject("payload") {}
                    put("ref", nextRef())
                }
                if (!ws.send(frame.toString())) break
            }
        }
    }

    private fun sendJoinFrames(ws: WebSocket, userId: String, accessToken: String) {
        val dbJoin = buildJsonObject {
            put("topic", dbTopic(userId))
            put("event", "phx_join")
            putJsonObject("payload") {
                putJsonObject("config") {
                    putJsonObject("broadcast") {
                        put("ack", false)
                        put("self", false)
                    }
                    putJsonObject("presence") {
                        put("key", "")
                    }
                    put("postgres_changes", buildPostgresChangesArray(userId))
                }
                put("access_token", accessToken)
            }
            put("ref", nextRef())
        }
        ws.send(dbJoin.toString())

        val unreadJoin = buildJsonObject {
            put("topic", unreadTopic(userId))
            put("event", "phx_join")
            putJsonObject("payload") {
                putJsonObject("config") {
                    put("private", true)
                    putJsonObject("broadcast") {
                        put("ack", false)
                        put("self", false)
                    }
                }
                put("access_token", accessToken)
            }
            put("ref", nextRef())
        }
        ws.send(unreadJoin.toString())
    }

    private fun sendAccessTokenLocked(userId: String, accessToken: String) {
        val ws = webSocket ?: return
        listOf(dbTopic(userId), unreadTopic(userId)).forEach { topic ->
            val frame = buildJsonObject {
                put("topic", topic)
                put("event", "access_token")
                putJsonObject("payload") {
                    put("access_token", accessToken)
                }
                put("ref", nextRef())
            }
            ws.send(frame.toString())
        }
    }

    private fun buildPostgresChangesArray(userId: String): JsonArray = buildJsonArray {
        val tablesWithoutFilter = listOf(
            "messages",
            "conversations",
            "conversation_members",
            "message_reactions",
            "message_views",
            "daily_grins",
            "grin_views",
            "grin_reactions",
            "user_blocks"
        )
        tablesWithoutFilter.forEach { table ->
            addJsonObject {
                put("event", "*")
                put("schema", "public")
                put("table", table)
            }
        }
        addJsonObject {
            put("event", "*")
            put("schema", "public")
            put("table", "notification_reads")
            put("filter", "user_id=eq.$userId")
        }
        addJsonObject {
            put("event", "*")
            put("schema", "public")
            put("table", "user_preferences")
            put("filter", "user_id=eq.$userId")
        }
    }

    private fun handleIncomingText(userId: String, text: String) {
        val root = runCatching { supabase.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val topic = root["topic"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val event = root["event"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val payload = root["payload"] as? JsonObject

        when (event) {
            "postgres_changes" -> {
                if (payload == null) return
                val data = (payload["data"] as? JsonObject) ?: payload
                val eventType = data["type"]?.jsonPrimitive?.contentOrNull?.uppercase().orEmpty()
                val table = data["table"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val record = data["record"] as? JsonObject
                val oldRecord = data["old_record"] as? JsonObject
                if (table.isNotBlank() && eventType.isNotBlank()) {
                    scope.launch {
                        if (desiredUserId == userId) {
                            onPostgresChange(userId, table, eventType, record, oldRecord)
                        }
                    }
                }
            }
            "broadcast" -> {
                val innerEvent = payload?.get("event")?.jsonPrimitive?.contentOrNull ?: "broadcast"
                val innerPayload = payload?.get("payload") as? JsonObject ?: payload
                scope.launch {
                    if (desiredUserId == userId) {
                        onBroadcastEvent(userId, topic, innerEvent, innerPayload)
                    }
                }
            }
            "phx_error" -> {
                val curEpoch = connectionEpoch.get()
                handleSocketDrop(curEpoch, userId)
            }
        }
    }

    private fun nextRef(): String = refCounter.getAndIncrement().toString()
}
