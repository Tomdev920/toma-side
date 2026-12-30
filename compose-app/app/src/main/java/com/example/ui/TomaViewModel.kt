package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BrainClient
import com.example.data.BrainFeed
import com.example.data.CallLogStore
import com.example.data.GeminiProtocol
import com.example.data.KeyPool
import com.example.data.MessageStore
import com.example.data.RelayClient
import com.example.data.SettingsStore
import com.example.data.TLog
import com.example.ui.theme.TomaFontState
import com.example.service.DirectCallService
import com.example.service.RingPlayer
import com.example.service.RingController
import com.example.service.SideService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin

enum class AppScreen {
    HOME,
    LOG,
    TASKS,
    MESSAGES,
    SETTINGS,
    INCOMING,
    ACTIVE_CALL
}

enum class SettingsSheet {
    NONE,
    AUDIO,
    KEYS,
    RELAY,
    LOG_VIEW,
    KEY_TEST_RESULT
}

data class ActiveCallUi(
    val title: String = "تومة",
    val subtitle: String = "بيتكلم...",
    val message: String = "خلصت المهمة، تعالى شوف",
    val elapsedSeconds: Int = 0,
    val talking: Boolean = true,
    val muted: Boolean = false,
    val speakerOn: Boolean = true,
    val isLiveDirect: Boolean = false,
    val relayCallId: String? = null,
    val serverCallId: String = "",
    val audioLevel: Float = 0.65f
)

data class TomaUiState(
    val currentScreen: AppScreen = AppScreen.HOME,
    val armed: Boolean = false,
    val serviceRunning: Boolean = false,
    val serviceStatusText: String = "جاهز يستقبل مكالمات",
    val serviceError: String = "",
    val pollCount: Int = 0,
    val calls: List<CallLogStore.Entry> = emptyList(),
    val volume: Int = 80,
    val voiceName: String = SettingsStore.DEFAULT_VOICE,
    val autoAnswer: Boolean = false,
    val fontName: String = "Cairo",
    val vibrate: Boolean = true,
    val relayUrl: String = SettingsStore.DEFAULT_RELAY,
    val relayKey: String = "",
    val target: String = SettingsStore.DEFAULT_TARGET,
    val device: String = "",
    val pollSeconds: Int = 2,
    val relayCheckResult: String = "",
    val relayChecking: Boolean = false,
    val keys: List<KeyPool.Entry> = emptyList(),
    val keyTesting: Boolean = false,
    val keyTestResult: String = "",
    val diagnosticLog: String = "",
    val activeSheet: SettingsSheet = SettingsSheet.NONE,
    val incomingReason: String = "خلصت المهمة، تعالى شوف",
    val incomingRelayCall: RelayClient.Call? = null,
    val activeCall: ActiveCallUi = ActiveCallUi(),
    val serverTasks: List<BrainFeed.Task> = emptyList(),
    val serverCalls: BrainFeed.Calls = BrainFeed.Calls(),
    val tasksLoading: Boolean = false,
    val tasksError: String = "",
    val messages: List<MessageStore.Entry> = emptyList(),
    val unreadMessages: Int = 0,
    val snackMessage: String? = null
)

class TomaViewModel(app: Application) : AndroidViewModel(app) {
    private val _ui = MutableStateFlow(TomaUiState())
    val ui: StateFlow<TomaUiState> = _ui.asStateFlow()

    private var timerJob: Job? = null
    private var lastHandledRelayCallId: String? = null

    init {
        SettingsStore.load(app)
        refreshFromStores()
        observeServices()
    }

    private fun ctx() = getApplication<Application>()

