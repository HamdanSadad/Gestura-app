package com.airscroll.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.airscroll.app.AirScrollApp
import com.airscroll.app.MainActivity
import com.airscroll.app.R
import com.airscroll.app.data.AirScrollSettings
import com.airscroll.app.data.GestureAction
import com.airscroll.app.engine.CameraHandTracker
import com.airscroll.app.engine.DetectedGesture
import com.airscroll.app.engine.TrackingPowerState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service hosting the CameraX + MediaPipe hand tracking pipeline.
 *
 * Responsibilities:
 * - Runs [CameraHandTracker] bound to this [LifecycleService].
 * - Displays an ongoing notification with quick Pause / Resume / Stop actions.
 * - Automatically pauses camera & inference on [Intent.ACTION_SCREEN_OFF] and resumes on
 *   [Intent.ACTION_USER_PRESENT] when paused by screen-off.
 * - Manages [FloatingStatusDotOverlay] in sync with user settings and tracking power state.
 */
class AirScrollForegroundService : LifecycleService() {

    private lateinit var notificationManager: NotificationManager
    private lateinit var floatingDot: FloatingStatusDotOverlay
    private lateinit var cameraHandTracker: CameraHandTracker

    @Volatile
    private var currentSettings: AirScrollSettings = AirScrollSettings()

