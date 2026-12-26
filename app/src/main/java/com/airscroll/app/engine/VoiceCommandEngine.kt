package com.airscroll.app.engine

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.airscroll.app.data.VoiceCommandPreferences

enum class VoiceListenStatus(val label: String) {
    IDLE("Tidak aktif"),
    PREPARING("Menyiapkan mikrofon..."),
    READY_TO_SPEAK("Siap! Silakan ucapkan perintah"),
    HEARING_SPEECH("Mendengar suara..."),
    PROCESSING("Memproses suara..."),
    ERROR("Kendala pengenalan suara")
}

/**
 * Robust continuous Android SpeechRecognizer engine tuned for Samsung One UI & Android 10-17:
 * - Supports standard SpeechRecognizer with automatic on-device fallback (API 31+).
 * - Automatically falls back from id-ID to device default locale if language pack is unavailable.
 * - Exposes live [VoiceListenStatus] and normalized mic RMS level [0f..1f] for instant visual feedback.
 * - Uses partial results for low-latency command execution + watchdog recovery against silent stalls.
 */
class VoiceCommandEngine(
    private val hostContext: Context,
    private val parser: VoiceCommandParser = VoiceCommandParser(),
    private val onStatusChanged: (VoiceListenStatus) -> Unit = {},
    private val onRmsLevelChanged: (Float) -> Unit = {},
    private val onTranscriptHeard: (String) -> Unit = {},
    private val onCommandDetected: (VoiceCommand, String) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningRequested = false
    private var isPaused = false
    private var useDefaultLocaleFallback = false
    private var useOnDeviceRecognizer = false
    private var consecutiveErrors = 0

    private val restartRunnable = Runnable {
        if (isListeningRequested && !isPaused) {
            startListeningSessionOnMain()
        }
    }

    private val watchdogRunnable = Runnable {
        if (isListeningRequested && !isPaused) {
            Log.d(TAG, "Watchdog refreshing SpeechRecognizer session")
            recreateRecognizerOnMain()
            startListeningSessionOnMain()
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            consecutiveErrors = 0
            onStatusChanged(VoiceListenStatus.READY_TO_SPEAK)
            scheduleWatchdog()
        }

        override fun onBeginningOfSpeech() {
            onStatusChanged(VoiceListenStatus.HEARING_SPEECH)
            scheduleWatchdog()
        }

        override fun onRmsChanged(rmsdB: Float) {
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            onRmsLevelChanged(normalized)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            onRmsLevelChanged(0f)
            onStatusChanged(VoiceListenStatus.PROCESSING)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            handleRecognitionMatches(matches, isFinal = false)
        }

        override fun onResults(results: Bundle?) {
            mainHandler.removeCallbacks(watchdogRunnable)
            onRmsLevelChanged(0f)
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            handleRecognitionMatches(matches, isFinal = true)
            scheduleRestart(RESTART_AFTER_RESULT_MS)
        }

        override fun onError(error: Int) {
            mainHandler.removeCallbacks(watchdogRunnable)
            onRmsLevelChanged(0f)
            if (!isListeningRequested || isPaused) return

            Log.w(TAG, "SpeechRecognizer onError code=$error")

            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    onStatusChanged(VoiceListenStatus.ERROR)
                    onError("Izin mikrofon belum diberikan")
                    stop()
                }

                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    consecutiveErrors = 0
                    scheduleRestart(RESTART_AFTER_SILENCE_MS)
                }

                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    if (!useDefaultLocaleFallback) {
                        useDefaultLocaleFallback = true
                        recreateRecognizerOnMain()
                        scheduleRestart(RESTART_AFTER_SILENCE_MS)
                    } else {
                        onStatusChanged(VoiceListenStatus.ERROR)
                        onError("Paket bahasa suara belum terpasang di Pengaturan Google/Samsung")
                        scheduleRestart(RESTART_AFTER_LONG_ERROR_MS)
                    }
                }

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER,
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                    if (!useOnDeviceRecognizer && canUseOnDeviceRecognizer()) {
                        useOnDeviceRecognizer = true
                        recreateRecognizerOnMain()
                        scheduleRestart(RESTART_AFTER_SILENCE_MS)
                    } else {
                        consecutiveErrors++
                        if (consecutiveErrors >= 2) {
                            onStatusChanged(VoiceListenStatus.ERROR)
                            onError("Pengenalan suara butuh internet atau aktifkan Pengenalan Suara Google (kode $error)")
                        }
                        recreateRecognizerOnMain()
                        scheduleRestart(RESTART_AFTER_LONG_ERROR_MS)
                    }
                }

                SpeechRecognizer.ERROR_AUDIO -> {
                    consecutiveErrors++
                    onStatusChanged(VoiceListenStatus.ERROR)
                    onError("Mikrofon sedang dipakai aplikasi lain (kode $error)")
                    recreateRecognizerOnMain()
                    scheduleRestart(RESTART_AFTER_LONG_ERROR_MS)
                }

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT -> {
                    consecutiveErrors++
                    if (consecutiveErrors >= 3) {
                        onStatusChanged(VoiceListenStatus.ERROR)
                        onError("Layanan suara sibuk, mencoba ulang... (kode $error)")
                    }
                    recreateRecognizerOnMain()
                    scheduleRestart(RESTART_AFTER_ERROR_MS)
                }

                else -> {
                    consecutiveErrors++
                    if (consecutiveErrors >= 2) {
                        onStatusChanged(VoiceListenStatus.ERROR)
                        onError("Layanan pengenalan suara error (kode $error)")
                    }
                    recreateRecognizerOnMain()
                    scheduleRestart(RESTART_AFTER_ERROR_MS)
                }
            }
        }
    }

    fun updatePreferences(preferences: VoiceCommandPreferences) {
        parser.updatePreferences(preferences)
    }

    fun start() {
        runOnMain {
            val cloudAvailable = SpeechRecognizer.isRecognitionAvailable(hostContext)
            val onDeviceAvailable = canUseOnDeviceRecognizer()
            if (!cloudAvailable && !onDeviceAvailable) {
                onStatusChanged(VoiceListenStatus.ERROR)
                onError("Tidak ada layanan Voice Recognition aktif. Aktifkan Google App di Pengaturan HP.")
                return@runOnMain
            }

            useOnDeviceRecognizer = !cloudAvailable && onDeviceAvailable
            useDefaultLocaleFallback = false
            consecutiveErrors = 0
            isListeningRequested = true
            isPaused = false
            parser.reset()

            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(watchdogRunnable)
            onStatusChanged(VoiceListenStatus.PREPARING)
            ensureRecognizerOnMain()
            startListeningSessionOnMain()
        }
    }

    fun pause() {
        runOnMain {
            isPaused = true
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(watchdogRunnable)
            onRmsLevelChanged(0f)
            onStatusChanged(VoiceListenStatus.IDLE)
            runCatching { speechRecognizer?.cancel() }
        }
    }

    fun resume() {
        runOnMain {
            if (!isListeningRequested) return@runOnMain
            isPaused = false
            consecutiveErrors = 0
            parser.reset()
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(watchdogRunnable)
            onStatusChanged(VoiceListenStatus.PREPARING)
            ensureRecognizerOnMain()
            startListeningSessionOnMain()
        }
    }

    fun stop() {
        runOnMain {
            isListeningRequested = false
            isPaused = false
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(watchdogRunnable)
            onRmsLevelChanged(0f)
            onStatusChanged(VoiceListenStatus.IDLE)
            destroyRecognizerOnMain()
        }
    }

    private fun handleRecognitionMatches(matches: List<String>?, isFinal: Boolean) {
        if (matches.isNullOrEmpty() || !isListeningRequested || isPaused) return

        val primaryText = matches.firstOrNull().orEmpty().trim()
        if (primaryText.isNotEmpty()) {
            onTranscriptHeard(primaryText)
        }

        val nowMs = SystemClock.uptimeMillis()
        for (candidate in matches) {
            val command = parser.parse(candidate, nowMs)
            if (command != null) {
                onCommandDetected(command, candidate)
                if (!isFinal) {
                    mainHandler.removeCallbacks(watchdogRunnable)
                    runCatching { speechRecognizer?.cancel() }
                    scheduleRestart(RESTART_AFTER_COMMAND_MS)
                }
                return
            }
        }
    }

    private fun canUseOnDeviceRecognizer(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(hostContext) }
                .getOrDefault(false)

    private fun ensureRecognizerOnMain() {
        if (speechRecognizer != null) return
        val created = runCatching {
            if (useOnDeviceRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(hostContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(hostContext)
            }
        }.onFailure { error ->
            Log.e(TAG, "createSpeechRecognizer failed", error)
            onStatusChanged(VoiceListenStatus.ERROR)
            onError("Gagal membuat SpeechRecognizer: ${error.localizedMessage ?: "unknown"}")
        }.getOrNull()

        speechRecognizer = created?.apply {
            setRecognitionListener(recognitionListener)
        }
    }

    private fun recreateRecognizerOnMain() {
        destroyRecognizerOnMain()
        if (isListeningRequested && !isPaused) {
            ensureRecognizerOnMain()
        }
    }

    private fun destroyRecognizerOnMain() {
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun startListeningSessionOnMain() {
        ensureRecognizerOnMain()
        val recognizer = speechRecognizer ?: return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                1200L
            )
            if (!useDefaultLocaleFallback) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
            }
        }

        onStatusChanged(VoiceListenStatus.PREPARING)
        scheduleWatchdog()

        runCatching {
            recognizer.startListening(intent)
        }.onFailure { error ->
            Log.e(TAG, "startListening failed", error)
            onStatusChanged(VoiceListenStatus.ERROR)
            onError("Gagal mulai mendengarkan: ${error.localizedMessage ?: "error"}")
            scheduleRestart(RESTART_AFTER_ERROR_MS)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!isListeningRequested || isPaused) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun scheduleWatchdog() {
        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "VoiceCommandEngine"
        private const val RESTART_AFTER_COMMAND_MS = 280L
        private const val RESTART_AFTER_RESULT_MS = 240L
        private const val RESTART_AFTER_SILENCE_MS = 280L
        private const val RESTART_AFTER_ERROR_MS = 700L
        private const val RESTART_AFTER_LONG_ERROR_MS = 1800L
        private const val WATCHDOG_TIMEOUT_MS = 12_000L
    }
}