    private fun observeServices() {
        viewModelScope.launch {
            SideService.state.collect { s ->
                _ui.update { state ->
                    val status = when {
                        s.lastError.isNotEmpty() -> s.lastError
                        s.running && s.lastInfo.isNotEmpty() -> "جاهز يستقبل مكالمات"
                        s.running -> "مستني مكالمة"
                        else -> "جاهز يستقبل مكالمات"
                    }
                    state.copy(
                        serviceRunning = s.running,
                        serviceStatusText = status,
                        serviceError = s.lastError,
                        pollCount = s.pollCount
                    )
                }
                val incoming = s.pendingCall
                if (incoming != null && incoming.id != lastHandledRelayCallId) {
                    lastHandledRelayCallId = incoming.id
                    if (SettingsStore.autoAnswer(ctx())) {
                        answerIncoming(hasMicPermission = true)
                    } else {
                        _ui.update {
                            it.copy(
                                currentScreen = AppScreen.INCOMING,
                                incomingRelayCall = incoming,
                                incomingReason = incoming.briefReason
                                    .ifBlank { incoming.text }
                                    .ifBlank { "خلصت المهمة، تعالى شوف" }
                            )
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            DirectCallService.state.collect { d ->
                if (d.active && _ui.value.activeCall.isLiveDirect) {
                    _ui.update {
                        it.copy(
                            activeCall = it.activeCall.copy(
                                subtitle = d.statusText,
                                talking = d.talking,
                                muted = d.muted,
                                speakerOn = d.speakerOn,
                                audioLevel = d.audioLevel
                            )
                        )
                    }
                    if (d.fileFinished) {
                        endActiveCall()
                    }
                } else if (!d.active &&
                    _ui.value.activeCall.isLiveDirect &&
                    _ui.value.currentScreen == AppScreen.ACTIVE_CALL
                ) {
                    // الخدمة قفلت المكالمة من نفسها (end_call من الموديل أو فشل الاتصال):
                    // الشاشة ترجع للهوم من غير ما نبعت بلاغ تاني — onDestroy بعت البلاغ خلاص.
                    timerJob?.cancel()
                    timerJob = null
                    val dur = _ui.value.activeCall.elapsedSeconds.coerceAtLeast(1)
                    CallLogStore.add(ctx(), "direct", dur, _ui.value.activeCall.message)
                    TLog.line(ctx(), "SIDE", "call-end-screen", "closed-by-service | ${dur}s")
                    _ui.update {
                        it.copy(
                            currentScreen = AppScreen.HOME,
                            activeCall = ActiveCallUi()
                        )
                    }
                }
            }
        }
    }

    fun refreshFromStores() {
        val c = ctx()
        _ui.update {
            it.copy(
                armed = SettingsStore.armed(c),
                calls = CallLogStore.load(c),
                volume = SettingsStore.volume(c),
                voiceName = SettingsStore.voiceName(c),
                autoAnswer = SettingsStore.autoAnswer(c),
                fontName = SettingsStore.fontName(c),
                vibrate = SettingsStore.vibrate(c),
                relayUrl = SettingsStore.relayUrl(c),
                relayKey = SettingsStore.relayKey(c),
                target = SettingsStore.target(c),
                device = SettingsStore.device(c),
                pollSeconds = SettingsStore.pollSeconds(c),
                keys = KeyPool.load(c),
                diagnosticLog = TLog.tail(c, 160)
            )
        }
    }

    fun navigate(screen: AppScreen) {
        if (screen == AppScreen.MESSAGES) {
            _ui.update {
                it.copy(
                    currentScreen = screen,
                    messages = MessageStore.load(ctx()),
                    unreadMessages = MessageStore.unreadCount(ctx())
                )
            }
        } else if (screen == AppScreen.TASKS) {
            _ui.update { it.copy(currentScreen = screen) }
            refreshTasks()
        } else if (screen == AppScreen.LOG) {
            _ui.update { it.copy(currentScreen = screen, calls = CallLogStore.load(ctx())) }
        } else {
            _ui.update { it.copy(currentScreen = screen) }
        }
    }

    /** قراءة بس: مهام السيرفر والمكالمات. كله في ثريد، والشاشة ميعملهاش block. */
    fun refreshTasks() {
        if (_ui.value.tasksLoading) return
        _ui.update { it.copy(tasksLoading = true) }
        viewModelScope.launch {
            val c = ctx()
            val pair = withContext(Dispatchers.IO) {
                Pair(BrainFeed.tasks(c), BrainFeed.callGroups(c))
            }
            val tasks = pair.first
            val calls = pair.second
            val err = if (tasks == null && calls == null) "مش قادر أجيب البيانات" else ""
            TLog.line(
                c, "BRAIN", "tasks-fetch",
                if (err.isEmpty()) {
                    "ok | ${tasks?.size ?: 0} task | sched=${calls?.scheduled?.size ?: 0} " +
                        "queue=${calls?.queue?.size ?: 0} hist=${calls?.history?.size ?: 0}"
                } else "fail"
            )
            _ui.update {
                it.copy(
                    tasksLoading = false,
                    tasksError = err,
                    serverTasks = tasks ?: it.serverTasks,
                    serverCalls = calls ?: it.serverCalls
                )
            }
        }
    }

    fun openMessage(id: String) {
        val c = ctx()
        val next = MessageStore.markRead(c, id)
        _ui.update { it.copy(messages = next, unreadMessages = MessageStore.unreadCount(c)) }
    }

    fun clearMessages() {
        val c = ctx()
        val next = MessageStore.clear(c)
        _ui.update { it.copy(messages = next, unreadMessages = 0) }
        showSnack("اتمسحت الرسايل")
    }

    fun refreshMessages() {
        val c = ctx()
        _ui.update { it.copy(messages = MessageStore.load(c), unreadMessages = MessageStore.unreadCount(c)) }
    }

    fun goBack() {
        when {
            _ui.value.activeSheet != SettingsSheet.NONE -> closeSheet()
            _ui.value.currentScreen == AppScreen.INCOMING -> declineIncoming()
            _ui.value.currentScreen == AppScreen.ACTIVE_CALL -> endActiveCall()
            _ui.value.currentScreen != AppScreen.HOME -> navigate(AppScreen.HOME)
        }
    }

    fun toggleReceive() {
        val c = ctx()
        val next = !_ui.value.armed
        SettingsStore.set(c, "armed", if (next) "1" else "0")
        if (next) {
            SideService.start(c)
            TLog.line(c, "SIDE", "arm-on", "")
            showSnack("اشتغل الاستقبال — مستني مكالمات")
        } else {
            SideService.stop(c)
            TLog.line(c, "SIDE", "arm-off", "")
            showSnack("الاستقبال اتوقف")
        }
        _ui.update { it.copy(armed = next) }
    }

    fun triggerSimulatedIncoming(message: String = "خلصت المهمة، تعالى شوف") {
        val c = ctx()
        TLog.line(c, "SIDE", "self-test-ring", message)
        RingPlayer.start(c, loop = true)
        _ui.update {
            it.copy(
                currentScreen = AppScreen.INCOMING,
                incomingRelayCall = null,
                incomingReason = message
            )
        }
    }

    fun startDirectCall(hasMicPermission: Boolean) {
        val c = ctx()
        val hasKeys = KeyPool.usableCount(c) > 0
        if (!hasKeys) {
            // No keys yet: open the key sheet instead of pretending to call.
            showSnack("محتاج مفتاح جيميني الأول — الصقه هنا")
            _ui.update { it.copy(activeSheet = SettingsSheet.KEYS) }
            return
        }
        val useLive = hasMicPermission && hasKeys
        RingPlayer.stop()
        SideService.clearPendingCall()
        SideService.clearCallNotification(c)
        if (useLive) {
            DirectCallService.start(c, mode = "direct")
        }
        _ui.update {
            it.copy(
                currentScreen = AppScreen.ACTIVE_CALL,
                activeCall = ActiveCallUi(
                    title = "تومة",
                    subtitle = if (useLive) "بيجهّز الاتصال..." else "بيتكلم...",
                    message = "مكالمة مباشرة مع تومة",
                    elapsedSeconds = 0,
                    talking = true,
                    muted = false,
                    speakerOn = true,
                    isLiveDirect = useLive,
                    audioLevel = 0.7f
                )
            )
        }
        startCallTimer(simulateVoice = !useLive)
        if (!hasMicPermission) {
            showSnack("لازم إذن المايك عشان تومة يسمعك")
        }
    }

    fun answerIncoming(hasMicPermission: Boolean) {
        val c = ctx()
        runCatching { RingController.onAnswered(c) }
        val relayCall = _ui.value.incomingRelayCall
        val reason = _ui.value.incomingReason
        RingPlayer.stop()
        SideService.clearPendingCall()
        SideService.clearCallNotification(c)
        if (relayCall != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    RelayClient(SettingsStore.relayUrl(c), SettingsStore.relayKey(c))
                        .state(relayCall.id, "answered", SettingsStore.device(c))
                }
            }
        }
        val isFileCall = relayCall != null && relayCall.mode == "file"
        val canUseService = isFileCall || (hasMicPermission && KeyPool.usableCount(c) > 0)
        if (canUseService) {
            DirectCallService.start(
                c,
                reason = relayCall?.briefReason ?: reason,
                opening = relayCall?.briefOpening.orEmpty(),
                context = relayCall?.briefContext.orEmpty(),
                caller = relayCall?.briefCaller.orEmpty(),
                relayCallId = relayCall?.id.orEmpty(),
                serverCallId = relayCall?.serverCallId.orEmpty(),
                mode = if (isFileCall) "file" else "direct",
                expectedSha = relayCall?.sha.orEmpty()
            )
        }
        _ui.update {
            it.copy(
                currentScreen = AppScreen.ACTIVE_CALL,
                incomingRelayCall = null,
                activeCall = ActiveCallUi(
                    title = "تومة",
                    subtitle = when {
                        isFileCall -> "بينزّل الصوت..."
                        canUseService -> "بيجهّز الاتصال..."
                        else -> "بيتكلم..."
                    },
                    message = reason,
                    elapsedSeconds = 0,
                    talking = true,
                    muted = false,
                    speakerOn = true,
                    isLiveDirect = canUseService,
                    relayCallId = relayCall?.id,
                    serverCallId = relayCall?.serverCallId.orEmpty(),
                    audioLevel = 0.72f
                )
            )
        }
        startCallTimer(simulateVoice = !canUseService)
    }

    fun declineIncoming() {
        val c = ctx()
        val relayCall = _ui.value.incomingRelayCall
        val reason = _ui.value.incomingReason
        // قفل في وش المكالمة وهي بترن: RingController بيسجّل ويعمل محاولة واحدة بعد ٦٠ ثانية
        runCatching { RingController.onDeclined(c, relayCall) }
        RingPlayer.stop()
        SideService.clearPendingCall()
        SideService.clearCallNotification(c)
        if (relayCall != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    RelayClient(SettingsStore.relayUrl(c), SettingsStore.relayKey(c))
                        .state(relayCall.id, "declined", "user-declined")
                }
            }
        }
        val updated = CallLogStore.add(c, "missed", 0, reason)
        val msgs = MessageStore.record(
            c,
            kind = "missed",
            title = "فاتت",
            body = reason,
            callId = relayCall?.id.orEmpty(),
            unread = true
        )
        _ui.update {
            it.copy(
                currentScreen = AppScreen.HOME,
                incomingRelayCall = null,
                calls = updated,
                messages = msgs,
                unreadMessages = msgs.count { it.unread }
            )
        }
        showSnack("اترفضت المكالمة")
    }

