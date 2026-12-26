package com.airscroll.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airscroll.app.data.AirScrollSettings
import com.airscroll.app.engine.TrackingPowerState
import com.airscroll.app.service.AirScrollForegroundService
import com.airscroll.app.service.AirScrollRuntimeState
import com.airscroll.app.service.VoiceRuntimeState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onOpenAdditionalGestures: () -> Unit,
    onOpenVoiceControl: () -> Unit,
    onOpenTutorial: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var cameraPermissionRequested by rememberSaveable { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraPermissionRequested = true
        viewModel.refreshPermissions(PermissionHelper.checkAll(context))
        if (!granted) {
            val activity = context as? Activity
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.CAMERA
                )
            if (!canAskAgain) {
                PermissionHelper.openAppSettings(context)
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        AirScrollForegroundService.start(context)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val checked = PermissionHelper.checkAll(context)
        viewModel.refreshPermissions(checked)
        if (!checked.canStartService && uiState.isServiceActive) {
            AirScrollForegroundService.stop(context)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Gestura",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "Hands-Free",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenTutorial) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = "Tutorial Penggunaan",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = { viewModel.setSettingsSheetOpen(true) }) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "Pengaturan"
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
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Modern Royal Violet & Soft Blue Hero Control Card
            HeroControlCard(
                runtimeState = uiState.runtimeState,
                powerState = uiState.powerState,
                canStart = uiState.permissions.canStartService,
                settings = uiState.settings,
                errorMessage = uiState.errorMessage,
                onToggle = {
                    if (uiState.isServiceActive) {
                        AirScrollForegroundService.stop(context)
                    } else if (uiState.permissions.canStartService) {
                        viewModel.clearError()
                        val needsNotificationPermission =
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                        if (needsNotificationPermission) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            AirScrollForegroundService.start(context)
                        }
                    }
                },
                onResume = {
                    viewModel.clearError()
                    AirScrollForegroundService.resume(context)
                },
                onOpenSettings = { viewModel.setSettingsSheetOpen(true) }
            )

            // Conditional Permission Checklist
            if (!uiState.permissions.allGranted) {
                PermissionChecklistSection(
                    permissions = uiState.permissions,
                    onRequestCamera = {
                        val activity = context as? Activity
                        val permanentlyDenied = cameraPermissionRequested &&
                            activity != null &&
                            !ActivityCompat.shouldShowRequestPermissionRationale(
                                activity,
                                Manifest.permission.CAMERA
                            )
                        if (permanentlyDenied) {
                            PermissionHelper.openAppSettings(context)
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    onOpenAccessibility = {
                        PermissionHelper.openAccessibilitySettings(context)
                    },
                    onOpenOverlay = {
                        PermissionHelper.openOverlaySettings(context)
                    }
                )
            }

            // Feature Hub (Gestur Kamera, Kontrol Suara, Tutorial Penggunaan)
            FeatureHubSection(
                activeGesturesCount = uiState.settings.gestureMappings.activeCount,
                voiceState = uiState.voiceRuntimeState,
                onOpenAdditionalGestures = onOpenAdditionalGestures,
                onOpenVoiceControl = onOpenVoiceControl,
                onOpenTutorial = onOpenTutorial
            )

            // Coming Soon Section
            ComingSoonSection()

            // Clean watermark footer
            Text(
                text = "Gestura \u2022 hamdan dev",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 12.dp)
            )
        }
    }

    if (uiState.isSettingsSheetOpen) {
        SettingsSheet(
            settings = uiState.settings,
            onDismiss = { viewModel.setSettingsSheetOpen(false) },
            onSensitivityChange = viewModel::onSensitivityChange,
            onCooldownChange = viewModel::onCooldownChange,
            onSwipeSpeedChange = viewModel::onSwipeSpeedChange,
            onFloatingDotToggle = viewModel::onFloatingDotToggle
        )
    }
}

