/*
 * Copyright 2026 Dmytro Ponomarenko
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.enoogo.materialrecorder.v2.audio

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import androidx.core.app.NotificationCompat
import android.content.res.Resources
import com.enoogo.materialrecorder.AppConstants
import com.enoogo.materialrecorder.AppConstantsV2
import com.enoogo.materialrecorder.R
import com.enoogo.materialrecorder.app.tile.RecordingTileState
import com.enoogo.materialrecorder.audio.AudioDecoder
import com.enoogo.materialrecorder.audio.player.PlayerContractNew
import com.enoogo.materialrecorder.exception.AlreadyRecordingException
import com.enoogo.materialrecorder.exception.AppException
import com.enoogo.materialrecorder.exception.CantCreateFileException
import com.enoogo.materialrecorder.exception.ErrorParser
import com.enoogo.materialrecorder.exception.RecordingStopFailedException
import com.enoogo.materialrecorder.util.TimeUtils
import com.enoogo.materialrecorder.v2.analytics.ANALYTICS_VALUE_NONE
import com.enoogo.materialrecorder.v2.analytics.ANALYTICS_VALUE_UNKNOWN_NUMBER
import com.enoogo.materialrecorder.v2.analytics.AnalyticsTracker
import com.enoogo.materialrecorder.v2.analytics.RecordingStartFailure
import com.enoogo.materialrecorder.v2.analytics.RecordingStartFailureReason
import com.enoogo.materialrecorder.v2.DefaultValues
import com.enoogo.materialrecorder.v2.app.HomeActivity
import com.enoogo.materialrecorder.v2.app.getNewRecordName
import com.enoogo.materialrecorder.v2.data.FileDataSource
import com.enoogo.materialrecorder.v2.data.RecordingFolder
import com.enoogo.materialrecorder.v2.data.PrefsV2
import com.enoogo.materialrecorder.v2.data.model.recordingDescription
import com.enoogo.materialrecorder.v2.app.isDescriptionFileWriteSupported
import com.enoogo.materialrecorder.v2.data.RecordsDataSource
import com.enoogo.materialrecorder.v2.data.model.AudioSource
import com.enoogo.materialrecorder.v2.data.model.Record
import com.enoogo.materialrecorder.v2.data.model.RecordingFormat
import com.enoogo.materialrecorder.v2.data.model.convertToRecordingFormat
import com.enoogo.materialrecorder.v2.data.model.isSystemAudioCaptureSupported
import com.enoogo.materialrecorder.v2.di.qualifiers.IoDispatcher
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.LinkedList
import javax.inject.Inject

/** Scaling factor applied to raw amplitude samples to visually amplify the recorded waveform. */
private const val WAVEFORM_AMPLITUDE_SCALE = 1.2f

@AndroidEntryPoint
class AudioRecordingService : Service() {