    fun endActiveCall() {
        val c = ctx()
        timerJob?.cancel()
        timerJob = null
        val active = _ui.value.activeCall
        if (active.isLiveDirect) {
            DirectCallService.stop(c)
        }
        if (active.relayCallId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val r = runCatching {
                    RelayClient(SettingsStore.relayUrl(c), SettingsStore.relayKey(c))
                        .endState(active.relayCallId, "${active.elapsedSeconds}s")
                }.getOrElse { RelayClient.StateResult(false, "", it.message ?: "error") }
                if (r.ok) {
                    TLog.line(c, "SIDE", "call-end-relay", "sent | state=${r.value} | ${active.relayCallId}")
                } else {
                    TLog.line(
                        c, "SIDE", "call-end-relay",
                        "failed | tried=${r.value} | ${r.detail} | ${active.relayCallId}"
                    )
                }
                // وللسيرفر كمان — المسار اللي بيقرأ منه تومة دلوقتي
                BrainClient.endCall(c, active.message, "ui | ${active.elapsedSeconds}s", active.serverCallId)
            }
        }
        val dur = active.elapsedSeconds.coerceAtLeast(1)
        val kind = if (active.isLiveDirect) "direct" else "sim"
        val updated = CallLogStore.add(c, kind, dur, active.message)
        val msgs = MessageStore.record(
            c,
            kind = "delivered",
            title = "مكالمة نتيجة",
            body = active.message,
            callId = active.relayCallId.orEmpty(),
            seconds = dur,
            unread = false
        )
        _ui.update {
            it.copy(
                currentScreen = AppScreen.HOME,
                calls = updated
            )
        }
        showSnack("انتهت المكالمة • ${formatDuration(dur)}")
    }

    fun toggleMute() {
        val next = !_ui.value.activeCall.muted
        if (_ui.value.activeCall.isLiveDirect) {
            DirectCallService.setMuted(next)
        }
        _ui.update {
            it.copy(
                activeCall = it.activeCall.copy(
                    muted = next,
                    subtitle = if (next) "إنت مكتوم — تومة مش سامعك"
                    else if (it.activeCall.talking) "بيتكلم..." else "بيسمعك..."
                )
            )
        }
    }

    fun toggleSpeaker() {
        val next = !_ui.value.activeCall.speakerOn
        if (_ui.value.activeCall.isLiveDirect) {
            DirectCallService.setSpeaker(ctx(), next)
        }
        _ui.update {
            it.copy(activeCall = it.activeCall.copy(speakerOn = next))
        }
        showSnack(if (next) "السماعة الخارجية شغالة" else "السماعة الخارجية مقفولة")
    }

    private fun startCallTimer(simulateVoice: Boolean) {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            var tickMs = 0L
            while (true) {
                delay(180L)
                tickMs += 180L
                val secs = (tickMs / 1000L).toInt()
                _ui.update { state ->
                    val ac = state.activeCall
                    if (simulateVoice) {
                        val talkingPhase = !ac.muted && ((secs % 7) in 0..4)
                        val waveLevel = if (talkingPhase) {
                            (0.45f + 0.45f * abs(sin(tickMs / 260.0)).toFloat())
                        } else 0.12f
                        state.copy(
                            activeCall = ac.copy(
                                elapsedSeconds = secs,
                                talking = talkingPhase,
                                audioLevel = waveLevel,
                                subtitle = when {
                                    ac.muted -> "إنت مكتوم — تومة مش سامعك"
                                    talkingPhase -> "بيتكلم..."
                                    else -> "بيسمعك..."
                                }
                            )
                        )
                    } else {
                        state.copy(activeCall = ac.copy(elapsedSeconds = secs))
                    }
                }
            }
        }
    }

    // ---- Settings actions ----
    fun openSheet(sheet: SettingsSheet) {
        if (sheet == SettingsSheet.LOG_VIEW) {
            _ui.update { it.copy(activeSheet = sheet, diagnosticLog = TLog.tail(ctx(), 160)) }
        } else {
            _ui.update { it.copy(activeSheet = sheet) }
        }
    }

    fun closeSheet() {
        _ui.update { it.copy(activeSheet = SettingsSheet.NONE) }
    }

    fun setFont(name: String) {
        val c = ctx()
        SettingsStore.set(c, "font_name", name)
        TomaFontState.name = name
        _ui.update { it.copy(fontName = name) }
        showSnack("الخط اتغيّر: $name")
    }

    fun setAutoAnswer(enabled: Boolean) {
        SettingsStore.set(ctx(), "auto_answer", if (enabled) "1" else "0")
        _ui.update { it.copy(autoAnswer = enabled) }
        showSnack(if (enabled) "الاستقبال التلقائي مفعّل" else "الاستقبال التلقائي متوقف")
    }

    fun saveAudioSettings(volume: Int, voice: String, vibrate: Boolean) {
        val c = ctx()
        SettingsStore.set(c, "volume", volume.toString())
        SettingsStore.set(c, "voice_name", voice)
        SettingsStore.set(c, "vibrate", if (vibrate) "1" else "0")
        _ui.update {
            it.copy(volume = volume, voiceName = voice, vibrate = vibrate, activeSheet = SettingsSheet.NONE)
        }
        showSnack("اتحفظت إعدادات الصوت")
    }

    fun testRingtone() {
        RingPlayer.playTestTone(ctx())
        showSnack("بيجرّب صوت الرنة")
    }

    fun saveRelaySettings(url: String, key: String, target: String, device: String, pollSec: Int) {
        val c = ctx()
        val cleanUrl = url.trim().trimEnd('/').ifEmpty { SettingsStore.DEFAULT_RELAY }
        val cleanTarget = target.trim().ifEmpty { SettingsStore.DEFAULT_TARGET }
        val cleanPoll = pollSec.coerceIn(1, 30)
        SettingsStore.set(c, "relay_url", cleanUrl)
        SettingsStore.set(c, "relay_key", key.trim())
        SettingsStore.set(c, "target", cleanTarget)
        SettingsStore.set(c, "device", device.trim())
        SettingsStore.set(c, "poll_seconds", cleanPoll.toString())
        _ui.update {
            it.copy(
                relayUrl = cleanUrl,
                relayKey = key.trim(),
                target = cleanTarget,
                device = device.trim(),
                pollSeconds = cleanPoll,
                activeSheet = SettingsSheet.NONE
            )
        }
        showSnack("اتحفظت إعدادات الريلاي")
    }

    fun checkRelayHealth(url: String, key: String) {
        _ui.update { it.copy(relayChecking = true, relayCheckResult = "") }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    val client = RelayClient(url.trim().trimEnd('/'), key.trim())
                    val json = client.health()
                    val ok = json.optBoolean("ok", true)
                    if (ok) "متصل بنجاح (HTTP 200)" else "رد غير متوقع: ${json.toString().take(60)}"
                } catch (e: Exception) {
                    "فشل الاتصال: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            TLog.line(ctx(), "SIDE", "relay-health", res)
            _ui.update { it.copy(relayChecking = false, relayCheckResult = res) }
        }
    }

    fun addOrReplaceKeys(rawText: String) {
        val parsed = KeyPool.parse(rawText)
        if (parsed.isEmpty()) {
            showSnack("اكتب مفتاح صحيح (20 حرف على الأقل)")
            return
        }
        val merged = (_ui.value.keys + parsed).distinctBy { it.key }
        KeyPool.save(ctx(), merged)
        TLog.line(ctx(), "SIDE", "keys-updated", "count=${merged.size}")
        _ui.update { it.copy(keys = merged) }
        showSnack("اتحفظ ${parsed.size} مفتاح")
    }

    fun removeKey(keyValue: String) {
        val next = _ui.value.keys.filterNot { it.key == keyValue }
        KeyPool.save(ctx(), next)
        _ui.update { it.copy(keys = next) }
    }

    fun resetDroppedKeys() {
        val next = _ui.value.keys.map { it.copy(dropped = false) }
        KeyPool.save(ctx(), next)
        _ui.update { it.copy(keys = next) }
        showSnack("اتفعّلت كل المفاتيح تاني")
    }

    fun testAllKeys() {
        val list = _ui.value.keys
        if (list.isEmpty()) {
            _ui.update {
                it.copy(
                    keyTestResult = "مفيش مفاتيح محفوظة لسه.\nافتح «المفاتيح» وأضف مفتاح جيميني الأول.",
                    activeSheet = SettingsSheet.KEY_TEST_RESULT
                )
            }
            return
        }
        _ui.update {
            it.copy(
                keyTesting = true,
                keyTestResult = "بنجرّب ${list.size} مفتاح دلوقتي...",
                activeSheet = SettingsSheet.KEY_TEST_RESULT
            )
        }
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                buildString {
                    list.forEachIndexed { i, entry ->
                        val live = GeminiProtocol.probeKey(entry.key, "gemini-4-live")
                        val flash = GeminiProtocol.probeKey(entry.key, "gemini-3.5-flash-lite")
                        TLog.line(ctx(), "KEYTEST", entry.label, "live=$live | flash=$flash")
                        append("${i + 1}. ${entry.label} (${entry.masked})\n")
                        append("   Live: $live\n")
                        append("   Flash: $flash\n\n")
                    }
                }.trim()
            }
            _ui.update { it.copy(keyTesting = false, keyTestResult = report) }
        }
    }

    fun clearCallLog() {
        CallLogStore.clear(ctx())
        _ui.update { it.copy(calls = emptyList()) }
        showSnack("اتمسح سجل المكالمات")
    }

    fun clearDiagnosticLog() {
        TLog.clear(ctx())
        _ui.update { it.copy(diagnosticLog = "") }
        showSnack("اتمسح اللوج")
    }

    fun refreshDiagnosticLog() {
        _ui.update { it.copy(diagnosticLog = TLog.tail(ctx(), 160)) }
    }

    fun showSnack(msg: String) {
        _ui.update { it.copy(snackMessage = msg) }
    }

    fun clearSnack() {
        _ui.update { it.copy(snackMessage = null) }
    }

    override fun onCleared() {
        timerJob?.cancel()
        RingPlayer.stop()
        super.onCleared()
    }

    companion object {
        fun formatDuration(sec: Int): String {
            val m = sec / 60
            val s = sec % 60
            return String.format("%02d:%02d", m, s)
        }
    }
}