    private var isStartedInForeground = false
    private var isScreenReceiverRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (ServiceBus.runtimeState.value == AirScrollRuntimeState.RUNNING) {
                        pauseInternal(AirScrollRuntimeState.PAUSED_SCREEN_OFF)
                    }
                }

                Intent.ACTION_USER_PRESENT -> {
                    if (ServiceBus.runtimeState.value == AirScrollRuntimeState.PAUSED_SCREEN_OFF) {
                        resumeInternal()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()

        floatingDot = FloatingStatusDotOverlay(this)
        cameraHandTracker = CameraHandTracker(
            context = this,
            onGestureDetected = ::handleGestureDetected,
            onCameraInUse = ::handleCameraInUse,
            onError = ::handleTrackerError
        )

        observeSettingsAndState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> startTrackingService()
            ACTION_PAUSE -> pauseInternal(AirScrollRuntimeState.PAUSED_USER)
            ACTION_RESUME -> resumeInternal()
            ACTION_STOP -> stopTrackingService()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterScreenReceiver()
        floatingDot.hide()
        cameraHandTracker.release()
        ServiceBus.updateRuntimeState(AirScrollRuntimeState.STOPPED)
        ServiceBus.updatePowerState(TrackingPowerState.IDLE)
        super.onDestroy()
    }

    private fun startTrackingService() {
        if (!hasCameraPermission()) {
            ServiceBus.updateError("Izin kamera diperlukan untuk menjalankan AirScroll")
            ServiceBus.updateRuntimeState(AirScrollRuntimeState.STOPPED)
            stopSelf()
            return
        }

        ServiceBus.updateError(null)
        ServiceBus.updateRuntimeState(AirScrollRuntimeState.RUNNING)

        if (!isStartedInForeground) {
            val notification = buildNotification(
                runtimeState = AirScrollRuntimeState.RUNNING,
                powerState = TrackingPowerState.IDLE
            )
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                )
                isStartedInForeground = true
            }.onFailure { error ->
                Log.e(TAG, "Failed to start foreground service with camera type", error)
                ServiceBus.updateError("Gagal menjalankan layanan kamera di latar belakang")
                ServiceBus.updateRuntimeState(AirScrollRuntimeState.STOPPED)
                stopSelf()
                return
            }
        } else {
            refreshNotification()
        }

        registerScreenReceiver()
        updateFloatingDotVisibility()
        cameraHandTracker.updateSettings(currentSettings)
        cameraHandTracker.start(this)
    }

    private fun pauseInternal(pausedState: AirScrollRuntimeState) {
        if (!isStartedInForeground) return
        cameraHandTracker.pause()
        ServiceBus.updateRuntimeState(pausedState)
        floatingDot.updatePowerState(TrackingPowerState.PAUSED)
        refreshNotification()
    }

    private fun resumeInternal() {
        if (!isStartedInForeground) {
            startTrackingService()
            return
        }
        if (!hasCameraPermission()) {
            ServiceBus.updateError("Izin kamera tidak aktif")
            stopTrackingService()
            return
        }
        ServiceBus.updateError(null)
        ServiceBus.updateRuntimeState(AirScrollRuntimeState.RUNNING)
        updateFloatingDotVisibility()
        cameraHandTracker.resume(this)
        refreshNotification()
    }

    private fun stopTrackingService() {
        unregisterScreenReceiver()
        floatingDot.hide()
        cameraHandTracker.stop()
        ServiceBus.updateRuntimeState(AirScrollRuntimeState.STOPPED)
        ServiceBus.updatePowerState(TrackingPowerState.IDLE)
        if (isStartedInForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isStartedInForeground = false
        }
        stopSelf()
    }

    private fun handleGestureDetected(detected: DetectedGesture) {
        floatingDot.pulse()

        if (ServiceBus.isInGestureTestMode.value) {
            ServiceBus.emitTestGesture(detected)
            return
        }

        val durationMs = currentSettings.swipeSpeed.durationMs
        val action: AccessibilityAction = when (detected.action) {
            GestureAction.SWIPE_UP -> AccessibilityAction.Swipe(SwipeDirection.UP, durationMs)
            GestureAction.SWIPE_DOWN -> AccessibilityAction.Swipe(SwipeDirection.DOWN, durationMs)
            GestureAction.SWIPE_RIGHT -> AccessibilityAction.Swipe(SwipeDirection.RIGHT, durationMs)
            GestureAction.SWIPE_LEFT -> AccessibilityAction.Swipe(SwipeDirection.LEFT, durationMs)
            GestureAction.PAUSE_PLAY -> AccessibilityAction.TapCenter
            GestureAction.NONE -> return
        }
        ServiceBus.emitAction(action)
    }

    private fun handleCameraInUse() {
        if (ServiceBus.runtimeState.value == AirScrollRuntimeState.RUNNING) {
            ServiceBus.updateRuntimeState(AirScrollRuntimeState.PAUSED_CAMERA_IN_USE)
            floatingDot.updatePowerState(TrackingPowerState.PAUSED)
            refreshNotification()
        }
    }

    private fun handleTrackerError(message: String) {
        ServiceBus.updateError(message)
        if (ServiceBus.runtimeState.value == AirScrollRuntimeState.RUNNING) {
            pauseInternal(AirScrollRuntimeState.PAUSED_USER)
        }
    }

    private fun observeSettingsAndState() {
        val settingsRepository = (application as AirScrollApp).settingsRepository

        lifecycleScope.launch {
            settingsRepository.settingsFlow.collectLatest { settings ->
                currentSettings = settings
                cameraHandTracker.updateSettings(settings)
                updateFloatingDotVisibility()
            }
        }

        lifecycleScope.launch {
            cameraHandTracker.powerState.collectLatest { powerState ->
                ServiceBus.updatePowerState(powerState)
                floatingDot.updatePowerState(powerState)
                if (isStartedInForeground &&
                    ServiceBus.runtimeState.value == AirScrollRuntimeState.RUNNING
                ) {
                    refreshNotification()
                }
            }
        }
    }

    private fun updateFloatingDotVisibility() {
        val shouldShow = isStartedInForeground &&
            ServiceBus.runtimeState.value != AirScrollRuntimeState.STOPPED &&
            currentSettings.showFloatingDot
        if (shouldShow) {
            floatingDot.show()
            floatingDot.updatePowerState(ServiceBus.powerState.value)
        } else {
            floatingDot.hide()
        }
    }

    private fun registerScreenReceiver() {
        if (isScreenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            screenStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isScreenReceiverRegistered = true
    }

    private fun unregisterScreenReceiver() {
        if (!isScreenReceiverRegistered) return
        runCatching { unregisterReceiver(screenStateReceiver) }
        isScreenReceiverRegistered = false
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "Layanan Gestura",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Menampilkan status aktif Gestura beserta tombol Jeda dan Stop."
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun refreshNotification() {
        if (!isStartedInForeground) return
        val notification = buildNotification(
            runtimeState = ServiceBus.runtimeState.value,
            powerState = ServiceBus.powerState.value
        )
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(
        runtimeState: AirScrollRuntimeState,
        powerState: TrackingPowerState
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isPaused = runtimeState != AirScrollRuntimeState.RUNNING
        val statusText = when (runtimeState) {
            AirScrollRuntimeState.RUNNING -> when (powerState) {
                TrackingPowerState.ACTIVE -> "Aktif \u2022 Tangan terdeteksi"
                TrackingPowerState.THERMAL_LOW -> "Aktif \u2022 Mode hemat suhu"
                TrackingPowerState.IDLE, TrackingPowerState.PAUSED -> "Aktif \u2022 Menunggu gestur"
            }

            AirScrollRuntimeState.PAUSED_USER -> "Dijeda"
            AirScrollRuntimeState.PAUSED_SCREEN_OFF -> "Dijeda (Layar mati)"
            AirScrollRuntimeState.PAUSED_CAMERA_IN_USE -> "Dijeda (Kamera sedang digunakan)"
            AirScrollRuntimeState.STOPPED -> "Nonaktif"
        }

        val toggleActionIntent = Intent(this, AirScrollForegroundService::class.java).apply {
            action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            if (isPaused) REQ_RESUME else REQ_PAUSE,
            toggleActionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, AirScrollForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_airscroll_notif)
            .setContentTitle("Gestura")
            .setContentText(statusText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                0,
                if (isPaused) "Lanjutkan" else "Jeda",
                togglePendingIntent
            )
            .addAction(
                0,
                "Stop",
                stopPendingIntent
            )
            .build()
    }

    companion object {
        private const val TAG = "AirScrollFgService"

        private const val NOTIFICATION_CHANNEL_ID = "airscroll_service_channel"
        private const val NOTIFICATION_ID = 1001

        private const val REQ_OPEN_APP = 10
        private const val REQ_PAUSE = 11
        private const val REQ_RESUME = 12
        private const val REQ_STOP = 13

        const val ACTION_START = "com.airscroll.app.action.START"
        const val ACTION_PAUSE = "com.airscroll.app.action.PAUSE"
        const val ACTION_RESUME = "com.airscroll.app.action.RESUME"
        const val ACTION_STOP = "com.airscroll.app.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, AirScrollForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            val intent = Intent(context, AirScrollForegroundService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, AirScrollForegroundService::class.java).apply {
                action = ACTION_RESUME
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AirScrollForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