    companion object {
        private const val NOTIFICATION_ID = 1002
        private const val CHANNEL_ID = "audio_recording_channel"
        private const val NOTIFICATION_UPDATE_INTERVAL = 5000L // 5 seconds

        private const val ACTION_START_RECORDING = "com.enoogo.materialrecorder.ACTION_START_RECORDING"
        private const val ACTION_PAUSE_RESUME_RECORDING = "com.enoogo.materialrecorder.ACTION_PAUSE_RESUME_RECORDING"
        private const val ACTION_STOP_RECORDING = "com.enoogo.materialrecorder.ACTION_STOP_RECORDING"

        private const val ACTION_PRE_RECORD = "com.enoogo.materialrecorder.PRE_RECORD"
        private const val ACTION_CONTINUE = "com.enoogo.materialrecorder.CONTINUE_PRE_RECORD"
        private const val ACTION_DISCARD = "com.enoogo.materialrecorder.DISCARD_PRE_RECORD"
        private const val ACTION_RESIZE = "com.enoogo.materialrecorder.RESIZE_PRE_RECORD"

        fun startPreRecording(context: Context, code: Int = Activity.RESULT_CANCELED, data: Intent? = null) {
            try {
                context.startForegroundService(Intent(context, AudioRecordingService::class.java).apply {
                    action = ACTION_PRE_RECORD
                    if (data != null) {
                        putExtra(EXTRA_PROJECTION_RESULT_CODE, code)
                        putExtra(EXTRA_PROJECTION_DATA, data)
                    }
                })
            } catch (e: RuntimeException) {
                Timber.e(e, "Cannot start pre-recording")
                Toast.makeText(context, R.string.pre_record_failed, Toast.LENGTH_LONG).show()
            }
        }

        private fun sendCommand(context: Context, command: String) {
            try {
                context.startService(Intent(context, AudioRecordingService::class.java).setAction(command))
            } catch (e: RuntimeException) {
                Timber.e(e, "Cannot deliver recorder command")
                Toast.makeText(context, R.string.error_on_recording, Toast.LENGTH_LONG).show()
            }
        }

        fun continuePreRecording(context: Context) = sendCommand(context, ACTION_CONTINUE)
        fun disablePreRecording(context: Context) = sendCommand(context, ACTION_DISCARD)
        fun resizePreRecording(context: Context) = sendCommand(context, ACTION_RESIZE)

        private const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        private const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        /**
         * Starts a recording.
         *
         * [projectionData] is the payload of the screen-capture consent dialog, and is required
         * only when the selected audio source is [AudioSource.SYSTEM_AUDIO]; pass `null` for
         * microphone recording. It has to be obtained by an Activity and handed over here,
         * because a service cannot show the consent dialog itself.
         */
        @JvmOverloads
        fun startServiceForeground(
            context: Context,
            projectionResultCode: Int = Activity.RESULT_CANCELED,
            projectionData: Intent? = null,
        ) {
            val intent = Intent(context, AudioRecordingService::class.java).apply {
                action = ACTION_START_RECORDING
                if (projectionData != null) {
                    putExtra(EXTRA_PROJECTION_RESULT_CODE, projectionResultCode)
                    putExtra(EXTRA_PROJECTION_DATA, projectionData)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /**
         * Stops the running recording and lets the service finalize the file.
         *
         * A plain [Context.startService] is enough and is what the Quick Settings tile uses: the
         * service is already started, so the command is delivered without tripping the background
         * start restrictions, and the stop path itself (recorder stop, database update, notification
         * removal) stays exactly the one the notification button takes.
         */
        fun stopService(context: Context) {
            val intent = Intent(context, AudioRecordingService::class.java).apply {
                action = ACTION_STOP_RECORDING
            }
            context.startService(intent)
        }
    }

    private val binder = ServiceBinder()

    private lateinit var audioRecorder: RecorderV2
    @Volatile private var capture: PreCapture? = null
    private var captureJob: Job? = null
    @Volatile private var stopRequested = false
    @Inject lateinit var recordingFolder: RecordingFolder
    private var saveToFolder = false
    private var recordingTree: String? = null
    @Volatile private var discard = false
    private var publishingPart: Job? = null
    private val status get() = RecordingTileState.status.value

    @Inject
    lateinit var audioRecorderDelegate: AudioRecorderDelegate

    @Inject
    lateinit var recordsDataSource: RecordsDataSource

    @Inject
    lateinit var fileDataSource: FileDataSource

    @Inject
    lateinit var prefs: PrefsV2

    @Inject
    lateinit var analyticsTracker: AnalyticsTracker

    /**
     * The playback player, the same singleton instance [AudioPlaybackService] drives, so that
     * stopping it here also tears that service and its notification down.
     */
    @Inject
    lateinit var audioPlayer: PlayerContractNew.Player

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    private val serviceJob = SupervisorJob()
    private var location: RecordingLocation? = null
    private var locationJob: kotlinx.coroutines.Job? = null
    private val serviceScope by lazy { CoroutineScope(ioDispatcher + serviceJob) }

    private val notificationHandler = Handler(Looper.getMainLooper())

    /** Delivers [MediaProjection.Callback] invocations; separate only to keep the names honest. */
    private val mainHandler = Handler(Looper.getMainLooper())
    private var notificationManager: NotificationManager? = null

    private val _recordingState = MutableStateFlow(RecordingServiceState())
    val recordingState: StateFlow<RecordingServiceState> = _recordingState.asStateFlow()

    private val _event = MutableSharedFlow<AudioRecordingServiceEvent?>()
    val event: SharedFlow<AudioRecordingServiceEvent?> = _event

    /**
     * The number of recording amplitude samples that fit in half the waveform view width.
     * Calculated from screen width so the buffer adapts to different screen sizes.
     */
    private val recordingAmplitudeBufferSize: Int = calculateRecordingAmplitudeBufferSize()

    /**
     * Fixed-size sliding-window buffer of recording amplitudes, pre-filled with zeros.
     * When a new amplitude arrives it is appended at the end and the oldest value is removed
     * from the front, creating a moving-waveform effect.
     */
    private val recordingAmplitudes = LinkedList<Int>()
    private var limits = RecordingLimits(0, null)

    /** Total number of amplitude samples received during the current recording session. */
    private var totalRecordingSampleCount: Int = 0

    /**
     * The projection backing an in-progress system-audio recording, plus the callback registered
     * on it. Both are null for microphone recordings.
     *
     * A projection is single-use from Android 14, so it is created per start command and released
     * on stop; [MediaProjection.Callback] registration is mandatory there too, and it is what
     * tells us the user revoked the capture from the system UI.
     */
    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionCallback: MediaProjection.Callback? = null

    /** Job for the current recorder-events subscription; cancelled before re-subscribing. */
    private var subscriptionJob: Job? = null

    /**
     * True between the moment the recorder is asked to start and the moment it reports the first
     * recorded data back. It is what tells a start failure apart from an error raised later on,
     * during a recording that is already running - only the former is reported to analytics.
     *
     * Written from the service scope and read from the recorder-events collector, hence volatile.
     */
    @Volatile
    private var isStartingRecording: Boolean = false

    /** Capture source of the current start attempt, reported alongside a start failure. */
    @Volatile
    private var startingAudioSource: String = ANALYTICS_VALUE_NONE

    /**
     * Timestamp (in ms) of the last available-space check.
     * Space is checked at most once every [AppConstants.MIN_REMAIN_RECORDING_TIME] / 2 ms
     * to avoid redundant I/O on every recording progress tick.
     */
    private var lastAvailableSpaceCheckTime: Long = 0L

    inner class ServiceBinder : Binder() {
        fun getService(): AudioRecordingService = this@AudioRecordingService
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RECORDING, ACTION_PRE_RECORD -> {
                val pre = intent.action == ACTION_PRE_RECORD
                if (status.buffering && !pre) {
                    beginRecording()
                } else if (!status.active && !status.buffering) {
                    stopPlaybackBeforeRecording()
                    val project = isSystemAudioSelected() && intent.hasProjectionConsent()
                    RecordingTileState.publish(active = !pre, preRecording = pre)
                    try {
                        startForegroundWithNotification(withMediaProjection = project)
                        if (project) createMediaProjection(intent)
                        when {
                            pre && isSystemAudioSelected() && mediaProjection == null -> failPreRecording()
                            pre -> beginBuffering()
                            else -> {
                                if (project && mediaProjection == null) startForegroundWithNotification()
                                beginRecording()
                            }
                        }
                    } catch (e: RuntimeException) {
                        Timber.e(e, "Cannot start audio foreground service")
                        stopForegroundService()
                        Toast.makeText(this, R.string.error_failed_to_start_recording, Toast.LENGTH_LONG).show()
                    }
                }
            }
            ACTION_CONTINUE -> if (status.buffering) beginRecording()
            ACTION_DISCARD -> when {
                status.buffering -> stopForegroundService()
                status.active -> RecordingTileState.setActive(true) // keep the current file, do not re-arm
            }
            ACTION_RESIZE -> if (status.buffering) {
                capture?.pcm?.resize(prefs.preRecordSeconds)
                updateNotification()
            }
            ACTION_PAUSE_RESUME_RECORDING -> if (status.active) handlePauseResumeAction()
            ACTION_STOP_RECORDING -> if (status.active) stopRecording()
        }
        if (!status.active && !status.buffering) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun beginBuffering() {
        stopNotificationUpdates()
        _recordingState.value = RecordingServiceState()
        val input = PreCapture(
            resolveAudioInput(), prefs.settingSampleRate.value, prefs.settingChannelCount.value,
            prefs.settingRecordingFormat, prefs.preRecordSeconds,
        )
        capture = input
        recordingAmplitudes.clear()
        totalRecordingSampleCount = 0
        RecordingTileState.publish(active = false, preRecording = true)
        updateNotification()
        val previous = captureJob
        captureJob = serviceScope.launch {
            previous?.join()
            input.capture()
            withContext(Dispatchers.Main.immediate) {
                if (capture === input && status.buffering) failPreRecording()
            }
        }
    }

    private fun failPreRecording() {
        stopForegroundService()
        Toast.makeText(this, R.string.pre_record_failed, Toast.LENGTH_LONG).show()
    }

    private fun beginRecording() {
        stopPlaybackBeforeRecording()
        val input = capture
        if (input != null) {
            // Pin the prefix before any file, Room, or codec work. The same hardware
            // keeps reading into the live queue until the writer catches up.
            if (runCatching { input.promote() }.isFailure) {
                failPreRecording()
                return
            }
        }
        stopRequested = false
        discard = false
        saveToFolder = prefs.saveToFolder
        recordingTree = prefs.recordingTree
        RecordingTileState.publish(active = true, preRecording = input != null)
        audioRecorder = audioRecorderDelegate.provideAudioRecorder(fromBuffer = input != null)
        subscribeRecorderEvents()
        updateNotification()
        serviceScope.launch {
            val recordName = prefs.settingNamingFormat.getNewRecordName(prefs)
            resetRecordedRecordPartCounter()
            limits = RecordingLimits(
                prefs.maxRecordingDurationMills,
                if (prefs.autoStopEnabled) prefs.autoStopMinutes * 60_000 else null
            )
            prefs.recordedRecordBaseName = recordName
            handleStartRecording(recordName)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        capture?.pcm?.finish()
        capture = null
        RecordingTileState.setActive(false)
        releaseMediaProjection()
        subscriptionJob?.cancel()
        serviceJob.cancel()
        stopNotificationUpdates()
        notificationManager = null
    }

    fun getCurrentProgress(): Long {
        return _recordingState.value.durationMills
    }

    /** Stops playback, if any, so the microphone does not open on top of a playing track. */
    private fun stopPlaybackBeforeRecording() {
        if (audioPlayer.isPlaying() || audioPlayer.isPaused()) {
            Timber.d("AudioRecordingService: stopping playback before recording starts")
            audioPlayer.stop()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_recording_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_recording_description)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableLights(false)
                enableVibration(false)
            }

            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun subscribeRecorderEvents() {
        subscriptionJob?.cancel()
        subscriptionJob = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            audioRecorder.subscribeRecorderEvents().collect { event ->
                if (!status.active && event !is RecorderEvent.OnError) return@collect
                Timber.d("AudioRecordingService: event: $event")
                when (event) {
                    is RecorderEvent.OnStartRecording -> {
                        isStartingRecording = false
                        recordingAmplitudes.clear()
                        totalRecordingSampleCount = 0
                        lastAvailableSpaceCheckTime = 0L
                        _recordingState.value = _recordingState.value.copy(
                            recordingState = RecordingState.STARTED,
                            amplitudes = intArrayOf(),
                            totalSampleCount = 0,
                            waveformDataOffset = 0,
                            durationMills = 0L,
                        )
                        stopNotificationUpdates()
                        startNotificationUpdates()
                        updateNotification()
                    }
                    is RecorderEvent.OnRecordingProgress -> {
                        handleRecordingProgress(event.durationMills, event.amplitude)
                    }
                    is RecorderEvent.OnPauseRecording -> {
                        _recordingState.value = _recordingState.value.copy(
                            recordingState = RecordingState.PAUSED,
                        )
                        updateNotification()
                    }
                    is RecorderEvent.OnResumeRecording -> {
                        _recordingState.value = _recordingState.value.copy(
                            recordingState = RecordingState.RESUMED,
                        )
                        updateNotification()
                    }
                    is RecorderEvent.OnStopRecording -> handleRecordingStopped()
                    is RecorderEvent.OnMaxDurationReached -> {
                        handleMaxDurationReachedInternal()
                    }
                    is RecorderEvent.OnError -> {
                        Timber.e(event.exception, "AudioRecordingService: recorder error")
                        // Read before handleRecorderError() below resets the state the report
                        // describes the failed attempt with.
                        if (isStartingRecording) {
                            isStartingRecording = false
                            analyticsTracker.trackRecordingStartFailed(
                                buildRecordingStartFailure(
                                    reason = RecordingStartFailureReason.fromException(event.exception),
                                    error = event.exception,
                                )
                            )
                        }
                        handleRecorderError(event.exception)
                    }
                }
            }
        }
    }

    /**
     * Decides what to do with the in-flight recording after the recorder reported [exception].
     *
     * The distinction that matters is whether any audio made it to disk. A recorder that failed
     * before producing anything leaves an empty stub file worth cleaning up; a recorder that fails
     * after minutes - or hours - of capture leaves the user's recording, and that file must be
     * saved like a normal stop. The previous version deleted the record for every init/file error
     * regardless of how long it had been recording, so a mid-session I/O failure (running out of
     * space being the obvious one on a long recording) destroyed the whole session.
     *
     * Either outcome ends the session, so neither may be applied to a recorder that is still
     * running: an error is not by itself a terminal state. See [recordingCompletionEvents] for
     * the sequence a recorder that did end its session reports.
     */
    private suspend fun handleRecorderError(exception: AppException) {
        if (!status.active) {
            showRecorderError(exception)
            return
        }
        if (exception is AlreadyRecordingException) {
            // A rejected duplicate start says nothing about the recording that is already
            // running, so reporting it must not tear that recording down.
            showRecorderError(exception)
            return
        }

        if (exception is RecordingStopFailedException) {
            // The recorder captured the audio but failed while closing the container, so the
            // file still holds everything - only the index that makes it playable is missing.
            // That is the same damage a force-kill leaves behind, so run it through the same
            // recovery before telling the user the recording is lost.
            val recordedRecordId = prefs.recordedRecordId
            prefs.recordedRecordId = -1
            if (recordedRecordId < 0 || !recoverUnfinalizedRecord(recordedRecordId)) {
                showRecorderError(exception)
            }
            stopForegroundService()
            return
        }

        showRecorderError(exception)

        if (audioRecorder.isRecording) {
            // The session is still live - a failed pause or resume, for instance, leaves the
            // recorder capturing into the same file. Neither finalising nor deleting it is safe
            // while it is still being written, and a recorder that does end the session reports
            // that separately, after its container is closed. So the report is all this error
            // gets: whatever ends the recording later saves it.
            return
        }

        if (_recordingState.value.durationMills > 0 && prefs.recordedRecordId >= 0) {
            // Audio is already on disk, so finish the file the way a normal stop does instead
            // of discarding what the user recorded. handleRecordingStopped() reads and clears
            // prefs.recordedRecordId itself and stops the service once the record is saved.
            handleRecordingStopped()
            return
        }

        // Nothing was captured: the record is an empty stub, so drop it along with its file.
        val recordedRecordId = prefs.recordedRecordId
        prefs.recordedRecordId = -1
        if (recordedRecordId >= 0) {
            recordsDataSource.deleteRecordAndFileForever(recordedRecordId)
        }
        stopForegroundService()
    }

    /** Shows the user-facing message [ErrorParser] maps [exception] to. */
    private fun showRecorderError(exception: AppException) {
        emitEvent(AudioRecordingServiceEvent.ShowErrorSnack(
            applicationContext.getString(ErrorParser.parseException(exception))
        ))
    }

    fun handleRecordingProgress(durationMills: Long, amplitude: Int) {
        _recordingState.value = _recordingState.value.copy(
            recordingState = RecordingState.PROGRESS,
        )
        val state = _recordingState.value
        state.recordingFormat?.let { format ->
            val now = System.currentTimeMillis()
            if (now - lastAvailableSpaceCheckTime >= AppConstants.MIN_REMAIN_RECORDING_TIME / 2) {
                lastAvailableSpaceCheckTime = now
                val space = fileDataSource.getAvailableSpace()
                val availableTimeSeconds = convertSpaceBytesToTimeInSeconds(
                    spaceBytes = space,
                    recordingFormat = format,
                    sampleRate = state.sampleRate,
                    bitrate = state.bitrate,
                    channels = state.channelCount,
                )
                if (availableTimeSeconds < AppConstants.MIN_REMAIN_RECORDING_TIME / 1000) {
                    //There is running out space on the device.
                    //Stop recording before it completely run out.
                    audioRecorder.stopRecording()
                }
            }
        }

        // Derive sample count from durationMills so waveform stays in sync with the
        // recorder's clock (the single source of truth) instead of counting timer ticks
        // which drift due to scheduling jitter.
        val newSampleCount =
            (durationMills / AppConstants.RECORDING_VISUALIZATION_INTERVAL_NEW).toInt()
        val samplesToAdd = (newSampleCount - totalRecordingSampleCount).coerceAtLeast(0)
        val scaledAmplitude = (amplitude * WAVEFORM_AMPLITUDE_SCALE).toInt()

        // If the timer skipped ticks, fill the gap by repeating the current amplitude
        // so the waveform buffer stays aligned with the time-derived sample count.
        repeat(minOf(samplesToAdd, recordingAmplitudeBufferSize)) {
            recordingAmplitudes.addLast(scaledAmplitude)
            if (recordingAmplitudes.size > recordingAmplitudeBufferSize) {
                recordingAmplitudes.removeFirst()
            }
        }
        totalRecordingSampleCount = newSampleCount

        val amps = recordingAmplitudes.toIntArray()
        val waveformDataOffset =
            (totalRecordingSampleCount - amps.size).coerceAtLeast(0)
        val widthScale =
            durationMills * (AppConstantsV2.DEFAULT_WIDTH_SCALE / AppConstantsV2.SHORT_RECORD)

        _recordingState.value = _recordingState.value.copy(
            durationMills = durationMills,
            amplitude = amplitude,
            amplitudes = amps,
            totalSampleCount = totalRecordingSampleCount,
            waveformDataOffset = waveformDataOffset,
            widthScale = widthScale,
        )
    }

    /**
     * Picks what this recording captures.
     *
     * System audio needs a projection granted for *this* start. Both entry points collect that
     * consent before starting the service, so a missing projection here means the token could not
     * be redeemed (it is single-use from Android 14) rather than a user choice. The recording
     * falls back to the microphone instead of failing outright, and the stored preference is left
     * alone so the next attempt still tries system audio.
     *
     * When a recording is split on [prefs].maxRecordingDurationMills the next part comes through
     * here again with no new intent; it reuses the same live projection, which stays valid until
     * the service releases it.
     */
    private fun resolveAudioInput(): AudioInput {
        val source = prefs.settingAudioSource
        if (!source.isSystemAudio) {
            return AudioInput.Mic(source.value)
        }
        if (!isSystemAudioCaptureSupported()) {
            // Settings never offer system audio below Android 10, but a restored backup or a
            // migrated device can still carry it - and its sentinel is not a microphone source.
            Timber.w("System audio is stored but unsupported on this device; using the mic")
            return AudioInput.Mic(DefaultValues.DefaultAudioSource.value)
        }
        val projection = mediaProjection
        if (projection == null) {
            Timber.w("System audio was selected but no MediaProjection was granted; using the mic")
            return AudioInput.Mic(DefaultValues.DefaultAudioSource.value)
        }
        return AudioInput.SystemPlayback(projection)
    }

    // - Has available space
    // - Is already recoding
    // - Create a record file
    // - Create empty record in the database with created file path
    // - Set it as active record
    // - Start recording
    private suspend fun handleStartRecording(recordName: String): Long? {
        val prefix = capture
        val audioInput = prefix ?: resolveAudioInput()
        val rawFormat = prefix?.format ?: prefs.settingRecordingFormat
        val format = if (rawFormat == RecordingFormat.ThreeGp && audioInput is AudioInput.SystemPlayback) {
            prefs.settingRecordingFormat = DefaultValues.DefaultRecordingFormat
            DefaultValues.DefaultRecordingFormat
        } else {
            rawFormat
        }
        val sampleRate = prefix?.rate ?: prefs.settingSampleRate.value
        val bitrate = prefs.settingBitrate.value
        val channelCount = prefix?.channels ?: prefs.settingChannelCount.value

        startingAudioSource = audioInput.analyticsLabel()
        val availableSpaceBytes = fileDataSource.getAvailableSpace()
        val availableTimeSeconds = convertSpaceBytesToTimeInSeconds(
            spaceBytes = availableSpaceBytes,
            recordingFormat = format,
            sampleRate = sampleRate,
            bitrate = bitrate,
            channels = channelCount
        )

        if (availableTimeSeconds <= (AppConstants.MIN_REMAIN_RECORDING_TIME + (prefix?.prefixMs ?: 0)) / 1000) {
            Timber.e("Not enough space to start recording, available time: $availableTimeSeconds s")
            analyticsTracker.trackRecordingStartFailed(
                buildRecordingStartFailure(
                    reason = RecordingStartFailureReason.NOT_ENOUGH_SPACE,
                    format = format.value,
                    sampleRate = sampleRate,
                    bitrate = bitrate,
                    channelCount = channelCount,
                    availableSpaceBytes = availableSpaceBytes,
                )
            )
            emitEvent(AudioRecordingServiceEvent.ShowErrorSnack(getString(R.string.msg_not_enough_storage_space)))
            stopForegroundService()
            return null
        }
        if (audioRecorder.isRecording) {
            Timber.e("Can't start recording, recording is already in progress")
            analyticsTracker.trackRecordingStartFailed(
                buildRecordingStartFailure(
                    reason = RecordingStartFailureReason.ALREADY_RECORDING,
                    format = format.value,
                    sampleRate = sampleRate,
                    bitrate = bitrate,
                    channelCount = channelCount,
                    availableSpaceBytes = availableSpaceBytes,
                )
            )
            return null
        }
        try {
            val recordFile = fileDataSource.createRecordFile(addExtension(recordName))
            // Use the actual file name (without extension) in case a suffix was added to avoid collision
            val actualRecordName = recordFile.nameWithoutExtension
            if (prefs.recordedRecordPartCounter == 0) prefs.recordedRecordBaseName = actualRecordName
            val record = Record(
                id = 0,
                name = actualRecordName,
                durationMills = 0,
                created = recordFile.lastModified(),
                added = System.currentTimeMillis(),
                removed = Long.MAX_VALUE,
                path = recordFile.absolutePath,
                format = format.value,
                size = 0,
                sampleRate = sampleRate,
                channelCount = channelCount,
                bitrate = if (format.hasBitrate) bitrate else 0,
                isBookmarked = false,
                isWaveformProcessed = false,
                isMovedToRecycle = false,
                amps = intArrayOf(),
                description = recordingDescription(
                    actualRecordName, prefs.autoDescription, prefs.descriptionFormat,
                    recordFile.lastModified(), (prefs.recordCounter - 1).coerceAtLeast(1),
                    prefs.customDescriptionFormat
                ),
            )
            val id = recordsDataSource.insertRecord(record)
            prefs.activeRecordId = -1
            prefs.recordedRecordId = id
            prefs.recordedRecordPartCounter += 1

            _recordingState.value = _recordingState.value.copy(
                recordId = id,
                recordName = actualRecordName,
                recordingFormat = format,
                sampleRate = sampleRate,
                bitrate = bitrate,
                channelCount = channelCount,
                // Belongs to the record just inserted, so it starts at zero even when the
                // previous part left a duration behind: handleRecorderError() reads this to
                // tell a recording that captured audio from an empty stub, and a start that
                // fails before OnStartRecording never gets to reset it.
                durationMills = 0L,
            )

            locationJob?.cancel()
            location = if (prefs.autoLocation) RecordingLocation() else null
            locationJob = location?.let { lookup ->
                serviceScope.launch { lookup.resolve(applicationContext) }
            }

            // Set before starting, because a recorder can report its failure synchronously.
            isStartingRecording = true
            val started = audioRecorder.startRecording(
                outputFile = recordFile,
                channelCount = channelCount,
                sampleRate = sampleRate,
                bitrate = bitrate,
                maxRecordingDurationMills = limits.nextLimitMs.let {
                    if (it > 0) it + (prefix?.prefixMs ?: 0).toInt() else 0
                },
                audioInput = audioInput,
            )
            if (started && stopRequested) audioRecorder.stopRecording()
            return id
        } catch (e: CantCreateFileException) {
            Timber.e(e, "Failed to start recording with name: $recordName")
            isStartingRecording = false
            analyticsTracker.trackRecordingStartFailed(
                buildRecordingStartFailure(
                    reason = RecordingStartFailureReason.CANT_CREATE_FILE,
                    format = format.value,
                    sampleRate = sampleRate,
                    bitrate = bitrate,
                    channelCount = channelCount,
                    availableSpaceBytes = availableSpaceBytes,
                    error = e,
                )
            )
            val cantCreateFileMsg = applicationContext.getString(R.string.error_cant_create_file)
            val failedToStartRecordingMsg = applicationContext.getString(R.string.error_failed_to_start_recording)
            emitEvent(AudioRecordingServiceEvent.ShowErrorSnack(
                "$failedToStartRecordingMsg\n$cantCreateFileMsg"
            ))
            stopForegroundService()
        }
        return null
    }

    /**
     * Builds the report for a recording that failed to start.
     *
     * The settings default to the ones in [_recordingState], which [handleStartRecording] fills in
     * right before it touches the recorder - so a failure reported from the recorder-events
     * collector still describes the attempt that failed, not the preferences as they are now.
     * The call sites that fail before that point pass their values explicitly.
     */
    @Suppress("LongParameterList")
    private fun buildRecordingStartFailure(
        reason: RecordingStartFailureReason,
        format: String = _recordingState.value.recordingFormat?.value ?: ANALYTICS_VALUE_NONE,
        sampleRate: Int = _recordingState.value.sampleRate,
        bitrate: Int = _recordingState.value.bitrate,
        channelCount: Int = _recordingState.value.channelCount,
        availableSpaceBytes: Long = runCatching { fileDataSource.getAvailableSpace() }
            .getOrDefault(ANALYTICS_VALUE_UNKNOWN_NUMBER),
        error: Throwable? = null,
    ) = RecordingStartFailure(
        reason = reason,
        format = format,
        sampleRate = sampleRate,
        bitrate = bitrate,
        channelCount = channelCount,
        audioSource = startingAudioSource,
        availableSpaceBytes = availableSpaceBytes,
        error = error,
    )

    /** Capture source label reported with a recording start failure. */
    private fun AudioInput.analyticsLabel(): String = when (this) {
        is PreCapture -> source.analyticsLabel()
        is AudioInput.Mic -> AudioSource.fromValue(audioSource).name.lowercase()
        is AudioInput.SystemPlayback -> AudioSource.SYSTEM_AUDIO.name.lowercase()
    }

    /** Whether the user has chosen to record system audio and this build/device can do it. */
    private fun isSystemAudioSelected(): Boolean =
        prefs.settingAudioSource.isSystemAudio && isSystemAudioCaptureSupported()

    private fun Intent.hasProjectionConsent(): Boolean =
        getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED) == Activity.RESULT_OK &&
            projectionDataExtra() != null

    @Suppress("DEPRECATION")
    private fun Intent.projectionDataExtra(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        } else {
            getParcelableExtra(EXTRA_PROJECTION_DATA)
        }

    /**
     * Turns the consent result carried by [intent] into a live [MediaProjection].
     *
     * Failing here is not fatal: [handleStartRecording] sees a null projection and records the
     * microphone instead, which is better than refusing to record at all.
     */
    private fun createMediaProjection(intent: Intent) {
        val data = intent.projectionDataExtra() ?: return
        val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            Timber.e("MediaProjectionManager is unavailable")
            return
        }
        val projection = try {
            manager.getMediaProjection(resultCode, data)
        } catch (e: IllegalStateException) {
            // Thrown when the consent token has already been used - it is single-use from
            // Android 14, so a re-delivered start intent lands here.
            Timber.e(e, "Failed to obtain a MediaProjection")
            null
        } catch (e: SecurityException) {
            Timber.e(e, "Failed to obtain a MediaProjection")
            null
        }
        if (projection == null) {
            Timber.e("MediaProjection was not granted")
            return
        }
        // Registering a callback is mandatory from Android 14, and onStop is how we learn the
        // user revoked the capture from the system UI mid-recording.
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                Timber.d("MediaProjection stopped by the system or the user")
                if (status.buffering) stopForegroundService()
                else if (status.active) {
                    RecordingTileState.setActive(true)
                    stopRecording()
                }
            }
        }
        projection.registerCallback(callback, mainHandler)
        mediaProjection = projection
        mediaProjectionCallback = callback
    }

    private fun releaseMediaProjection() {
        val projection = mediaProjection ?: return
        mediaProjection = null
        mediaProjectionCallback?.let { projection.unregisterCallback(it) }
        mediaProjectionCallback = null
        try {
            projection.stop()
        } catch (e: IllegalStateException) {
            Timber.e(e, "MediaProjection stop failed")
        }
    }

    private fun startForegroundWithNotification(withMediaProjection: Boolean = false) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification)
            return
        }
        var type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
        if (withMediaProjection) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (prefs.autoLocation && locationIssue() == null) {
            try {
                startForeground(NOTIFICATION_ID, notification, type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                return
            } catch (_: SecurityException) {
                // A shortcut may be allowed to start the recorder but lack while-in-use location.
                Timber.w("Location foreground access unavailable")
            }
        }
        startForeground(NOTIFICATION_ID, notification, type)
    }

    private fun handlePauseResumeAction() {
        if (audioRecorder.isPaused) {
            audioRecorder.resumeRecording()
        } else if (audioRecorder.isRecording) {
            audioRecorder.pauseRecording()
        }
    }

    fun pauseRecording() {
        if (audioRecorder.isRecording && !audioRecorder.isPaused) {
            audioRecorder.pauseRecording()
        }
    }

    fun resumeRecording() {
        if (audioRecorder.isRecording && audioRecorder.isPaused) {
            audioRecorder.resumeRecording()
        }
    }

    fun discardRecording() {
        discard = true
        stopRecording()
    }

    private fun publish(record: Record, tree: String?): Record {
        return recordingFolder.publish(record, tree) ?: record.also {
            mainHandler.post {
                Toast.makeText(applicationContext, R.string.folder_fallback, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun stopRecording() {
        if (!status.active || !::audioRecorder.isInitialized) return
        stopRequested = true
        capture?.pcm?.finish()
        audioRecorder.stopRecording()
    }

    private suspend fun handleRecordingStopped(limitReached: Boolean = false): Boolean {
        // - Read recorded file info
        // - Update recorded file duration, size, format, bitrate, sample rate, channel count
        // - Move updated to recycle if requested to delete the record, otherwise set it as active record
        return withContext(ioDispatcher) {
            var startNextPart = false
            val recordedRecordId = prefs.recordedRecordId
            prefs.recordedRecordId = -1
            if (recordedRecordId >= 0) {
                val original = recordsDataSource.getRecord(recordedRecordId)
                if (original != null) {
                    val file = File(original.path)
                    val info = AudioDecoder.readRecordInfo(file)
                    val split = limitReached && !stopRequested && limits.shouldContinue(
                        (info.duration / 1000 - (capture?.prefixMs ?: 0)).coerceAtLeast(0),
                        original.format == RecordingFormat.Wav.value && file.length() >= MAX_WAV_DATA_BYTES
                    )
                    // Finalize the first segment name before writing the title and comment.
                    val record = if (split && prefs.recordedRecordPartCounter == 1) {
                        val partName = getPartName(original.name, 1)
                        val part = if (original.description == original.name && prefs.descriptionFormat == null) {
                            original.copy(description = partName)
                        } else original
                        if (recordsDataSource.renameRecord(part, partName)) {
                            part.copy(name = partName, path = File(file.parentFile, "$partName.${file.extension}").absolutePath)
                        } else original
                    } else original
                    // Give short recordings a bounded grace period, never delay a part switch.
                    val lookup = location.takeIf { prefs.autoLocation }
                    if (lookup != null && !split) {
                        kotlinx.coroutines.withTimeoutOrNull(1500L) { locationJob?.join() }
                    }
                    locationJob?.cancel()
                    locationJob = null
                    val address = lookup?.result().orEmpty()
                    location = null
                    val output = File(record.path)
                    if (isDescriptionFileWriteSupported(record.format)) {
                        output.writeTags(
                            record.name, prefs.recordAuthorName,
                            record.description.takeIf { prefs.saveDescriptionToFile },
                            address.takeIf { prefs.saveLocationToFile }
                        )
                    }
                    val recordUpdated = record.copy(
                        address = address,
                        durationMills = info.duration / 1000,
                        format = info.format,
                        size = output.length(),
                        sampleRate = info.sampleRate,
                        channelCount = info.channelCount,
                        bitrate = if (record.format.convertToRecordingFormat()?.hasBitrate == true) info.bitrate else 0,
                    )
                    val success = recordsDataSource.updateRecord(recordUpdated)
                    // Do not wait for a large file copy between two segments. Finish pending
                    // work before the final stop can tear down the foreground service.
                    if (!split) {
                        publishingPart?.join()
                        publishingPart = null
                    }
                    val saved = when {
                        !success || !saveToFolder || discard -> recordUpdated
                        split -> {
                            val previous = publishingPart
                            val tree = recordingTree
                            publishingPart = serviceScope.launch {
                                previous?.join()
                                publish(recordUpdated, tree)
                            }
                            recordUpdated
                        }
                        else -> publish(recordUpdated, recordingTree)
                    }
                    _recordingState.value = _recordingState.value.copy(
                        recordingState = RecordingState.STOPPED,
                    )
                    if (success) {
                        prefs.activeRecordId = recordedRecordId
                        startNextPart = split
                        emitEvent(AudioRecordingServiceEvent.ShowInfoSnack(
                            if (lookup != null && address.isBlank()) {
                                getString(R.string.saved_without_location, getString(lookup.issue))
                            } else getString(R.string.msg_recording_saved_with_name, saved.name)
                        ))
                        if (!split) {
                            emitEvent(AudioRecordingServiceEvent.RecordingStopped(
                                recordId = recordedRecordId,
                                recordName = saved.name,
                            ))
                        }
                    } else {
                        //Failed to save record
                        emitEvent(AudioRecordingServiceEvent.ShowErrorSnack(
                            applicationContext.getString(R.string.msg_save_recording_failed)
                        ))
                    }
                } else {
                   //Failed to save record
                    emitEvent(AudioRecordingServiceEvent.ShowErrorSnack(
                        applicationContext.getString(R.string.msg_save_recording_failed)
                    ))
                }
                capture = null
                if (!startNextPart) {
                    resetRecordedRecordPartCounter()
                    withContext(Dispatchers.Main.immediate) {
                        if (status.preRecording) beginBuffering() else stopForegroundService()
                    }
                }
            }
            startNextPart
        }
    }

    /**
     * Rebuilds a record whose file was left without a readable container by a failed stop.
     *
     * The audio itself survives such a failure - only the index the player needs is missing - so
     * the file goes through the same restoration the broken-record dialog runs after a
     * force-kill. On success the record is completed the way [handleRecordingStopped] completes
     * a normal one: metadata read back from the recovered file and
     * the record made active. Returns false when nothing playable came back, leaving the caller
     * to report the failure to the user.
     */
    private suspend fun recoverUnfinalizedRecord(recordId: Long): Boolean {
        return withContext(ioDispatcher) {
            val record = recordsDataSource.getRecord(recordId) ?: return@withContext false
            val recovered = if (recordsDataSource.restoreBrokenRecord(recordId)) {
                recordsDataSource.getRecord(recordId)
            } else {
                null
            }
            // A restore that came back without a duration left the file as unplayable as it was.
            if (recovered == null || recovered.durationMills <= 0) {
                Timber.e("Failed to recover the record left by a failed stop: id=$recordId")
                analyticsTracker.trackBrokenRecordRestoreFailed(format = record.format)
                return@withContext false
            }
            analyticsTracker.trackBrokenRecordRestoreSuccess(format = recovered.format)
            val saved = if (saveToFolder && !discard) publish(recovered, recordingTree) else recovered
            prefs.activeRecordId = recordId
            _recordingState.value = _recordingState.value.copy(
                recordingState = RecordingState.STOPPED,
            )
            emitEvent(AudioRecordingServiceEvent.ShowInfoSnack(
                applicationContext.getString(R.string.msg_recording_saved_with_name, saved.name)
            ))
            emitEvent(AudioRecordingServiceEvent.RecordingStopped(
                recordId = recordId,
                recordName = saved.name,
            ))
            resetRecordedRecordPartCounter()
            true
        }
    }

    private fun stopForegroundService() {
        capture?.pcm?.finish()
        capture = null
        locationJob?.cancel()
        locationJob = null
        location = null
        RecordingTileState.setActive(false)
        isStartingRecording = false
        releaseMediaProjection()
        recordingAmplitudes.clear()
        totalRecordingSampleCount = 0
        _recordingState.value = RecordingServiceState()
        stopNotificationUpdates()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startNotificationUpdates() {
        notificationHandler.postDelayed(object : Runnable {
            override fun run() {
                if (audioRecorder.isRecording) {
                    updateNotification()
                    notificationHandler.postDelayed(this, NOTIFICATION_UPDATE_INTERVAL)
                }
            }
        }, NOTIFICATION_UPDATE_INTERVAL)
    }

    private fun stopNotificationUpdates() {
        notificationHandler.removeCallbacksAndMessages(null)
    }

    private fun updateNotification() {
        val notification = buildNotification()
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification {
        val state = _recordingState.value
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, HomeActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            flags
        )

        if (status.buffering) {
            fun actionIntent(command: String) = PendingIntent.getService(
                this, 0, Intent(this, AudioRecordingService::class.java).setAction(command), flags
            )
            return NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.pre_record_live, prefs.preRecordSeconds))
                .setContentText(getString(R.string.pre_record_notification))
                .setSmallIcon(R.drawable.ic_tile_pre_record)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(R.drawable.ic_tile_rec, getString(R.string.pre_record_continue), actionIntent(ACTION_CONTINUE))
                .addAction(R.drawable.ic_stop, getString(R.string.pre_record_discard), actionIntent(ACTION_DISCARD))
                .build()
        }

        val pauseResumeIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, AudioRecordingService::class.java).apply {
                action = ACTION_PAUSE_RESUME_RECORDING
            },
            flags
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AudioRecordingService::class.java).apply {
                action = ACTION_STOP_RECORDING
            },
            flags
        )

        val pauseResumeIcon: Int
        val pauseResumeText: String
        val statusText: String

        if (state.isPaused()) {
            pauseResumeIcon = R.drawable.ic_recording_light
            pauseResumeText = getString(R.string.button_resume)
            statusText = getString(R.string.status_recording_paused)
        } else {
            pauseResumeIcon = R.drawable.ic_pause_light
            pauseResumeText = getString(R.string.button_pause)
            statusText = getString(R.string.status_recording_active)
        }

        val durationText = TimeUtils.formatTimeIntervalHourMinSec2(state.durationMills)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(statusText)
            .setContentText(durationText)
            .setSmallIcon(R.drawable.ic_record_rec)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(pauseResumeIcon, pauseResumeText, pauseResumeIntent)
            .addAction(R.drawable.ic_stop, getString(R.string.button_stop), stopIntent)
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setShowActionsInCompactView(0, 1)
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setDefaults(0)
            .setSound(null)
            .build()
    }

    private fun addExtension(name: String): String {
        return "$name.${prefs.settingRecordingFormat.value}"
    }

    private fun getPartName(baseName: String, partCounter: Int): String {
        return "${baseName}_$partCounter"
    }

    private suspend fun handleMaxDurationReachedInternal() {
        // Save the current recording first
        if (!handleRecordingStopped(limitReached = true)) return

        val partCounter = prefs.recordedRecordPartCounter
        val activeRecord = withContext(ioDispatcher) {
            recordsDataSource.getActiveRecord()
        }

        activeRecord?.let {
            val baseName = prefs.recordedRecordBaseName
            if (baseName != null) {
                val incrementedPart = partCounter + 1

                // Get record part name for the next part and start recording
                val recordName = getPartName(baseName, incrementedPart)
                val recordId = handleStartRecording(recordName)
                recordId?.let {
                    emitEvent(
                        AudioRecordingServiceEvent.NewRecordingPartStarted(
                            part = incrementedPart, recordId = recordId,
                        )
                    )
                }
            } else {
                //In case if there something wrong with base record name, just start normal recording.
                handleStartRecording(prefs.settingNamingFormat.getNewRecordName(prefs))
            }
        } ?: run {
            // Failed to get active record after max duration was reached.
            // The current part was already saved; we can't start the next part, so stop the service.
            Timber.e("AudioRecordingService: failed to get active record after max duration reached")
            emitEvent(AudioRecordingServiceEvent.ShowErrorSnack(
                applicationContext.getString(R.string.error_on_recording)
            ))
            resetRecordedRecordPartCounter()
            stopForegroundService()
        }
    }

    private fun convertSpaceBytesToTimeInSeconds(
        spaceBytes: Long,
        recordingFormat: RecordingFormat,
        sampleRate: Int,
        bitrate: Int,
        channels: Int
    ): Long {
        return when (recordingFormat) {
            RecordingFormat.M4a,
            RecordingFormat.ThreeGp -> {
                // For compressed formats, use bitrate
                if (bitrate > 0) {
                    (spaceBytes * 8) / bitrate
                } else {
                    Long.MAX_VALUE
                }
            }
            RecordingFormat.Wav -> {
                // For WAV: bytes per second = sampleRate * channels * 2 (16-bit)
                val bytesPerSecond = sampleRate * channels * 2
                if (bytesPerSecond > 0) {
                    spaceBytes / bytesPerSecond
                } else {
                    Long.MAX_VALUE
                }
            }
        }
    }

    fun resetRecordedRecordPartCounter() {
        prefs.recordedRecordPartCounter = 0
    }

    private fun emitEvent(event: AudioRecordingServiceEvent) {
        serviceScope.launch {
            _event.emit(event)
        }
    }
}

