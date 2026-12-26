package com.airscroll.app.ui

import android.Manifest
import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airscroll.app.data.GestureAction
import com.airscroll.app.engine.CameraHandTracker
import com.airscroll.app.engine.DetectedGesture
import com.airscroll.app.engine.HandGestureType
import com.airscroll.app.engine.HandTrackingOverlayFrame
import com.airscroll.app.service.AirScrollForegroundService
import com.airscroll.app.service.AirScrollRuntimeState
import com.airscroll.app.service.ServiceBus

// Standard MediaPipe 21-point hand skeleton bone pairs
private val HAND_BONE_CONNECTIONS = listOf(
    0 to 1, 1 to 2, 2 to 3, 3 to 4,         // Thumb
    0 to 5, 5 to 6, 6 to 7, 7 to 8,         // Index
    5 to 9, 9 to 10, 10 to 11, 11 to 12,    // Middle
    9 to 13, 13 to 14, 14 to 15, 15 to 16,  // Ring
    13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20 // Pinky & Palm
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdditionalGesturesScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Live interactive test sandbox state
    var videoNumber by remember { mutableIntStateOf(1) }
    var horizontalSlot by remember { mutableIntStateOf(1) }
    var isVideoPlaying by remember { mutableStateOf(true) }
    var lastDetectedText by remember { mutableStateOf("Belum ada gestur terdeteksi") }
    var isPreviewActive by remember { mutableStateOf(false) }
    var resumedBackgroundAfterTest by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    // Action remapper dialog state
    var editingGesture by remember { mutableStateOf<HandGestureType?>(null) }

    // CameraX PreviewView matching FILL_CENTER projection used by HandSkeletonOverlay
    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val applyDetectedGesture: (DetectedGesture) -> Unit = remember {
        { detected ->
            lastDetectedText = "${detected.gesture.title} \u2192 ${detected.action.shortLabel}"
            when (detected.action) {
                GestureAction.SWIPE_UP -> videoNumber++
                GestureAction.SWIPE_DOWN -> videoNumber = (videoNumber - 1).coerceAtLeast(1)
                GestureAction.SWIPE_RIGHT -> horizontalSlot = (horizontalSlot + 1).coerceAtMost(2)
                GestureAction.SWIPE_LEFT -> horizontalSlot = (horizontalSlot - 1).coerceAtLeast(0)
                GestureAction.PAUSE_PLAY -> isVideoPlaying = !isVideoPlaying
                GestureAction.NONE -> Unit
            }
        }
    }

    val localTracker = remember(context) {
        CameraHandTracker(
            context = context,
            onGestureDetected = { detected ->
                ServiceBus.emitTestGesture(detected)
            },
            onCameraInUse = {
                isPreviewActive = false
                localError = "Kamera sedang dipakai aplikasi lain"
            },
            onError = { message ->
                isPreviewActive = false
                localError = message
            }
        )
    }

    val overlayFrame by localTracker.trackingOverlay.collectAsStateWithLifecycle()

    // Keep live test tracker 100% synced with DataStore settings (exact same behavior as background service)
    LaunchedEffect(uiState.settings) {
        localTracker.updateSettings(uiState.settings)
    }

    LaunchedEffect(Unit) {
        ServiceBus.testGestureEvents.collect { detected ->
            applyDetectedGesture(detected)
        }
    }

    val startLivePreviewTest: () -> Unit = {
        localError = null
        // If background service owns the front camera, pause it cleanly during live preview test
        if (ServiceBus.runtimeState.value == AirScrollRuntimeState.RUNNING) {
            resumedBackgroundAfterTest = true
            AirScrollForegroundService.pause(context)
        }
        localTracker.updateSettings(uiState.settings)
        localTracker.start(lifecycleOwner, previewView.surfaceProvider)
        isPreviewActive = true
    }

    val stopLivePreviewTest: () -> Unit = {
        if (isPreviewActive) {
            localTracker.stop()
            isPreviewActive = false
        }
        if (resumedBackgroundAfterTest) {
            resumedBackgroundAfterTest = false
            AirScrollForegroundService.resume(context)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions(PermissionHelper.checkAll(context))
        if (granted) {
            startLivePreviewTest()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions(PermissionHelper.checkAll(context))
        ServiceBus.setGestureTestMode(true)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        ServiceBus.setGestureTestMode(false)
        stopLivePreviewTest()
    }

    DisposableEffect(Unit) {
        onDispose {
            ServiceBus.setGestureTestMode(false)
            if (isPreviewActive) {
                localTracker.stop()
            }
            localTracker.release()
            if (resumedBackgroundAfterTest) {
                resumedBackgroundAfterTest = false
                AirScrollForegroundService.resume(context)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Gestur Jari & Tracking",
                        style = MaterialTheme.typography.titleLarge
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
            // Section 1: Live Camera Preview + 21-Point Real-Time Hand Skeleton Tracking
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Kamera Live & Uji Konsistensi",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(
                        onClick = {
                            videoNumber = 1
                            horizontalSlot = 1
                            isVideoPlaying = true
                            lastDetectedText = "Belum ada gestur terdeteksi"
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Reset")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Camera Preview + Skeleton Canvas (adapts cleanly to Portrait 3:4 & Landscape 4:3)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(if (isLandscape) 4f / 3f else 3f / 4f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF101124)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isPreviewActive) {
                                AndroidView(
                                    factory = { previewView },
                                    modifier = Modifier.fillMaxSize()
                                )
                                HandSkeletonOverlay(
                                    frame = overlayFrame,
                                    modifier = Modifier.fillMaxSize()
                                )

                                // Top-left live tracking badge
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(10.dp),
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xCC141628)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        val dotColor = when {
                                            !overlayFrame.handDetected -> Color(0xFF93C5FD)
                                            !overlayFrame.isSingleFingerPose -> Color(0xFFF59E0B)
                                            overlayFrame.isInCooldown -> Color(0xFFFBBF24)
                                            overlayFrame.isInEntryGrace -> Color(0xFFA78BFA)
                                            else -> Color(0xFF34D399)
                                        }
                                        val badgeLabel = when {
                                            !overlayFrame.handDetected -> "Menunggu jari..."
                                            !overlayFrame.isSingleFingerPose -> "Tutup 4 jari, buka 1 telunjuk"
                                            overlayFrame.isInCooldown -> "Cooldown..."
                                            overlayFrame.isInEntryGrace -> "Menstabilkan 1 jari..."
                                            else -> "1 Jari Aktif \u2022 Siap Scroll"
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                        )
                                        Text(
                                            text = badgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White
                                        )
                                    }
                                }
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(20.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = Color(0xFF2E1065)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.CameraAlt,
                                            contentDescription = null,
                                            tint = Color(0xFFC4B5FD),
                                            modifier = Modifier
                                                .padding(14.dp)
                                                .size(28.dp)
                                        )
                                    }
                                    Text(
                                        text = "Pratinjau Tracking 1 Jari",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White
                                    )
                                    Text(
                                        text = "Buka 1 jari telunjuk & tutup 4 jari lainnya, lalu gerakkan ujung jari telunjuk saja untuk scroll.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFB3B6D4),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        // Mock feed reaction card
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Video #$videoNumber \u2022 $slotName",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lastDetectedText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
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
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isVideoPlaying) {
                                            Icons.Outlined.PlayCircle
                                        } else {
                                            Icons.Outlined.PauseCircle
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (isVideoPlaying) "Putar" else "Jeda",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }

                        // Start / Stop Live Tracking button
                        if (isPreviewActive) {
                            FilledTonalButton(
                                onClick = stopLivePreviewTest,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(text = "Hentikan Kamera Uji")
                            }
                        } else {
                            Button(
                                onClick = {
                                    if (PermissionHelper.hasCameraPermission(context)) {
                                        startLivePreviewTest()
                                    } else {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(text = "Mulai Kamera & Tracking")
                            }
                        }

                        if (!localError.isNullOrBlank()) {
                            Text(
                                text = localError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            // Section 2: Customizable Gesture -> Action Mapping (like Voice Control!)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Atur Aksi Gestur Jari",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = viewModel::onResetGestureMappings) {
                        Text(text = "Reset Default")
                    }
                }

                val mappings = uiState.settings.gestureMappings
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GestureMappingRow(
                            gesture = HandGestureType.MOVE_UP,
                            assignedAction = mappings.onMoveUp,
                            onEdit = { editingGesture = HandGestureType.MOVE_UP }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        GestureMappingRow(
                            gesture = HandGestureType.MOVE_DOWN,
                            assignedAction = mappings.onMoveDown,
                            onEdit = { editingGesture = HandGestureType.MOVE_DOWN }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        GestureMappingRow(
                            gesture = HandGestureType.MOVE_RIGHT,
                            assignedAction = mappings.onMoveRight,
                            onEdit = { editingGesture = HandGestureType.MOVE_RIGHT }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        GestureMappingRow(
                            gesture = HandGestureType.MOVE_LEFT,
                            assignedAction = mappings.onMoveLeft,
                            onEdit = { editingGesture = HandGestureType.MOVE_LEFT }
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        GestureMappingRow(
                            gesture = HandGestureType.INDEX_ONE,
                            assignedAction = mappings.onIndexOne,
                            onEdit = { editingGesture = HandGestureType.INDEX_ONE }
                        )
                    }
                }
            }

            Text(
                text = "Gestura \u2022 hamdan dev",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
        }
    }

    val activeEditGesture = editingGesture
    if (activeEditGesture != null) {
        val currentAction = when (activeEditGesture) {
            HandGestureType.MOVE_UP -> uiState.settings.gestureMappings.onMoveUp
            HandGestureType.MOVE_DOWN -> uiState.settings.gestureMappings.onMoveDown
            HandGestureType.MOVE_RIGHT -> uiState.settings.gestureMappings.onMoveRight
            HandGestureType.MOVE_LEFT -> uiState.settings.gestureMappings.onMoveLeft
            HandGestureType.INDEX_ONE -> uiState.settings.gestureMappings.onIndexOne
        }

        AlertDialog(
            onDismissRequest = { editingGesture = null },
            title = {
                Text(
                    text = activeEditGesture.title,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Pilih aksi yang dijalankan saat gestur ini terdeteksi:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    GestureAction.entries.forEach { actionOption ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    viewModel.onUpdateGestureAction(activeEditGesture, actionOption)
                                    editingGesture = null
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = currentAction == actionOption,
                                onClick = {
                                    viewModel.onUpdateGestureAction(activeEditGesture, actionOption)
                                    editingGesture = null
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = actionOption.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editingGesture = null }) {
                    Text(text = "Tutup")
                }
            }
        )
    }
}

@Composable
private fun HandSkeletonOverlay(
    frame: HandTrackingOverlayFrame,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (!frame.handDetected || frame.landmarks.size < 21) return@Canvas

        val boneColor = if (frame.isSingleFingerPose) {
            Color(0xCC93C5FD) // Soft Blue bones when valid 1-finger pose
        } else {
            Color(0x99F59E0B) // Muted Amber when hand is open / wrong pose
        }
        val jointColor = Color(0xFFFFFFFF)
        val tipRingColor = when {
            !frame.isSingleFingerPose -> Color(0xFFF59E0B)
            frame.isInCooldown -> Color(0xFFFBBF24)
            frame.isInEntryGrace -> Color(0xFFA78BFA)
            else -> Color(0xFF34D399)
        }

        val imgW = frame.imageWidth.coerceAtLeast(1).toFloat()
        val imgH = frame.imageHeight.coerceAtLeast(1).toFloat()

        // Exact FILL_CENTER projection matching PreviewView.ScaleType.FILL_CENTER
        val scale = maxOf(size.width / imgW, size.height / imgH)
        val scaledW = imgW * scale
        val scaledH = imgH * scale
        val offsetX = (size.width - scaledW) * 0.5f
        val offsetY = (size.height - scaledH) * 0.5f

        // Input frame is already upright & selfie-mirrored -> direct projection aligns 1:1
        fun pointOffset(index: Int): Offset {
            val pt = frame.landmarks[index]
            return Offset(
                x = offsetX + (pt.x * scaledW),
                y = offsetY + (pt.y * scaledH)
            )
        }

        // Draw bone connections
        for ((startIdx, endIdx) in HAND_BONE_CONNECTIONS) {
            drawLine(
                color = boneColor,
                start = pointOffset(startIdx),
                end = pointOffset(endIdx),
                strokeWidth = 4f,
                cap = StrokeCap.Round
            )
        }

        // Draw 21 landmark dots
        for (i in 0 until 21) {
            val center = pointOffset(i)
            drawCircle(
                color = Color(0xFF6D28D9),
                radius = 6f,
                center = center
            )
            drawCircle(
                color = jointColor,
                radius = 3.5f,
                center = center
            )
        }

        // Highlight Index Fingertip (Landmark 8) — the active pointer for finger-only scrolling
        val tipOffset = Offset(
            x = offsetX + (frame.tipX * scaledW),
            y = offsetY + (frame.tipY * scaledH)
        )
        drawCircle(
            color = tipRingColor.copy(alpha = 0.30f),
            radius = 24f,
            center = tipOffset
        )
        drawCircle(
            color = tipRingColor,
            radius = 13f,
            center = tipOffset,
            style = Stroke(width = 4.5f)
        )
    }
}

@Composable
private fun GestureMappingRow(
    gesture: HandGestureType,
    assignedAction: GestureAction,
    onEdit: () -> Unit
) {
    val isActive = assignedAction != GestureAction.NONE
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = gesture.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = gesture.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
        ) {
            Text(
                text = assignedAction.shortLabel,
                style = MaterialTheme.typography.labelMedium,
                color = if (isActive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Outlined.Edit,
            contentDescription = "Ubah aksi",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}
