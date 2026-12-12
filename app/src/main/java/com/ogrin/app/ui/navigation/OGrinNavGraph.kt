package com.ogrin.app.ui.navigation

import androidx.compose.runtime.*
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.ogrin.app.data.model.AssuranceEvaluation
import com.ogrin.app.data.model.AssuranceStatus
import com.ogrin.app.data.model.GrinGroup
import com.ogrin.app.data.model.UserPreferences
import com.ogrin.app.data.model.UserSession
import com.ogrin.app.data.repository.OGrinRepository
import com.ogrin.app.notifications.OGrinNotificationManager
import com.ogrin.app.ui.components.BottomTab
import com.ogrin.app.ui.screens.auth.AuthScreen
import com.ogrin.app.ui.screens.auth.MfaChallengeGate
import com.ogrin.app.ui.screens.auth.MfaCheckingGate
import com.ogrin.app.ui.screens.auth.MfaUnavailableGate
import com.ogrin.app.ui.screens.chat.ChatDetailScreen
import com.ogrin.app.ui.screens.chats.ChatsScreen
import com.ogrin.app.ui.screens.grins.GrinPrivacySheet
import com.ogrin.app.ui.screens.grins.GrinViewerOverlay
import com.ogrin.app.ui.screens.grins.GrinsScreen
import com.ogrin.app.ui.screens.settings.SettingsDetailScreen
import com.ogrin.app.ui.screens.settings.SettingsHomeScreen
import kotlinx.coroutines.launch