data class RecordingServiceState(
    val recordingFormat: RecordingFormat? = null,
    val sampleRate: Int = 0,
    val bitrate: Int = 0,
    val channelCount: Int = 0,
    val recordingState: RecordingState = RecordingState.IDLE,
    val durationMills: Long = 0L,
    val amplitude: Int = 0,
    val recordId: Long = -1L,
    val recordName: String? = null,
    /** Sliding-window amplitude buffer snapshot for waveform rendering. */
    val amplitudes: IntArray = intArrayOf(),
    /** Total number of amplitude samples received during the current recording session. */
    val totalSampleCount: Int = 0,
    /** Offset of the first element in [amplitudes] relative to the total sample timeline. */
    val waveformDataOffset: Int = 0,
    /** Width scale for waveform rendering. */
    val widthScale: Float = 1.5f,
) {

    fun isRecording(): Boolean {
        return this.recordingState == RecordingState.STARTED
                || this.recordingState == RecordingState.PROGRESS
                || this.recordingState == RecordingState.RESUMED
                || this.recordingState == RecordingState.PAUSED
    }

    fun isPaused(): Boolean {
        return this.recordingState == RecordingState.PAUSED
    }

    fun isStoppedRecording(): Boolean {
        return this.recordingState == RecordingState.STOPPED
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RecordingServiceState) return false
        if (recordingFormat != other.recordingFormat) return false
        if (sampleRate != other.sampleRate) return false
        if (bitrate != other.bitrate) return false
        if (channelCount != other.channelCount) return false
        if (recordingState != other.recordingState) return false
        if (durationMills != other.durationMills) return false
        if (amplitude != other.amplitude) return false
        if (recordId != other.recordId) return false
        if (recordName != other.recordName) return false
        if (!amplitudes.contentEquals(other.amplitudes)) return false
        if (totalSampleCount != other.totalSampleCount) return false
        if (waveformDataOffset != other.waveformDataOffset) return false
        if (widthScale != other.widthScale) return false
        return true
    }

    override fun hashCode(): Int {
        var result = recordingFormat?.hashCode() ?: 0
        result = 31 * result + sampleRate
        result = 31 * result + bitrate
        result = 31 * result + channelCount
        result = 31 * result + recordingState.hashCode()
        result = 31 * result + durationMills.hashCode()
        result = 31 * result + amplitude
        result = 31 * result + recordId.hashCode()
        result = 31 * result + (recordName?.hashCode() ?: 0)
        result = 31 * result + amplitudes.contentHashCode()
        result = 31 * result + totalSampleCount
        result = 31 * result + waveformDataOffset
        result = 31 * result + widthScale.hashCode()
        return result
    }
}

