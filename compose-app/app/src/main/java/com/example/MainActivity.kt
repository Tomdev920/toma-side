package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.CrashHandler
import com.example.ui.AppScreen
import com.example.ui.SettingsSheet
import com.example.ui.TomaViewModel
import com.example.ui.components.TomaBackground
import com.example.ui.components.TomaBottomBar
import com.example.ui.screens.ActiveCallScreen
import com.example.ui.screens.CallLogScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.IncomingCallScreen
import com.example.ui.screens.SettingsModalSheet
import com.example.ui.screens.MessagesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TasksScreen
import com.example.ui.theme.TomaBg
import com.example.ui.theme.TomaFontState
import com.example.ui.theme.TomaSideTheme
import com.example.ui.theme.TomaText

class MainActivity : ComponentActivity() {
    private val pendingNotificationAction = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashHandler.install(this)
        handleCallIntent(intent)
        enableEdgeToEdge()
        // شريط الحالة فوق كريمي، فلازم أيقونات غامقة (الساعة والواي فاي والبطارية)
        // وإلا تطلع بيضاء على أبيض ومش باينة. نفس الحاجة للـnavigation bar.
        runCatching {
            val c = WindowCompat.getInsetsController(window, window.decorView)
            c.isAppearanceLightStatusBars = true
            c.isAppearanceLightNavigationBars = true
        }
        TomaFontState.name = com.example.data.SettingsStore.fontName(this)
        setContent {
            TomaSideTheme(fontFamily = TomaFontState.family()) {
                TomaSideApp(
                    notificationAction = pendingNotificationAction.value,
                    onConsumeNotificationAction = { pendingNotificationAction.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleCallIntent(intent)
    }

    private fun handleCallIntent(intent: android.content.Intent?) {
        // إشعار «تومة سابلك رسالة» بيفتح قسم الرسايل على طول
        if (intent?.getBooleanExtra("open_messages", false) == true) {
            pendingNotificationAction.value = "messages"
        }
        when (intent?.action) {
            com.example.service.SideService.ACTION_ACCEPT_CALL ->
                pendingNotificationAction.value = "accept"
            com.example.service.SideService.ACTION_DECLINE_CALL ->
                pendingNotificationAction.value = "decline"
        }
    }
}

@Composable
private fun TomaSideApp(
    notificationAction: String?,
    onConsumeNotificationAction: () -> Unit,
    vm: TomaViewModel = viewModel()
) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingCallAction by remember { mutableStateOf<String?>(null) }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        when (pendingCallAction) {
            "answer" -> vm.answerIncoming(hasMicPermission = granted)
            "direct" -> vm.startDirectCall(hasMicPermission = granted)
        }
        pendingCallAction = null
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        vm.toggleReceive()
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun requestOrRunCall(action: String) {
        if (hasMicPermission()) {
            if (action == "answer") vm.answerIncoming(true)
            else vm.startDirectCall(true)
        } else {
            pendingCallAction = action
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun handleToggleReceive() {
        val turningOn = !state.armed
        if (turningOn && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.toggleReceive()
        }
    }

    BackHandler(enabled = state.currentScreen != AppScreen.HOME || state.activeSheet != SettingsSheet.NONE) {
        vm.goBack()
    }

    LaunchedEffect(notificationAction) {
        when (notificationAction) {
            "accept" -> {
                requestOrRunCall("answer")
                onConsumeNotificationAction()
            }
            "decline" -> {
                vm.declineIncoming()
                onConsumeNotificationAction()
            }
            "messages" -> {
                vm.navigate(AppScreen.MESSAGES)
                onConsumeNotificationAction()
            }
        }
    }

    LaunchedEffect(state.snackMessage) {
        val msg = state.snackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        vm.clearSnack()
    }

    val showBottomBar = state.currentScreen == AppScreen.HOME ||
        state.currentScreen == AppScreen.LOG ||
        state.currentScreen == AppScreen.TASKS ||
        state.currentScreen == AppScreen.MESSAGES ||
        state.currentScreen == AppScreen.SETTINGS

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = TomaBg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = TomaText,
                    contentColor = TomaBg,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
            }
        },
        bottomBar = {
            if (showBottomBar) {
                TomaBottomBar(
                    currentScreen = state.currentScreen,
                    onNavigate = { vm.navigate(it) },
                    unreadMessages = state.unreadMessages
                )
            }
        }
    ) { innerPadding ->
        TomaBackground(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                AnimatedContent(
                    targetState = state.currentScreen,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(180))
                    },
                    label = "screen_transition"
                ) { screen ->
                    when (screen) {
                        AppScreen.HOME -> HomeScreen(
                            state = state,
                            onToggleReceive = { handleToggleReceive() },
                            onSimulateCall = { vm.triggerSimulatedIncoming() },
                            onDirectCall = { requestOrRunCall("direct") }
                        )
                        AppScreen.LOG -> CallLogScreen(
                            calls = state.calls,
                            onSimulateCall = { vm.triggerSimulatedIncoming() },
                            onClearAll = { vm.clearCallLog() },
                            onOpenDiagnosticLog = { vm.openSheet(SettingsSheet.LOG_VIEW) }
                        )
                        AppScreen.TASKS -> TasksScreen(
                            tasks = state.serverTasks,
                            calls = state.serverCalls,
                            loading = state.tasksLoading,
                            error = state.tasksError,
                            onRefresh = { vm.refreshTasks() }
                        )
                        AppScreen.MESSAGES -> MessagesScreen(
                            messages = state.messages,
                            onOpen = { vm.openMessage(it.id) },
                            onClearAll = { vm.clearMessages() }
                        )
                        AppScreen.SETTINGS -> SettingsScreen(
                            state = state,
                            onOpenSheet = { vm.openSheet(it) },
                            onToggleAutoAnswer = { vm.setAutoAnswer(it) },
                            onPickFont = { vm.setFont(it) },
                            onTestKeys = { vm.testAllKeys() }
                        )
                        AppScreen.INCOMING -> IncomingCallScreen(
                            reason = state.incomingReason,
                            onAccept = { requestOrRunCall("answer") },
                            onDecline = { vm.declineIncoming() }
                        )
                        AppScreen.ACTIVE_CALL -> ActiveCallScreen(
                            call = state.activeCall,
                            onToggleSpeaker = { vm.toggleSpeaker() },
                            onToggleMute = { vm.toggleMute() },
                            onEndCall = { vm.endActiveCall() }
                        )
                    }
                }
            }
        }
    }

    SettingsModalSheet(
        state = state,
        onDismiss = { vm.closeSheet() },
        onSaveAudio = { vol, voice, vib -> vm.saveAudioSettings(vol, voice, vib) },
        onTestRingtone = { vm.testRingtone() },
        onAddKeys = { vm.addOrReplaceKeys(it) },
        onRemoveKey = { vm.removeKey(it) },
        onResetDroppedKeys = { vm.resetDroppedKeys() },
        onSaveRelay = { url, key, target, device, poll -> vm.saveRelaySettings(url, key, target, device, poll) },
        onCheckRelay = { url, key -> vm.checkRelayHealth(url, key) },
        onClearDiagnosticLog = { vm.clearDiagnosticLog() },
        onRefreshDiagnosticLog = { vm.refreshDiagnosticLog() }
    )
}