@Composable
fun OGrinNavGraph(
    navController: NavHostController,
    session: UserSession?,
    prefs: UserPreferences,
    isOnline: Boolean,
    unreadTotal: Int,
    repository: OGrinRepository,
    notificationManager: OGrinNotificationManager? = null,
    pendingNotificationTarget: Pair<String, String?>? = null,
    onConsumeNotificationTarget: () -> Unit = {},
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var quickViewerData by remember { mutableStateOf<Pair<Int, List<GrinGroup>>?>(null) }
    var quickPrivacyOpen by remember { mutableStateOf(false) }
    var assuranceRetryNonce by remember { mutableIntStateOf(0) }
    var assuranceEval by remember { mutableStateOf<AssuranceEvaluation?>(null) }

    val requiresGateCheck = session != null && session.isRemote && repository.isSupabaseConfigured

    LaunchedEffect(
        session?.userId,
        session?.accessToken,
        session?.aal,
        isOnline,
        assuranceRetryNonce
    ) {
        assuranceEval = if (session == null) {
            null
        } else if (!requiresGateCheck) {
            AssuranceEvaluation(AssuranceStatus.NO_MFA_ENROLLED, currentAal = "aal1")
        } else {
            repository.evaluateAssuranceState()
        }
    }

    val gatePassed = session == null ||
        !requiresGateCheck ||
        assuranceEval?.status == AssuranceStatus.NO_MFA_ENROLLED ||
        assuranceEval?.status == AssuranceStatus.AAL2_VERIFIED

    LaunchedEffect(isOnline, session?.userId, session?.accessToken, gatePassed) {
        if (isOnline && session != null && gatePassed) {
            repository.startRealtimeIfReady()
        } else {
            repository.stopRealtime()
        }
    }

    LaunchedEffect(isOnline, session?.userId, gatePassed) {
        if (isOnline && session != null && gatePassed) {
            repository.syncFromRemote(session)
            repository.flushPendingMessages()
        }
    }

    DisposableEffect(Unit) {
        onDispose { repository.stopRealtime() }
    }

    LaunchedEffect(session?.userId) {
        if (session == null) {
            notificationManager?.cancelAll()
            notificationManager?.activeConversationId = null
        } else {
            notificationManager?.cancelAll()
        }
    }

    val currentSessionState by rememberUpdatedState(session)
    val currentPrefsState by rememberUpdatedState(prefs)
    val currentGatePassedState by rememberUpdatedState(gatePassed)
    LaunchedEffect(notificationManager, repository) {
        if (notificationManager != null) {
            repository.incomingMessagesFlow.collect { msg ->
                val activeSession = currentSessionState
                val (senderName, muted, archived) = repository.getNotificationMetaForMessage(
                    ownerUserId = msg.ownerUserId,
                    conversationId = msg.conversationId,
                    senderId = msg.senderId
                )
                notificationManager.notifyIncomingMessage(
                    activeUserId = activeSession?.userId,
                    gatePassed = currentGatePassedState,
                    message = msg,
                    senderName = senderName,
                    prefs = currentPrefsState,
                    isConversationMuted = muted,
                    isConversationArchived = archived
                )
            }
        }
    }

    LaunchedEffect(pendingNotificationTarget, session?.userId, gatePassed) {
        val target = pendingNotificationTarget ?: return@LaunchedEffect
        val uid = session?.userId ?: return@LaunchedEffect
        if (!gatePassed) return@LaunchedEffect
        val (convId, targetUserId) = target
        if (targetUserId == null || targetUserId == uid) {
            navController.navigate(ChatDetailRoute(convId)) {
                launchSingleTop = true
            }
        }
        onConsumeNotificationTarget()
    }

    LaunchedEffect(session) {
        if (session == null) {
            quickViewerData = null
            quickPrivacyOpen = false
            navController.navigate(AuthRoute) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    if (session != null && requiresGateCheck) {
        val currentEval = assuranceEval
        when (currentEval?.status) {
            null -> {
                MfaCheckingGate()
                return
            }
            AssuranceStatus.MFA_CHALLENGE_REQUIRED -> {
                MfaChallengeGate(
                    evaluation = currentEval,
                    repository = repository,
                    onShowMessage = onShowMessage
                )
                return
            }
            AssuranceStatus.UNAVAILABLE -> {
                val allowOfflineContinuity = !isOnline && session.mfaGatePassed
                if (!allowOfflineContinuity) {
                    MfaUnavailableGate(
                        errorMessage = currentEval.errorMessage,
                        onRetry = {
                            assuranceEval = null
                            assuranceRetryNonce++
                        },
                        onSignOut = {
                            scope.launch { repository.signOut() }
                        }
                    )
                    return
                }
            }
            AssuranceStatus.NO_MFA_ENROLLED,
            AssuranceStatus.AAL2_VERIFIED -> Unit
        }
    }

    fun handleTabSelect(tab: BottomTab) {
        val target: Any = when (tab) {
            BottomTab.CHATS -> ChatsRoute
            BottomTab.GRINS -> GrinsRoute(openComposer = false)
            BottomTab.SETTINGS -> SettingsHomeRoute
        }
        navController.navigate(target) {
            popUpTo(ChatsRoute) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val startDestination: Any = if (session != null) ChatsRoute else AuthRoute

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable<AuthRoute> {
            AuthScreen(
                repository = repository,
                onShowMessage = onShowMessage,
                onAuthenticated = {
                    navController.navigate(ChatsRoute) {
                        popUpTo(AuthRoute) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable<ChatsRoute> {
            val uid = session?.userId
            if (uid != null) {
                ChatsScreen(
                    userId = uid,
                    repository = repository,
                    prefs = prefs,
                    isOnline = isOnline,
                    unreadTotal = unreadTotal,
                    onOpenChat = { convId ->
                        navController.navigate(ChatDetailRoute(convId))
                    },
                    onOpenSettings = {
                        handleTabSelect(BottomTab.SETTINGS)
                    },
                    onOpenStorageSettings = {
                        navController.navigate(SettingsDetailRoute("storage"))
                    },
                    onOpenAllGrins = { openComposer ->
                        navController.navigate(GrinsRoute(openComposer = openComposer)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenGrinGroup = { idx, groups ->
                        quickViewerData = idx to groups
                    },
                    onOpenGrinPrivacy = {
                        quickPrivacyOpen = true
                    },
                    onSelectTab = ::handleTabSelect,
                    onShowMessage = onShowMessage
                )
            }
        }

        composable<ChatDetailRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<ChatDetailRoute>()
            val uid = session?.userId
            if (uid != null) {
                DisposableEffect(route.conversationId, notificationManager) {
                    notificationManager?.activeConversationId = route.conversationId
                    notificationManager?.cancelConversation(route.conversationId)
                    onDispose {
                        if (notificationManager?.activeConversationId == route.conversationId) {
                            notificationManager.activeConversationId = null
                        }
                    }
                }
                ChatDetailScreen(
                    userId = uid,
                    convId = route.conversationId,
                    repository = repository,
                    prefs = prefs,
                    isOnline = isOnline,
                    onBack = { navController.popBackStack() },
                    onShowMessage = onShowMessage
                )
            }
        }

        composable<GrinsRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<GrinsRoute>()
            val uid = session?.userId
            if (uid != null) {
                GrinsScreen(
                    userId = uid,
                    initialOpenComposer = route.openComposer,
                    repository = repository,
                    isOnline = isOnline,
                    unreadTotal = unreadTotal,
                    onSelectTab = ::handleTabSelect,
                    onShowMessage = onShowMessage
                )
            }
        }

        composable<SettingsHomeRoute> {
            val uid = session?.userId
            if (uid != null) {
                SettingsHomeScreen(
                    userId = uid,
                    repository = repository,
                    unreadTotal = unreadTotal,
                    onOpenSection = { sectionId ->
                        navController.navigate(SettingsDetailRoute(sectionId))
                    },
                    onSelectTab = ::handleTabSelect
                )
            }
        }

        composable<SettingsDetailRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<SettingsDetailRoute>()
            val uid = session?.userId
            if (uid != null) {
                SettingsDetailScreen(
                    sectionId = route.sectionId,
                    userId = uid,
                    prefs = prefs,
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onOpenSection = { targetId ->
                        navController.navigate(SettingsDetailRoute(targetId)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenChat = { convId ->
                        navController.navigate(ChatDetailRoute(convId))
                    },
                    onShowMessage = onShowMessage,
                    onSignedOut = {
                        navController.navigate(AuthRoute) {
                            popUpTo(0) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                )
            }
        }
    }

    val currentUserId = session?.userId
    val viewerPair = quickViewerData
    if (currentUserId != null && gatePassed && viewerPair != null) {
        GrinViewerOverlay(
            userId = currentUserId,
            groups = viewerPair.second,
            startIndex = viewerPair.first,
            repository = repository,
            isOnline = isOnline,
            onShowMessage = onShowMessage,
            onDismiss = { quickViewerData = null }
        )
    }

    if (currentUserId != null && gatePassed && quickPrivacyOpen) {
        GrinPrivacySheet(
            userId = currentUserId,
            repository = repository,
            onShowMessage = onShowMessage,
            onDismiss = { quickPrivacyOpen = false }
        )
    }
}
