package com.ogrin.app.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import com.ogrin.app.BuildConfig
import com.ogrin.app.data.local.*
import com.ogrin.app.data.model.*
import com.ogrin.app.data.remote.SupabaseRealtimeClient
import com.ogrin.app.data.remote.SupabaseRestClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class OGrinRepository(
    private val context: Context,
    private val dao: OGrinDao,
    val sessionStore: SessionPreferencesStore,
    private val supabase: SupabaseRestClient,
    private val isOnlineOverride: (() -> Boolean)? = null,
    private val demoModeAllowed: Boolean = BuildConfig.DEMO_MODE_ALLOWED
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val refreshMutex = Mutex()
    val mediaCacheManager = ScopedMediaCacheManager(context)
    private val incomingMessageEvents = MutableSharedFlow<MessageEntity>(extraBufferCapacity = 32)
    val incomingMessagesFlow: SharedFlow<MessageEntity> = incomingMessageEvents.asSharedFlow()

    val realtimeClient: SupabaseRealtimeClient by lazy {
        SupabaseRealtimeClient(
            supabase = supabase,
            tokenProvider = {
                val (token, _) = getValidAccessToken(forceRefresh = false, expectedPreviousToken = null)
                val active = sessionStore.getSession()
                if (token != null && active != null && active.isRemote) active.userId to token else null
            },
            onPostgresChange = { ownerUid, table, eventType, record, oldRecord ->
                applyRealtimePostgresChange(ownerUid, table, eventType, record, oldRecord)
            },
            onBroadcastEvent = { ownerUid, _, _, _ ->
                val cur = sessionStore.getSession()
                if (cur != null && cur.userId == ownerUid && cur.isRemote && isOnlineNow()) {
                    syncFromRemote(cur)
                }
            },
            isOnline = { isOnlineNow() }
        )
    }

    val sessionFlow: Flow<UserSession?> = sessionStore.sessionFlow

    @OptIn(ExperimentalCoroutinesApi::class)
    val grinNotifsFlow: Flow<Boolean> = sessionStore.sessionFlow.flatMapLatest { session ->
        if (session == null) flowOf(false) else sessionStore.observeGrinNotifs(session.userId)
    }

    val isSupabaseConfigured: Boolean get() = supabase.isConfigured

    suspend fun setGrinNotifs(userId: String, enabled: Boolean) {
        val current = sessionStore.getSession() ?: return
        if (current.userId != userId) return
        sessionStore.setGrinNotifs(userId, enabled)
    }

    suspend fun startRealtimeIfReady() {
        val session = sessionStore.getSession() ?: return
        if (!session.isRemote || !supabase.isConfigured || !isOnlineNow()) {
            realtimeClient.disconnect()
            return
        }
        val (token, _) = getValidAccessToken(forceRefresh = false, expectedPreviousToken = null)
        val latest = sessionStore.getSession()
        if (token != null && latest != null && latest.userId == session.userId) {
            realtimeClient.connect(latest.userId, token)
        }
    }

    fun stopRealtime() {
        realtimeClient.disconnect()
    }

    suspend fun getNotificationMetaForMessage(
        ownerUserId: String,
        conversationId: String,
        senderId: String
    ): Triple<String, Boolean, Boolean> {
        val senderName = dao.getProfile(ownerUserId, senderId)?.displayName?.takeIf { it.isNotBlank() } ?: "O'Grin"
        val convPref = dao.getConversationPreference(ownerUserId, conversationId)
        return Triple(senderName, convPref?.muted == true, convPref?.archived == true)
    }

    val isOnlineFlow: Flow<Boolean> = callbackFlow {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun check(): Boolean {
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        trySend(check())
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(true) }
            override fun onLost(network: Network) { trySend(check()) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        awaitClose { runCatching { cm.unregisterNetworkCallback(cb) } }
    }.distinctUntilChanged()

    fun isOnlineNow(): Boolean {
        if (isOnlineOverride != null) return isOnlineOverride.invoke()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // =========================================================================
    // Session & Refresh Token Coordination
    // =========================================================================

    suspend fun ensureValidSession(): Result<UserSession> {
        val (token, err) = getValidAccessToken(forceRefresh = false, expectedPreviousToken = null)
        if (token == null) {
            return Result.failure(IllegalStateException(err?.errorMessage ?: "Session invalide"))
        }
        val session = sessionStore.getSession()
            ?: return Result.failure(IllegalStateException("Non connecté"))
        return Result.success(session)
    }

    suspend fun executeAuthenticated(
        action: suspend (accessToken: String) -> SupabaseRestClient.HttpResult
    ): SupabaseRestClient.HttpResult {
        val (initialToken, initialError) = getValidAccessToken(
            forceRefresh = false,
            expectedPreviousToken = null
        )
        if (initialToken == null) {
            return initialError ?: SupabaseRestClient.HttpResult(false, 401, "", "Authentification requise")
        }

        val firstResponse = action(initialToken)
        if (firstResponse.statusCode != 401) {
            return firstResponse
        }

        val (refreshedToken, refreshError) = getValidAccessToken(
            forceRefresh = true,
            expectedPreviousToken = initialToken
        )
        if (refreshedToken == null) {
            return refreshError ?: firstResponse
        }
        return action(refreshedToken)
    }

    private suspend fun executeSensitiveAuthenticated(
        offlineMessage: String = "Connexion réseau requise pour cette opération.",
        defaultErrorMessage: String = "Opération refusée",
        action: suspend (accessToken: String) -> SupabaseRestClient.HttpResult
    ): Result<SupabaseRestClient.HttpResult> {
        val session = sessionStore.getSession()
            ?: return Result.failure(AuthenticationException("Non connecté"))
        if (!session.isRemote || !supabase.isConfigured) {
            return Result.failure(IllegalStateException("Session distante requise"))
        }
        if (!isOnlineNow()) {
            return Result.failure(IllegalStateException(offlineMessage))
        }

        val assurance = evaluateAssuranceState()
        val requiresAal2 = when (assurance.status) {
            AssuranceStatus.AAL2_VERIFIED -> true
            AssuranceStatus.NO_MFA_ENROLLED -> false
            AssuranceStatus.MFA_CHALLENGE_REQUIRED -> return Result.failure(MfaRequiredException())
            AssuranceStatus.UNAVAILABLE -> return Result.failure(
                IllegalStateException(assurance.errorMessage ?: "Vérification de sécurité indisponible")
            )
        }

        val (initialToken, initialError) = getValidAccessToken(
            forceRefresh = false,
            expectedPreviousToken = null
        )
        if (initialToken == null) {
            val errRes = initialError ?: SupabaseRestClient.HttpResult(false, 401, "", "Authentification requise")
            return Result.failure(mapRemoteFailure(errRes, defaultErrorMessage))
        }

        val initialAal = supabase.extractJwtClaims(initialToken).aal
        if (requiresAal2 && initialAal != "aal2") {
            sessionStore.updateSession { cur ->
                cur?.copy(aal = initialAal.ifBlank { "aal1" }, mfaGatePassed = false)
            }
            return Result.failure(
                MfaRequiredException("Vérification en deux étapes (AAL2) requise après actualisation de session.")
            )
        }

        val firstResponse = action(initialToken)
        if (firstResponse.success) {
            return Result.success(firstResponse)
        }
        if (firstResponse.statusCode != 401) {
            return Result.failure(mapRemoteFailure(firstResponse, defaultErrorMessage))
        }

        val (refreshedToken, refreshError) = getValidAccessToken(
            forceRefresh = true,
            expectedPreviousToken = initialToken
        )
        if (refreshedToken == null) {
            val errRes = refreshError ?: firstResponse
            return Result.failure(mapRemoteFailure(errRes, defaultErrorMessage))
        }

        val refreshedAal = supabase.extractJwtClaims(refreshedToken).aal
        if (requiresAal2 && refreshedAal != "aal2") {
            sessionStore.updateSession { cur ->
                cur?.copy(aal = refreshedAal.ifBlank { "aal1" }, mfaGatePassed = false)
            }
            return Result.failure(
                MfaRequiredException("Vérification en deux étapes (AAL2) requise après actualisation de session.")
            )
        }
        if (!requiresAal2) {
            val reEval = evaluateAssuranceState()
            if (reEval.status == AssuranceStatus.MFA_CHALLENGE_REQUIRED) {
                return Result.failure(MfaRequiredException())
            }
            if (reEval.status == AssuranceStatus.UNAVAILABLE) {
                return Result.failure(
                    IllegalStateException(reEval.errorMessage ?: "Vérification de sécurité indisponible")
                )
            }
        }

        val retryResponse = action(refreshedToken)
        return if (retryResponse.success) {
            Result.success(retryResponse)
        } else {
            Result.failure(mapRemoteFailure(retryResponse, defaultErrorMessage))
        }
    }

    private suspend fun getValidAccessToken(
        forceRefresh: Boolean,
        expectedPreviousToken: String?
    ): Pair<String?, SupabaseRestClient.HttpResult?> {
        val current = sessionStore.getSession()
        if (current == null || !current.isRemote || !supabase.isConfigured) {
            return null to SupabaseRestClient.HttpResult(false, 401, "", "Session distante requise")
        }
        if (!forceRefresh && !supabase.isSessionExpiringSoon(current)) {
            return current.accessToken to null
        }

        return refreshMutex.withLock {
            val latest = sessionStore.getSession()
            if (latest == null || !latest.isRemote) {
                return@withLock null to SupabaseRestClient.HttpResult(false, 401, "", "Session expirée")
            }

            if (!forceRefresh && !supabase.isSessionExpiringSoon(latest)) {
                return@withLock latest.accessToken to null
            }
            if (forceRefresh &&
                expectedPreviousToken != null &&
                latest.accessToken != expectedPreviousToken &&
                !supabase.isSessionExpiringSoon(latest)
            ) {
                return@withLock latest.accessToken to null
            }

            if (latest.refreshToken.isBlank()) {
                sessionStore.saveSession(null)
                return@withLock null to SupabaseRestClient.HttpResult(
                    false,
                    401,
                    "",
                    "Session expirée. Veuillez vous reconnecter."
                )
            }

            val refreshRes = supabase.refreshAuthSession(latest.refreshToken)
            if (refreshRes.success) {
                val updated = supabase.parseAuthSession(
                    rawJson = refreshRes.body,
                    fallbackEmail = latest.email,
                    fallbackUserId = latest.userId,
                    fallbackRefreshToken = latest.refreshToken
                )
                if (updated != null) {
                    sessionStore.saveSession(updated)
                    realtimeClient.updateAccessToken(updated.userId, updated.accessToken)
                    return@withLock updated.accessToken to null
                }
                return@withLock null to SupabaseRestClient.HttpResult(
                    false,
                    502,
                    refreshRes.body,
                    "Réponse de session invalide"
                )
            }

            if (supabase.isDefinitiveRefreshFailure(refreshRes)) {
                realtimeClient.disconnect()
                sessionStore.saveSession(null)
                return@withLock null to SupabaseRestClient.HttpResult(
                    false,
                    401,
                    refreshRes.body,
                    refreshRes.errorMessage ?: "Session expirée. Veuillez vous reconnecter."
                )
            }

            // Network error, timeout, or transient 5xx/429: preserve local session
            null to refreshRes
        }
    }

    // =========================================================================
    // Authentication
    // =========================================================================

    suspend fun signIn(email: String, password: String): Result<UserSession> {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || password.length < 6) {
            return Result.failure(IllegalArgumentException("E-mail ou mot de passe invalide"))
        }

        val previousUserId = sessionStore.getSession()?.userId
        if (supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion réseau requise pour vous connecter à votre compte."))
            }
            val payload = buildJsonObject {
                put("email", cleanEmail)
                put("password", password)
            }
            val res = supabase.authRequest("/token?grant_type=password", "POST", payload)
            return if (res.success) {
                val parsed = supabase.parseAuthSession(res.body, fallbackEmail = cleanEmail)
                    ?: return Result.failure(IllegalStateException("Réponse d'authentification invalide"))
                handleSessionTransition(previousUserId, parsed.userId)
                sessionStore.saveSession(parsed)
                val assurance = evaluateAssuranceState()
                if (assurance.status == AssuranceStatus.NO_MFA_ENROLLED ||
                    assurance.status == AssuranceStatus.AAL2_VERIFIED
                ) {
                    val activeSession = sessionStore.getSession() ?: parsed
                    syncFromRemote(activeSession)
                }
                Result.success(sessionStore.getSession() ?: parsed)
            } else {
                Result.failure(IllegalStateException(res.errorMessage ?: "Identifiants incorrects"))
            }
        }

        if (!demoModeAllowed) {
            return Result.failure(IllegalStateException("Configuration Supabase manquante en mode production."))
        }

        val existing = dao.getCredentialByEmail(cleanEmail)
        if (existing != null) {
            if (existing.passwordHash != sha256(password)) {
                return Result.failure(IllegalStateException("Mot de passe incorrect"))
            }
            handleSessionTransition(previousUserId, existing.userId)
            val session = UserSession(existing.userId, cleanEmail, isRemote = false, mfaGatePassed = true)
            sessionStore.saveSession(session)
            seedContactsAndSampleConversations(existing.userId)
            return Result.success(session)
        }

        return Result.failure(IllegalStateException("Aucun compte trouvé pour cet e-mail. Créez votre compte dans l'onglet Inscription."))
    }

    suspend fun signUp(email: String, password: String, username: String): Result<String> {
        val cleanEmail = email.trim().lowercase()
        val cleanUser = username.trim()
        if (!Regex("^[a-zA-Z0-9_]{3,20}$").matches(cleanUser)) {
            return Result.failure(IllegalArgumentException("Identifiant : 3 à 20 lettres, chiffres ou _"))
        }
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Adresse e-mail invalide"))
        }
        if (password.length < 8) {
            return Result.failure(IllegalArgumentException("Mot de passe : 8 caractères minimum"))
        }

        if (supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion réseau requise pour créer un compte."))
            }
            val payload = buildJsonObject {
                put("email", cleanEmail)
                put("password", password)
                putJsonObject("data") {
                    put("username", cleanUser.lowercase())
                    put("display_name", cleanUser)
                }
            }
            val res = supabase.authRequest("/signup", "POST", payload)
            return if (res.success) {
                val parsed = supabase.parseAuthSession(res.body, fallbackEmail = cleanEmail)
                if (parsed != null) {
                    val prevUserId = sessionStore.getSession()?.userId
                    handleSessionTransition(prevUserId, parsed.userId)
                    sessionStore.saveSession(parsed)
                    val assurance = evaluateAssuranceState()
                    if (assurance.status == AssuranceStatus.NO_MFA_ENROLLED ||
                        assurance.status == AssuranceStatus.AAL2_VERIFIED
                    ) {
                        syncFromRemote(sessionStore.getSession() ?: parsed)
                    }
                }
                Result.success("Vérifiez votre boîte mail pour confirmer votre compte.")
            } else {
                Result.failure(IllegalStateException(res.errorMessage ?: "Inscription impossible"))
            }
        }

        if (!demoModeAllowed) {
            return Result.failure(IllegalStateException("Configuration Supabase manquante en mode production."))
        }

        if (dao.getCredentialByEmail(cleanEmail) != null) {
            return Result.failure(IllegalStateException("Un compte existe déjà avec cet e-mail"))
        }
        if (dao.getOwnProfileByUsername(cleanUser.lowercase()) != null) {
            return Result.failure(IllegalStateException("Cet identifiant est déjà utilisé"))
        }

        val uid = UUID.randomUUID().toString()
        val now = Instant.now().toString()
        dao.upsertCredential(LocalCredentialEntity(cleanEmail, uid, sha256(password)))
        dao.upsertProfile(
            ProfileEntity(
                ownerUserId = uid,
                id = uid,
                username = cleanUser.lowercase(),
                displayName = cleanUser,
                avatarUrl = null,
                createdAt = now
            )
        )
        dao.upsertAccountDetails(AccountDetailsEntity(userId = uid))
        dao.upsertUserPreferences(
            UserPreferencesEntity(
                userId = uid,
                preferencesJson = json.encodeToString(UserPreferences()),
                updatedAt = now
            )
        )
        seedContactsAndSampleConversations(uid)
        val prevUserId = sessionStore.getSession()?.userId
        handleSessionTransition(prevUserId, uid)
        val session = UserSession(uid, cleanEmail, isRemote = false, mfaGatePassed = true)
        sessionStore.saveSession(session)
        return Result.success("Compte créé et connecté !")
    }

    suspend fun resetPassword(email: String): Result<String> {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Adresse e-mail invalide"))
        }
        if (supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion réseau requise pour réinitialiser le mot de passe."))
            }
            val payload = buildJsonObject { put("email", cleanEmail) }
            val res = supabase.authRequest("/recover", "POST", payload)
            return if (res.success) {
                Result.success("Lien de réinitialisation envoyé par e-mail.")
            } else {
                Result.failure(IllegalStateException(res.errorMessage ?: "Envoi impossible"))
            }
        }
        if (!demoModeAllowed) {
            return Result.failure(IllegalStateException("Configuration Supabase manquante en mode production."))
        }
        return Result.success("Lien de réinitialisation préparé pour $cleanEmail.")
    }

    suspend fun updateAccountCredentials(newEmail: String, newPassword: String?): Result<String> {
        val session = sessionStore.getSession() ?: return Result.failure(IllegalStateException("Non connecté"))
        val cleanEmail = newEmail.trim().lowercase()
        if (!cleanEmail.contains("@")) return Result.failure(IllegalArgumentException("E-mail invalide"))
        if (!newPassword.isNullOrBlank() && newPassword.length < 8) {
            return Result.failure(IllegalArgumentException("Mot de passe : 8 caractères minimum"))
        }

        if (session.isRemote && supabase.isConfigured) {
            val payload = buildJsonObject {
                put("email", cleanEmail)
                if (!newPassword.isNullOrBlank()) put("password", newPassword)
            }
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion réseau requise pour modifier vos identifiants.",
                defaultErrorMessage = "Modification impossible"
            ) { token ->
                supabase.authRequest("/user", "PUT", payload, token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }

        dao.updateCredentialEmail(session.userId, cleanEmail)
        if (!newPassword.isNullOrBlank()) {
            dao.updateCredentialPassword(session.userId, sha256(newPassword))
        }
        sessionStore.updateSession { current -> current?.copy(email = cleanEmail) }
        return Result.success("Informations de connexion enregistrées.")
    }

    suspend fun signOut(global: Boolean = false) {
        realtimeClient.disconnect()
        val session = sessionStore.getSession()
        if (session != null && session.isRemote && supabase.isConfigured && isOnlineNow()) {
            val scope = if (global) "global" else "local"
            executeAuthenticated { token ->
                supabase.authRequest("/logout?scope=$scope", "POST", null, token)
            }
        }
        // Only clear active session credentials; keep Room isolated data & PENDING offline messages intact for the owner.
        sessionStore.saveSession(null)
        invalidateTransientMediaCaches(session?.userId)
    }

    suspend fun deleteMyAccount(): Result<Unit> {
        val session = sessionStore.getSession() ?: return Result.failure(AuthenticationException("Non connecté"))
        if (session.isRemote && supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion réseau requise pour vérifier votre session."))
            }
            val assured = requireSensitiveAssurance()
            if (assured.isFailure) return Result.failure(assured.exceptionOrNull()!!)

            // Never invoke a non-existent delete_my_account RPC or wipe local state pretending server deletion succeeded.
            return Result.failure(
                UnsupportedOperationException(
                    "La suppression définitive d'un compte distant nécessite une fonction serveur dédiée qui n'est pas disponible."
                )
            )
        }

        realtimeClient.disconnect()
        dao.deleteAccountScopedData(session.userId)
        deleteLocalMediaForUser(session.userId)
        invalidateTransientMediaCaches(session.userId)
        sessionStore.clearUserScopedPreferences(session.userId)
        sessionStore.saveSession(null)
        return Result.success(Unit)
    }

    data class TotpEnrollment(val factorId: String, val qrSvgOrUri: String, val secret: String)

    suspend fun fetchTotpFactors(): Result<List<MfaFactor>> {
        val session = sessionStore.getSession()
            ?: return Result.failure(IllegalStateException("Non connecté"))
        if (!session.isRemote || !supabase.isConfigured) return Result.success(emptyList())
        if (!isOnlineNow()) {
            return Result.failure(IllegalStateException("Connexion requise pour vérifier les facteurs MFA"))
        }
        val res = executeAuthenticated { token ->
            supabase.authRequest("/user", "GET", null, token)
        }
        if (!res.success) {
            return Result.failure(mapRemoteFailure(res, "Impossible de récupérer les facteurs MFA"))
        }
        val factors = supabase.parseMfaFactors(res.body)
            ?: return Result.failure(IllegalStateException("Réponse MFA invalide"))
        return Result.success(factors.filter { it.factorType == "totp" })
    }

    suspend fun listVerifiedTotpFactors(): List<String> {
        return fetchTotpFactors().getOrNull()
            ?.filter { it.isVerifiedTotp }
            ?.map { it.id }
            ?: emptyList()
    }

    suspend fun evaluateAssuranceState(): AssuranceEvaluation {
        val session = sessionStore.getSession()
            ?: return AssuranceEvaluation(AssuranceStatus.UNAVAILABLE, errorMessage = "Non connecté")
        if (!session.isRemote || !supabase.isConfigured) {
            return AssuranceEvaluation(AssuranceStatus.NO_MFA_ENROLLED, currentAal = "aal1")
        }
        val jwtAal = supabase.extractJwtClaims(session.accessToken).aal
        val effectiveAal = jwtAal.ifBlank { session.aal }

        if (!isOnlineNow()) {
            return if (effectiveAal == "aal2" && !supabase.isSessionExpiringSoon(session, 0L)) {
                if (!session.mfaGatePassed || session.aal != "aal2") {
                    sessionStore.updateSession { cur -> cur?.copy(aal = "aal2", mfaGatePassed = true) }
                }
                AssuranceEvaluation(AssuranceStatus.AAL2_VERIFIED, currentAal = "aal2")
            } else {
                AssuranceEvaluation(
                    status = AssuranceStatus.UNAVAILABLE,
                    currentAal = effectiveAal.ifBlank { "aal1" },
                    errorMessage = "Vérification MFA indisponible hors connexion"
                )
            }
        }

        if (effectiveAal == "aal2" && !supabase.isSessionExpiringSoon(session)) {
            if (!session.mfaGatePassed || session.aal != "aal2") {
                sessionStore.updateSession { cur -> cur?.copy(aal = "aal2", mfaGatePassed = true) }
            }
            return AssuranceEvaluation(AssuranceStatus.AAL2_VERIFIED, currentAal = "aal2")
        }

        val factorsRes = fetchTotpFactors()
        if (factorsRes.isFailure) {
            return AssuranceEvaluation(
                status = AssuranceStatus.UNAVAILABLE,
                currentAal = effectiveAal.ifBlank { "aal1" },
                errorMessage = factorsRes.exceptionOrNull()?.message ?: "Vérification MFA indisponible"
            )
        }

        val refreshedSession = sessionStore.getSession() ?: session
        val latestAal = supabase.extractJwtClaims(refreshedSession.accessToken).aal
            .ifBlank { refreshedSession.aal }
        val allTotp = factorsRes.getOrThrow()
        val verified = allTotp.filter { it.isVerifiedTotp }
        val unverified = allTotp.filter { !it.isVerifiedTotp }

        if (latestAal == "aal2") {
            if (!refreshedSession.mfaGatePassed || refreshedSession.aal != "aal2") {
                sessionStore.updateSession { cur -> cur?.copy(aal = "aal2", mfaGatePassed = true) }
            }
            return AssuranceEvaluation(
                status = AssuranceStatus.AAL2_VERIFIED,
                verifiedFactors = verified,
                unverifiedFactors = unverified,
                currentAal = "aal2"
            )
        }

        return if (verified.isNotEmpty()) {
            if (refreshedSession.mfaGatePassed || refreshedSession.aal != latestAal.ifBlank { "aal1" }) {
                sessionStore.updateSession { cur ->
                    cur?.copy(aal = latestAal.ifBlank { "aal1" }, mfaGatePassed = false)
                }
            }
            AssuranceEvaluation(
                status = AssuranceStatus.MFA_CHALLENGE_REQUIRED,
                verifiedFactors = verified,
                unverifiedFactors = unverified,
                currentAal = latestAal.ifBlank { "aal1" }
            )
        } else {
            if (!refreshedSession.mfaGatePassed || refreshedSession.aal != latestAal.ifBlank { "aal1" }) {
                sessionStore.updateSession { cur ->
                    cur?.copy(aal = latestAal.ifBlank { "aal1" }, mfaGatePassed = true)
                }
            }
            AssuranceEvaluation(
                status = AssuranceStatus.NO_MFA_ENROLLED,
                verifiedFactors = emptyList(),
                unverifiedFactors = unverified,
                currentAal = latestAal.ifBlank { "aal1" }
            )
        }
    }

    private suspend fun requireSensitiveAssurance(): Result<UserSession> {
        val session = sessionStore.getSession()
            ?: return Result.failure(AuthenticationException("Non connecté"))
        if (!session.isRemote || !supabase.isConfigured) {
            return Result.success(session)
        }
        val evaluation = evaluateAssuranceState()
        return when (evaluation.status) {
            AssuranceStatus.AAL2_VERIFIED,
            AssuranceStatus.NO_MFA_ENROLLED -> Result.success(sessionStore.getSession() ?: session)
            AssuranceStatus.MFA_CHALLENGE_REQUIRED -> Result.failure(MfaRequiredException())
            AssuranceStatus.UNAVAILABLE -> Result.failure(
                IllegalStateException(evaluation.errorMessage ?: "Vérification de sécurité indisponible")
            )
        }
    }

    private suspend fun mapRemoteFailure(res: SupabaseRestClient.HttpResult, defaultMsg: String): Throwable {
        if (res.statusCode == 401) {
            return AuthenticationException(res.errorMessage ?: "Session expirée ou non authentifiée.")
        }
        if (supabase.isInsufficientAalError(res)) {
            sessionStore.updateSession { cur ->
                cur?.copy(
                    aal = supabase.extractJwtClaims(cur.accessToken).aal.ifBlank { "aal1" },
                    mfaGatePassed = false
                )
            }
            return MfaRequiredException(res.errorMessage ?: "Vérification en deux étapes (AAL2) requise.")
        }
        if (supabase.isPostgreSqlRls42501(res) || res.statusCode == 403 || supabase.isRlsOrMfaDenied(res)) {
            return PermissionDeniedException(res.errorMessage ?: defaultMsg)
        }
        return IllegalStateException(res.errorMessage ?: defaultMsg)
    }

    suspend fun enrollTotpFactor(): Result<TotpEnrollment> {
        val session = sessionStore.getSession()
        if (session == null || !session.isRemote || !supabase.isConfigured || !isOnlineNow()) {
            return Result.failure(IllegalStateException("Connexion serveur requise pour la vérification en deux étapes"))
        }
        val payload = buildJsonObject {
            put("factor_type", "totp")
            put("friendly_name", "OGrin")
        }
        val res = executeAuthenticated { token ->
            supabase.authRequest("/factors", "POST", payload, token)
        }
        if (!res.success) {
            return Result.failure(mapRemoteFailure(res, "Configuration impossible"))
        }
        return runCatching {
            val obj = json.parseToJsonElement(res.body).jsonObject
            val id = obj["id"]?.jsonPrimitive?.content ?: error("Identifiant manquant")
            val totp = obj["totp"]?.jsonObject
            val uri = totp?.get("uri")?.jsonPrimitive?.contentOrNull
                ?: totp?.get("qr_code")?.jsonPrimitive?.contentOrNull
                ?: ""
            val secret = totp?.get("secret")?.jsonPrimitive?.contentOrNull ?: ""
            TotpEnrollment(id, uri, secret)
        }
    }

    suspend fun verifyTotpFactor(factorId: String, code: String): Result<UserSession> {
        val cleanCode = code.trim()
        if (!Regex("^\\d{6}$").matches(cleanCode)) {
            return Result.failure(IllegalArgumentException("Saisissez un code à 6 chiffres"))
        }
        val session = sessionStore.getSession()
        if (session == null || !session.isRemote || !supabase.isConfigured || !isOnlineNow()) {
            return Result.failure(IllegalStateException("Connexion serveur requise"))
        }
        val challengeRes = executeAuthenticated { token ->
            supabase.authRequest("/factors/$factorId/challenge", "POST", buildJsonObject {}, token)
        }
        if (!challengeRes.success) {
            return Result.failure(mapRemoteFailure(challengeRes, "Challenge impossible"))
        }
        val challengeId = runCatching {
            json.parseToJsonElement(challengeRes.body).jsonObject["id"]?.jsonPrimitive?.content
        }.getOrNull() ?: return Result.failure(IllegalStateException("Challenge invalide"))

        val verifyRes = executeAuthenticated { token ->
            supabase.authRequest(
                "/factors/$factorId/verify",
                "POST",
                buildJsonObject {
                    put("challenge_id", challengeId)
                    put("code", cleanCode)
                },
                token
            )
        }
        if (!verifyRes.success) {
            return Result.failure(mapRemoteFailure(verifyRes, "Code invalide ou expiré"))
        }
        val upgraded = supabase.parseAuthSession(
            rawJson = verifyRes.body,
            fallbackEmail = session.email,
            fallbackUserId = session.userId,
            fallbackRefreshToken = session.refreshToken
        )
        if (upgraded == null || upgraded.aal != "aal2") {
            return Result.failure(
                IllegalStateException("Vérification incomplète : la session Supabase n'a pas atteint AAL2.")
            )
        }
        val aal2Session = upgraded.copy(mfaGatePassed = true)
        sessionStore.saveSession(aal2Session)
        realtimeClient.updateAccessToken(aal2Session.userId, aal2Session.accessToken)
        syncFromRemote(aal2Session)
        return Result.success(aal2Session)
    }

    private fun parseJsonArraySafe(raw: String): JsonArray? =
        runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()

    private fun parseFirstJsonObject(raw: String): JsonObject? {
        val el = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        return when (el) {
            is JsonArray -> el.firstOrNull() as? JsonObject
            is JsonObject -> el
            else -> null
        }
    }

    private fun parseServerMessageObject(
        obj: JsonObject,
        ownerUserId: String,
        existingLocalAttachmentPath: String? = null
    ): MessageEntity? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val convId = obj["conversation_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val senderId = obj["sender_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val deletedAt = obj["deleted_at"]?.jsonPrimitive?.contentOrNull
        val remoteAttachmentPath = obj["attachment_path"]?.jsonPrimitive?.contentOrNull
        val preservedAttachment = if (deletedAt == null &&
            !existingLocalAttachmentPath.isNullOrBlank() &&
            isLocalPathReference(existingLocalAttachmentPath) &&
            LocalFileGuard.resolveCanonicalLocalFile(context, existingLocalAttachmentPath)?.exists() == true
        ) {
            existingLocalAttachmentPath
        } else {
            remoteAttachmentPath
        }
        return MessageEntity(
            ownerUserId = ownerUserId,
            id = id,
            clientId = obj["client_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: id,
            conversationId = convId,
            senderId = senderId,
            body = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            createdAt = obj["created_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString(),
            attachmentPath = preservedAttachment,
            attachmentKind = obj["attachment_kind"]?.jsonPrimitive?.contentOrNull,
            attachmentName = obj["attachment_name"]?.jsonPrimitive?.contentOrNull,
            attachmentSize = obj["attachment_size"]?.jsonPrimitive?.longOrNull,
            viewOnce = obj["view_once"]?.jsonPrimitive?.booleanOrNull ?: false,
            kind = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "user",
            deletedAt = deletedAt,
            expiresAt = obj["expires_at"]?.jsonPrimitive?.contentOrNull,
            sendStatus = MessageSendStatus.CONFIRMED.name
        )
    }

    suspend fun syncFromRemote(session: UserSession): Result<Unit> {
        if (!session.isRemote || !supabase.isConfigured) return Result.success(Unit)
        if (!isOnlineNow()) return Result.failure(IllegalStateException("Hors connexion"))
        val uid = session.userId
        val activeSession = sessionStore.getSession()
        if (activeSession == null || activeSession.userId != uid) {
            return Result.failure(AuthenticationException("Session inactive"))
        }

        val referencedProfileIds = linkedSetOf<String>()

        // 1. Own Profile
        val profRes = executeAuthenticated { token ->
            supabase.restGet("profiles?id=eq.$uid&select=*", token)
        }
        if (profRes.statusCode == 401) {
            return Result.failure(AuthenticationException(profRes.errorMessage ?: "Session expirée"))
        }
        val ownProfArray = if (profRes.success) parseJsonArraySafe(profRes.body) else null
        val hasAuthoritativeProfile = ownProfArray?.isNotEmpty() == true
        if (profRes.success) {
            ownProfArray?.firstOrNull()?.let { el ->
                val p = el as? JsonObject ?: return@let
                val remoteAvatar = p["avatar_url"]?.jsonPrimitive?.contentOrNull
                val existingLocal = dao.getProfile(uid, uid)?.avatarUrl
                val effectiveAvatar = if (remoteAvatar.isNullOrBlank() &&
                    !existingLocal.isNullOrBlank() &&
                    isLocalPathReference(existingLocal)
                ) existingLocal else remoteAvatar
                dao.upsertProfile(
                    ProfileEntity(
                        ownerUserId = uid,
                        id = p["id"]?.jsonPrimitive?.contentOrNull ?: uid,
                        username = p["username"]?.jsonPrimitive?.contentOrNull ?: "user",
                        displayName = p["display_name"]?.jsonPrimitive?.contentOrNull ?: "Moi",
                        avatarUrl = effectiveAvatar,
                        createdAt = p["created_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString()
                    )
                )
            }
        }

        // 2. Account Details
        val detailsRes = executeAuthenticated { token ->
            supabase.restGet("account_details?user_id=eq.$uid&select=*", token)
        }
        if (detailsRes.success) {
            parseJsonArraySafe(detailsRes.body)?.firstOrNull()?.let { el ->
                val d = el as? JsonObject ?: return@let
                dao.upsertAccountDetails(
                    AccountDetailsEntity(
                        userId = d["user_id"]?.jsonPrimitive?.contentOrNull ?: uid,
                        firstName = d["first_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        lastName = d["last_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        phone = d["phone"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        bio = d["bio"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    )
                )
            }
        }

        // 3. User Preferences
        val prefsRes = executeAuthenticated { token ->
            supabase.restGet("user_preferences?user_id=eq.$uid&select=*", token)
        }
        if (prefsRes.success) {
            parseJsonArraySafe(prefsRes.body)?.firstOrNull()?.let { el ->
                val obj = el as? JsonObject ?: return@let
                val prefsEl = obj["preferences"] ?: obj
                val decoded = runCatching { json.decodeFromJsonElement<UserPreferences>(prefsEl) }.getOrNull()
                if (decoded != null) {
                    dao.upsertUserPreferences(
                        UserPreferencesEntity(
                            userId = uid,
                            preferencesJson = json.encodeToString(decoded),
                            updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString()
                        )
                    )
                }
            }
        }

        // 4. Conversations
        val convRes = executeAuthenticated { token ->
            supabase.restGet("conversations?select=*&order=last_message_at.desc", token)
        }
        if (convRes.success) {
            val convs = parseJsonArraySafe(convRes.body)?.mapNotNull { el ->
                val c = el as? JsonObject ?: return@mapNotNull null
                val id = c["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                ConversationEntity(
                    ownerUserId = uid,
                    id = id,
                    createdAt = c["created_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString(),
                    lastMessageAt = c["last_message_at"]?.jsonPrimitive?.contentOrNull
                        ?: c["created_at"]?.jsonPrimitive?.contentOrNull
                        ?: Instant.now().toString(),
                    messagesLocked = c["messages_locked"]?.jsonPrimitive?.booleanOrNull ?: false,
                    disappearSeconds = c["disappear_seconds"]?.jsonPrimitive?.intOrNull ?: 0,
                    isGroup = c["is_group"]?.jsonPrimitive?.booleanOrNull ?: false
                )
            }
            if (!convs.isNullOrEmpty()) {
                dao.upsertConversations(convs)
            }
        }

        // 5. Conversation Members
        val membersRes = executeAuthenticated { token ->
            supabase.restGet("conversation_members?select=*", token)
        }
        if (membersRes.success) {
            val members = parseJsonArraySafe(membersRes.body)?.mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                val convId = m["conversation_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val memberUid = m["user_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (memberUid != uid) referencedProfileIds += memberUid
                ConversationMemberEntity(
                    ownerUserId = uid,
                    conversationId = convId,
                    userId = memberUid,
                    isAdmin = m["is_admin"]?.jsonPrimitive?.booleanOrNull ?: false,
                    lastReadAt = m["last_read_at"]?.jsonPrimitive?.contentOrNull ?: "1970-01-01T00:00:00Z"
                )
            }
            if (members != null && (members.isNotEmpty() || hasAuthoritativeProfile)) {
                dao.replaceConversationMembersForOwner(uid, members)
            }
        }

        // 6. Conversation Preferences
        val convPrefsRes = executeAuthenticated { token ->
            supabase.restGet("conversation_preferences?user_id=eq.$uid&select=*", token)
        }
        if (convPrefsRes.success) {
            val prefs = parseJsonArraySafe(convPrefsRes.body)?.mapNotNull { el ->
                val cp = el as? JsonObject ?: return@mapNotNull null
                val convId = cp["conversation_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                ConversationPreferenceEntity(
                    userId = uid,
                    conversationId = convId,
                    archived = cp["archived"]?.jsonPrimitive?.booleanOrNull ?: false,
                    pinned = cp["pinned"]?.jsonPrimitive?.booleanOrNull ?: false,
                    muted = cp["muted"]?.jsonPrimitive?.booleanOrNull ?: false
                )
            }
            if (!prefs.isNullOrEmpty()) {
                dao.upsertConversationPreferences(prefs)
            }
        }

        // 7. Messages (non-destructive merge preserving PENDING / FAILED offline queue)
        val msgRes = executeAuthenticated { token ->
            supabase.restGet("messages?select=*&order=created_at.desc&limit=500", token)
        }
        if (msgRes.success) {
            val pendingLocal = dao.getPendingMessages(uid)
            val pendingByClientId = pendingLocal.associateBy { it.clientId }
            val confirmedBatch = mutableListOf<MessageEntity>()

            parseJsonArraySafe(msgRes.body)?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val remoteId = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val remoteClientId = obj["client_id"]?.jsonPrimitive?.contentOrNull ?: remoteId
                val pendingMatch = pendingByClientId[remoteClientId]
                val existing = pendingMatch ?: dao.getMessageById(uid, remoteId)
                val parsed = parseServerMessageObject(
                    obj = obj,
                    ownerUserId = uid,
                    existingLocalAttachmentPath = existing?.attachmentPath
                ) ?: return@forEach

                if (pendingMatch != null) {
                    dao.confirmMessageWithServerRow(uid, pendingMatch.id, parsed)
                } else {
                    confirmedBatch += parsed
                }
            }
            if (confirmedBatch.isNotEmpty()) {
                dao.upsertMessages(confirmedBatch)
            }
        }

        // 8. Message Reactions
        val reactionsRes = executeAuthenticated { token ->
            supabase.restGet("message_reactions?select=*", token)
        }
        if (reactionsRes.success) {
            val reactions = parseJsonArraySafe(reactionsRes.body)?.mapNotNull { el ->
                val r = el as? JsonObject ?: return@mapNotNull null
                val msgId = r["message_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val rUser = r["user_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val emoji = r["emoji"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                MessageReactionEntity(
                    ownerUserId = uid,
                    messageId = msgId,
                    userId = rUser,
                    emoji = emoji,
                    createdAt = r["created_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString()
                )
            }
            if (!reactions.isNullOrEmpty()) {
                dao.upsertReactions(reactions)
            }
        }

        // 9. Message Views
        val msgViewsRes = executeAuthenticated { token ->
            supabase.restGet("message_views?select=*", token)
        }
        if (msgViewsRes.success) {
            val views = parseJsonArraySafe(msgViewsRes.body)?.mapNotNull { el ->
                val v = el as? JsonObject ?: return@mapNotNull null
                val msgId = v["message_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val viewer = v["user_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                MessageViewEntity(
                    ownerUserId = uid,
                    messageId = msgId,
                    userId = viewer,
                    viewedAt = v["viewed_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString()
                )
            }
            if (!views.isNullOrEmpty()) {
                dao.upsertMessageViews(views)
            }
        }

        // 10. Message Hidden (preserve pending local hides awaiting sync)
        val hiddenRes = executeAuthenticated { token ->
            supabase.restGet("message_hidden?user_id=eq.$uid&select=*", token)
        }
        if (hiddenRes.success) {
            val pendingHiddenIds = dao.getPendingHiddenMessages(uid).map { it.messageId }.toSet()
            val hiddenList = parseJsonArraySafe(hiddenRes.body)?.mapNotNull { el ->
                val h = el as? JsonObject ?: return@mapNotNull null
                val msgId = h["message_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (msgId in pendingHiddenIds) return@mapNotNull null
                MessageHiddenEntity(
                    messageId = msgId,
                    userId = uid,
                    hiddenAt = h["hidden_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString(),
                    pendingSync = false
                )
            }
            if (!hiddenList.isNullOrEmpty()) {
                dao.insertHiddenMessages(hiddenList)
            }
        }

        // 11. Notification Reads
        val notifReadsRes = executeAuthenticated { token ->
            supabase.restGet("notification_reads?user_id=eq.$uid&select=*", token)
        }
        if (notifReadsRes.success) {
            val reads = parseJsonArraySafe(notifReadsRes.body)?.mapNotNull { el ->
                val nr = el as? JsonObject ?: return@mapNotNull null
                val convId = nr["conversation_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                NotificationReadEntity(
                    userId = uid,
                    conversationId = convId,
                    readAt = nr["read_at"]?.jsonPrimitive?.contentOrNull ?: "1970-01-01T00:00:00Z",
                    markedUnread = nr["marked_unread"]?.jsonPrimitive?.booleanOrNull ?: false
                )
            }
            if (!reads.isNullOrEmpty()) {
                dao.upsertNotificationReads(reads)
            }
        }

        // 12. Daily Grins (active)
        val nowIso = Instant.now().toString()
        val grinsRes = executeAuthenticated { token ->
            supabase.restGet("daily_grins?expires_at=gt.$nowIso&select=*&order=created_at.asc", token)
        }
        if (grinsRes.success) {
            val existingGrins = dao.getAllGrins(uid).associateBy { it.id }
            val grins = parseJsonArraySafe(grinsRes.body)?.mapNotNull { el ->
                val g = el as? JsonObject ?: return@mapNotNull null
                val id = g["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val authorId = g["author_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (authorId != uid) referencedProfileIds += authorId
                val existingMedia = existingGrins[id]?.mediaPath
                val remoteMedia = g["media_path"]?.jsonPrimitive?.contentOrNull
                val preservedMedia = if (!existingMedia.isNullOrBlank() &&
                    isLocalPathReference(existingMedia) &&
                    LocalFileGuard.resolveCanonicalLocalFile(context, existingMedia)?.exists() == true
                ) existingMedia else remoteMedia
                DailyGrinEntity(
                    ownerUserId = uid,
                    id = id,
                    authorId = authorId,
                    kind = g["kind"]?.jsonPrimitive?.contentOrNull ?: "text",
                    mediaPath = preservedMedia,
                    body = g["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    bg = g["bg"]?.jsonPrimitive?.contentOrNull ?: "#FF5A1F",
                    textColor = g["text_color"]?.jsonPrimitive?.contentOrNull ?: "#FFFFFF",
                    createdAt = g["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso,
                    expiresAt = g["expires_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().plus(24, ChronoUnit.HOURS).toString()
                )
            }
            if (grins != null && (grins.isNotEmpty() || hasAuthoritativeProfile)) {
                dao.replaceGrinsForOwner(uid, grins)
            }
        }

        // 13. Grin Views
        val grinViewsRes = executeAuthenticated { token ->
            supabase.restGet("grin_views?select=*", token)
        }
        if (grinViewsRes.success) {
            val gvList = parseJsonArraySafe(grinViewsRes.body)?.mapNotNull { el ->
                val gv = el as? JsonObject ?: return@mapNotNull null
                val grinId = gv["grin_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val viewerId = gv["viewer_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (viewerId != uid) referencedProfileIds += viewerId
                GrinViewEntity(
                    ownerUserId = uid,
                    grinId = grinId,
                    viewerId = viewerId,
                    viewedAt = gv["viewed_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                )
            }
            if (!gvList.isNullOrEmpty()) {
                dao.insertGrinViews(gvList)
            }
        }

        // 14. Grin Reactions
        val grinReactsRes = executeAuthenticated { token ->
            supabase.restGet("grin_reactions?select=*", token)
        }
        if (grinReactsRes.success) {
            val grList = parseJsonArraySafe(grinReactsRes.body)?.mapNotNull { el ->
                val gr = el as? JsonObject ?: return@mapNotNull null
                val id = gr["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val grinId = gr["grin_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val rUid = gr["user_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val emoji = gr["emoji"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                GrinReactionEntity(
                    ownerUserId = uid,
                    id = id,
                    grinId = grinId,
                    userId = rUid,
                    emoji = emoji,
                    createdAt = gr["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                )
            }
            if (!grList.isNullOrEmpty()) {
                dao.insertGrinReactions(grList)
            }
        }

        // 15. Grin Privacy
        val grinPrivacyRes = executeAuthenticated { token ->
            supabase.restGet("grin_privacy?user_id=eq.$uid&select=*", token)
        }
        if (grinPrivacyRes.success) {
            parseJsonArraySafe(grinPrivacyRes.body)?.firstOrNull()?.let { el ->
                val gp = el as? JsonObject ?: return@let
                val ids = (gp["user_ids"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
                dao.upsertGrinPrivacy(
                    GrinPrivacyEntity(
                        userId = uid,
                        mode = gp["mode"]?.jsonPrimitive?.contentOrNull ?: "contacts",
                        userIdsJson = json.encodeToString(ids),
                        updatedAt = gp["updated_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                    )
                )
            }
        }

        // 16. User Blocks
        val blocksRes = executeAuthenticated { token ->
            supabase.restGet("user_blocks?or=(blocker_id.eq.$uid,blocked_id.eq.$uid)&select=*", token)
        }
        if (blocksRes.success) {
            val blocks = parseJsonArraySafe(blocksRes.body)?.mapNotNull { el ->
                val b = el as? JsonObject ?: return@mapNotNull null
                val blockerId = b["blocker_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val blockedId = b["blocked_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (blockerId != uid) referencedProfileIds += blockerId
                if (blockedId != uid) referencedProfileIds += blockedId
                UserBlockEntity(
                    ownerUserId = uid,
                    blockerId = blockerId,
                    blockedId = blockedId,
                    createdAt = b["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                )
            }
            if (blocks != null && (blocks.isNotEmpty() || hasAuthoritativeProfile)) {
                dao.replaceUserBlocksForOwner(uid, blocks)
            }
        }

        // 17. Contact & Author Profiles (scoped strictly to referenced contacts/partners/blocked users)
        if (referencedProfileIds.isNotEmpty()) {
            referencedProfileIds.chunked(50).forEach { chunk ->
                val inExpr = chunk.joinToString(",")
                val cProfRes = executeAuthenticated { token ->
                    supabase.restGet("profiles?id=in.($inExpr)&select=*", token)
                }
                if (cProfRes.success) {
                    val profiles = parseJsonArraySafe(cProfRes.body)?.mapNotNull { el ->
                        val p = el as? JsonObject ?: return@mapNotNull null
                        val pId = p["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                        ProfileEntity(
                            ownerUserId = uid,
                            id = pId,
                            username = p["username"]?.jsonPrimitive?.contentOrNull ?: "",
                            displayName = p["display_name"]?.jsonPrimitive?.contentOrNull ?: "",
                            avatarUrl = p["avatar_url"]?.jsonPrimitive?.contentOrNull,
                            createdAt = p["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    }
                    if (!profiles.isNullOrEmpty()) {
                        dao.upsertProfiles(profiles)
                    }
                }
            }
        }

        flushPendingHiddenMessages(uid)
        return Result.success(Unit)
    }

    suspend fun applyRealtimePostgresChange(
        ownerUserId: String,
        table: String,
        eventType: String,
        record: JsonObject?,
        oldRecord: JsonObject?
    ) {
        val currentSession = sessionStore.getSession()
        if (currentSession == null || currentSession.userId != ownerUserId || !currentSession.isRemote) return
        val op = eventType.uppercase()
        val nowIso = Instant.now().toString()

        when (table) {
            "messages" -> {
                if (op == "DELETE") {
                    val delId = oldRecord?.get("id")?.jsonPrimitive?.contentOrNull ?: return
                    dao.deleteMessageById(ownerUserId, delId)
                } else if (record != null) {
                    val remoteId = record["id"]?.jsonPrimitive?.contentOrNull ?: return
                    val remoteClientId = record["client_id"]?.jsonPrimitive?.contentOrNull ?: remoteId
                    val pendingMatch = dao.getMessageByClientId(ownerUserId, remoteClientId)
                        ?.takeIf { it.sendStatus != MessageSendStatus.CONFIRMED.name }
                    val existing = pendingMatch ?: dao.getMessageById(ownerUserId, remoteId)
                    val parsed = parseServerMessageObject(
                        obj = record,
                        ownerUserId = ownerUserId,
                        existingLocalAttachmentPath = existing?.attachmentPath
                    ) ?: return

                    if (pendingMatch != null) {
                        dao.confirmMessageWithServerRow(ownerUserId, pendingMatch.id, parsed)
                    } else {
                        dao.upsertMessage(parsed)
                    }

                    val existingConv = dao.getConversation(ownerUserId, parsed.conversationId)
                    if (existingConv == null) {
                        syncConversationMetadataIfMissing(ownerUserId, parsed.conversationId)
                    } else if (parsed.createdAt > existingConv.lastMessageAt) {
                        dao.updateConversationLastMessageAt(ownerUserId, parsed.conversationId, parsed.createdAt)
                    }
                    if (parsed.senderId != ownerUserId && dao.getProfile(ownerUserId, parsed.senderId) == null) {
                        fetchProfileIfMissing(ownerUserId, parsed.senderId)
                    }
                    if (op == "INSERT" &&
                        existing == null &&
                        parsed.senderId != ownerUserId &&
                        parsed.kind != "system" &&
                        parsed.deletedAt == null
                    ) {
                        incomingMessageEvents.tryEmit(parsed)
                    }
                }
            }

            "conversations" -> {
                if (op == "DELETE") {
                    val convId = oldRecord?.get("id")?.jsonPrimitive?.contentOrNull ?: return
                    dao.deleteConversationById(ownerUserId, convId)
                } else if (record != null) {
                    val convId = record["id"]?.jsonPrimitive?.contentOrNull ?: return
                    val existing = dao.getConversation(ownerUserId, convId)
                    dao.upsertConversation(
                        ConversationEntity(
                            ownerUserId = ownerUserId,
                            id = convId,
                            createdAt = record["created_at"]?.jsonPrimitive?.contentOrNull ?: existing?.createdAt ?: nowIso,
                            lastMessageAt = record["last_message_at"]?.jsonPrimitive?.contentOrNull
                                ?: existing?.lastMessageAt ?: nowIso,
                            messagesLocked = record["messages_locked"]?.jsonPrimitive?.booleanOrNull
                                ?: existing?.messagesLocked ?: false,
                            disappearSeconds = record["disappear_seconds"]?.jsonPrimitive?.intOrNull
                                ?: existing?.disappearSeconds ?: 0,
                            isGroup = record["is_group"]?.jsonPrimitive?.booleanOrNull
                                ?: existing?.isGroup ?: false
                        )
                    )
                }
            }

            "conversation_members" -> {
                val src = if (op == "DELETE") oldRecord else record ?: return
                val convId = src?.get("conversation_id")?.jsonPrimitive?.contentOrNull ?: return
                val memberUid = src["user_id"]?.jsonPrimitive?.contentOrNull ?: return
                if (op == "DELETE") {
                    dao.deleteConversationMember(ownerUserId, convId, memberUid)
                } else if (record != null) {
                    dao.upsertMember(
                        ConversationMemberEntity(
                            ownerUserId = ownerUserId,
                            conversationId = convId,
                            userId = memberUid,
                            isAdmin = record["is_admin"]?.jsonPrimitive?.booleanOrNull ?: false,
                            lastReadAt = record["last_read_at"]?.jsonPrimitive?.contentOrNull ?: "1970-01-01T00:00:00Z"
                        )
                    )
                    if (dao.getConversation(ownerUserId, convId) == null) {
                        syncConversationMetadataIfMissing(ownerUserId, convId)
                    }
                    if (memberUid != ownerUserId && dao.getProfile(ownerUserId, memberUid) == null) {
                        fetchProfileIfMissing(ownerUserId, memberUid)
                    }
                }
            }

            "message_reactions" -> {
                val src = if (op == "DELETE") oldRecord else record ?: return
                val msgId = src?.get("message_id")?.jsonPrimitive?.contentOrNull ?: return
                val rUid = src["user_id"]?.jsonPrimitive?.contentOrNull ?: return
                if (op == "DELETE") {
                    dao.deleteReaction(ownerUserId, msgId, rUid)
                } else if (record != null) {
                    val emoji = record["emoji"]?.jsonPrimitive?.contentOrNull ?: return
                    dao.upsertReaction(
                        MessageReactionEntity(
                            ownerUserId = ownerUserId,
                            messageId = msgId,
                            userId = rUid,
                            emoji = emoji,
                            createdAt = record["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    )
                }
            }

            "message_views" -> {
                if (op != "DELETE" && record != null) {
                    val msgId = record["message_id"]?.jsonPrimitive?.contentOrNull ?: return
                    val vUid = record["user_id"]?.jsonPrimitive?.contentOrNull ?: return
                    dao.upsertMessageView(
                        MessageViewEntity(
                            ownerUserId = ownerUserId,
                            messageId = msgId,
                            userId = vUid,
                            viewedAt = record["viewed_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    )
                }
            }

            "notification_reads" -> {
                if (op != "DELETE" && record != null) {
                    val nUid = record["user_id"]?.jsonPrimitive?.contentOrNull ?: return
                    if (nUid != ownerUserId) return
                    val convId = record["conversation_id"]?.jsonPrimitive?.contentOrNull ?: return
                    dao.upsertNotificationRead(
                        NotificationReadEntity(
                            userId = ownerUserId,
                            conversationId = convId,
                            readAt = record["read_at"]?.jsonPrimitive?.contentOrNull ?: "1970-01-01T00:00:00Z",
                            markedUnread = record["marked_unread"]?.jsonPrimitive?.booleanOrNull ?: false
                        )
                    )
                }
            }

            "daily_grins" -> {
                if (op == "DELETE") {
                    val grinId = oldRecord?.get("id")?.jsonPrimitive?.contentOrNull ?: return
                    dao.deleteGrin(ownerUserId, grinId)
                } else if (record != null) {
                    val grinId = record["id"]?.jsonPrimitive?.contentOrNull ?: return
                    val authorId = record["author_id"]?.jsonPrimitive?.contentOrNull ?: return
                    val existingMedia = dao.getAllGrins(ownerUserId).firstOrNull { it.id == grinId }?.mediaPath
                    val remoteMedia = record["media_path"]?.jsonPrimitive?.contentOrNull
                    val preservedMedia = if (!existingMedia.isNullOrBlank() &&
                        isLocalPathReference(existingMedia) &&
                        LocalFileGuard.resolveCanonicalLocalFile(context, existingMedia)?.exists() == true
                    ) existingMedia else remoteMedia
                    dao.upsertGrin(
                        DailyGrinEntity(
                            ownerUserId = ownerUserId,
                            id = grinId,
                            authorId = authorId,
                            kind = record["kind"]?.jsonPrimitive?.contentOrNull ?: "text",
                            mediaPath = preservedMedia,
                            body = record["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            bg = record["bg"]?.jsonPrimitive?.contentOrNull ?: "#FF5A1F",
                            textColor = record["text_color"]?.jsonPrimitive?.contentOrNull ?: "#FFFFFF",
                            createdAt = record["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso,
                            expiresAt = record["expires_at"]?.jsonPrimitive?.contentOrNull
                                ?: Instant.now().plus(24, ChronoUnit.HOURS).toString()
                        )
                    )
                    if (authorId != ownerUserId && dao.getProfile(ownerUserId, authorId) == null) {
                        fetchProfileIfMissing(ownerUserId, authorId)
                    }
                }
            }

            "grin_views" -> {
                if (op != "DELETE" && record != null) {
                    val grinId = record["grin_id"]?.jsonPrimitive?.contentOrNull ?: return
                    val viewerId = record["viewer_id"]?.jsonPrimitive?.contentOrNull ?: return
                    dao.insertGrinView(
                        GrinViewEntity(
                            ownerUserId = ownerUserId,
                            grinId = grinId,
                            viewerId = viewerId,
                            viewedAt = record["viewed_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    )
                    if (viewerId != ownerUserId && dao.getProfile(ownerUserId, viewerId) == null) {
                        fetchProfileIfMissing(ownerUserId, viewerId)
                    }
                }
            }

            "grin_reactions" -> {
                if (op == "DELETE") {
                    val delId = oldRecord?.get("id")?.jsonPrimitive?.contentOrNull ?: return
                    dao.deleteGrinReactionById(ownerUserId, delId)
                } else if (record != null) {
                    val rId = record["id"]?.jsonPrimitive?.contentOrNull ?: return
                    val grinId = record["grin_id"]?.jsonPrimitive?.contentOrNull ?: return
                    val rUid = record["user_id"]?.jsonPrimitive?.contentOrNull ?: return
                    val emoji = record["emoji"]?.jsonPrimitive?.contentOrNull ?: return
                    dao.insertGrinReaction(
                        GrinReactionEntity(
                            ownerUserId = ownerUserId,
                            id = rId,
                            grinId = grinId,
                            userId = rUid,
                            emoji = emoji,
                            createdAt = record["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    )
                }
            }

            "user_blocks" -> {
                val src = if (op == "DELETE") oldRecord else record ?: return
                val blockerId = src?.get("blocker_id")?.jsonPrimitive?.contentOrNull ?: return
                val blockedId = src["blocked_id"]?.jsonPrimitive?.contentOrNull ?: return
                if (op == "DELETE") {
                    dao.deleteBlock(ownerUserId, blockerId, blockedId)
                } else if (record != null) {
                    dao.insertBlock(
                        UserBlockEntity(
                            ownerUserId = ownerUserId,
                            blockerId = blockerId,
                            blockedId = blockedId,
                            createdAt = record["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    )
                }
            }

            "user_preferences" -> {
                if (op != "DELETE" && record != null) {
                    val pUid = record["user_id"]?.jsonPrimitive?.contentOrNull ?: return
                    if (pUid != ownerUserId) return
                    val prefsEl = record["preferences"] ?: record
                    val decoded = runCatching { json.decodeFromJsonElement<UserPreferences>(prefsEl) }.getOrNull() ?: return
                    dao.upsertUserPreferences(
                        UserPreferencesEntity(
                            userId = ownerUserId,
                            preferencesJson = json.encodeToString(decoded),
                            updatedAt = record["updated_at"]?.jsonPrimitive?.contentOrNull ?: nowIso
                        )
                    )
                }
            }
        }
    }

    private suspend fun fetchProfileIfMissing(ownerUserId: String, targetUserId: String) {
        if (!isOnlineNow() || !supabase.isConfigured) return
        val res = executeAuthenticated { token ->
            supabase.restGet("profiles?id=eq.$targetUserId&select=*", token)
        }
        if (res.success) {
            parseFirstJsonObject(res.body)?.let { p ->
                val pId = p["id"]?.jsonPrimitive?.contentOrNull ?: return
                dao.upsertProfile(
                    ProfileEntity(
                        ownerUserId = ownerUserId,
                        id = pId,
                        username = p["username"]?.jsonPrimitive?.contentOrNull ?: "",
                        displayName = p["display_name"]?.jsonPrimitive?.contentOrNull ?: "",
                        avatarUrl = p["avatar_url"]?.jsonPrimitive?.contentOrNull,
                        createdAt = p["created_at"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString()
                    )
                )
            }
        }
    }

    private suspend fun syncConversationMetadataIfMissing(ownerUserId: String, convId: String) {
        if (!isOnlineNow() || !supabase.isConfigured) return
        val convRes = executeAuthenticated { token ->
            supabase.restGet("conversations?id=eq.$convId&select=*", token)
        }
        if (convRes.success) {
            parseFirstJsonObject(convRes.body)?.let { c ->
                val nowIso = Instant.now().toString()
                dao.upsertConversation(
                    ConversationEntity(
                        ownerUserId = ownerUserId,
                        id = c["id"]?.jsonPrimitive?.contentOrNull ?: convId,
                        createdAt = c["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso,
                        lastMessageAt = c["last_message_at"]?.jsonPrimitive?.contentOrNull
                            ?: c["created_at"]?.jsonPrimitive?.contentOrNull ?: nowIso,
                        messagesLocked = c["messages_locked"]?.jsonPrimitive?.booleanOrNull ?: false,
                        disappearSeconds = c["disappear_seconds"]?.jsonPrimitive?.intOrNull ?: 0,
                        isGroup = c["is_group"]?.jsonPrimitive?.booleanOrNull ?: false
                    )
                )
            }
        }
        val membersRes = executeAuthenticated { token ->
            supabase.restGet("conversation_members?conversation_id=eq.$convId&select=*", token)
        }
        if (membersRes.success) {
            val members = parseJsonArraySafe(membersRes.body)?.mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                val mUid = m["user_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (mUid != ownerUserId && dao.getProfile(ownerUserId, mUid) == null) {
                    fetchProfileIfMissing(ownerUserId, mUid)
                }
                ConversationMemberEntity(
                    ownerUserId = ownerUserId,
                    conversationId = convId,
                    userId = mUid,
                    isAdmin = m["is_admin"]?.jsonPrimitive?.booleanOrNull ?: false,
                    lastReadAt = m["last_read_at"]?.jsonPrimitive?.contentOrNull ?: "1970-01-01T00:00:00Z"
                )
            }
            if (!members.isNullOrEmpty()) {
                dao.upsertMembers(members)
            }
        }
    }

    // =========================================================================
    // Profiles & Account Details
    // =========================================================================

    fun observeProfile(userId: String): Flow<Profile?> =
        dao.observeProfile(userId, userId).map { it?.toModel() }

    suspend fun getProfile(userId: String): Profile? = dao.getProfile(userId, userId)?.toModel()

    suspend fun getAccountDetails(userId: String): AccountDetails =
        dao.getAccountDetails(userId)?.let {
            AccountDetails(it.userId, it.firstName, it.lastName, it.phone, it.bio)
        } ?: AccountDetails(userId)

    suspend fun saveProfileAndDetails(
        userId: String,
        displayName: String,
        username: String,
        details: AccountDetails
    ): Result<Unit> {
        val cleanName = displayName.trim().take(50)
        val cleanUser = username.trim().lowercase()
        if (cleanName.isEmpty()) return Result.failure(IllegalArgumentException("Nom requis"))
        if (!Regex("^[a-z0-9_]{3,20}$").matches(cleanUser)) {
            return Result.failure(IllegalArgumentException("Identifiant : 3 à 20 lettres, chiffres ou _"))
        }
        val conflict = dao.getProfileByUsername(userId, cleanUser)
        if (conflict != null && conflict.id != userId) {
            return Result.failure(IllegalStateException("Identifiant déjà pris"))
        }
        if (details.phone.isNotBlank() && !Regex("^\\+?[0-9 ()-]{6,25}$").matches(details.phone.trim())) {
            return Result.failure(IllegalArgumentException("Numéro de téléphone invalide"))
        }

        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val profileRes = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour enregistrer votre profil.",
                defaultErrorMessage = "Enregistrement du profil refusé"
            ) { token ->
                supabase.restPatch(
                    "profiles?id=eq.$userId",
                    buildJsonObject {
                        put("display_name", cleanName)
                        put("username", cleanUser)
                    },
                    token
                )
            }
            if (profileRes.isFailure) {
                return Result.failure(profileRes.exceptionOrNull()!!)
            }
            val detailsRes = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour enregistrer votre profil.",
                defaultErrorMessage = "Enregistrement des informations refusé"
            ) { token ->
                supabase.restPost(
                    "account_details",
                    buildJsonObject {
                        put("user_id", userId)
                        put("first_name", details.firstName.trim().take(50))
                        put("last_name", details.lastName.trim().take(50))
                        put("phone", details.phone.trim().take(25))
                        put("bio", details.bio.trim().take(200))
                    },
                    token,
                    prefer = "resolution=merge-duplicates"
                )
            }
            if (detailsRes.isFailure) {
                return Result.failure(detailsRes.exceptionOrNull()!!)
            }
        }

        val current = dao.getProfile(userId, userId)
        val updated = ProfileEntity(
            ownerUserId = userId,
            id = userId,
            username = cleanUser,
            displayName = cleanName,
            avatarUrl = current?.avatarUrl,
            createdAt = current?.createdAt ?: Instant.now().toString()
        )
        dao.upsertProfile(updated)
        dao.upsertAccountDetails(
            AccountDetailsEntity(
                userId = userId,
                firstName = details.firstName.trim().take(50),
                lastName = details.lastName.trim().take(50),
                phone = details.phone.trim().take(25),
                bio = details.bio.trim().take(200)
            )
        )
        return Result.success(Unit)
    }

    suspend fun updateAvatar(userId: String, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val uriCheck = validateExternalInputUri(userId, uri)
        if (uriCheck.isFailure) return@withContext Result.failure(uriCheck.exceptionOrNull()!!)

        val mime = context.contentResolver.getType(uri)
        if (!mime.isNullOrBlank() && !mime.startsWith("image/")) {
            return@withContext Result.failure(IllegalArgumentException("Sélectionnez une image valide"))
        }

        val bytes = readUriBytesWithLimit(uri, 5L * 1024L * 1024L).getOrElse { err ->
            val msg = if (err is IllegalArgumentException) "Choisissez une image de moins de 5 Mo" else "Image illisible"
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        if (bytes.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Image illisible"))
        }

        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val remotePath = "$userId/${UUID.randomUUID()}.jpg"
            val up = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour modifier votre photo.",
                defaultErrorMessage = "Envoi de la photo refusé"
            ) { token ->
                supabase.uploadStorageObject("avatars", remotePath, bytes, "image/jpeg", token)
            }
            if (up.isFailure) {
                return@withContext Result.failure(up.exceptionOrNull()!!)
            }
            val patchRes = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour modifier votre photo.",
                defaultErrorMessage = "Mise à jour du profil refusée"
            ) { token ->
                supabase.restPatch(
                    "profiles?id=eq.$userId",
                    buildJsonObject { put("avatar_url", remotePath) },
                    token
                )
            }
            if (patchRes.isFailure) {
                return@withContext Result.failure(patchRes.exceptionOrNull()!!)
            }
        }

        val dir = File(context.filesDir, "ogrin_media/avatars/$userId").apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.jpg").canonicalFile
        if (!LocalFileGuard.isPersistentMediaPath(context, file, userId)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin de destination non autorisé"))
        }
        file.writeBytes(bytes)
        val localUri = file.toURI().toString()

        val cur = dao.getProfile(userId, userId)
        val previousAvatar = cur?.avatarUrl
        if (cur != null) {
            dao.upsertProfile(cur.copy(avatarUrl = localUri))
        }
        if (!previousAvatar.isNullOrBlank() && previousAvatar != localUri && isLocalPathReference(previousAvatar)) {
            val prevFile = LocalFileGuard.resolveCanonicalLocalFile(context, previousAvatar)
            if (prevFile != null && LocalFileGuard.isPersistentMediaPath(context, prevFile, userId)) {
                runCatching { prevFile.delete() }
            }
        }
        mediaCacheManager.invalidateUser(userId)
        Result.success(localUri)
    }

    // =========================================================================
    // Preferences
    // =========================================================================

    fun observePreferences(userId: String): Flow<UserPreferences> =
        dao.observeUserPreferences(userId).map { entity ->
            if (entity == null) UserPreferences()
            else runCatching { json.decodeFromString<UserPreferences>(entity.preferencesJson) }
                .getOrDefault(UserPreferences())
        }

    suspend fun updatePreferences(userId: String, transform: (UserPreferences) -> UserPreferences): Result<UserPreferences> {
        val curEntity = dao.getUserPreferences(userId)
        val cur = curEntity?.let {
            runCatching { json.decodeFromString<UserPreferences>(it.preferencesJson) }.getOrNull()
        } ?: UserPreferences()
        val next = transform(cur)

        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val prefsElement = json.encodeToJsonElement(next)
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour enregistrer vos préférences.",
                defaultErrorMessage = "Préférences refusées par le serveur"
            ) { token ->
                supabase.rpc("save_preferences", buildJsonObject { put("_patch", prefsElement) }, token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }

        val now = Instant.now().toString()
        dao.upsertUserPreferences(
            UserPreferencesEntity(
                userId = userId,
                preferencesJson = json.encodeToString(next),
                updatedAt = now
            )
        )
        return Result.success(next)
    }

    // =========================================================================
    // Unread Counts & Notifications
    // =========================================================================

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeUnreadCounts(userId: String): Flow<Map<String, Int>> {
        return combine(
            dao.observeMyMemberships(userId),
            dao.observeAllRecentMessages(userId),
            dao.observeHiddenMessages(userId),
            dao.observeNotificationReads(userId)
        ) { memberships, allMessages, hidden, reads ->
            val hiddenIds = hidden.map { it.messageId }.toSet()
            val readMap = reads.associateBy { it.conversationId }
            val nowIso = Instant.now().toString()
            val result = mutableMapOf<String, Int>()

            for (m in memberships) {
                val readOverride = readMap[m.conversationId]
                val effectiveReadAt = maxOf(m.lastReadAt, readOverride?.readAt ?: "1970-01-01T00:00:00Z")
                val convMessages = allMessages.filter { msg ->
                    msg.conversationId == m.conversationId &&
                        msg.senderId != userId &&
                        msg.kind != "system" &&
                        msg.deletedAt == null &&
                        msg.id !in hiddenIds &&
                        (msg.expiresAt == null || msg.expiresAt > nowIso)
                }
                var unread = convMessages.count { it.createdAt > effectiveReadAt }
                if (unread == 0 && readOverride?.markedUnread == true && convMessages.isNotEmpty()) {
                    unread = 1
                }
                if (unread > 0) result[m.conversationId] = unread
            }
            result
        }
    }

    suspend fun markConversationRead(userId: String, conversationId: String) {
        val now = Instant.now().toString()
        dao.updateMemberLastRead(userId, conversationId, userId, now)
        dao.upsertNotificationRead(NotificationReadEntity(userId, conversationId, now, markedUnread = false))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
            executeAuthenticated { token ->
                supabase.rpc("mark_notifications_read", buildJsonObject { put("_conversation", conversationId) }, token)
            }
        }
    }

    suspend fun markConversationUnread(userId: String, conversationId: String) {
        val existing = dao.getMyMemberships(userId).find { it.conversationId == conversationId }
        val prevReadAt = existing?.lastReadAt ?: "1970-01-01T00:00:00Z"
        dao.upsertNotificationRead(NotificationReadEntity(userId, conversationId, prevReadAt, markedUnread = true))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
            executeAuthenticated { token ->
                supabase.rpc("mark_notifications_unread", buildJsonObject { put("_conversation", conversationId) }, token)
            }
        }
    }

    // =========================================================================
    // Conversations & Chat Summaries
    // =========================================================================

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeChatSummaries(userId: String): Flow<List<ChatSummary>> {
        return dao.observeMyMemberships(userId).flatMapLatest { memberships ->
            val convIds = memberships.map { it.conversationId }
            if (convIds.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(
                    dao.observeOtherMembers(userId, convIds),
                    dao.observeAllRecentMessages(userId),
                    dao.observeConversationPreferences(userId),
                    dao.observeHiddenMessages(userId),
                    observeUnreadCounts(userId)
                ) { otherMembers, recentMsgs, convPrefs, hidden, unreadCounts ->
                    val hiddenIds = hidden.map { it.messageId }.toSet()
                    val nowIso = Instant.now().toString()
                    val summaries = mutableListOf<ChatSummary>()

                    for (mine in memberships) {
                        val conv = dao.getConversation(userId, mine.conversationId)
                        val pref = convPrefs.find { it.conversationId == mine.conversationId }
                        val otherMember = otherMembers.find { it.conversationId == mine.conversationId }
                        val otherProfile = otherMember?.let { dao.getProfile(userId, it.userId)?.toModel() }

                        val lastMsg = recentMsgs.firstOrNull { msg ->
                            msg.conversationId == mine.conversationId &&
                                msg.id !in hiddenIds &&
                                (msg.expiresAt == null || msg.expiresAt > nowIso)
                        }

                        val previewText = when {
                            lastMsg == null -> null
                            lastMsg.deletedAt != null -> "Message supprimé"
                            lastMsg.body.isNotBlank() -> lastMsg.body
                            lastMsg.viewOnce -> "Instantané"
                            lastMsg.attachmentKind == "image" -> "Photo"
                            lastMsg.attachmentKind == "video" -> "Vidéo"
                            lastMsg.attachmentKind == "audio" -> "Message vocal"
                            lastMsg.attachmentKind != null -> "Document"
                            else -> null
                        }

                        summaries.add(
                            ChatSummary(
                                conversationId = mine.conversationId,
                                other = otherProfile,
                                lastPreview = previewText,
                                lastAt = conv?.lastMessageAt ?: lastMsg?.createdAt ?: "",
                                unreadCount = unreadCounts[mine.conversationId] ?: 0,
                                archived = pref?.archived ?: false,
                                pinned = pref?.pinned ?: false,
                                muted = pref?.muted ?: false
                            )
                        )
                    }

                    summaries.sortedWith(
                        compareByDescending<ChatSummary> { it.pinned }
                            .thenByDescending { it.lastAt }
                    )
                }
            }
        }
    }

    suspend fun searchContacts(userId: String, term: String): Result<List<Profile>> {
        val clean = term.trim()
        if (clean.length < 2) return Result.success(emptyList())

        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour rechercher un contact.",
                defaultErrorMessage = "Recherche de contacts refusée"
            ) { token ->
                supabase.rpc("search_contact_profiles", buildJsonObject { put("_term", clean) }, token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
            val arr = runCatching { json.parseToJsonElement(res.getOrThrow().body).jsonArray }.getOrNull()
                ?: return Result.failure(IllegalStateException("Réponse de recherche invalide"))
            val profiles = arr.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                Profile(
                    id = id,
                    username = obj["username"]?.jsonPrimitive?.contentOrNull ?: "",
                    displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull ?: "",
                    avatarUrl = obj["avatar_url"]?.jsonPrimitive?.contentOrNull
                )
            }
            dao.upsertProfiles(profiles.map {
                ProfileEntity(userId, it.id, it.username, it.displayName, it.avatarUrl, Instant.now().toString())
            })
            return Result.success(profiles)
        }

        return Result.success(dao.searchProfiles(userId, clean).map { it.toModel() })
    }

    suspend fun startDirectConversation(userId: String, otherUserId: String): Result<String> {
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
            val res = executeAuthenticated { token ->
                supabase.rpc("start_direct_conversation", buildJsonObject { put("_other", otherUserId) }, token)
            }
            if (res.success) {
                val convId = res.body.trim().trim('"')
                if (convId.isNotBlank()) {
                    val now = Instant.now().toString()
                    dao.upsertConversation(ConversationEntity(userId, convId, now, now))
                    dao.upsertMembers(
                        listOf(
                            ConversationMemberEntity(userId, convId, userId, isAdmin = true),
                            ConversationMemberEntity(userId, convId, otherUserId, isAdmin = true)
                        )
                    )
                    fetchProfileIfMissing(userId, otherUserId)
                    return Result.success(convId)
                }
            } else {
                return Result.failure(mapRemoteFailure(res, "Création de discussion refusée"))
            }
        }

        val myConvs = dao.getMyMemberships(userId).map { it.conversationId }.toSet()
        for (convId in myConvs) {
            val members = dao.getMembersForConversation(userId, convId)
            val conv = dao.getConversation(userId, convId)
            if (conv?.isGroup == false && members.any { it.userId == otherUserId }) {
                return Result.success(convId)
            }
        }

        val newId = UUID.randomUUID().toString()
        val now = Instant.now().toString()
        dao.upsertConversation(ConversationEntity(userId, newId, now, now, messagesLocked = false, disappearSeconds = 0, isGroup = false))
        dao.upsertMembers(
            listOf(
                ConversationMemberEntity(userId, newId, userId, isAdmin = true, lastReadAt = now),
                ConversationMemberEntity(userId, newId, otherUserId, isAdmin = true, lastReadAt = "1970-01-01T00:00:00Z")
            )
        )
        return Result.success(newId)
    }

    // =========================================================================
    // Chat Detail & Messaging
    // =========================================================================

    fun observeChatDetail(userId: String, convId: String): Flow<ChatDetailState> {
        return combine(
            dao.observeConversation(userId, convId),
            dao.observeMembersForConversation(userId, convId),
            dao.observeMessagesForConversation(userId, convId),
            dao.observeReactionsForConversation(userId, convId),
            combine(
                dao.observeViewsForConversation(userId, convId),
                dao.observeHiddenMessages(userId),
                dao.observeUserBlocks(userId)
            ) { views, hidden, blocks -> Triple(views, hidden, blocks) }
        ) { conv, members, messages, reactions, triple ->
            val (views, hidden, blocks) = triple
            if (conv == null || members.none { it.userId == userId }) {
                ChatDetailState(conversationId = convId, notFound = true)
            } else {
                val otherMember = members.firstOrNull { it.userId != userId }
                val otherProfile = otherMember?.let { dao.getProfile(userId, it.userId)?.toModel() }
                val myMember = members.firstOrNull { it.userId == userId }
                val hiddenIds = hidden.map { it.messageId }.toSet()
                val viewIds = views.map { it.messageId }.toSet()
                val nowIso = Instant.now().toString()

                val reactionsByMsg = reactions.groupBy { it.messageId }.mapValues { (_, list) ->
                    list.associate { it.userId to it.emoji }
                }

                val mappedMessages = messages
                    .filter { it.id !in hiddenIds && (it.expiresAt == null || it.expiresAt > nowIso) }
                    .map { msg ->
                        ChatMessage(
                            id = msg.id,
                            clientId = msg.clientId,
                            conversationId = msg.conversationId,
                            senderId = msg.senderId,
                            body = msg.body,
                            createdAt = msg.createdAt,
                            attachmentPath = msg.attachmentPath,
                            attachmentKind = msg.attachmentKind,
                            attachmentName = msg.attachmentName,
                            attachmentSize = msg.attachmentSize,
                            viewOnce = msg.viewOnce,
                            kind = msg.kind,
                            deletedAt = msg.deletedAt,
                            expiresAt = msg.expiresAt,
                            sendStatus = runCatching { MessageSendStatus.valueOf(msg.sendStatus) }
                                .getOrDefault(MessageSendStatus.CONFIRMED),
                            reactions = reactionsByMsg[msg.id] ?: emptyMap(),
                            viewOnceOpened = msg.id in viewIds
                        )
                    }

                val otherId = otherProfile?.id
                val blockedByMe = otherId != null && blocks.any { it.blockerId == userId && it.blockedId == otherId }
                val blockedByOther = otherId != null && blocks.any { it.blockerId == otherId && it.blockedId == userId }

                ChatDetailState(
                    conversationId = convId,
                    other = otherProfile,
                    otherLastReadAt = otherMember?.lastReadAt ?: "1970-01-01T00:00:00Z",
                    messages = mappedMessages,
                    locked = conv.messagesLocked,
                    isAdmin = myMember?.isAdmin ?: true,
                    disappearSeconds = conv.disappearSeconds,
                    blockedByMe = blockedByMe,
                    blockedByOther = blockedByOther,
                    notFound = false
                )
            }
        }
    }

    private sealed interface PushOutcome {
        data class Confirmed(val serverMessage: MessageEntity) : PushOutcome
        data object TransientFailure : PushOutcome
        data object AuthMismatch : PushOutcome
        data class Denied(val error: Throwable) : PushOutcome
    }

    suspend fun sendTextMessage(userId: String, convId: String, body: String): Result<ChatMessage> {
        val clean = body.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Message vide"))
        if (clean.length > 4000) return Result.failure(IllegalArgumentException("Message trop long"))

        val now = Instant.now()
        val conv = dao.getConversation(userId, convId)
        val prefs = dao.getUserPreferences(userId)?.let {
            runCatching { json.decodeFromString<UserPreferences>(it.preferencesJson) }.getOrNull()
        } ?: UserPreferences()
        val disappearSecs = if ((conv?.disappearSeconds ?: 0) > 0) conv!!.disappearSeconds else prefs.disappear
        val expiresAt = if (disappearSecs > 0) now.plusSeconds(disappearSecs.toLong()).toString() else null

        val online = isOnlineNow()
        val msgId = UUID.randomUUID().toString()
        val clientId = UUID.randomUUID().toString()
        var status = if (online) MessageSendStatus.CONFIRMED else MessageSendStatus.PENDING

        val entity = MessageEntity(
            ownerUserId = userId,
            id = msgId,
            clientId = clientId,
            conversationId = convId,
            senderId = userId,
            body = clean,
            createdAt = now.toString(),
            kind = "user",
            expiresAt = expiresAt,
            sendStatus = status.name
        )
        dao.upsertMessage(entity)
        dao.updateConversationLastMessageAt(userId, convId, now.toString())
        dao.updateMemberLastRead(userId, convId, userId, now.toString())

        var effectiveEntity = entity
        if (online) {
            when (val outcome = pushMessageToRemote(entity)) {
                is PushOutcome.Confirmed -> {
                    status = MessageSendStatus.CONFIRMED
                    effectiveEntity = outcome.serverMessage.copy(sendStatus = status.name)
                    dao.confirmMessageWithServerRow(userId, entity.id, effectiveEntity)
                    dao.updateConversationLastMessageAt(userId, convId, effectiveEntity.createdAt)
                    dao.updateMemberLastRead(userId, convId, userId, effectiveEntity.createdAt)
                }
                PushOutcome.TransientFailure, PushOutcome.AuthMismatch -> {
                    status = MessageSendStatus.PENDING
                    dao.upsertMessage(entity.copy(sendStatus = status.name))
                }
                is PushOutcome.Denied -> {
                    status = MessageSendStatus.FAILED
                    dao.upsertMessage(entity.copy(sendStatus = status.name))
                    if (outcome.error is MfaRequiredException || outcome.error is PermissionDeniedException ||
                        outcome.error is AuthenticationException
                    ) {
                        return Result.failure(outcome.error)
                    }
                }
            }
        }

        return Result.success(
            ChatMessage(
                id = effectiveEntity.id,
                clientId = effectiveEntity.clientId,
                conversationId = convId,
                senderId = userId,
                body = effectiveEntity.body,
                createdAt = effectiveEntity.createdAt,
                kind = effectiveEntity.kind,
                expiresAt = effectiveEntity.expiresAt,
                sendStatus = status
            )
        )
    }

    suspend fun sendAttachmentUri(
        userId: String,
        convId: String,
        uri: Uri,
        mimeType: String?,
        viewOnce: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val uriCheck = validateExternalInputUri(userId, uri)
        if (uriCheck.isFailure) return@withContext Result.failure(uriCheck.exceptionOrNull()!!)
        if (!LocalFileGuard.isValidPathSegment(convId)) {
            return@withContext Result.failure(PermissionDeniedException("Identifiant de discussion invalide"))
        }
        if (!isOnlineNow()) {
            return@withContext Result.failure(IllegalStateException("Les fichiers nécessitent une connexion. Seuls les textes peuvent attendre."))
        }
        val resolvedMime = mimeType ?: context.contentResolver.getType(uri) ?: "application/octet-stream"
        val kind = when {
            resolvedMime.startsWith("image/") -> "image"
            resolvedMime.startsWith("video/") -> "video"
            resolvedMime.startsWith("audio/") -> "audio"
            else -> "file"
        }
        if (viewOnce && kind != "image" && kind != "video") {
            return@withContext Result.failure(IllegalArgumentException("Instantané : photo ou vidéo uniquement"))
        }

        val name = queryDisplayName(uri) ?: "fichier"
        val bytes = readUriBytesWithLimit(uri, AppConstants.MAX_ATTACHMENT_BYTES).getOrElse { err ->
            val msg = if (err is IllegalArgumentException) "$name dépasse 50 Mo" else "Fichier illisible"
            return@withContext Result.failure(IllegalArgumentException(msg))
        }

        val clientId = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "ogrin_media/attachments/$convId/$userId").apply { mkdirs() }
        val safeName = name.replace(Regex("[^\\w.\\-]+"), "_").takeLast(80).ifBlank { "fichier" }
        val localFile = File(dir, "$clientId-$safeName").canonicalFile
        if (!LocalFileGuard.isPersistentMediaPath(context, localFile, userId)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin de pièce jointe non autorisé"))
        }
        localFile.writeBytes(bytes)

        sendSavedAttachmentFile(userId, convId, localFile, name, kind, resolvedMime, bytes.size.toLong(), viewOnce, clientId)
    }

    suspend fun sendRecordedAudioFile(userId: String, convId: String, file: File): Result<Unit> = withContext(Dispatchers.IO) {
        val session = sessionStore.getSession()
        if (session == null || session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé"))
        }
        if (!LocalFileGuard.isValidPathSegment(convId)) {
            return@withContext Result.failure(PermissionDeniedException("Discussion invalide"))
        }
        if (!LocalFileGuard.isVoiceNoteOwnedByUser(context, userId, file)) {
            return@withContext Result.failure(PermissionDeniedException("Fichier vocal non autorisé pour ce compte"))
        }
        val canonicalVoice = runCatching { file.canonicalFile }.getOrNull()
            ?: return@withContext Result.failure(PermissionDeniedException("Fichier vocal invalide"))
        if (!canonicalVoice.exists()) {
            return@withContext Result.failure(IllegalStateException("Enregistrement introuvable"))
        }
        if (!isOnlineNow()) {
            return@withContext Result.failure(IllegalStateException("Les vocaux nécessitent une connexion."))
        }
        val clientId = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "ogrin_media/attachments/$convId/$userId").apply { mkdirs() }
        val isolatedFile = File(dir, "vocal-$clientId.m4a").canonicalFile
        if (!LocalFileGuard.isPersistentMediaPath(context, isolatedFile, userId)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin vocal non autorisé"))
        }
        runCatching {
            canonicalVoice.copyTo(isolatedFile, overwrite = true)
            canonicalVoice.delete()
        }.getOrElse {
            runCatching { isolatedFile.delete() }
            return@withContext Result.failure(IllegalStateException("Impossible d'enregistrer l'audio localement"))
        }
        sendSavedAttachmentFile(
            userId = userId,
            convId = convId,
            localFile = isolatedFile,
            displayName = isolatedFile.name,
            kind = "audio",
            mimeType = "audio/mp4",
            sizeBytes = isolatedFile.length(),
            viewOnce = false,
            clientId = clientId
        )
    }

    private suspend fun sendSavedAttachmentFile(
        userId: String,
        convId: String,
        localFile: File,
        displayName: String,
        kind: String,
        mimeType: String,
        sizeBytes: Long,
        viewOnce: Boolean,
        clientId: String
    ): Result<Unit> {
        val now = Instant.now()
        val conv = dao.getConversation(userId, convId)
        val disappearSecs = conv?.disappearSeconds ?: 0
        val expiresAt = if (disappearSecs > 0) now.plusSeconds(disappearSecs.toLong()).toString() else null

        val entity = MessageEntity(
            ownerUserId = userId,
            id = UUID.randomUUID().toString(),
            clientId = clientId,
            conversationId = convId,
            senderId = userId,
            body = "",
            createdAt = now.toString(),
            attachmentPath = localFile.toURI().toString(),
            attachmentKind = kind,
            attachmentName = displayName.take(200),
            attachmentSize = sizeBytes,
            viewOnce = viewOnce,
            kind = "user",
            expiresAt = expiresAt,
            sendStatus = MessageSendStatus.CONFIRMED.name
        )

        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion requise pour envoyer ce fichier."))
            }
            val remotePath = "$convId/$userId/${localFile.name}"
            val fileBytes = localFile.readBytes()
            val up = executeAuthenticated { token ->
                supabase.uploadStorageObject("attachments", remotePath, fileBytes, mimeType, token)
            }
            if (!up.success) {
                return Result.failure(mapRemoteFailure(up, "Envoi du fichier refusé"))
            }
            val pushRes = pushMessageToRemote(entity.copy(attachmentPath = remotePath), localFallbackAttachmentPath = entity.attachmentPath)
            if (pushRes is PushOutcome.Denied) {
                dao.upsertMessage(entity.copy(sendStatus = MessageSendStatus.FAILED.name))
                return Result.failure(pushRes.error)
            }
            when (pushRes) {
                is PushOutcome.Confirmed -> {
                    val reconciled = pushRes.serverMessage.copy(
                        ownerUserId = userId,
                        attachmentPath = entity.attachmentPath,
                        sendStatus = MessageSendStatus.CONFIRMED.name
                    )
                    dao.confirmMessageWithServerRow(userId, entity.id, reconciled)
                    dao.updateConversationLastMessageAt(userId, convId, reconciled.createdAt)
                    dao.updateMemberLastRead(userId, convId, userId, reconciled.createdAt)
                }
                PushOutcome.TransientFailure, PushOutcome.AuthMismatch -> {
                    dao.upsertMessage(entity.copy(sendStatus = MessageSendStatus.PENDING.name))
                    dao.updateConversationLastMessageAt(userId, convId, now.toString())
                    dao.updateMemberLastRead(userId, convId, userId, now.toString())
                }
                is PushOutcome.Denied -> Unit
            }
            return Result.success(Unit)
        }

        dao.upsertMessage(entity)
        dao.updateConversationLastMessageAt(userId, convId, now.toString())
        dao.updateMemberLastRead(userId, convId, userId, now.toString())
        return Result.success(Unit)
    }

    suspend fun retrySendMessage(messageId: String, ownerUserId: String? = null) {
        val uid = ownerUserId ?: sessionStore.getSession()?.userId ?: return
        val msg = dao.getMessageById(uid, messageId) ?: return
        if (msg.ownerUserId != uid || msg.senderId != uid) return
        if (!isOnlineNow()) {
            dao.upsertMessage(msg.copy(sendStatus = MessageSendStatus.PENDING.name))
            return
        }
        when (val outcome = pushMessageToRemote(msg)) {
            is PushOutcome.Confirmed -> {
                dao.confirmMessageWithServerRow(uid, msg.id, outcome.serverMessage)
                dao.updateConversationLastMessageAt(uid, outcome.serverMessage.conversationId, outcome.serverMessage.createdAt)
                dao.updateMemberLastRead(uid, outcome.serverMessage.conversationId, uid, outcome.serverMessage.createdAt)
                flushPendingHiddenMessages(uid)
            }
            PushOutcome.TransientFailure -> dao.upsertMessage(msg.copy(sendStatus = MessageSendStatus.PENDING.name))
            is PushOutcome.Denied -> dao.upsertMessage(msg.copy(sendStatus = MessageSendStatus.FAILED.name))
            PushOutcome.AuthMismatch -> Unit
        }
    }

    suspend fun flushPendingMessages() {
        val session = sessionStore.getSession() ?: return
        if (!isOnlineNow()) return
        if (session.isRemote && supabase.isConfigured) {
            val assurance = evaluateAssuranceState()
            if (assurance.status == AssuranceStatus.MFA_CHALLENGE_REQUIRED ||
                assurance.status == AssuranceStatus.UNAVAILABLE
            ) {
                return
            }
        }
        val activeUserId = session.userId
        val pending = dao.getPendingMessages(activeUserId)
        for (m in pending) {
            val currentSession = sessionStore.getSession()
            if (currentSession == null || currentSession.userId != activeUserId) break
            if (m.ownerUserId != activeUserId || m.senderId != activeUserId) continue
            when (val outcome = pushMessageToRemote(m)) {
                is PushOutcome.Confirmed -> {
                    dao.confirmMessageWithServerRow(activeUserId, m.id, outcome.serverMessage)
                    dao.updateConversationLastMessageAt(activeUserId, outcome.serverMessage.conversationId, outcome.serverMessage.createdAt)
                    dao.updateMemberLastRead(activeUserId, outcome.serverMessage.conversationId, activeUserId, outcome.serverMessage.createdAt)
                }
                is PushOutcome.Denied -> {
                    dao.upsertMessage(m.copy(sendStatus = MessageSendStatus.FAILED.name))
                }
                PushOutcome.TransientFailure, PushOutcome.AuthMismatch -> {
                    // Preserve PENDING state until connectivity/session matches owner
                }
            }
        }
        flushPendingHiddenMessages(activeUserId)
    }

    private suspend fun flushPendingHiddenMessages(activeUserId: String) {
        val session = sessionStore.getSession() ?: return
        if (session.userId != activeUserId || !session.isRemote || !supabase.isConfigured || !isOnlineNow()) {
            return
        }
        val assurance = evaluateAssuranceState()
        if (assurance.status == AssuranceStatus.MFA_CHALLENGE_REQUIRED ||
            assurance.status == AssuranceStatus.UNAVAILABLE
        ) {
            return
        }
        val pendingHidden = dao.getPendingHiddenMessages(activeUserId)
        for (hidden in pendingHidden) {
            val currentSession = sessionStore.getSession()
            if (currentSession == null || currentSession.userId != activeUserId) break
            val msg = dao.getMessageById(activeUserId, hidden.messageId)
            if (msg != null && msg.sendStatus != MessageSendStatus.CONFIRMED.name) continue
            val res = executeAuthenticated { token ->
                supabase.rpc("hide_message_for_me", buildJsonObject { put("_msg", hidden.messageId) }, token)
            }
            if (res.success) {
                dao.markHiddenMessageSynced(activeUserId, hidden.messageId)
            }
        }
    }

    private suspend fun pushMessageToRemote(
        msg: MessageEntity,
        localFallbackAttachmentPath: String? = msg.attachmentPath
    ): PushOutcome {
        val session = sessionStore.getSession() ?: return PushOutcome.AuthMismatch
        if (msg.ownerUserId != session.userId || msg.senderId != session.userId) {
            return PushOutcome.AuthMismatch
        }
        if (!session.isRemote || !supabase.isConfigured) return PushOutcome.Confirmed(msg)
        val remoteAttachmentPath = msg.attachmentPath?.let { path ->
            if (path.startsWith("file:", ignoreCase = true) || path.startsWith("/")) {
                val localFile = LocalFileGuard.resolveCanonicalLocalFile(context, path)
                if (localFile != null) "${msg.conversationId}/${msg.senderId}/${localFile.name}" else null
            } else {
                path
            }
        }
        val payload = buildJsonObject {
            put("conversation_id", msg.conversationId)
            put("sender_id", msg.senderId)
            put("body", msg.body)
            put("client_id", msg.clientId)
            if (remoteAttachmentPath != null) put("attachment_path", remoteAttachmentPath)
            if (msg.attachmentKind != null) put("attachment_kind", msg.attachmentKind)
            if (msg.attachmentName != null) put("attachment_name", msg.attachmentName)
            if (msg.attachmentSize != null) put("attachment_size", msg.attachmentSize)
            put("view_once", msg.viewOnce)
        }
        val res = executeAuthenticated { token ->
            supabase.restPost("messages", payload, token, prefer = "return=representation")
        }
        if (res.success) {
            val serverObj = parseFirstJsonObject(res.body)
            val parsed = serverObj?.let {
                parseServerMessageObject(it, msg.ownerUserId, localFallbackAttachmentPath)
            } ?: msg.copy(sendStatus = MessageSendStatus.CONFIRMED.name)
            return PushOutcome.Confirmed(parsed)
        }
        val bodyLower = "${res.errorMessage.orEmpty()} ${res.body}".lowercase()
        val isDuplicateClientId = res.statusCode == 409 || "23505" in bodyLower || "duplicate key" in bodyLower
        if (isDuplicateClientId) {
            val lookup = executeAuthenticated { token ->
                supabase.restGet("messages?client_id=eq.${msg.clientId}&select=*", token)
            }
            if (lookup.success) {
                val serverObj = parseFirstJsonObject(lookup.body)
                val parsed = serverObj?.let {
                    parseServerMessageObject(it, msg.ownerUserId, localFallbackAttachmentPath)
                } ?: msg.copy(sendStatus = MessageSendStatus.CONFIRMED.name)
                return PushOutcome.Confirmed(parsed)
            }
            if (lookup.statusCode == 0 || lookup.statusCode >= 500 || lookup.statusCode == 408 || lookup.statusCode == 429) {
                return PushOutcome.TransientFailure
            }
            return PushOutcome.Denied(mapRemoteFailure(lookup, "Synchronisation du message refusée"))
        }
        if (supabase.isRlsOrMfaDenied(res)) {
            return PushOutcome.Denied(mapRemoteFailure(res, "Envoi refusé par le serveur"))
        }
        if (res.statusCode == 0 || res.statusCode >= 500 || res.statusCode == 408 || res.statusCode == 429) {
            return PushOutcome.TransientFailure
        }
        return PushOutcome.Denied(IllegalStateException(res.errorMessage ?: "Envoi refusé"))
    }

    suspend fun openViewOnce(userId: String, messageId: String): Result<Unit> {
        if (!isOnlineNow()) {
            return Result.failure(IllegalStateException("Les instantanés nécessitent une connexion"))
        }
        dao.getMessageById(userId, messageId)
            ?: return Result.failure(IllegalStateException("Message introuvable"))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeAuthenticated { token ->
                supabase.restPost(
                    "message_views",
                    buildJsonObject {
                        put("message_id", messageId)
                        put("user_id", userId)
                    },
                    token
                )
            }
            if (!res.success && res.statusCode != 409) {
                return Result.failure(mapRemoteFailure(res, "Ouverture refusée"))
            }
        }
        val now = Instant.now().toString()
        dao.upsertMessageView(MessageViewEntity(userId, messageId, userId, now))
        return Result.success(Unit)
    }

    suspend fun toggleMessageReaction(userId: String, messageId: String, emoji: String, currentEmoji: String?) {
        dao.getMessageById(userId, messageId) ?: return
        val session = sessionStore.getSession()
        if (currentEmoji == emoji) {
            if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
                val res = executeAuthenticated { token ->
                    supabase.restDelete("message_reactions?message_id=eq.$messageId&user_id=eq.$userId", token)
                }
                if (!res.success) return
            }
            dao.deleteReaction(userId, messageId, userId)
        } else {
            val now = Instant.now().toString()
            if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
                val res = executeAuthenticated { token ->
                    supabase.restPost(
                        "message_reactions",
                        buildJsonObject {
                            put("message_id", messageId)
                            put("user_id", userId)
                            put("emoji", emoji)
                        },
                        token,
                        prefer = "resolution=merge-duplicates"
                    )
                }
                if (!res.success) return
            }
            dao.upsertReaction(MessageReactionEntity(userId, messageId, userId, emoji, now))
        }
    }

    suspend fun hideMessageForMe(userId: String, messageId: String) {
        val msg = dao.getMessageById(userId, messageId) ?: return
        val session = sessionStore.getSession()
        val shouldDefer = session?.userId == userId && session.isRemote && supabase.isConfigured
        dao.insertHiddenMessage(
            MessageHiddenEntity(
                messageId = messageId,
                userId = userId,
                hiddenAt = Instant.now().toString(),
                pendingSync = shouldDefer
            )
        )
        if (shouldDefer && isOnlineNow() && msg.sendStatus == MessageSendStatus.CONFIRMED.name) {
            val res = executeAuthenticated { token ->
                supabase.rpc("hide_message_for_me", buildJsonObject { put("_msg", messageId) }, token)
            }
            if (res.success) {
                dao.markHiddenMessageSynced(userId, messageId)
            }
        }
    }

    suspend fun deleteMessageForEveryone(messageId: String, ownerUserId: String? = null): Result<Unit> {
        val uid = ownerUserId ?: sessionStore.getSession()?.userId
            ?: return Result.failure(IllegalStateException("Non connecté"))
        val msg = dao.getMessageById(uid, messageId)
            ?: return Result.failure(IllegalStateException("Message introuvable"))
        if (msg.senderId != uid) {
            return Result.failure(PermissionDeniedException("Vous ne pouvez supprimer que vos propres messages"))
        }
        val conv = dao.getConversation(uid, msg.conversationId)
        if (conv?.messagesLocked == true) {
            return Result.failure(IllegalStateException("Les messages sont verrouillés dans cette discussion"))
        }
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour supprimer ce message pour tout le monde",
                defaultErrorMessage = "Suppression impossible"
            ) { token ->
                supabase.rpc("delete_message_for_everyone", buildJsonObject { put("_msg", messageId) }, token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }
        dao.markMessageDeleted(uid, messageId, Instant.now().toString())
        return Result.success(Unit)
    }

    suspend fun setMessagesLocked(userId: String, convId: String, locked: Boolean): Result<Unit> {
        val members = dao.getMembersForConversation(userId, convId)
        val meMember = members.firstOrNull { it.userId == userId }
        if (meMember?.isAdmin != true) {
            return Result.failure(IllegalStateException("Seuls les administrateurs peuvent modifier ce réglage"))
        }
        val conv = dao.getConversation(userId, convId)
        if (conv?.messagesLocked == locked) return Result.success(Unit)

        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour modifier le verrouillage",
                defaultErrorMessage = "Modification du verrouillage refusée"
            ) { token ->
                supabase.rpc("set_messages_locked", buildJsonObject {
                    put("_conv", convId)
                    put("_locked", locked)
                }, token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }

        dao.updateConversationLocked(userId, convId, locked)
        val now = Instant.now().toString()
        val sysBody = if (locked) {
            "🔒 Le verrouillage des messages a été activé. Les messages ne peuvent plus être supprimés pour tout le monde."
        } else {
            "🔓 Le verrouillage des messages a été désactivé. Les messages peuvent de nouveau être supprimés pour tout le monde."
        }
        dao.upsertMessage(
            MessageEntity(
                ownerUserId = userId,
                id = UUID.randomUUID().toString(),
                clientId = UUID.randomUUID().toString(),
                conversationId = convId,
                senderId = userId,
                body = sysBody,
                createdAt = now,
                kind = "system"
            )
        )
        return Result.success(Unit)
    }

    suspend fun setDisappearSeconds(convId: String, seconds: Int, ownerUserId: String? = null): Result<Unit> {
        if (seconds !in AppConstants.DISAPPEAR_DURATIONS) {
            return Result.failure(IllegalArgumentException("Durée invalide"))
        }
        val uid = ownerUserId ?: sessionStore.getSession()?.userId
            ?: return Result.failure(IllegalStateException("Non connecté"))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour modifier le minuteur",
                defaultErrorMessage = "Modification du minuteur refusée"
            ) { token ->
                supabase.rpc("set_disappear", buildJsonObject {
                    put("_conv", convId)
                    put("_secs", seconds)
                }, token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }
        dao.updateConversationDisappear(uid, convId, seconds)
        return Result.success(Unit)
    }

    suspend fun clearConversationForMe(userId: String, messageIds: List<String>) {
        val now = Instant.now().toString()
        val session = sessionStore.getSession()
        val shouldDefer = session?.userId == userId && session.isRemote && supabase.isConfigured
        for (id in messageIds) {
            dao.insertHiddenMessage(
                MessageHiddenEntity(
                    messageId = id,
                    userId = userId,
                    hiddenAt = now,
                    pendingSync = shouldDefer
                )
            )
        }
        if (shouldDefer && isOnlineNow()) {
            for (id in messageIds) {
                val msg = dao.getMessageById(userId, id) ?: continue
                if (msg.sendStatus != MessageSendStatus.CONFIRMED.name) continue
                val res = executeAuthenticated { token ->
                    supabase.rpc("hide_message_for_me", buildJsonObject { put("_msg", id) }, token)
                }
                if (res.success) {
                    dao.markHiddenMessageSynced(userId, id)
                }
            }
        }
    }

    suspend fun toggleBlock(userId: String, otherId: String, block: Boolean): Result<Unit> {
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour modifier ce blocage",
                defaultErrorMessage = "Action de blocage refusée"
            ) { token ->
                if (block) {
                    val postRes = supabase.restPost("user_blocks", buildJsonObject {
                        put("blocker_id", userId)
                        put("blocked_id", otherId)
                    }, token)
                    if (postRes.statusCode == 409) {
                        SupabaseRestClient.HttpResult(true, 409, postRes.body, null)
                    } else postRes
                } else {
                    supabase.restDelete("user_blocks?blocker_id=eq.$userId&blocked_id=eq.$otherId", token)
                }
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }
        if (block) {
            dao.insertBlock(UserBlockEntity(userId, userId, otherId, Instant.now().toString()))
        } else {
            dao.deleteBlock(userId, userId, otherId)
        }
        return Result.success(Unit)
    }

    suspend fun submitReport(
        reporterId: String,
        reportedId: String,
        convId: String?,
        reason: String,
        details: String
    ): Result<Unit> {
        val cleanDetails = details.trim().take(1000)
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion requise pour envoyer ce signalement"))
            }
            val res = executeAuthenticated { token ->
                supabase.restPost("user_reports", buildJsonObject {
                    put("reporter_id", reporterId)
                    put("reported_id", reportedId)
                    if (convId != null) put("conversation_id", convId)
                    put("reason", reason)
                    put("details", cleanDetails)
                }, token)
            }
            if (!res.success) {
                return Result.failure(mapRemoteFailure(res, "Signalement refusé"))
            }
        }
        dao.insertReport(
            UserReportEntity(
                id = UUID.randomUUID().toString(),
                reporterId = reporterId,
                reportedId = reportedId,
                conversationId = convId,
                reason = reason,
                details = cleanDetails,
                createdAt = Instant.now().toString()
            )
        )
        return Result.success(Unit)
    }

    // =========================================================================
    // Grins du jour
    // =========================================================================

    fun observeGrinGroups(userId: String): Flow<List<GrinGroup>> {
        val initialNow = Instant.now().toString()
        return combine(
            dao.observeActiveGrins(userId, initialNow),
            dao.observeMyGrinViews(userId)
        ) { grins, myViews ->
            val nowIso = Instant.now().toString()
            val seenIds = myViews.map { it.grinId }.toSet()
            val byAuthor = grins.filter { it.expiresAt > nowIso }.groupBy { it.authorId }
            val groups = mutableListOf<GrinGroup>()

            for ((authorId, authorGrins) in byAuthor) {
                val author = dao.getProfile(userId, authorId)?.toModel() ?: continue
                val mapped = authorGrins.map {
                    DailyGrin(
                        id = it.id,
                        authorId = it.authorId,
                        kind = it.kind,
                        mediaPath = it.mediaPath,
                        body = it.body,
                        bg = it.bg,
                        textColor = it.textColor,
                        createdAt = it.createdAt,
                        expiresAt = it.expiresAt
                    )
                }
                val unseen = authorId != userId && mapped.any { it.id !in seenIds }
                groups.add(GrinGroup(author, mapped, unseen))
            }

            val mine = groups.filter { it.author.id == userId }
            val others = groups.filter { it.author.id != userId }.sortedWith(
                compareByDescending<GrinGroup> { it.unseen }
                    .thenByDescending { it.grins.lastOrNull()?.createdAt ?: "" }
            )
            mine + others
        }
    }

    suspend fun publishTextGrin(
        userId: String,
        body: String,
        bgHex: String,
        textColorHex: String
    ): Result<Unit> {
        val clean = body.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Écris quelque chose"))
        val now = Instant.now()
        val expires = now.plus(24, ChronoUnit.HOURS)
        val grinId = UUID.randomUUID().toString()
        val entity = DailyGrinEntity(
            ownerUserId = userId,
            id = grinId,
            authorId = userId,
            kind = "text",
            mediaPath = null,
            body = clean.take(700),
            bg = bgHex,
            textColor = textColorHex,
            createdAt = now.toString(),
            expiresAt = expires.toString()
        )
        var entityToSave = entity
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            if (!isOnlineNow()) {
                return Result.failure(IllegalStateException("Connexion requise pour publier un Grin"))
            }
            val res = executeAuthenticated { token ->
                supabase.restPost("daily_grins", buildJsonObject {
                    put("author_id", userId)
                    put("kind", "text")
                    put("body", entity.body)
                    put("bg", bgHex)
                    put("text_color", textColorHex)
                }, token, prefer = "return=representation")
            }
            if (!res.success) {
                return Result.failure(mapRemoteFailure(res, "Publication du Grin refusée"))
            }
            parseFirstJsonObject(res.body)?.let { g ->
                entityToSave = entity.copy(
                    id = g["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: entity.id,
                    createdAt = g["created_at"]?.jsonPrimitive?.contentOrNull ?: entity.createdAt,
                    expiresAt = g["expires_at"]?.jsonPrimitive?.contentOrNull ?: entity.expiresAt
                )
            }
        }
        dao.upsertGrin(entityToSave)
        return Result.success(Unit)
    }

    suspend fun publishMediaGrin(
        userId: String,
        kind: String, // "image" | "video"
        mediaBytes: ByteArray?,
        sourceUri: Uri?,
        caption: String,
        textColorHex: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val session = sessionStore.getSession()
        if (session == null || session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé pour ce compte"))
        }
        val bytes = if (mediaBytes != null) {
            if (mediaBytes.size.toLong() > AppConstants.MAX_ATTACHMENT_BYTES) {
                return@withContext Result.failure(IllegalArgumentException("Fichier trop lourd (50 Mo max)"))
            }
            mediaBytes
        } else if (sourceUri != null) {
            val uriCheck = validateExternalInputUri(userId, sourceUri)
            if (uriCheck.isFailure) return@withContext Result.failure(uriCheck.exceptionOrNull()!!)
            readUriBytesWithLimit(sourceUri, AppConstants.MAX_ATTACHMENT_BYTES).getOrElse { err ->
                val msg = if (err is IllegalArgumentException) "Fichier trop lourd (50 Mo max)" else "Média introuvable"
                return@withContext Result.failure(IllegalArgumentException(msg))
            }
        } else {
            return@withContext Result.failure(IllegalStateException("Média introuvable"))
        }

        val dir = File(context.filesDir, "ogrin_media/grins/$userId").apply { mkdirs() }
        val ext = if (kind == "image") "jpg" else "mp4"
        val file = File(dir, "${UUID.randomUUID()}.$ext").canonicalFile
        if (!LocalFileGuard.isPersistentMediaPath(context, file, userId)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin de Grin non autorisé"))
        }
        file.writeBytes(bytes)
        val localUri = file.toURI().toString()

        val now = Instant.now()
        var entity = DailyGrinEntity(
            ownerUserId = userId,
            id = UUID.randomUUID().toString(),
            authorId = userId,
            kind = kind,
            mediaPath = localUri,
            body = caption.trim().take(700),
            bg = "#171717",
            textColor = textColorHex,
            createdAt = now.toString(),
            expiresAt = now.plus(24, ChronoUnit.HOURS).toString()
        )

        if (session.isRemote && supabase.isConfigured) {
            if (!isOnlineNow()) {
                file.delete()
                return@withContext Result.failure(IllegalStateException("Connexion requise pour publier un Grin"))
            }
            val remotePath = "$userId/${file.name}"
            val mime = if (kind == "image") "image/jpeg" else "video/mp4"
            val up = executeAuthenticated { token ->
                supabase.uploadStorageObject("grins", remotePath, bytes, mime, token)
            }
            if (!up.success) {
                file.delete()
                return@withContext Result.failure(mapRemoteFailure(up, "Envoi du média refusé"))
            }
            val postRes = executeAuthenticated { token ->
                supabase.restPost("daily_grins", buildJsonObject {
                    put("author_id", userId)
                    put("kind", kind)
                    put("media_path", remotePath)
                    put("body", entity.body)
                    put("bg", entity.bg)
                    put("text_color", textColorHex)
                }, token, prefer = "return=representation")
            }
            if (!postRes.success) {
                file.delete()
                return@withContext Result.failure(mapRemoteFailure(postRes, "Publication du Grin refusée"))
            }
            parseFirstJsonObject(postRes.body)?.let { g ->
                entity = entity.copy(
                    id = g["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: entity.id,
                    createdAt = g["created_at"]?.jsonPrimitive?.contentOrNull ?: entity.createdAt,
                    expiresAt = g["expires_at"]?.jsonPrimitive?.contentOrNull ?: entity.expiresAt
                )
            }
        }

        dao.upsertGrin(entity)
        Result.success(Unit)
    }

    suspend fun deleteGrin(grinId: String, ownerUserId: String? = null): Result<Unit> {
        val uid = ownerUserId ?: sessionStore.getSession()?.userId
            ?: return Result.failure(IllegalStateException("Non connecté"))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour supprimer ce Grin",
                defaultErrorMessage = "Suppression du Grin refusée"
            ) { token ->
                supabase.restDelete("daily_grins?id=eq.$grinId", token)
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }
        dao.deleteGrin(uid, grinId)
        return Result.success(Unit)
    }

    suspend fun recordGrinView(userId: String, grinId: String) {
        val now = Instant.now().toString()
        dao.insertGrinView(GrinViewEntity(userId, grinId, userId, now))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
            executeAuthenticated { token ->
                supabase.restPost(
                    "grin_views",
                    buildJsonObject {
                        put("grin_id", grinId)
                        put("viewer_id", userId)
                    },
                    token,
                    prefer = "resolution=ignore-duplicates"
                )
            }
        }
    }

    suspend fun reactToGrin(userId: String, grinId: String, emoji: String): Result<Unit> {
        var reactionId = UUID.randomUUID().toString()
        var createdAt = Instant.now().toString()
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
            val res = executeAuthenticated { token ->
                supabase.restPost("grin_reactions", buildJsonObject {
                    put("grin_id", grinId)
                    put("user_id", userId)
                    put("emoji", emoji)
                }, token, prefer = "return=representation")
            }
            if (!res.success) {
                return Result.failure(mapRemoteFailure(res, "Réaction refusée"))
            }
            parseFirstJsonObject(res.body)?.let { gr ->
                reactionId = gr["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: reactionId
                createdAt = gr["created_at"]?.jsonPrimitive?.contentOrNull ?: createdAt
            }
        }
        dao.insertGrinReaction(
            GrinReactionEntity(
                ownerUserId = userId,
                id = reactionId,
                grinId = grinId,
                userId = userId,
                emoji = emoji,
                createdAt = createdAt
            )
        )
        return Result.success(Unit)
    }

    suspend fun replyToGrin(userId: String, grin: DailyGrin, replyText: String): Result<Unit> {
        val clean = replyText.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Réponse vide"))
        val convResult = startDirectConversation(userId, grin.authorId)
        val convId = convResult.getOrElse { return Result.failure(it) }
        val snippet = when (grin.kind) {
            "text" -> "« ${grin.body.take(60)} »"
            "video" -> "🎥 vidéo"
            else -> "📷 photo"
        }
        val fullBody = "↪️ En réponse à ton Grin du jour ($snippet)\n$clean"
        return sendTextMessage(userId, convId, fullBody).map { }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeGrinViews(grinId: String, ownerUserId: String? = null): Flow<List<GrinViewDetail>> {
        val uid = ownerUserId ?: return sessionFlow.flatMapLatest { session ->
            val resolved = session?.userId ?: return@flatMapLatest flowOf(emptyList())
            observeGrinViewsScoped(resolved, grinId)
        }
        return observeGrinViewsScoped(uid, grinId)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeGrinViewsScoped(ownerUserId: String, grinId: String): Flow<List<GrinViewDetail>> {
        return combine(
            dao.observeGrinViewsForGrin(ownerUserId, grinId),
            dao.observeGrinReactionsForGrin(ownerUserId, grinId)
        ) { views, reactions ->
            views.mapNotNull { view ->
                val viewer = dao.getProfile(ownerUserId, view.viewerId)?.toModel() ?: return@mapNotNull null
                val emojis = reactions.filter { it.userId == view.viewerId }.map { it.emoji }
                GrinViewDetail(viewer, view.viewedAt, emojis)
            }
        }
    }

    suspend fun getGrinPrivacy(userId: String): GrinPrivacySettings {
        val e = dao.getGrinPrivacy(userId) ?: return GrinPrivacySettings()
        val ids = runCatching { json.decodeFromString<List<String>>(e.userIdsJson) }.getOrDefault(emptyList())
        return GrinPrivacySettings(e.mode, ids)
    }

    suspend fun saveGrinPrivacy(userId: String, settings: GrinPrivacySettings): Result<Unit> {
        val ids = if (settings.mode == "contacts") emptyList() else settings.userIds
        val now = Instant.now().toString()
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour enregistrer ce réglage",
                defaultErrorMessage = "Enregistrement refusé"
            ) { token ->
                supabase.restPost(
                    "grin_privacy",
                    buildJsonObject {
                        put("user_id", userId)
                        put("mode", settings.mode)
                        put("user_ids", json.encodeToJsonElement(ids))
                        put("updated_at", now)
                    },
                    token,
                    prefer = "resolution=merge-duplicates"
                )
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }
        dao.upsertGrinPrivacy(GrinPrivacyEntity(userId, settings.mode, json.encodeToString(ids), now))
        return Result.success(Unit)
    }

    suspend fun loadContacts(userId: String): List<Profile> {
        val memberships = dao.getMyMemberships(userId)
        val contacts = mutableMapOf<String, Profile>()
        for (m in memberships) {
            val others = dao.getMembersForConversation(userId, m.conversationId).filter { it.userId != userId }
            for (o in others) {
                dao.getProfile(userId, o.userId)?.toModel()?.let { contacts[it.id] = it }
            }
        }
        return contacts.values.sortedBy { it.displayName.lowercase() }
    }

    // =========================================================================
    // Settings: Privacy, Storage, Archives, Support
    // =========================================================================

    fun observeBlockedProfiles(userId: String): Flow<List<Profile>> {
        return dao.observeUserBlocks(userId).map { list ->
            list.filter { it.blockerId == userId }.mapNotNull { dao.getProfile(userId, it.blockedId)?.toModel() }
        }
    }

    fun observeConversationManageRows(userId: String): Flow<List<ConversationManageRow>> {
        return combine(
            dao.observeMyMemberships(userId),
            dao.observeConversationPreferences(userId)
        ) { memberships, prefs ->
            memberships.map { m ->
                val members = dao.getMembersForConversation(userId, m.conversationId)
                val other = members.firstOrNull { it.userId != userId }?.let { dao.getProfile(userId, it.userId) }
                val pref = prefs.find { it.conversationId == m.conversationId }
                ConversationManageRow(
                    id = m.conversationId,
                    name = other?.displayName ?: "Discussion",
                    archived = pref?.archived ?: false,
                    pinned = pref?.pinned ?: false,
                    muted = pref?.muted ?: false
                )
            }
        }
    }

    suspend fun toggleConversationPreference(userId: String, convId: String, key: String): Result<Unit> {
        val cur = dao.getConversationPreference(userId, convId)
            ?: ConversationPreferenceEntity(userId, convId)
        val next = when (key) {
            "archived" -> cur.copy(archived = !cur.archived)
            "pinned" -> cur.copy(pinned = !cur.pinned)
            "muted" -> cur.copy(muted = !cur.muted)
            else -> cur
        }
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured) {
            val res = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour modifier cette discussion.",
                defaultErrorMessage = "Modification refusée"
            ) { token ->
                supabase.restPost(
                    "conversation_preferences",
                    buildJsonObject {
                        put("user_id", userId)
                        put("conversation_id", convId)
                        put("archived", next.archived)
                        put("pinned", next.pinned)
                        put("muted", next.muted)
                    },
                    token,
                    prefer = "resolution=merge-duplicates"
                )
            }
            if (res.isFailure) {
                return Result.failure(res.exceptionOrNull()!!)
            }
        }
        dao.upsertConversationPreference(next)
        return Result.success(Unit)
    }

    suspend fun getSentFiles(userId: String): List<SentFileItem> {
        return dao.getSentAttachmentMessages(userId).mapNotNull { m ->
            val path = m.attachmentPath ?: return@mapNotNull null
            SentFileItem(
                id = m.id,
                attachmentName = m.attachmentName ?: "Fichier",
                attachmentSize = m.attachmentSize ?: 0L,
                attachmentPath = path,
                conversationId = m.conversationId
            )
        }
    }

    suspend fun deleteSentFile(item: SentFileItem, ownerUserId: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        val session = sessionStore.getSession()
            ?: return@withContext Result.failure(PermissionDeniedException("Non connecté"))
        val uid = ownerUserId ?: session.userId
        if (uid != session.userId || !LocalFileGuard.isValidPathSegment(uid)) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé"))
        }
        val msg = dao.getMessageById(uid, item.id)
            ?: return@withContext Result.failure(PermissionDeniedException("Fichier introuvable pour ce compte"))
        if (msg.senderId != uid || msg.conversationId != item.conversationId) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé"))
        }
        if (msg.sendStatus != MessageSendStatus.CONFIRMED.name) {
            return@withContext Result.failure(
                IllegalStateException("Impossible de supprimer une pièce jointe en attente d'envoi")
            )
        }
        val conv = dao.getConversation(uid, msg.conversationId)
        if (conv?.messagesLocked == true) {
            return@withContext Result.failure(IllegalStateException("Suppression impossible (discussion verrouillée)"))
        }

        val authoritativePath = msg.attachmentPath
        var verifiedRemoteStoragePath: String? = null

        if (session.isRemote && supabase.isConfigured) {
            val remotePatch = executeSensitiveAuthenticated(
                offlineMessage = "Connexion requise pour supprimer cette pièce jointe.",
                defaultErrorMessage = "Suppression de la pièce jointe refusée"
            ) { token ->
                val getRes = supabase.restGet("messages?id=eq.${msg.id}&select=id,attachment_path", token)
                if (!getRes.success) {
                    return@executeSensitiveAuthenticated getRes
                }
                val existingObj = parseJsonArraySafe(getRes.body)?.firstOrNull() as? JsonObject
                    ?: return@executeSensitiveAuthenticated SupabaseRestClient.HttpResult(
                        false,
                        404,
                        getRes.body,
                        "Message introuvable sur le serveur"
                    )
                verifiedRemoteStoragePath = existingObj["attachment_path"]?.jsonPrimitive?.contentOrNull?.trimStart('/')

                val patchRes = supabase.restPatch(
                    "messages?id=eq.${msg.id}&sender_id=eq.$uid",
                    buildJsonObject {
                        put("attachment_path", JsonNull)
                        put("attachment_name", JsonNull)
                        put("attachment_size", JsonNull)
                    },
                    token
                )
                if (!patchRes.success) {
                    return@executeSensitiveAuthenticated patchRes
                }
                val patchedArr = parseJsonArraySafe(patchRes.body)
                if (patchedArr.isNullOrEmpty()) {
                    return@executeSensitiveAuthenticated SupabaseRestClient.HttpResult(
                        false,
                        403,
                        patchRes.body,
                        "Suppression refusée par les politiques de sécurité"
                    )
                }
                patchRes
            }
            if (remotePatch.isFailure) {
                return@withContext Result.failure(remotePatch.exceptionOrNull()!!)
            }
        }

        dao.clearMessageAttachment(uid, item.id)

        if (session.isRemote && supabase.isConfigured) {
            val remoteAttachmentPath: String? = verifiedRemoteStoragePath?.takeIf { it.isNotBlank() } ?: when {
                authoritativePath.isNullOrBlank() -> null
                isLocalPathReference(authoritativePath) -> {
                    val canonical = LocalFileGuard.resolveCanonicalLocalFile(context, authoritativePath)
                    if (canonical != null && LocalFileGuard.isPersistentMediaPath(context, canonical, uid)) {
                        "${msg.conversationId}/$uid/${canonical.name}"
                    } else null
                }
                else -> authoritativePath.trimStart('/')
            }

            if (!remoteAttachmentPath.isNullOrBlank() &&
                (remoteAttachmentPath.startsWith("${msg.conversationId}/$uid/") || remoteAttachmentPath.startsWith("$uid/"))
            ) {
                val candidateRemotePaths = buildSet {
                    add(remoteAttachmentPath)
                    if (!authoritativePath.isNullOrBlank()) add(authoritativePath)
                }
                val stillReferencedLocally = candidateRemotePaths.any { candidate ->
                    dao.countMessagesWithAttachmentPath(uid, candidate) > 0
                }
                if (!stillReferencedLocally) {
                    val encodedKey = URLEncoder.encode(remoteAttachmentPath, "UTF-8")
                    val refCheck = executeAuthenticated { token ->
                        supabase.restGet("messages?attachment_path=eq.$encodedKey&select=id", token)
                    }
                    val noRemoteRefs = refCheck.success && (parseJsonArraySafe(refCheck.body)?.isEmpty() == true)
                    if (noRemoteRefs) {
                        executeAuthenticated { token ->
                            supabase.deleteStorageObject("attachments", remoteAttachmentPath, token)
                        }
                    }
                }
            }
        }

        if (!authoritativePath.isNullOrBlank() && isLocalPathReference(authoritativePath)) {
            val canonical = LocalFileGuard.resolveCanonicalLocalFile(context, authoritativePath)
            if (canonical != null && LocalFileGuard.isPersistentMediaPath(context, canonical, uid)) {
                val stillReferenced = LocalFileGuard.candidatePathForms(authoritativePath, canonical).any { candidate ->
                    dao.countMessagesWithAttachmentPath(uid, candidate) > 0
                }
                if (!stillReferenced) {
                    runCatching { canonical.delete() }
                }
            }
        }
        Result.success(Unit)
    }

    suspend fun exportPersonalArchiveJson(ownerUserId: String? = null): Result<File> = withContext(Dispatchers.IO) {
        val session = sessionStore.getSession()
            ?: return@withContext Result.failure(PermissionDeniedException("Non connecté"))
        val uid = ownerUserId ?: session.userId
        if (uid != session.userId || !LocalFileGuard.isValidPathSegment(uid)) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé"))
        }
        val messages = dao.getAllNonDeletedMessages(uid)
            .filter { it.kind != "system" && it.body.isNotBlank() }
            .map {
                ArchiveMessage(
                    id = it.id,
                    conversationId = it.conversationId,
                    body = it.body,
                    createdAt = it.createdAt,
                    senderId = it.senderId
                )
            }
        val archive = PersonalArchive(messages = messages)
        val content = json.encodeToString(archive)
        val exportDir = File(context.cacheDir, "ogrin_exports/$uid").apply { mkdirs() }
        val outFile = File(exportDir, "ogrin-conversations.json").canonicalFile
        if (!LocalFileGuard.isExportFileOwnedByUser(context, uid, outFile)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin d'export non autorisé"))
        }
        outFile.writeText(content)
        Result.success(outFile)
    }

    suspend fun restorePersonalArchive(userId: String, uri: Uri): Result<PersonalArchive> = withContext(Dispatchers.IO) {
        val uriCheck = validateExternalInputUri(userId, uri)
        if (uriCheck.isFailure) return@withContext Result.failure(uriCheck.exceptionOrNull()!!)

        val rawBytes = readUriBytesWithLimit(uri, 20L * 1024L * 1024L).getOrElse { err ->
            val msg = if (err is IllegalArgumentException) "Archive trop volumineuse (20 Mo maximum)" else "Fichier illisible"
            return@withContext Result.failure(IllegalArgumentException(msg))
        }
        val raw = rawBytes.toString(Charsets.UTF_8)
        if (raw.length > 20 * 1024 * 1024) {
            return@withContext Result.failure(IllegalArgumentException("Archive trop volumineuse (20 Mo maximum)"))
        }
        val parsed = runCatching { json.decodeFromString<PersonalArchive>(raw) }.getOrNull()
            ?: return@withContext Result.failure(IllegalArgumentException("Archive invalide"))
        if (parsed.format != "ogrin-personal-archive" || parsed.version != 1) {
            return@withContext Result.failure(IllegalArgumentException("Format d'archive non reconnu"))
        }
        val now = Instant.now().toString()
        dao.upsertPersonalArchive(PersonalArchiveEntity(userId, json.encodeToString(parsed), now))
        Result.success(parsed)
    }

    fun observePersonalArchive(userId: String): Flow<List<ArchiveMessage>> {
        return dao.observePersonalArchive(userId).map { entity ->
            if (entity == null) emptyList()
            else runCatching { json.decodeFromString<PersonalArchive>(entity.archiveJson).messages }
                .getOrDefault(emptyList())
        }
    }

    suspend fun submitSupportRequest(userId: String, subject: String, details: String): Result<Unit> {
        val s = subject.trim()
        val d = details.trim()
        if (s.length < 3 || s.length > 120) return Result.failure(IllegalArgumentException("Sujet : 3 à 120 caractères"))
        if (d.length < 10 || d.length > 4000) return Result.failure(IllegalArgumentException("Description : 10 caractères minimum"))
        val session = sessionStore.getSession()
        if (session?.isRemote == true && supabase.isConfigured && isOnlineNow()) {
            val res = executeAuthenticated { token ->
                supabase.restPost("support_requests", buildJsonObject {
                    put("user_id", userId)
                    put("subject", s)
                    put("details", d)
                }, token)
            }
            if (!res.success) {
                return Result.failure(mapRemoteFailure(res, "Signalement non envoyé"))
            }
        }
        dao.insertSupportRequest(
            SupportRequestEntity(
                id = UUID.randomUUID().toString(),
                userId = userId,
                subject = s,
                details = d,
                createdAt = Instant.now().toString()
            )
        )
        return Result.success(Unit)
    }

    // =========================================================================
    // Local File Ownership, URI Security & Media Cache Isolation
    // =========================================================================

    fun isLocalPathReference(rawPath: String?): Boolean =
        LocalFileGuard.isLocalPathReference(context, rawPath)

    suspend fun validateExternalInputUri(userId: String, uri: Uri): Result<Unit> {
        val session = sessionStore.getSession()
            ?: return Result.failure(PermissionDeniedException("Session authentifiée requise"))
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) {
            return Result.failure(PermissionDeniedException("Accès refusé pour ce compte"))
        }
        return LocalFileGuard.validateExternalPickerUri(context, uri)
    }

    suspend fun canAccessLocalFile(userId: String, rawPath: String?): Boolean {
        if (rawPath.isNullOrBlank()) return false
        val session = sessionStore.getSession() ?: return false
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) return false
        if (!isLocalPathReference(rawPath)) return false

        val canonical = LocalFileGuard.resolveCanonicalLocalFile(context, rawPath) ?: return false
        if (!LocalFileGuard.isPathOwnedByUser(context, userId, canonical)) return false

        if (LocalFileGuard.isPersistentMediaPath(context, canonical, userId)) {
            val candidates = LocalFileGuard.candidatePathForms(rawPath, canonical)
            return candidates.any { candidate ->
                dao.countMessagesWithAttachmentPath(userId, candidate) > 0 ||
                    dao.countGrinsWithMediaPath(userId, candidate) > 0 ||
                    dao.getProfile(userId, userId)?.avatarUrl == candidate
            }
        }
        if (LocalFileGuard.isIsolatedCachePath(context, canonical, userId)) {
            return canonical.exists()
        }
        return false
    }

    suspend fun resolveAuthorizedLocalFile(userId: String, rawPath: String?): File? {
        if (!canAccessLocalFile(userId, rawPath)) return null
        return LocalFileGuard.resolveCanonicalLocalFile(context, rawPath)
    }

    suspend fun readAuthorizedAttachmentBytes(userId: String, rawPath: String): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            val file = resolveAuthorizedLocalFile(userId, rawPath)
                ?: return@withContext Result.failure(
                    PermissionDeniedException("Accès refusé à cette pièce jointe pour ce compte")
                )
            if (!file.exists()) {
                return@withContext Result.failure(IllegalStateException("Fichier local introuvable"))
            }
            runCatching { file.readBytes() }
        }

    suspend fun createVoiceNoteTempFile(userId: String): Result<File> = withContext(Dispatchers.IO) {
        val session = sessionStore.getSession()
            ?: return@withContext Result.failure(PermissionDeniedException("Non connecté"))
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé"))
        }
        val dir = File(context.cacheDir, "voice_notes/$userId").apply { mkdirs() }
        val file = File(dir, "vocal-${UUID.randomUUID()}.m4a").canonicalFile
        if (!LocalFileGuard.isVoiceNoteOwnedByUser(context, userId, file)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin vocal non autorisé"))
        }
        Result.success(file)
    }

    suspend fun canShareExportFile(userId: String, file: File): Boolean {
        val session = sessionStore.getSession() ?: return false
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) return false
        return LocalFileGuard.isExportFileOwnedByUser(context, userId, file) && file.exists()
    }

    fun getScopedImageLoader(userId: String): coil.ImageLoader =
        mediaCacheManager.getImageLoader(userId)

    private fun buildRemoteMediaCacheFile(userId: String, bucket: String, storageKey: String): File? {
        if (!LocalFileGuard.isValidPathSegment(userId) || !LocalFileGuard.isValidPathSegment(bucket)) return null
        if (LocalFileGuard.containsTraversalOrNullByte(storageKey)) return null
        val dir = File(context.cacheDir, "ogrin_remote_media/$userId/$bucket").apply { mkdirs() }
        val ext = storageKey.substringAfterLast('/', storageKey)
            .substringAfterLast('.', "")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .take(10)
        val hashed = sha256(storageKey).take(32)
        val fileName = if (ext.isNotBlank()) "$hashed.$ext" else hashed
        return runCatching { File(dir, fileName).canonicalFile }.getOrNull()
    }

    suspend fun peekCachedPrivateMediaFile(userId: String, bucket: String, rawPath: String?): File? = withContext(Dispatchers.IO) {
        val trimmed = rawPath?.trim() ?: return@withContext null
        if (trimmed.isEmpty() || LocalFileGuard.containsTraversalOrNullByte(trimmed)) return@withContext null
        val session = sessionStore.getSession() ?: return@withContext null
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) return@withContext null
        if (LocalFileGuard.isExplicitLocalFileReference(trimmed)) {
            val local = LocalFileGuard.resolveCanonicalLocalFile(context, trimmed) ?: return@withContext null
            return@withContext if (LocalFileGuard.isPathOwnedByUser(context, userId, local) && local.exists()) local else null
        }
        val cleanKey = trimmed.trimStart('/')
        if (cleanKey.startsWith("ogrin_media/") || cleanKey.startsWith("content:", ignoreCase = true)) return@withContext null
        val candidate = buildRemoteMediaCacheFile(userId, bucket, cleanKey) ?: return@withContext null
        if (LocalFileGuard.isIsolatedCachePath(context, candidate, userId) && candidate.exists() && candidate.length() > 0L) {
            candidate
        } else null
    }

    suspend fun resolvePrivateMediaFile(
        userId: String,
        bucket: String,
        rawPath: String?
    ): Result<File> = withContext(Dispatchers.IO) {
        val trimmed = rawPath?.trim()
        if (trimmed.isNullOrBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Média introuvable"))
        }
        val session = sessionStore.getSession()
            ?: return@withContext Result.failure(PermissionDeniedException("Session requise"))
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) {
            return@withContext Result.failure(PermissionDeniedException("Accès refusé"))
        }
        if (LocalFileGuard.containsTraversalOrNullByte(trimmed)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin non autorisé"))
        }
        if (LocalFileGuard.isExplicitLocalFileReference(trimmed)) {
            val local = resolveAuthorizedLocalFile(userId, trimmed)
                ?: return@withContext Result.failure(PermissionDeniedException("Fichier local non autorisé"))
            if (!local.exists()) {
                return@withContext Result.failure(IllegalStateException("Fichier introuvable"))
            }
            return@withContext Result.success(local)
        }
        if (trimmed.startsWith("ogrin_media/")) {
            return@withContext Result.failure(PermissionDeniedException("Chemin relatif local non autorisé"))
        }

        val isDirectUrl = trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
        val cacheKey = if (isDirectUrl) trimmed else trimmed.trimStart('/')
        if (!isDirectUrl && bucket !in setOf("avatars", "attachments", "grins")) {
            return@withContext Result.failure(IllegalArgumentException("Bucket non reconnu"))
        }

        val targetFile = buildRemoteMediaCacheFile(userId, if (isDirectUrl) "urls" else bucket, cacheKey)
            ?: return@withContext Result.failure(PermissionDeniedException("Chemin cache non autorisé"))
        if (!LocalFileGuard.isIsolatedCachePath(context, targetFile, userId)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin cache non autorisé"))
        }
        if (targetFile.exists() && targetFile.length() > 0L) {
            return@withContext Result.success(targetFile)
        }
        if (!session.isRemote || !supabase.isConfigured || !isOnlineNow()) {
            return@withContext Result.failure(IllegalStateException("Connexion requise pour charger ce média"))
        }

        val bytesResult: SupabaseRestClient.ByteResult = if (isDirectUrl) {
            supabase.downloadUrlBytes(trimmed)
        } else {
            val (initialToken, tokenErr) = getValidAccessToken(
                forceRefresh = false,
                expectedPreviousToken = null
            )
            var tokenToUse = initialToken
                ?: return@withContext Result.failure(AuthenticationException(tokenErr?.errorMessage ?: "Session expirée"))
            var signRes = supabase.createSignedStorageUrl(bucket, cacheKey, 3600, tokenToUse)
            if (signRes.statusCode == 401) {
                val (refreshedToken, _) = getValidAccessToken(
                    forceRefresh = true,
                    expectedPreviousToken = tokenToUse
                )
                if (refreshedToken != null && sessionStore.getSession()?.userId == userId) {
                    tokenToUse = refreshedToken
                    signRes = supabase.createSignedStorageUrl(bucket, cacheKey, 3600, tokenToUse)
                }
            }
            val signedUrl = if (signRes.success) supabase.resolveSignedUrlFromResponse(signRes.body) else null
            if (!signedUrl.isNullOrBlank()) {
                val dl = supabase.downloadUrlBytes(signedUrl)
                if (dl.success) dl else supabase.downloadStorageObjectAuthenticated(bucket, cacheKey, tokenToUse)
            } else {
                val authDl = supabase.downloadStorageObjectAuthenticated(bucket, cacheKey, tokenToUse)
                if (authDl.statusCode == 401 || authDl.statusCode == 403) {
                    val (refreshedToken, _) = getValidAccessToken(
                        forceRefresh = true,
                        expectedPreviousToken = tokenToUse
                    )
                    if (refreshedToken != null && sessionStore.getSession()?.userId == userId) {
                        tokenToUse = refreshedToken
                        val retrySign = supabase.createSignedStorageUrl(bucket, cacheKey, 3600, tokenToUse)
                        val retryUrl = if (retrySign.success) supabase.resolveSignedUrlFromResponse(retrySign.body) else null
                        if (!retryUrl.isNullOrBlank()) supabase.downloadUrlBytes(retryUrl)
                        else supabase.downloadStorageObjectAuthenticated(bucket, cacheKey, tokenToUse)
                    } else authDl
                } else authDl
            }
        }

        if (!bytesResult.success || bytesResult.bytes.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(bytesResult.errorMessage ?: "Téléchargement du média impossible")
            )
        }

        // Re-verify active session hasn't changed while downloading
        if (sessionStore.getSession()?.userId != userId) {
            return@withContext Result.failure(PermissionDeniedException("Session modifiée"))
        }

        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        runCatching {
            tmpFile.writeBytes(bytesResult.bytes)
            if (targetFile.exists()) targetFile.delete()
            if (!tmpFile.renameTo(targetFile)) {
                targetFile.writeBytes(bytesResult.bytes)
                tmpFile.delete()
            }
        }.onFailure {
            runCatching { tmpFile.delete() }
            return@withContext Result.failure(it)
        }
        Result.success(targetFile)
    }

    suspend fun prepareShareableMediaFile(
        userId: String,
        bucket: String,
        rawPath: String?,
        preferredFileName: String? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        val resolved = resolvePrivateMediaFile(userId, bucket, rawPath).getOrElse {
            return@withContext Result.failure(it)
        }
        val remoteMediaRoot = File(context.cacheDir, "ogrin_remote_media/$userId").canonicalFile
        if (resolved.canonicalPath.startsWith(remoteMediaRoot.path + File.separator) && preferredFileName.isNullOrBlank()) {
            return@withContext Result.success(resolved)
        }
        val sharedDir = File(context.cacheDir, "ogrin_remote_media/$userId/shared").apply { mkdirs() }
        val cleanName = (preferredFileName ?: resolved.name)
            .replace(Regex("[^\\w.\\-]+"), "_")
            .takeLast(80)
            .ifBlank { resolved.name }
        val dest = File(sharedDir, "${sha256(resolved.canonicalPath).take(12)}-$cleanName").canonicalFile
        if (!LocalFileGuard.isIsolatedCachePath(context, dest, userId)) {
            return@withContext Result.failure(PermissionDeniedException("Chemin de partage non autorisé"))
        }
        if (!dest.exists() || dest.length() != resolved.length()) {
            resolved.copyTo(dest, overwrite = true)
        }
        Result.success(dest)
    }

    suspend fun buildAuthorizedImageRequest(
        userId: String,
        rawModel: String?,
        bucket: String = "avatars"
    ): coil.request.ImageRequest? {
        if (rawModel.isNullOrBlank()) return null
        val session = sessionStore.getSession() ?: return null
        if (session.userId != userId || !LocalFileGuard.isValidPathSegment(userId)) return null

        val trimmed = rawModel.trim()
        return when {
            LocalFileGuard.isExplicitLocalFileReference(trimmed) -> {
                val authorizedFile = resolveAuthorizedLocalFile(userId, trimmed) ?: return null
                mediaCacheManager.buildScopedImageRequest(
                    userId = userId,
                    data = authorizedFile,
                    stableKey = authorizedFile.path,
                    isLocalFile = true
                )
            }
            trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true) -> {
                mediaCacheManager.buildScopedImageRequest(
                    userId = userId,
                    data = trimmed,
                    stableKey = trimmed,
                    isLocalFile = false
                )
            }
            trimmed.startsWith("content://", ignoreCase = true) -> {
                val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
                if (validateExternalInputUri(userId, uri).isFailure) return null
                mediaCacheManager.buildScopedImageRequest(
                    userId = userId,
                    data = uri,
                    stableKey = uri.toString(),
                    isLocalFile = false
                )
            }
            trimmed.startsWith("ogrin_media/") || LocalFileGuard.containsTraversalOrNullByte(trimmed) -> null
            else -> {
                val resolvedRemote = resolvePrivateMediaFile(userId, bucket, trimmed).getOrNull() ?: return null
                mediaCacheManager.buildScopedImageRequest(
                    userId = userId,
                    data = resolvedRemote,
                    stableKey = resolvedRemote.path,
                    isLocalFile = true
                )
            }
        }
    }

    private fun readUriBytesWithLimit(uri: Uri, maxBytes: Long): Result<ByteArray> {
        return runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Fichier illisible")
            stream.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalArgumentException("Fichier trop volumineux")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    private fun handleSessionTransition(previousUserId: String?, nextUserId: String) {
        if (!previousUserId.isNullOrBlank() && previousUserId != nextUserId) {
            realtimeClient.disconnect()
            invalidateTransientMediaCaches(previousUserId)
        }
        invalidateTransientMediaCaches(nextUserId)
    }

    private fun invalidateTransientMediaCaches(userId: String?) {
        if (!userId.isNullOrBlank() && LocalFileGuard.isValidPathSegment(userId)) {
            mediaCacheManager.invalidateUser(userId)
            runCatching { File(context.cacheDir, "voice_notes/$userId").deleteRecursively() }
            runCatching { File(context.cacheDir, "ogrin_exports/$userId").deleteRecursively() }
            runCatching { File(context.cacheDir, "ogrin_remote_media/$userId").deleteRecursively() }
        } else {
            mediaCacheManager.invalidateAll()
        }
        mediaCacheManager.cleanupLegacySharedCache()
        runCatching {
            File(context.cacheDir, "voice_notes").listFiles()?.forEach { child ->
                if (child.isFile) child.delete()
            }
        }
        runCatching {
            File(context.cacheDir, "ogrin_exports").listFiles()?.forEach { child ->
                if (child.isFile) child.delete()
            }
        }
    }

    private fun deleteLocalMediaForUser(userId: String) {
        if (!LocalFileGuard.isValidPathSegment(userId)) return
        runCatching { File(context.filesDir, "ogrin_media/avatars/$userId").deleteRecursively() }
        runCatching { File(context.filesDir, "ogrin_media/grins/$userId").deleteRecursively() }
        runCatching { File(context.cacheDir, "ogrin_exports/$userId").deleteRecursively() }
        runCatching { File(context.cacheDir, "voice_notes/$userId").deleteRecursively() }
        runCatching { File(context.cacheDir, "coil_cache/$userId").deleteRecursively() }
        runCatching { File(context.cacheDir, "ogrin_remote_media/$userId").deleteRecursively() }
        runCatching {
            val attachmentsRoot = File(context.filesDir, "ogrin_media/attachments")
            attachmentsRoot.listFiles()?.forEach { convDir ->
                if (convDir.isDirectory) {
                    File(convDir, userId).deleteRecursively()
                }
            }
        }
    }

    // =========================================================================
    // Initial Local Seed (only when running without remote Supabase backend and demo mode allowed)
    // =========================================================================

    private suspend fun seedContactsAndSampleConversations(userId: String) {
        if (!demoModeAllowed || supabase.isConfigured) return
        if (dao.getMyMemberships(userId).isNotEmpty()) return
        val now = Instant.now()

        val aminaId = "00000000-0000-4000-8000-000000000101"
        val lucasId = "00000000-0000-4000-8000-000000000102"
        val nadiaId = "00000000-0000-4000-8000-000000000103"

        dao.upsertProfiles(
            listOf(
                ProfileEntity(userId, aminaId, "amina_k", "Amina Koné", null, now.minus(45, ChronoUnit.DAYS).toString()),
                ProfileEntity(userId, lucasId, "lucas_m", "Lucas Moreau", null, now.minus(30, ChronoUnit.DAYS).toString()),
                ProfileEntity(userId, nadiaId, "nadia_b", "Nadia Bamba", null, now.minus(12, ChronoUnit.DAYS).toString())
            )
        )

        val conv1 = "10000000-0000-4000-8000-000000000001"
        val conv2 = "10000000-0000-4000-8000-000000000002"

        dao.upsertConversations(
            listOf(
                ConversationEntity(userId, conv1, now.minus(2, ChronoUnit.DAYS).toString(), now.minus(14, ChronoUnit.MINUTES).toString()),
                ConversationEntity(userId, conv2, now.minus(1, ChronoUnit.DAYS).toString(), now.minus(3, ChronoUnit.HOURS).toString())
            )
        )
        dao.upsertMembers(
            listOf(
                ConversationMemberEntity(userId, conv1, userId, isAdmin = true, lastReadAt = now.minus(2, ChronoUnit.HOURS).toString()),
                ConversationMemberEntity(userId, conv1, aminaId, isAdmin = true, lastReadAt = now.minus(20, ChronoUnit.MINUTES).toString()),
                ConversationMemberEntity(userId, conv2, userId, isAdmin = true, lastReadAt = now.minus(1, ChronoUnit.HOURS).toString()),
                ConversationMemberEntity(userId, conv2, lucasId, isAdmin = true, lastReadAt = now.minus(3, ChronoUnit.HOURS).toString())
            )
        )
        dao.upsertMessages(
            listOf(
                MessageEntity(
                    ownerUserId = userId,
                    id = UUID.randomUUID().toString(),
                    clientId = UUID.randomUUID().toString(),
                    conversationId = conv1,
                    senderId = aminaId,
                    body = "Coucou ! Bienvenue sur O'Grin ☀️ Tu as vu le Grin du jour ?",
                    createdAt = now.minus(14, ChronoUnit.MINUTES).toString()
                ),
                MessageEntity(
                    ownerUserId = userId,
                    id = UUID.randomUUID().toString(),
                    clientId = UUID.randomUUID().toString(),
                    conversationId = conv2,
                    senderId = userId,
                    body = "On se retrouve pour le café à 17h ?",
                    createdAt = now.minus(4, ChronoUnit.HOURS).toString()
                ),
                MessageEntity(
                    ownerUserId = userId,
                    id = UUID.randomUUID().toString(),
                    clientId = UUID.randomUUID().toString(),
                    conversationId = conv2,
                    senderId = lucasId,
                    body = "Parfait, à tout à l'heure !",
                    createdAt = now.minus(3, ChronoUnit.HOURS).toString()
                )
            )
        )
        dao.upsertGrins(
            listOf(
                DailyGrinEntity(
                    ownerUserId = userId,
                    id = "20000000-0000-4000-8000-000000000001",
                    authorId = aminaId,
                    kind = "text",
                    body = "Soleil radieux aujourd'hui ☀️ Passez une belle journée ! ✨",
                    bg = "#FF5A1F",
                    textColor = "#FFFFFF",
                    createdAt = now.minus(2, ChronoUnit.HOURS).toString(),
                    expiresAt = now.plus(22, ChronoUnit.HOURS).toString()
                ),
                DailyGrinEntity(
                    ownerUserId = userId,
                    id = "20000000-0000-4000-8000-000000000002",
                    authorId = lucasId,
                    kind = "text",
                    body = "Pause café bien méritée ☕🎶",
                    bg = "#008751",
                    textColor = "#FFFFFF",
                    createdAt = now.minus(5, ChronoUnit.HOURS).toString(),
                    expiresAt = now.plus(19, ChronoUnit.HOURS).toString()
                )
            )
        )
    }

    private fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun ProfileEntity.toModel() = Profile(
        id = id,
        username = username,
        displayName = displayName,
        avatarUrl = avatarUrl,
        createdAt = createdAt
    )
}
