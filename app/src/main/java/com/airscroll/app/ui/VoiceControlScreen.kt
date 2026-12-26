package com.airscroll.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airscroll.app.engine.VoiceCommand
import com.airscroll.app.engine.VoiceCommandEngine
import com.airscroll.app.engine.VoiceCommandParser
import com.airscroll.app.engine.VoiceListenStatus
import com.airscroll.app.service.ServiceBus
import com.airscroll.app.service.VoiceControlService
import com.airscroll.app.service.VoiceRuntimeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceControlScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var micPermissionRequested by rememberSaveable { mutableStateOf(false) }
    var pendingLocalTestStart by remember { mutableStateOf(false) }

    // In-app interactive voice test sandbox state
    var videoNumber by remember { mutableIntStateOf(1) }
    var horizontalSlot by remember { mutableIntStateOf(1) } // 0=Kiri, 1=Tengah, 2=Kanan
    var isVideoPlaying by remember { mutableStateOf(true) }
    var lastCommandLabel by remember { mutableStateOf("Belum ada perintah") }

    // Local Activity-bound voice engine for direct in-app testing (independent of background service)
    var isLocalTestActive by remember { mutableStateOf(false) }
    var localListenStatus by remember { mutableStateOf(VoiceListenStatus.IDLE) }
    var localRmsLevel by remember { mutableFloatStateOf(0f) }
    var localHeardSpeech by remember { mutableStateOf("") }
    var localTestError by remember { mutableStateOf<String?>(null) }

    // Dialog state for editing custom voice keywords ("suara tambahan")
    var editingCommand by remember { mutableStateOf<VoiceCommand?>(null) }
    var editingText by remember { mutableStateOf("") }

    val applyTestCommand: (VoiceCommand) -> Unit = remember {
        { command ->
            lastCommandLabel = command.label
            when (command) {
                VoiceCommand.NEXT -> videoNumber++
                VoiceCommand.BACK -> videoNumber = (videoNumber - 1).coerceAtLeast(1)
                VoiceCommand.PAUSE_PLAY -> isVideoPlaying = !isVideoPlaying
                VoiceCommand.SWIPE_RIGHT -> horizontalSlot = (horizontalSlot + 1).coerceAtMost(2)
                VoiceCommand.SWIPE_LEFT -> horizontalSlot = (horizontalSlot - 1).coerceAtLeast(0)
            }
        }
    }

    val dialogParser = remember { VoiceCommandParser(cooldownMs = 0L) }
    LaunchedEffect(uiState.settings.voiceCommands) {
        dialogParser.updatePreferences(uiState.settings.voiceCommands)
    }

    val localVoiceEngine = remember(context) {
        VoiceCommandEngine(
            hostContext = context,
            onStatusChanged = { status ->
                localListenStatus = status
            },
            onRmsLevelChanged = { level ->
                localRmsLevel = level
            },
            onTranscriptHeard = { text ->
                localHeardSpeech = text
            },
            onCommandDetected = { command, matched ->
                localHeardSpeech = matched
                localTestError = null
                ServiceBus.emitTestVoiceCommand(command)
            },
            onError = { message ->
                localTestError = message
            }
        )
    }

    LaunchedEffect(uiState.settings.voiceCommands) {
        localVoiceEngine.updatePreferences(uiState.settings.voiceCommands)
    }

    // Stop local test engine if background VoiceControlService starts
    LaunchedEffect(uiState.voiceRuntimeState) {
        if (uiState.voiceRuntimeState == VoiceRuntimeState.LISTENING && isLocalTestActive) {
            localVoiceEngine.stop()
            isLocalTestActive = false
        }
    }

    // System speech dialog fallback for instant 1-tap verification
    val systemSpeechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val heard = matches?.firstOrNull().orEmpty()
            if (heard.isNotBlank()) {
                localHeardSpeech = heard
                ServiceBus.updateLastHeardSpeech(heard)
            }
            val nowMs = SystemClock.uptimeMillis()
            val matchedCommand = matches?.firstNotNullOfOrNull { candidate ->
                dialogParser.parse(candidate, nowMs)
            }
            if (matchedCommand != null) {
                localTestError = null
                applyTestCommand(matchedCommand)
            } else if (heard.isNotBlank()) {
                localTestError = "Terdengar \"$heard\" — belum cocok dengan kata perintah"
            }
        }
    }

    val startVoiceService: () -> Unit = {
        if (isLocalTestActive) {
            localVoiceEngine.stop()
            isLocalTestActive = false
        }
        viewModel.clearVoiceError()
        VoiceControlService.start(context)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        startVoiceService()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionRequested = true
        viewModel.refreshPermissions(PermissionHelper.checkAll(context))
        if (granted) {
            if (pendingLocalTestStart) {
                pendingLocalTestStart = false
                localTestError = null
                localVoiceEngine.updatePreferences(uiState.settings.voiceCommands)
                localVoiceEngine.start()
                isLocalTestActive = true
            } else {
                val needsNotification = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                if (needsNotification) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startVoiceService()
                }
            }
        } else {
            pendingLocalTestStart = false
            val activity = context as? Activity
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.RECORD_AUDIO
                )
            if (!canAskAgain) {
                PermissionHelper.openAppSettings(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        ServiceBus.testVoiceCommands.collect { command ->
            applyTestCommand(command)
        }
    }

    // While this screen is resumed, voice service routes commands into the in-app test sandbox.
    // Leaving this screen (e.g. opening TikTok/Reels) immediately sends commands to TikTok/Reels!
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions(PermissionHelper.checkAll(context))
        ServiceBus.setVoiceTestMode(true)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        ServiceBus.setVoiceTestMode(false)
        if (isLocalTestActive) {
            localVoiceEngine.stop()
            isLocalTestActive = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            ServiceBus.setVoiceTestMode(false)
            localVoiceEngine.stop()
        }
    }

    val isUsingBackgroundVoice = uiState.voiceRuntimeState == VoiceRuntimeState.LISTENING
    val effectiveStatus = if (isUsingBackgroundVoice) uiState.voiceListenStatus else localListenStatus
    val effectiveRms = if (isUsingBackgroundVoice) uiState.voiceRmsLevel else localRmsLevel
    val effectiveHeard = if (isUsingBackgroundVoice && uiState.lastHeardSpeech.isNotBlank()) {
        uiState.lastHeardSpeech
    } else {
        localHeardSpeech.ifBlank { uiState.lastHeardSpeech }
    }
    val effectiveError = localTestError ?: uiState.voiceErrorMessage

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Kontrol Suara",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Kembali"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Hero Start / Stop Background Voice Control
            VoiceHeroSection(
                voiceState = uiState.voiceRuntimeState,
                listenStatus = uiState.voiceListenStatus,
                errorMessage = uiState.voiceErrorMessage,
                onToggle = {
                    if (uiState.isVoiceActive) {
                        VoiceControlService.stop(context)
                    } else if (PermissionHelper.hasMicrophonePermission(context)) {
                        val needsNotification =
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                        if (needsNotification) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            startVoiceService()
                        }
                    } else {
                        pendingLocalTestStart = false
                        val activity = context as? Activity
                        val permanentlyDenied = micPermissionRequested &&
                            activity != null &&
                            !ActivityCompat.shouldShowRequestPermissionRationale(
                                activity,
                                Manifest.permission.RECORD_AUDIO
                            )
                        if (permanentlyDenied) {
                            PermissionHelper.openAppSettings(context)
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                },
                onResume = {
                    viewModel.clearVoiceError()
                    VoiceControlService.resume(context)
                }
            )

            // Conditional Microphone / Accessibility permission notice
            if (!uiState.permissions.hasMicrophone || !uiState.permissions.hasAccessibility) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        VoicePermissionRow(
                            title = "Mikrofon",
                            subtitle = "Mendengarkan perintah Next, Back, Pause, Kanan, Kiri",
                            isGranted = uiState.permissions.hasMicrophone,
                            actionLabel = "Izinkan",
                            onAction = {
                                pendingLocalTestStart = false
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        VoicePermissionRow(
                            title = "Aksesibilitas",
                            subtitle = "Kirim scroll & jeda ke TikTok / Reels",
                            isGranted = uiState.permissions.hasAccessibility,
                            actionLabel = "Buka",
                            onAction = { PermissionHelper.openAccessibilitySettings(context) }
                        )
                    }
                }
            }

            // In-app Live Voice Test Sandbox with dedicated Start Test + System Dialog Test
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Uji Suara Langsung",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            videoNumber = 1
                            horizontalSlot = 1
                            isVideoPlaying = true
                            lastCommandLabel = "Belum ada perintah"
                            localHeardSpeech = ""
                            localTestError = null
                            ServiceBus.updateLastHeardSpeech("")
                            viewModel.clearVoiceError()
                        }
                    ) {
                        Text(text = "Reset")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val slotName = when (horizontalSlot) {
                            0 -> "Kiri"
                            2 -> "Kanan"
                            else -> "Tengah"
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Video #$videoNumber",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Halaman: $slotName",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isVideoPlaying) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isVideoPlaying) {
                                            Icons.Outlined.PlayCircle
                                        } else {
                                            Icons.Outlined.PauseCircle
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isVideoPlaying) "Diputar" else "Dijeda",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }

                        // Live microphone level bar so user can verify audio input immediately
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Status Mic: ${effectiveStatus.label}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (effectiveStatus == VoiceListenStatus.ERROR) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            LinearProgressIndicator(
                                progress = { effectiveRms },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Text(
                            text = "Aksi terakhir: $lastCommandLabel",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (effectiveHeard.isBlank()) {
                                "Terdengar: - (ucap \"Next\", \"Back\", \"Pause\", \"Kanan\", atau \"Kiri\")"
                            } else {
                                "Terdengar: \"$effectiveHeard\""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Dedicated Test Controls right inside the sandbox
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!isUsingBackgroundVoice) {
                                if (isLocalTestActive) {
                                    FilledTonalButton(
                                        onClick = {
                                            localVoiceEngine.stop()
                                            isLocalTestActive = false
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(text = "Stop Uji")
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            localTestError = null
                                            if (PermissionHelper.hasMicrophonePermission(context)) {
                                                localVoiceEngine.updatePreferences(uiState.settings.voiceCommands)
                                                localVoiceEngine.start()
                                                isLocalTestActive = true
                                            } else {
                                                pendingLocalTestStart = true
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(text = "Mulai Uji Suara")
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    localTestError = null
                                    if (isLocalTestActive) {
                                        localVoiceEngine.stop()
                                        isLocalTestActive = false
                                    }
                                    val dialogIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(
                                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                        )
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                                        putExtra(
                                            RecognizerIntent.EXTRA_PROMPT,
                                            "Ucapkan Next, Back, Pause, Kanan, atau Kiri"
                                        )
                                    }
                                    runCatching {
                                        systemSpeechLauncher.launch(dialogIntent)
                                    }.onFailure {
                                        localTestError = "Dialog pengenalan suara tidak tersedia di perangkat ini"
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(text = "Uji Sekali")
                            }
                        }

                        if (!effectiveError.isNullOrBlank()) {
                            Text(
                                text = effectiveError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            // Voice Commands + Custom Extra Voice Words ("Suara Tambahan") — ALL 5 commands preserved!
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Perintah & Suara Tambahan",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val voicePrefs = uiState.settings.voiceCommands
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        VoiceKeywordRow(
                            title = "Next (Video Berikutnya)",
                            defaultKeywords = "next, lanjut, berikutnya, skip",
                            customPhrase = voicePrefs.customNextPhrase,
                            onEdit = {
                                editingCommand = VoiceCommand.NEXT
                                editingText = voicePrefs.customNextPhrase
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        VoiceKeywordRow(
                            title = "Back (Video Sebelumnya)",
                            defaultKeywords = "back, kembali, sebelumnya, atas",
                            customPhrase = voicePrefs.customBackPhrase,
                            onEdit = {
                                editingCommand = VoiceCommand.BACK
                                editingText = voicePrefs.customBackPhrase
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        VoiceKeywordRow(
                            title = "Pause / Play (Jeda Video)",
                            defaultKeywords = "pause, jeda, berhenti, stop, play",
                            customPhrase = voicePrefs.customPausePhrase,
                            onEdit = {
                                editingCommand = VoiceCommand.PAUSE_PLAY
                                editingText = voicePrefs.customPausePhrase
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        VoiceKeywordRow(
                            title = "Swipe Kanan",
                            defaultKeywords = "kanan, geser kanan, right",
                            customPhrase = voicePrefs.customRightPhrase,
                            onEdit = {
                                editingCommand = VoiceCommand.SWIPE_RIGHT
                                editingText = voicePrefs.customRightPhrase
                            }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        VoiceKeywordRow(
                            title = "Swipe Kiri",
                            defaultKeywords = "kiri, geser kiri, left",
                            customPhrase = voicePrefs.customLeftPhrase,
                            onEdit = {
                                editingCommand = VoiceCommand.SWIPE_LEFT
                                editingText = voicePrefs.customLeftPhrase
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Gestura \u2022 hamdan dev",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )
        }
    }

    val activeCommand = editingCommand
    if (activeCommand != null) {
        AlertDialog(
            onDismissRequest = { editingCommand = null },
            title = {
                Text(text = "Suara Tambahan: ${activeCommand.label}")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Tambahkan kata perintah kustom Anda sendiri (pisahkan dengan koma jika lebih dari satu).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = editingText,
                        onValueChange = { editingText = it },
                        placeholder = { Text(text = "Contoh: gas, pindah") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.onUpdateVoiceCustomPhrase(activeCommand, editingText)
                        editingCommand = null
                    }
                ) {
                    Text(text = "Simpan")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingCommand = null }) {
                    Text(text = "Batal")
                }
            }
        )
    }
}

@Composable
private fun VoiceHeroSection(
    voiceState: VoiceRuntimeState,
    listenStatus: VoiceListenStatus,
    errorMessage: String?,
    onToggle: () -> Unit,
    onResume: () -> Unit
) {
    val isActive = voiceState != VoiceRuntimeState.STOPPED
    val isListening = voiceState == VoiceRuntimeState.LISTENING
    val isPaused = isActive && !isListening

    val containerColor by animateColorAsState(
        targetValue = when {
            isListening -> MaterialTheme.colorScheme.primaryContainer
            isPaused -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "voice_hero_container"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            isListening -> MaterialTheme.colorScheme.onPrimaryContainer
            isPaused -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        },
        label = "voice_hero_content"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val shape = RoundedCornerShape(36.dp)
        Surface(
            modifier = Modifier
                .size(164.dp)
                .clip(shape)
                .clickable(onClick = onToggle),
            shape = shape,
            color = containerColor,
            contentColor = contentColor
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = if (isActive) "Hentikan Kontrol Suara" else "Mulai Kontrol Suara",
                    modifier = Modifier.size(42.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = if (isActive) "Hentikan" else "Mulai",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val statusText = when (voiceState) {
            VoiceRuntimeState.LISTENING -> "Aktif \u2022 ${listenStatus.label}"
            VoiceRuntimeState.PAUSED_USER -> "Kontrol Suara Dijeda"
            VoiceRuntimeState.PAUSED_SCREEN_OFF -> "Dijeda (Layar Mati)"
            VoiceRuntimeState.STOPPED -> "Ketuk Mulai untuk kontrol latar belakang"
        }

        Text(
            text = statusText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isListening) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            textAlign = TextAlign.Center
        )

        if (isPaused) {
            TextButton(onClick = onResume) {
                Text(text = "Lanjutkan")
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun VoicePermissionRow(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isGranted) {
                Icons.Outlined.CheckCircle
            } else {
                Icons.Outlined.RadioButtonUnchecked
            },
            contentDescription = null,
            tint = if (isGranted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (isGranted) {
            Text(
                text = "Aktif",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        } else {
            TextButton(onClick = onAction) {
                Text(text = actionLabel)
            }
        }
    }
}

@Composable
private fun VoiceKeywordRow(
    title: String,
    defaultKeywords: String,
    customPhrase: String,
    onEdit: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Bawaan: $defaultKeywords",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (customPhrase.isNotBlank()) {
                Text(
                    text = "Tambahan: $customPhrase",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        IconButton(onClick = onEdit) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "Tambah kata suara",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