@Composable
private fun HeroControlCard(
    runtimeState: AirScrollRuntimeState,
    powerState: TrackingPowerState,
    canStart: Boolean,
    settings: AirScrollSettings,
    errorMessage: String?,
    onToggle: () -> Unit,
    onResume: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isActive = runtimeState != AirScrollRuntimeState.STOPPED
    val isRunning = runtimeState == AirScrollRuntimeState.RUNNING
    val isPaused = isActive && !isRunning

    val heroBrush = if (isRunning) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF5B21B6), // Deep Royal Violet
                Color(0xFF2563EB)  // Soft Vivid Blue
            )
        )
    } else if (isPaused) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF3730A3),
                Color(0xFF1D4ED8)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.surfaceContainerLow,
                MaterialTheme.colorScheme.surfaceContainer
            )
        )
    }

    val textColor by animateColorAsState(
        targetValue = if (isActive) Color.White else MaterialTheme.colorScheme.onSurface,
        label = "hero_text_color"
    )
    val subTextColor by animateColorAsState(
        targetValue = if (isActive) Color(0xFFE0E7FF) else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "hero_subtext_color"
    )

    val statusText = when (runtimeState) {
        AirScrollRuntimeState.RUNNING -> when (powerState) {
            TrackingPowerState.ACTIVE -> "Aktif \u2022 Tangan Terdeteksi"
            TrackingPowerState.THERMAL_LOW -> "Aktif \u2022 Mode Hemat Suhu"
            TrackingPowerState.IDLE, TrackingPowerState.PAUSED -> "Aktif \u2022 Menunggu Gestur"
        }

        AirScrollRuntimeState.PAUSED_USER -> "Dijeda oleh Pengguna"
        AirScrollRuntimeState.PAUSED_SCREEN_OFF -> "Dijeda (Layar Mati)"
        AirScrollRuntimeState.PAUSED_CAMERA_IN_USE -> "Dijeda (Kamera Dipakai App Lain)"
        AirScrollRuntimeState.STOPPED -> if (!canStart) {
            "Lengkapi izin Kamera & Aksesibilitas dulu"
        } else {
            "Siap kontrol TikTok, Reels & Shorts"
        }
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = Color.Transparent,
        border = if (!isActive) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(heroBrush, shape = RoundedCornerShape(28.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Status Pill
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isActive) {
                    Color.White.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    val dotColor = when {
                        isRunning && powerState == TrackingPowerState.ACTIVE -> Color(0xFF34D399)
                        isRunning -> Color(0xFF93C5FD)
                        isPaused -> Color(0xFFFBBF24)
                        canStart -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.outline
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isActive) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // Primary Squircle Start / Stop Action Button
            val buttonShape = RoundedCornerShape(32.dp)
            Surface(
                modifier = Modifier
                    .size(154.dp)
                    .clip(buttonShape)
                    .clickable(enabled = canStart || isActive, onClick = onToggle),
                shape = buttonShape,
                color = if (isActive) {
                    Color.White.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                contentColor = Color.White,
                border = if (isActive) BorderStroke(1.5.dp, Color.White.copy(alpha = 0.35f)) else null
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.PanTool,
                        contentDescription = if (isActive) "Hentikan Gestura" else "Mulai Gestura",
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (isActive) "Hentikan" else "Mulai",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (isPaused) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.2f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onResume)
                ) {
                    Text(
                        text = "Lanjutkan Sekarang",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isActive) Color(0xFFFECACA) else MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }

            // 3-Column Quick Settings Strip (tappable to open SettingsSheet)
            val cooldownFormatted = String.format(Locale.US, "%.1fs", settings.cooldownMs / 1000f)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenSettings),
                shape = RoundedCornerShape(16.dp),
                color = if (isActive) {
                    Color.Black.copy(alpha = 0.20f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HeroStatItem(
                        label = "Kecepatan",
                        value = settings.swipeSpeed.label,
                        valueColor = textColor,
                        labelColor = subTextColor
                    )
                    HeroStatItem(
                        label = "Jeda",
                        value = cooldownFormatted,
                        valueColor = textColor,
                        labelColor = subTextColor
                    )
                    HeroStatItem(
                        label = "Sensitivitas",
                        value = settings.sensitivityLabel,
                        valueColor = textColor,
                        labelColor = subTextColor
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStatItem(
    label: String,
    value: String,
    valueColor: Color,
    labelColor: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = valueColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = labelColor
        )
    }
}

@Composable
private fun PermissionChecklistSection(
    permissions: PermissionState,
    onRequestCamera: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit
) {
    val grantedCount = listOf(
        permissions.hasCamera,
        permissions.hasAccessibility,
        permissions.hasOverlay
    ).count { it }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Izin Diperlukan",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "$grantedCount/3 Aktif",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                PermissionRow(
                    title = "Kamera",
                    subtitle = "Tracking gestur tangan via kamera depan",
                    isGranted = permissions.hasCamera,
                    actionLabel = "Izinkan",
                    onAction = onRequestCamera
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                PermissionRow(
                    title = "Aksesibilitas",
                    subtitle = "Kirim gestur scroll ke TikTok / Reels",
                    isGranted = permissions.hasAccessibility,
                    actionLabel = "Buka",
                    onAction = onOpenAccessibility
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                PermissionRow(
                    title = "Overlay",
                    subtitle = "Tampilkan indikator mengambang Gestura",
                    isGranted = permissions.hasOverlay,
                    actionLabel = "Buka",
                    onAction = onOpenOverlay
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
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
                MaterialTheme.colorScheme.tertiary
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
                color = MaterialTheme.colorScheme.tertiary,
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
private fun FeatureHubSection(
    activeGesturesCount: Int,
    voiceState: VoiceRuntimeState,
    onOpenAdditionalGestures: () -> Unit,
    onOpenVoiceControl: () -> Unit,
    onOpenTutorial: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Menu & Kontrol",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                FeatureNavigationRow(
                    icon = Icons.Outlined.Gesture,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    title = "Gestur Kamera & Tracking",
                    subtitle = "$activeGesturesCount gestur aktif \u2022 Atur aksi & uji kamera live",
                    badgeText = null,
                    onClick = onOpenAdditionalGestures
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                val voiceSubtitle = when (voiceState) {
                    VoiceRuntimeState.LISTENING -> "Aktif \u2022 Mendengarkan perintah suara"
                    VoiceRuntimeState.PAUSED_USER,
                    VoiceRuntimeState.PAUSED_SCREEN_OFF -> "Dijeda \u2022 Ketuk untuk buka"
                    VoiceRuntimeState.STOPPED -> "Next, Back, Pause, Kanan, Kiri & suara kustom"
                }
                FeatureNavigationRow(
                    icon = Icons.Outlined.MicNone,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    title = "Kontrol Suara",
                    subtitle = voiceSubtitle,
                    badgeText = if (voiceState == VoiceRuntimeState.LISTENING) "Aktif" else null,
                    onClick = onOpenVoiceControl
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                FeatureNavigationRow(
                    icon = Icons.AutoMirrored.Outlined.MenuBook,
                    iconBg = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = "Tutorial Penggunaan",
                    subtitle = "Panduan izin, posisi tangan & tips agar akurat",
                    badgeText = null,
                    onClick = onOpenTutorial
                )
            }
        }
    }
}

@Composable
private fun FeatureNavigationRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    badgeText: String?,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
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
        if (badgeText != null) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = "Buka $title",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ComingSoonSection() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Segera Hadir",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.7f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(0.65f)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "App Whitelist",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Aktif otomatis saat buka TikTok / Reels",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Coming Soon",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}
