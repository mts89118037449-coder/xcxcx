package com.questhorror

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.questhorror.data.LocalStorage
import com.questhorror.device.DeviceTorch
import com.questhorror.engine.MechanicsBank
import com.questhorror.data.ScenarioRepository
import com.questhorror.engine.GameSessionController
import com.questhorror.engine.QuestGenerator
import com.questhorror.model.GameState
import com.questhorror.model.PartySettings
import com.questhorror.model.Player
import com.questhorror.model.QuestPoint
import com.questhorror.model.Role
import com.questhorror.sensor.HorrorSensorController
import com.questhorror.sound.HorrorAudioController
import com.questhorror.sound.ScareDirector
import com.questhorror.ui.screens.FinaleScreen
import com.questhorror.ui.screens.GameScreen
import com.questhorror.ui.screens.HomeScreen
import com.questhorror.ui.screens.OnboardingWizardScreen
import com.questhorror.ui.screens.PartySetupScreen
import com.questhorror.ui.screens.PlayersScreen
import com.questhorror.ui.screens.PointsScreen
import com.questhorror.ui.screens.ScenariosScreen
import com.questhorror.ui.screens.StatsScreen
import com.questhorror.ui.theme.QuestHorrorTheme
import com.questhorror.voice.MuseNarrator
import com.questhorror.voice.QuestVoiceEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Точка входа Quest Horror v1.0.0:
 *  - плавные киношные переходы между 9 экранами (AnimatedContent fade 240 мс);
 *  - жёсткий гейт RECORD_AUDIO перед записью голоса и стартом партии;
 *  - каталог всех 60 сценариев со входом «Найденный телефон», мастер новых квартир, хроника ночей;
 *  - 27 реальных аудиоассетов, офлайн Vosk, Muse TTS с кэшем и AudioFocus.
 */
class MainActivity : ComponentActivity() {

    private enum class Screen { HOME, ONBOARDING, SCENARIOS, STATS, PLAYERS, POINTS, PARTY_SETUP, SETTINGS, GAME, FINALE }

    private lateinit var storage: LocalStorage
    private lateinit var voiceEngine: QuestVoiceEngine
    private lateinit var narrator: MuseNarrator
    private lateinit var audioScares: HorrorAudioController
    private lateinit var sensorMonitor: HorrorSensorController
    private lateinit var controller: GameSessionController
    private lateinit var torch: DeviceTorch

