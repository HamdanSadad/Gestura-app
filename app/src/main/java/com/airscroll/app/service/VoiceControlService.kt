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
import com.airscroll.app.engine.VoiceCommand
import com.airscroll.app.engine.VoiceCommandEngine
import com.airscroll.app.engine.VoiceListenStatus
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Dedicated microphone foreground service for Voice Control ("Kontrol Suara").
 * Dispatches recognized commands (Next, Back, Pause/Play, Swipe Right, Swipe Left)
 * through [ServiceBus] to [AirScrollAccessibilityService] (or to the in-app test sandbox).
 */
class VoiceControlService : LifecycleService() {

    private lateinit var notificationManager: NotificationManager
    private lateinit var voiceEngine: VoiceCommandEngine

    @Volatile
    private var currentSettings: AirScrollSettings = AirScrollSettings()

    private var isStartedInForeground = false
    private var isScreenReceiverRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    if (ServiceBus.voiceRuntimeState.value == VoiceRuntimeState.LISTENING) {
                        pauseInternal(VoiceRuntimeState.PAUSED_SCREEN_OFF)
                    }
                }

                Intent.ACTION_USER_PRESENT -> {
                    if (ServiceBus.voiceRuntimeState.value == VoiceRuntimeState.PAUSED_SCREEN_OFF) {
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

        voiceEngine = VoiceCommandEngine(
            hostContext = this,
            onStatusChanged = { status ->
                ServiceBus.updateVoiceListenStatus(status)
            },
            onRmsLevelChanged = { level ->
                ServiceBus.updateVoiceRmsLevel(level)
            },
            onTranscriptHeard = { text ->
                ServiceBus.updateLastHeardSpeech(text)
            },
            onCommandDetected = ::handleVoiceCommand,
            onError = { message ->
                ServiceBus.updateVoiceError(message)
            }
        )

        observeSettings()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> startVoiceService()
            ACTION_PAUSE -> pauseInternal(VoiceRuntimeState.PAUSED_USER)
            ACTION_RESUME -> resumeInternal()
            ACTION_STOP -> stopVoiceService()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterScreenReceiver()
        voiceEngine.stop()
        ServiceBus.updateVoiceRuntimeState(VoiceRuntimeState.STOPPED)
        ServiceBus.updateVoiceListenStatus(VoiceListenStatus.IDLE)
        ServiceBus.updateVoiceRmsLevel(0f)
        super.onDestroy()
    }

    private fun startVoiceService() {
        if (!hasMicrophonePermission()) {
            ServiceBus.updateVoiceError("Izin mikrofon diperlukan untuk Kontrol Suara")
            ServiceBus.updateVoiceRuntimeState(VoiceRuntimeState.STOPPED)
            stopSelf()
            return
        }

        ServiceBus.updateVoiceError(null)
        ServiceBus.updateVoiceRuntimeState(VoiceRuntimeState.LISTENING)

        if (!isStartedInForeground) {
            val notification = buildNotification(VoiceRuntimeState.LISTENING)
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
                isStartedInForeground = true
            }.onFailure { error ->
                Log.e(TAG, "Failed to start voice foreground service", error)
                ServiceBus.updateVoiceError("Gagal menjalankan layanan mikrofon")
                ServiceBus.updateVoiceRuntimeState(VoiceRuntimeState.STOPPED)
                stopSelf()
                return
            }
        } else {
            refreshNotification()
        }

        registerScreenReceiver()
        voiceEngine.updatePreferences(currentSettings.voiceCommands)
        voiceEngine.start()
    }

    private fun pauseInternal(pausedState: VoiceRuntimeState) {
        if (!isStartedInForeground) return
        voiceEngine.pause()
        ServiceBus.updateVoiceRuntimeState(pausedState)
        refreshNotification()
    }

    private fun resumeInternal() {
        if (!isStartedInForeground) {
            startVoiceService()
            return
        }
        if (!hasMicrophonePermission()) {
            ServiceBus.updateVoiceError("Izin mikrofon tidak aktif")
            stopVoiceService()
            return
        }
        ServiceBus.updateVoiceError(null)
        ServiceBus.updateVoiceRuntimeState(VoiceRuntimeState.LISTENING)
        voiceEngine.resume()
        refreshNotification()
    }

    private fun stopVoiceService() {
        unregisterScreenReceiver()
        voiceEngine.stop()
        ServiceBus.updateVoiceRuntimeState(VoiceRuntimeState.STOPPED)
        if (isStartedInForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isStartedInForeground = false
        }
        stopSelf()
    }

    private fun handleVoiceCommand(command: VoiceCommand, matchedText: String) {
        ServiceBus.updateLastHeardSpeech(matchedText)
        ServiceBus.updateVoiceError(null)

        if (ServiceBus.isInVoiceTestMode.value) {
            ServiceBus.emitTestVoiceCommand(command)
            return
        }

        val durationMs = currentSettings.swipeSpeed.durationMs
        val action = when (command) {
            VoiceCommand.NEXT -> AccessibilityAction.Swipe(SwipeDirection.UP, durationMs)
            VoiceCommand.BACK -> AccessibilityAction.Swipe(SwipeDirection.DOWN, durationMs)
            VoiceCommand.PAUSE_PLAY -> AccessibilityAction.TapCenter
            VoiceCommand.SWIPE_RIGHT -> AccessibilityAction.Swipe(SwipeDirection.RIGHT, durationMs)
            VoiceCommand.SWIPE_LEFT -> AccessibilityAction.Swipe(SwipeDirection.LEFT, durationMs)
        }
        ServiceBus.emitAction(action)
    }

    private fun observeSettings() {
        val settingsRepository = (application as AirScrollApp).settingsRepository
        lifecycleScope.launch {
            settingsRepository.settingsFlow.collectLatest { settings ->
                currentSettings = settings
                voiceEngine.updatePreferences(settings.voiceCommands)
            }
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

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "Kontrol Suara Gestura",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Menampilkan status Kontrol Suara Gestura dengan tombol Jeda dan Stop."
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun refreshNotification() {
        if (!isStartedInForeground) return
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(ServiceBus.voiceRuntimeState.value)
        )
    }

    private fun buildNotification(state: VoiceRuntimeState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isPaused = state != VoiceRuntimeState.LISTENING
        val statusText = when (state) {
            VoiceRuntimeState.LISTENING -> "Mendengarkan \u2022 Next, Back, Pause..."
            VoiceRuntimeState.PAUSED_USER -> "Kontrol Suara dijeda"
            VoiceRuntimeState.PAUSED_SCREEN_OFF -> "Dijeda (Layar mati)"
            VoiceRuntimeState.STOPPED -> "Nonaktif"
        }

        val toggleIntent = Intent(this, VoiceControlService::class.java).apply {
            action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            if (isPaused) REQ_RESUME else REQ_PAUSE,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, VoiceControlService::class.java).apply {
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
            .setContentTitle("Gestura Suara")
            .setContentText(statusText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, if (isPaused) "Lanjutkan" else "Jeda", togglePendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "VoiceControlService"

        private const val NOTIFICATION_CHANNEL_ID = "airscroll_voice_channel"
        private const val NOTIFICATION_ID = 1002

        private const val REQ_OPEN_APP = 20
        private const val REQ_PAUSE = 21
        private const val REQ_RESUME = 22
        private const val REQ_STOP = 23

        const val ACTION_START = "com.airscroll.app.voice.START"
        const val ACTION_PAUSE = "com.airscroll.app.voice.PAUSE"
        const val ACTION_RESUME = "com.airscroll.app.voice.RESUME"
        const val ACTION_STOP = "com.airscroll.app.voice.STOP"

        fun start(context: Context) {
            val intent = Intent(context, VoiceControlService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            val intent = Intent(context, VoiceControlService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, VoiceControlService::class.java).apply {
                action = ACTION_RESUME
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, VoiceControlService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
