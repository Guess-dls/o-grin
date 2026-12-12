package com.ogrin.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import com.ogrin.app.data.model.UserPreferences
import com.ogrin.app.notifications.OGrinNotificationManager
import com.ogrin.app.ui.navigation.OGrinNavGraph
import com.ogrin.app.ui.theme.OGrinTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingNotifTarget by mutableStateOf<Pair<String, String?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        extractNotificationTarget(intent)

        val app = application as OGrinApp
        val repository = app.repository
        val notificationManager = app.notificationManager

        setContent {
            val session by repository.sessionFlow.collectAsState(initial = null)
            val isOnline by repository.isOnlineFlow.collectAsState(initial = true)
            val prefs by remember(session?.userId) {
                val uid = session?.userId
                if (uid != null) repository.observePreferences(uid) else flowOf(UserPreferences())
            }.collectAsState(initial = UserPreferences())
            val unreadMap by remember(session?.userId) {
                val uid = session?.userId
                if (uid != null) repository.observeUnreadCounts(uid) else flowOf(emptyMap())
            }.collectAsState(initial = emptyMap())

            val unreadTotal = remember(unreadMap) { unreadMap.values.sum() }
            val navController = rememberNavController()
            val snackbarHostState = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()

            OGrinTheme(prefs = prefs) {
                Box(modifier = Modifier.fillMaxSize()) {
                    OGrinNavGraph(
                        navController = navController,
                        session = session,
                        prefs = prefs,
                        isOnline = isOnline,
                        unreadTotal = unreadTotal,
                        repository = repository,
                        notificationManager = notificationManager,
                        pendingNotificationTarget = pendingNotifTarget,
                        onConsumeNotificationTarget = { pendingNotifTarget = null },
                        onShowMessage = { msg ->
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(msg)
                            }
                        }
                    )
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(bottom = 72.dp, start = 16.dp, end = 16.dp)
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractNotificationTarget(intent)
    }

    private fun extractNotificationTarget(intent: Intent?) {
        val convId = intent?.getStringExtra(OGrinNotificationManager.EXTRA_CONVERSATION_ID)?.takeIf { it.isNotBlank() }
        val targetUserId = intent?.getStringExtra(OGrinNotificationManager.EXTRA_TARGET_USER_ID)?.takeIf { it.isNotBlank() }
        if (convId != null) {
            pendingNotifTarget = convId to targetUserId
        }
    }
}
