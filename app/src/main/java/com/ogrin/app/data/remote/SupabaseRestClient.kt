package com.ogrin.app.data.remote

import com.ogrin.app.BuildConfig
import com.ogrin.app.data.model.MfaFactor
import com.ogrin.app.data.model.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

class SupabaseRestClient(
    rawBaseUrl: String = BuildConfig.SUPABASE_URL,
    internal val publishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    httpClient: OkHttpClient? = null
) {

    internal val baseUrl: String = normalizeBaseUrl(rawBaseUrl)

    val wsBaseUrl: String
        get() = when {
            baseUrl.startsWith("https://", ignoreCase = true) -> "wss://" + baseUrl.substring(8)
            baseUrl.startsWith("http://", ignoreCase = true) -> "ws://" + baseUrl.substring(7)
            else -> baseUrl
        }

    val isConfigured: Boolean
        get() = baseUrl.startsWith("http") && publishableKey.isNotBlank()

    internal val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    data class HttpResult(
        val success: Boolean,
        val statusCode: Int,
        val body: String,
        val errorMessage: String? = null
    )

    data class JwtClaims(
        val exp: Long = 0L,
        val aal: String = ""
    )

    fun currentEpochSeconds(): Long = clockSeconds()

    fun extractJwtClaims(accessToken: String): JwtClaims {
        if (accessToken.isBlank()) return JwtClaims()
        val parts = accessToken.split('.')
        if (parts.size < 2) return JwtClaims()
        return runCatching {
            val decoded = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
            val obj = json.parseToJsonElement(decoded).jsonObject
            JwtClaims(
                exp = obj["exp"]?.jsonPrimitive?.longOrNull ?: 0L,
                aal = obj["aal"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }.getOrDefault(JwtClaims())
    }

    fun resolveExpiresAtEpochSec(session: UserSession): Long {
        if (session.expiresAtEpochSec > 0L) return session.expiresAtEpochSec
        return extractJwtClaims(session.accessToken).exp
    }

    fun isSessionExpiringSoon(session: UserSession, thresholdSeconds: Long = 60L): Boolean {
        if (!session.isRemote) return false
        if (session.accessToken.isBlank()) return true
        val exp = resolveExpiresAtEpochSec(session)
        if (exp <= 0L) return false
        return clockSeconds() >= (exp - thresholdSeconds)
    }

    fun parseAuthSession(
        rawJson: String,
        fallbackEmail: String = "",
        fallbackUserId: String = "",
        fallbackRefreshToken: String = ""
    ): UserSession? {
        return runCatching {
            val obj = json.parseToJsonElement(rawJson).jsonObject
            val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (accessToken.isBlank()) return@runCatching null
            val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: fallbackRefreshToken
            val userObj = obj["user"]?.jsonObject
            val userId = userObj?.get("id")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: fallbackUserId
            if (userId.isBlank()) return@runCatching null
            val email = userObj?.get("email")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: fallbackEmail

            val claims = extractJwtClaims(accessToken)
            val bodyExpiresAt = obj["expires_at"]?.jsonPrimitive?.longOrNull ?: 0L
            val bodyExpiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 0L
            val resolvedExpiresAt = when {
                bodyExpiresAt > 0L -> bodyExpiresAt
                bodyExpiresIn > 0L -> clockSeconds() + bodyExpiresIn
                claims.exp > 0L -> claims.exp
                else -> 0L
            }

            UserSession(
                userId = userId,
                email = email,
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAtEpochSec = resolvedExpiresAt,
                aal = claims.aal,
                isRemote = true,
                mfaGatePassed = (claims.aal == "aal2")
            )
        }.getOrNull()
    }

    fun parseMfaFactors(rawJson: String): List<MfaFactor>? {
        return runCatching {
            val el = json.parseToJsonElement(rawJson)
            val elements: List<JsonObject> = when (el) {
                is JsonArray -> el.mapNotNull { it as? JsonObject }
                is JsonObject -> {
                    val listEl = el["all"] ?: el["totp"] ?: el["factors"]
                    val isUserOrFactorEnvelope = listEl != null || el.containsKey("id") ||
                        el.containsKey("all") || el.containsKey("totp") || el.containsKey("factors")
                    if (!isUserOrFactorEnvelope) return null
                    (listEl as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                }
                else -> return null
            }
            elements.mapNotNull { obj ->
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val type = obj["factor_type"]?.jsonPrimitive?.contentOrNull
                    ?: obj["type"]?.jsonPrimitive?.contentOrNull
                    ?: "totp"
                val status = obj["status"]?.jsonPrimitive?.contentOrNull ?: "unverified"
                val name = obj["friendly_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                MfaFactor(id = id, factorType = type, status = status, friendlyName = name)
            }
        }.getOrNull()
    }

    fun isInsufficientAalError(res: HttpResult): Boolean {
        val combined = "${res.errorMessage.orEmpty()} ${res.body}".lowercase()
        return "insufficient_aal" in combined ||
            "requires aal2" in combined ||
            "aal2 required" in combined ||
            ("aal2" in combined && ("mfa" in combined || "assurance" in combined || "required" in combined))
    }

    fun isPostgreSqlRls42501(res: HttpResult): Boolean {
        val combined = "${res.errorMessage.orEmpty()} ${res.body}".lowercase()
        return "42501" in combined || "row-level security" in combined
    }

    fun isRlsOrMfaDenied(res: HttpResult): Boolean {
        if (res.statusCode == 401 || res.statusCode == 403) return true
        if (isInsufficientAalError(res) || isPostgreSqlRls42501(res)) return true
        val combined = "${res.errorMessage.orEmpty()} ${res.body}".lowercase()
        return "forbidden" in combined
    }

    suspend fun refreshAuthSession(refreshToken: String): HttpResult {
        if (refreshToken.isBlank()) {
            return HttpResult(false, 400, "", "Refresh token manquant")
        }
        val payload = buildJsonObject {
            put("refresh_token", refreshToken)
        }
        return authRequest("/token?grant_type=refresh_token", "POST", payload, accessToken = null)
    }

    fun isDefinitiveRefreshFailure(res: HttpResult): Boolean {
        return res.statusCode in 400..499 && res.statusCode != 408 && res.statusCode != 429
    }

    suspend fun authRequest(
        path: String,
        method: String = "POST",
        payload: JsonObject? = null,
        accessToken: String? = null
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val body = payload?.toString()?.toRequestBody(mediaType)
            ?: if (method == "POST" || method == "PUT") "{}".toRequestBody(mediaType) else null

        val builder = Request.Builder()
            .url("$baseUrl/auth/v1$path")
            .header("apikey", publishableKey)
            .header("Content-Type", "application/json")
        if (!accessToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $accessToken")
        }
        when (method) {
            "GET" -> builder.get()
            "PUT" -> builder.put(body ?: "{}".toRequestBody(mediaType))
            "DELETE" -> builder.delete(body)
            else -> builder.post(body ?: "{}".toRequestBody(mediaType))
        }

        execute(builder.build())
    }

    suspend fun restGet(
        tablePath: String,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/$tablePath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .header("Accept", "application/json")
            .get()
            .build()
        execute(request)
    }

    suspend fun restPost(
        tablePath: String,
        payload: JsonElement,
        accessToken: String?,
        prefer: String = "return=representation"
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/$tablePath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .header("Content-Type", "application/json")
            .header("Prefer", prefer)
            .post(payload.toString().toRequestBody(mediaType))
            .build()
        execute(request)
    }

    suspend fun restPatch(
        tablePath: String,
        payload: JsonObject,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/$tablePath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .header("Content-Type", "application/json")
            .header("Prefer", "return=representation")
            .patch(payload.toString().toRequestBody(mediaType))
            .build()
        execute(request)
    }

    suspend fun restDelete(
        tablePath: String,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/$tablePath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .delete()
            .build()
        execute(request)
    }

    suspend fun rpc(
        fnName: String,
        payload: JsonObject,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val request = Request.Builder()
            .url("$baseUrl/rest/v1/rpc/$fnName")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(mediaType))
            .build()
        execute(request)
    }

    data class ByteResult(
        val success: Boolean,
        val statusCode: Int,
        val bytes: ByteArray = ByteArray(0),
        val errorMessage: String? = null
    )

    private fun encodeStoragePath(objectPath: String): String {
        return objectPath.trimStart('/')
            .split('/')
            .filter { it.isNotBlank() }
            .joinToString("/") { segment ->
                java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }
    }

    suspend fun uploadStorageObject(
        bucket: String,
        objectPath: String,
        bytes: ByteArray,
        mimeType: String,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val encodedPath = encodeStoragePath(objectPath)
        val request = Request.Builder()
            .url("$baseUrl/storage/v1/object/$bucket/$encodedPath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .header("Content-Type", mimeType)
            .post(bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        execute(request)
    }

    suspend fun deleteStorageObject(
        bucket: String,
        objectPath: String,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val encodedPath = encodeStoragePath(objectPath)
        val request = Request.Builder()
            .url("$baseUrl/storage/v1/object/$bucket/$encodedPath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .delete()
            .build()
        execute(request)
    }

    suspend fun createSignedStorageUrl(
        bucket: String,
        objectPath: String,
        expiresInSeconds: Int = 3600,
        accessToken: String?
    ): HttpResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext HttpResult(false, 0, "", "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext HttpResult(false, 401, "", "Authentification requise")
        val encodedPath = encodeStoragePath(objectPath)
        val mediaType = "application/json; charset=utf-8".toMediaType()
        val payload = buildJsonObject { put("expiresIn", expiresInSeconds) }
        val request = Request.Builder()
            .url("$baseUrl/storage/v1/object/sign/$bucket/$encodedPath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(mediaType))
            .build()
        execute(request)
    }

    fun resolveSignedUrlFromResponse(rawBody: String): String? {
        val obj = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return null
        val rel = obj["signedURL"]?.jsonPrimitive?.contentOrNull
            ?: obj["signedUrl"]?.jsonPrimitive?.contentOrNull
            ?: return null
        return when {
            rel.startsWith("http://", ignoreCase = true) || rel.startsWith("https://", ignoreCase = true) -> rel
            rel.startsWith("/storage/v1/") -> "$baseUrl$rel"
            rel.startsWith("/") -> "$baseUrl/storage/v1$rel"
            else -> "$baseUrl/storage/v1/$rel"
        }
    }

    suspend fun downloadStorageObjectAuthenticated(
        bucket: String,
        objectPath: String,
        accessToken: String?
    ): ByteResult = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext ByteResult(false, 0, errorMessage = "Supabase non configuré")
        }
        val jwt = accessToken?.takeIf { it.isNotBlank() }
            ?: return@withContext ByteResult(false, 401, errorMessage = "Authentification requise")
        val encodedPath = encodeStoragePath(objectPath)
        val request = Request.Builder()
            .url("$baseUrl/storage/v1/object/authenticated/$bucket/$encodedPath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $jwt")
            .get()
            .build()
        executeBytes(request)
    }

    suspend fun downloadUrlBytes(url: String): ByteResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).get().build()
        executeBytes(request)
    }

    private fun execute(request: Request): HttpResult {
        return try {
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    HttpResult(true, response.code, raw, null)
                } else {
                    val msg = extractErrorMessage(raw).ifBlank { "Erreur réseau (${response.code})" }
                    HttpResult(false, response.code, raw, msg)
                }
            }
        } catch (e: Exception) {
            HttpResult(false, 0, "", e.message ?: "Connexion impossible")
        }
    }

    private fun executeBytes(request: Request): ByteResult {
        return try {
            client.newCall(request).execute().use { response ->
                val data = response.body?.bytes() ?: ByteArray(0)
                if (response.isSuccessful) {
                    ByteResult(true, response.code, data, null)
                } else {
                    val text = runCatching { String(data, Charsets.UTF_8) }.getOrDefault("")
                    val msg = extractErrorMessage(text).ifBlank { "Erreur réseau (${response.code})" }
                    ByteResult(false, response.code, errorMessage = msg)
                }
            }
        } catch (e: Exception) {
            ByteResult(false, 0, errorMessage = e.message ?: "Connexion impossible")
        }
    }

    private fun extractErrorMessage(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val el = json.parseToJsonElement(raw)
            if (el is JsonObject) {
                el["msg"]?.jsonPrimitive?.contentOrNull
                    ?: el["message"]?.jsonPrimitive?.contentOrNull
                    ?: el["error_description"]?.jsonPrimitive?.contentOrNull
                    ?: el["error"]?.jsonPrimitive?.contentOrNull
                    ?: ""
            } else if (el is JsonArray && el.isNotEmpty()) {
                el[0].jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: ""
            } else ""
        }.getOrDefault("")
    }

    companion object {
        fun normalizeBaseUrl(raw: String): String {
            var cleaned = raw.trim().trim('"', '\'').trim().trimEnd('/')
            if (cleaned.isBlank()) return ""
            val lower = cleaned.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                cleaned = "https://$cleaned"
            } else if (lower.startsWith("http://") && lower.contains(".supabase.co")) {
                cleaned = "https://" + cleaned.substring(7)
            }
            for (suffix in listOf("/auth/v1", "/rest/v1", "/storage/v1", "/realtime/v1")) {
                if (cleaned.endsWith(suffix, ignoreCase = true)) {
                    cleaned = cleaned.dropLast(suffix.length).trimEnd('/')
                }
            }
            return cleaned
        }
    }
}