enum class RecordingState {
    IDLE,
    STARTED,
    PROGRESS,
    PAUSED,
    RESUMED,
    STOPPED,
}

/**
 * Calculates how many amplitude samples fit in half the waveform view width.
 *
 * The calculation mirrors the rendering math in WaveformComposeView:
 *   pxPerMill  = screenWidth × DEFAULT_WIDTH_SCALE / SHORT_RECORD
 *   pxPerSample = pxPerMill × RECORDING_VISUALIZATION_INTERVAL_NEW
 *   bufferSize  = (screenWidth / 2) / pxPerSample
 */
private fun calculateRecordingAmplitudeBufferSize(): Int {
    val screenWidthPx = Resources.getSystem().displayMetrics.widthPixels
    val pxPerMill = screenWidthPx * AppConstantsV2.DEFAULT_WIDTH_SCALE / AppConstantsV2.SHORT_RECORD
    val pxPerSample = pxPerMill * AppConstants.RECORDING_VISUALIZATION_INTERVAL_NEW
    return ((screenWidthPx / 2f) / pxPerSample).toInt() + 5
}

sealed class AudioRecordingServiceEvent {
    data class ShowErrorSnack(val message: String) : AudioRecordingServiceEvent()
    data class ShowInfoSnack(val message: String) : AudioRecordingServiceEvent()
    data class NewRecordingPartStarted(val part: Int, val recordId: Long) : AudioRecordingServiceEvent()
    /**
     * Emitted after the recording file has been successfully saved and
     * [prefs.activeRecordId] has been set to [recordId].
     */
    data class RecordingStopped(val recordId: Long, val recordName: String?) : AudioRecordingServiceEvent()
}
