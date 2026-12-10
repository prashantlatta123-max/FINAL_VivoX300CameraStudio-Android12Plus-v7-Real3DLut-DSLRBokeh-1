package com.vivox300.camerastudio.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Binder
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.vivox300.camerastudio.CameraStudioApp
import com.vivox300.camerastudio.MainActivity
import com.vivox300.camerastudio.engine.DslrBokehPortraitEngine
import com.vivox300.camerastudio.engine.NeuralSubjectCutoutEngine
import com.vivox300.camerastudio.engine.NightAstroFusionEngine
import com.vivox300.camerastudio.engine.Real3DLutEngine
import com.vivox300.camerastudio.model.CameraMode
import com.vivox300.camerastudio.model.CaptureJobConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

class CameraProcessingService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): CameraProcessingService = this@CameraProcessingService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var lutEngine: Real3DLutEngine
    private lateinit var bokehEngine: DslrBokehPortraitEngine
    private val cutoutEngine = NeuralSubjectCutoutEngine()
    private val nightAstroEngine = NightAstroFusionEngine()

    private data class QueuedJob(
        val frames: List<Bitmap>,
        val config: CaptureJobConfig,
        val onDone: (savedUri: String?) -> Unit
    )

    private val jobQueue = ConcurrentLinkedQueue<QueuedJob>()
    private var isWorkerRunning = false

    private val _progressPercent = MutableStateFlow(0)
    val progressPercent: StateFlow<Int> = _progressPercent.asStateFlow()

    private val _stageLabel = MutableStateFlow("")
    val stageLabel: StateFlow<String> = _stageLabel.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        lutEngine = Real3DLutEngine(this)
        bokehEngine = DslrBokehPortraitEngine(lutEngine)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pct = _progressPercent.value.coerceIn(1, 99)
        val label = _stageLabel.value.ifBlank { "Processing high-quality photo..." }
        enterForegroundSafe(pct, label)
        return START_NOT_STICKY
    }

    private fun enterForegroundSafe(percent: Int, text: String) {
        try {
            ServiceCompat.startForeground(
                this,
                CameraStudioApp.NOTIFICATION_ID,
                buildProgressNotification(percent, text),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (_: Exception) {
        }
    }

    fun enqueueBurstCapture(
        frames: List<Bitmap>,
        config: CaptureJobConfig,
        onDone: (savedUri: String?) -> Unit
    ) {
        jobQueue.add(QueuedJob(frames, config, onDone))
        _isBusy.value = true
        _progressPercent.value = 3
        _stageLabel.value = "Queued ${frames.size} frame(s)..."
        enterForegroundSafe(3, _stageLabel.value)

        if (!isWorkerRunning) {
            isWorkerRunning = true
            serviceScope.launch { drainQueue() }
        }
    }

    private suspend fun drainQueue() {
        while (true) {
            val next = jobQueue.poll()
            if (next == null) {
                isWorkerRunning = false
                _isBusy.value = false
                _progressPercent.value = 100
                _stageLabel.value = "Completed"
                updateNotification(100, "Photo saved (100%)", ongoing = false)
                stopForeground(STOP_FOREGROUND_DETACH)
                break
            }

            _isBusy.value = true
            _progressPercent.value = 5
            _stageLabel.value = "Starting ${next.config.mode.label} pipeline..."
            updateNotification(5, _stageLabel.value, ongoing = true)

            val savedUri = runPipelineForJob(next)
            next.onDone(savedUri)
        }
    }

    private fun runPipelineForJob(job: QueuedJob): String? {
        val cfg = job.config
        var workingBitmap = job.frames.first()
        val createdBitmaps = ArrayList<Bitmap>()

        fun reportProgress(label: String, pct: Int) {
            val bounded = pct.coerceIn(0, 100)
            _stageLabel.value = label
            _progressPercent.value = bounded
            updateNotification(bounded, "$label ($bounded%)", ongoing = true)
        }

        return try {
            reportProgress("Preparing ${job.frames.size} frame(s)...", 10)

            when (cfg.mode) {
                CameraMode.PHOTO -> {
                    val fused = nightAstroEngine.processBurst(
                        frames = job.frames,
                        mode = CameraMode.PHOTO,
                        hdrEnabled = cfg.hdrEnabled,
                        astroModeEnabled = false,
                        onProgress = { label, pct -> reportProgress(label, pct) }
                    )
                    if (fused !== workingBitmap) createdBitmaps.add(fused)

                    val lutOut = lutEngine.applyLut(
                        source = fused,
                        preset = cfg.photoLut,
                        strength = cfg.photoLutStrength,
                        onProgress = { label, pct -> reportProgress(label, pct) }
                    )
                    if (lutOut !== fused) createdBitmaps.add(lutOut)
                    workingBitmap = lutOut
                }
                CameraMode.PORTRAIT -> {
                    val cutout = cutoutEngine.computeCutoutAndDepth(
                        bitmap = workingBitmap,
                        onProgress = { label, pct -> reportProgress(label, pct) }
                    )
                    val portrait = bokehEngine.renderPortrait(
                        source = workingBitmap,
                        cutout = cutout,
                        style = cfg.portraitBokehStyle,
                        blurStrength = cfg.blurStrength,
                        bokehStrength = cfg.bokehStrength,
                        effectStrength = cfg.effectStrength,
                        colorLut = cfg.portraitColorLut,
                        colorStrength = cfg.portraitColorStrength,
                        onProgress = { label, pct -> reportProgress(label, pct) }
                    )
                    if (portrait !== workingBitmap) createdBitmaps.add(portrait)
                    workingBitmap = portrait
                }
                CameraMode.NIGHT -> {
                    val nightOut = nightAstroEngine.processBurst(
                        frames = job.frames,
                        mode = CameraMode.NIGHT,
                        hdrEnabled = true,
                        astroModeEnabled = cfg.astroModeEnabled,
                        onProgress = { label, pct -> reportProgress(label, pct) }
                    )
                    if (nightOut !== workingBitmap) createdBitmaps.add(nightOut)
                    workingBitmap = nightOut
                }
            }

            reportProgress("Saving high-quality photo...", 95)
            val tag = if (cfg.mode == CameraMode.NIGHT && cfg.astroModeEnabled) "NightAstro" else cfg.mode.label
            val uri = saveBitmapToMediaStore(this, workingBitmap, tag)
            reportProgress("Done", 100)
            uri
        } catch (_: Exception) {
            null
        } finally {
            for (bmp in createdBitmaps) {
                if (!bmp.isRecycled) bmp.recycle()
            }
            for (frame in job.frames) {
                if (!frame.isRecycled) frame.recycle()
            }
        }
    }

    private fun saveBitmapToMediaStore(context: Context, bitmap: Bitmap, modeTag: String): String? {
        val resolver = context.contentResolver
        val filename = "VivoX300_${modeTag}_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/VivoX300CameraStudio")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(itemUri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
            itemUri.toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun buildProgressNotification(percent: Int, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CameraStudioApp.CHANNEL_PROCESSING_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Vivo X300 Camera Processing — $percent%")
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(percent < 100)
            .setProgress(100, percent.coerceIn(0, 100), false)
            .build()
    }

    private fun updateNotification(percent: Int, text: String, ongoing: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CameraStudioApp.CHANNEL_PROCESSING_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Camera Processing — $percent%")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setProgress(100, percent.coerceIn(0, 100), false)
            .build()
        nm.notify(CameraStudioApp.NOTIFICATION_ID, notif)
    }

    override fun onDestroy() {
        cutoutEngine.close()
        serviceScope.cancel()
        super.onDestroy()
    }
}