    private val micPermissionFlow = MutableStateFlow(false)
    private var pendingMicAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(Color.BLACK)
        )

        storage = LocalStorage(this)
        voiceEngine = QuestVoiceEngine(this)
        narrator = MuseNarrator(this)
        audioScares = HorrorAudioController(this)
        sensorMonitor = HorrorSensorController(this)
        torch = DeviceTorch(this)
        refreshMicPermission()

        controller = GameSessionController(
            voiceEngine = voiceEngine,
            narrator = narrator,
            audioScares = audioScares,
            scareDirector = ScareDirector(),
            sensorMonitor = sensorMonitor,
            ritualCountdownSeconds = 10,
            onStatePersist = { state -> persistSession(state) },
            onFinished = { state, record ->
                storage.clearSession()
                storage.addUsedContentIds(state.usedContentIds)
                storage.addPartyRecord(record)
            }
        )
        controller.torchBlink = { code -> torch.blinkCode(code, MechanicsBank.flashSequence(code)) }
        voiceEngine.onRmsChanged = { controller.updateMicRms(it) }
        voiceEngine.onPartialText = { controller.updatePartialText(it) }

        val scenarios = ScenarioRepository.loadFromAssets(this)

        setContent {
            QuestHorrorTheme {
                val scope = rememberCoroutineScope()
                val gameUi by controller.uiState.collectAsState()
                val hasMicPermission by micPermissionFlow.collectAsState()

                var screen by remember { mutableStateOf(Screen.HOME) }
                var players by remember { mutableStateOf(storage.loadPlayers()) }
                var points by remember { mutableStateOf(storage.loadPoints()) }
                var settings by remember { mutableStateOf(storage.loadSettings()) }
                var history by remember { mutableStateOf(storage.loadHistory()) }
                var progress by remember { mutableStateOf(storage.loadScenarioProgress()) }
                var onboardingDone by remember { mutableStateOf(storage.isOnboardingCompleted()) }
                var hasSavedSession by remember { mutableStateOf(storage.loadSavedSession() != null) }
                var modelStatus by remember { mutableStateOf("Загрузка модели…") }
                var modelReady by remember { mutableStateOf(false) }

                val micLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    micPermissionFlow.value = granted
                    val action = pendingMicAction
                    pendingMicAction = null
                    if (granted && action != null) action()
                }

                fun requireMicAndRun(action: () -> Unit) {
                    refreshMicPermission()
                    if (micPermissionFlow.value) action()
                    else {
                        pendingMicAction = action
                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }

                fun openAppSettings() {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        })
                    }
                }

                fun refreshArchive() {
                    history = storage.loadHistory()
                    progress = storage.loadScenarioProgress()
                }

                LaunchedEffect(Unit) {
                    refreshMicPermission()
                    launch { audioScares.warmUp() }
                    launch {
                        modelReady = voiceEngine.ensureModelReady { status -> modelStatus = status }
                    }
                }

                LaunchedEffect(gameUi.phase) {
                    if (gameUi.phase == GameSessionController.Phase.FINALE && screen == Screen.GAME) {
                        hasSavedSession = false
                        refreshArchive()
                        screen = Screen.FINALE
                    }
                }

                fun startParty(scenarioIdOverride: String? = settings.scenarioId, customSeed: Long? = null) {
                    requireMicAndRun {
                        val seed = customSeed ?: settings.customSeed ?: System.currentTimeMillis()
                        val partyPlayers = players.map { it.copy() }
                        val playedIds = progress.keys
                        val unplayed = scenarios.map { it.id }.filter { it !in playedIds }.toSet()
                        val effectiveSettings = settings.copy(scenarioId = scenarioIdOverride)
                        val state = QuestGenerator(seed).generate(
                            scenarios = scenarios,
                            players = partyPlayers,
                            points = points,
                            settings = effectiveSettings,
                            unplayedScenarioIds = if (scenarioIdOverride == null) unplayed else emptySet(),
                            previouslyUsedIds = storage.loadUsedContentIds(),
                            lastNightMemory = storage.loadLastNightMemory()
                        )
                        storage.saveSettings(effectiveSettings)
                        settings = effectiveSettings
                        screen = Screen.GAME
                        controller.start(state, scope)
                        hasSavedSession = true
                    }
                }

                fun continueParty() {
                    requireMicAndRun {
                        val saved = storage.loadSavedSession() ?: return@requireMicAndRun
                        val activePlayers = saved.playerIds.mapNotNull { id -> players.firstOrNull { it.id == id }?.copy() }
                            .ifEmpty { players.map { it.copy() } }
                        val activePoints = saved.pointIds.mapNotNull { id -> points.firstOrNull { it.id == id } }
                            .ifEmpty { points }
                        if (activePlayers.isEmpty() || activePoints.isEmpty()) return@requireMicAndRun

                        val state = QuestGenerator(saved.seed).generate(
                            scenarios = scenarios,
                            players = activePlayers,
                            points = activePoints,
                            settings = saved.settings.copy(scenarioId = saved.scenarioId)
                        )
                        state.chapter = saved.chapter.coerceIn(0, (state.tasks.size - 1).coerceAtLeast(0))
                        state.fearLevel = saved.fearLevel
                        state.strangerEvents = saved.strangerEvents
                        state.choices.addAll(saved.choices)
                        state.players.forEach { p ->
                            saved.roles[p.id]?.let { r -> runCatching { Role.valueOf(r) }.getOrNull()?.let { p.role = it } }
                            p.mistakes = saved.mistakes[p.id] ?: 0
                            p.violations = saved.violations[p.id] ?: 0
                            p.trust = saved.trust[p.id] ?: 0
                        }
                        screen = Screen.GAME
                        controller.start(state, scope)
                    }
                }

                fun testSoundAndVoice() {
                    scope.launch {
                        audioScares.updateSettings(settings)
                        narrator.updateVolumeLimit(settings.volumeLimitPercent)
                        audioScares.playSoundTest()
                        narrator.speak("Я уже слушаю. Выключите свет, когда будете готовы.", whisper = true, fearLevel = 2)
                    }
                }

                AnimatedContent(
                    targetState = screen,
                    transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(220)) },
                    label = "screen_fade"
                ) { target ->
                    when (target) {
                        Screen.HOME -> HomeScreen(
                            modelStatus = modelStatus,
                            modelReady = modelReady,
                            hasMicPermission = hasMicPermission,
                            playersCount = players.size,
                            enrolledCount = players.count { it.hasVoiceProfile },
                            pointsCount = points.size,
                            playedScenariosCount = progress.size,
                            totalScenariosCount = scenarios.size,
                            hasSavedSession = hasSavedSession,
                            showOnboardingPrompt = !onboardingDone && players.isEmpty(),
                            onRequestMicPermission = { requireMicAndRun {} },
                            onNewGame = { screen = Screen.PARTY_SETUP },
                            onContinue = { continueParty() },
                            onOpenOnboarding = { screen = Screen.ONBOARDING },
                            onOpenScenarios = { screen = Screen.SCENARIOS },
                            onOpenStats = { refreshArchive(); screen = Screen.STATS },
                            onOpenPlayers = { screen = Screen.PLAYERS },
                            onOpenPoints = { screen = Screen.POINTS },
                            onOpenSettings = { screen = Screen.SETTINGS }
                        )

                        Screen.ONBOARDING -> OnboardingWizardScreen(
                            hasMicPermission = hasMicPermission,
                            modelStatus = modelStatus,
                            points = points,
                            players = players,
                            onRequestMic = { requireMicAndRun {} },
                            onOpenPoints = { screen = Screen.POINTS },
                            onOpenPlayers = { screen = Screen.PLAYERS },
                            onTestSound = { testSoundAndVoice() },
                            onCompleteAndStart = {
                                storage.setOnboardingCompleted(true)
                                onboardingDone = true
                                screen = Screen.PARTY_SETUP
                            },
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.SCENARIOS -> ScenariosScreen(
                            scenarios = scenarios,
                            selectedScenarioId = settings.scenarioId,
                            progress = progress,
                            onSelectScenario = { id ->
                                val updated = settings.copy(scenarioId = id)
                                settings = updated
                                storage.saveSettings(updated)
                                screen = Screen.PARTY_SETUP
                            },
                            onPickRandomUnplayed = {
                                val updated = settings.copy(scenarioId = null)
                                settings = updated
                                storage.saveSettings(updated)
                                screen = Screen.PARTY_SETUP
                            },
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.STATS -> StatsScreen(
                            history = history,
                            totalScenarios = scenarios.size,
                            onReplaySeed = { sid, seed -> startParty(sid, seed) },
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.PLAYERS -> PlayersScreen(
                            players = players,
                            voiceEngine = voiceEngine,
                            hasMicPermission = hasMicPermission,
                            onRequestMicPermission = { after -> requireMicAndRun(after) },
                            onOpenAppSettings = { openAppSettings() },
                            onSavePlayers = { updated: List<Player> ->
                                players = updated
                                storage.savePlayers(updated)
                            },
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.POINTS -> PointsScreen(
                            points = points,
                            onSavePoints = { updated: List<QuestPoint> ->
                                points = updated
                                storage.savePoints(updated)
                            },
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.PARTY_SETUP -> PartySetupScreen(
                            settings = settings,
                            scenarios = scenarios,
                            players = players,
                            points = points,
                            hasMicPermission = hasMicPermission,
                            showStartButton = true,
                            onSettingsChange = { updated: PartySettings ->
                                settings = updated
                                storage.saveSettings(updated)
                            },
                            onRequestMicPermission = { requireMicAndRun {} },
                            onTestSound = { testSoundAndVoice() },
                            onOpenPlayers = { screen = Screen.PLAYERS },
                            onOpenPoints = { screen = Screen.POINTS },
                            onStartGame = { startParty() },
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.SETTINGS -> PartySetupScreen(
                            settings = settings,
                            scenarios = scenarios,
                            players = players,
                            points = points,
                            hasMicPermission = hasMicPermission,
                            showStartButton = false,
                            onSettingsChange = { updated: PartySettings ->
                                settings = updated
                                storage.saveSettings(updated)
                            },
                            onRequestMicPermission = { requireMicAndRun {} },
                            onTestSound = { testSoundAndVoice() },
                            onOpenPlayers = { screen = Screen.PLAYERS },
                            onOpenPoints = { screen = Screen.POINTS },
                            onStartGame = {},
                            onBack = { screen = Screen.HOME }
                        )

                        Screen.GAME -> GameScreen(
                            ui = gameUi,
                            onUnlockFoundPhone = { controller.unlockFoundPhone() },
                            onSubmitPin = { code -> controller.submitPinCode(code) },
                            onAnswerCall = { accepted -> controller.answerIncomingCall(accepted) },
                            onReplayAudioPuzzle = { controller.replayAudioPuzzle(scope) },
                            onConfirmEarpieceManual = { controller.confirmEarpieceManual() },
                            onConfirmSensorManual = { controller.confirmSensorManual() },
                            onPhotoResult = { luma, age -> controller.submitPhotoResult(luma, age) },
                            onQrCode = { code -> controller.submitQrCode(code) },
                            onConfirmMechanic = { ok -> controller.confirmMechanic(ok) },
                            onPause = { controller.pause() },
                            onResume = { controller.resume() },
                            onEmergencyStop = { controller.emergencyStop(notify = true) },
                            onManualSubmit = { pid, text -> controller.submitManualFallback(pid, text) },
                            onExitToMenu = {
                                controller.emergencyStop(notify = false)
                                hasSavedSession = storage.loadSavedSession() != null
                                screen = Screen.HOME
                            }
                        )

                        Screen.FINALE -> FinaleScreen(
                            ui = gameUi,
                            onPlayAgain = { startParty(settings.scenarioId, System.currentTimeMillis()) },
                            onBackToMenu = {
                                controller.emergencyStop(notify = false)
                                hasSavedSession = false
                                screen = Screen.HOME
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshMicPermission()
    }

    private fun refreshMicPermission() {
        micPermissionFlow.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun persistSession(state: GameState) {
        if (state.isCompleted) {
            storage.clearSession()
            return
        }
        storage.saveSession(
            LocalStorage.SavedSession(
                seed = state.seed,
                scenarioId = state.scenario.id,
                chapter = state.chapter,
                fearLevel = state.fearLevel,
                playerIds = state.players.map { it.id },
                pointIds = state.tasks.map { it.point.id }.distinct(),
                settings = state.settings,
                roles = state.players.mapNotNull { p -> p.role?.let { p.id to it.name } }.toMap(),
                mistakes = state.players.associate { it.id to it.mistakes },
                violations = state.players.associate { it.id to it.violations },
                trust = state.players.associate { it.id to it.trust },
                choices = state.choices.toList(),
                strangerEvents = state.strangerEvents
            )
        )
    }

    override fun onDestroy() {
        controller.emergencyStop(notify = false)
        sensorMonitor.cancel()
        audioScares.release()
        voiceEngine.release()
        narrator.release()
        super.onDestroy()
    }
}
