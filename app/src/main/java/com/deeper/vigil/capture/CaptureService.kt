package com.deeper.vigil.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.evidence.EvidenceDelivery
import com.deeper.vigil.evidence.EvidenceMediaType
import com.deeper.vigil.evidence.EvidenceStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Owner-enabled intruder capture: front+back photo, front+back 10s video, 10s audio,
 * sequentially. Each file is encrypted into EvidenceStore and queued for Telegram/email.
 * Runs as a visible foreground service (camera|microphone) as Android requires; if the
 * refuses a locked-screen background start, requested steps are queued for automatic retry
 * after the device-admin successful-unlock callback.
 */
class CaptureService : Service() {

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var running = false
    @Volatile private var stopRequested = false
    @Volatile private var captureTask: Future<*>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopRequested = true
        captureTask?.cancel(true)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            captureTask?.cancel(true)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val force = intent?.getBooleanExtra(EXTRA_FORCE, false) == true
        val onlySteps = intent?.getStringArrayListExtra(EXTRA_STEPS)
            ?.mapNotNull { runCatching { CapturePolicy.Step.valueOf(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
        val settings = VigilSettings(this)
        val requestedPlan = onlySteps ?: CapturePolicy.plan(
            settings.capturePhotos,
            settings.captureVideos,
            settings.captureAudio,
        )
        if (!hasPermission(Manifest.permission.CAMERA)) {
            log("تعذر بدء التصوير", "صلاحية الكاميرا مش ممنوحة")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val microphoneNeeded = requestedPlan.any {
            it == CapturePolicy.Step.AUDIO ||
                it == CapturePolicy.Step.FRONT_VIDEO ||
                it == CapturePolicy.Step.BACK_VIDEO
        } && hasPermission(Manifest.permission.RECORD_AUDIO)
        try {
            startForegroundWithType(microphoneNeeded)
        } catch (error: Exception) {
            // Android may reject foreground-service promotion while the keyguard is active.
            // Persist the full plan; VigilAdmin retries it automatically after successful unlock.
            log("التسجيل مؤجل لما الجهاز يتفتح", error.message ?: "Android رفض تشغيل خدمة الكاميرا أثناء القفل")
            queuePendingCapture(settings, requestedPlan)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        // Reset cancellation only when a genuinely new capture task is about to start.
        // A duplicate start must never undo a Stop request for the active task.
        stopRequested = false
        running = true
        captureTask = executor.submit {
            try {
                runCapture(force, onlySteps)
            } finally {
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithType(includeMicrophone: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "حماية Vigil", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(this, 4208, Intent(this, CaptureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Vigil evidence capture")
            .setContentText("Camera capture is active. Tap Stop to end it immediately.")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            val foregroundType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                (if (includeMicrophone) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            startForeground(NOTIFICATION_ID, notification, foregroundType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun runCapture(force: Boolean, onlySteps: List<CapturePolicy.Step>? = null) {
        val settings = VigilSettings(this)
        val now = System.currentTimeMillis()
        if (!CapturePolicy.shouldRun(now, settings.lastCaptureAt, force)) return
        if (!settings.dualCameraEvidenceEnabled) return
        val plan = onlySteps ?: CapturePolicy.plan(settings.capturePhotos, settings.captureVideos, settings.captureAudio)
        if (plan.isEmpty()) return
        if (!force) settings.lastCaptureAt = now
        val eventId = "capture-$now"
        val store = EvidenceStore(this)
        var saved = 0
        val failed = mutableListOf<CapturePolicy.Step>()
        for (step in plan) {
            if (stopRequested || Thread.currentThread().isInterrupted) break
            val result = runCatching { captureStep(step) }
            val file = result.getOrNull()
            if (file == null || !file.isFile || file.length() == 0L) {
                failed += step
                log("تعذر تسجيل دليل", "${stepLabel(step)}: ${result.exceptionOrNull()?.message ?: "ملف فاضي"}")
                file?.delete()
                continue
            }
            try {
                store.importFromFile(file, mediaTypeOf(step), eventId, step.name.lowercase())
                saved++
                log("اتسجل دليل", stepLabel(step))
            } catch (error: Exception) {
                failed += step
                log("تعذر حفظ دليل", "${stepLabel(step)}: ${error.message}")
            } finally {
                file.delete()
            }
        }
        if (stopRequested) return
        if (saved > 0) {
            runCatching { EvidenceDelivery.deliverPending(applicationContext) }
        }
        if (failed.isNotEmpty()) {
            // Keep failed steps pending on both the initial attempt and an unlock retry.
            // A retry must never erase a video that failed while the camera was unavailable.
            settings.pendingCapture = true
            settings.pendingCaptureSteps = failed.map { it.name }.toSet()
            if (saved == 0) settings.lastCaptureAt = 0L
            log("أدلة معلقة", "هيتكمل تسجيل ${failed.size} دليل بعد محاولة إعادة التشغيل")
        } else {
            settings.pendingCapture = false
            settings.pendingCaptureSteps = emptySet()
        }
    }

    private fun stepLabel(step: CapturePolicy.Step): String = when (step) {
        CapturePolicy.Step.FRONT_PHOTO -> "صورة أمامية"
        CapturePolicy.Step.BACK_PHOTO -> "صورة خلفية"
        CapturePolicy.Step.FRONT_VIDEO -> "فيديو أمامي 10 ثواني"
        CapturePolicy.Step.BACK_VIDEO -> "فيديو خلفي 10 ثواني"
        CapturePolicy.Step.AUDIO -> "تسجيل صوت 10 ثواني"
    }

    private fun mediaTypeOf(step: CapturePolicy.Step): EvidenceMediaType = when (step) {
        CapturePolicy.Step.FRONT_PHOTO, CapturePolicy.Step.BACK_PHOTO -> EvidenceMediaType.IMAGE_JPEG
        CapturePolicy.Step.FRONT_VIDEO, CapturePolicy.Step.BACK_VIDEO -> EvidenceMediaType.VIDEO_MP4
        CapturePolicy.Step.AUDIO -> EvidenceMediaType.AUDIO_MP4
    }

    private fun captureStep(step: CapturePolicy.Step): File = when (step) {
        CapturePolicy.Step.FRONT_PHOTO -> takePhoto(front = true)
        CapturePolicy.Step.BACK_PHOTO -> takePhoto(front = false)
        CapturePolicy.Step.FRONT_VIDEO -> recordVideo(front = true)
        CapturePolicy.Step.BACK_VIDEO -> recordVideo(front = false)
        CapturePolicy.Step.AUDIO -> recordAudio()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun cameraId(front: Boolean): String {
        val manager = getSystemService(CameraManager::class.java)
        val wanted = if (front) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == wanted
        } ?: throw IllegalStateException("الكاميرا مش متاحة")
    }

    @SuppressLint("MissingPermission") // checked explicitly on the next line
    private fun openCamera(id: String, handler: Handler): CameraDevice {
        check(hasPermission(Manifest.permission.CAMERA)) { "صلاحية الكاميرا مش ممنوحة" }
        val latch = CountDownLatch(1)
        var device: CameraDevice? = null
        var failure: Exception? = null
        getSystemService(CameraManager::class.java).openCamera(
            id,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    latch.countDown()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    failure = IllegalStateException("الكاميرا اتفصلت")
                    latch.countDown()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    failure = IllegalStateException("خطأ كاميرا $error")
                    latch.countDown()
                }
            },
            handler,
        )
        check(latch.await(10, TimeUnit.SECONDS)) { "الكاميرا ما فتحتش" }
        failure?.let { throw it }
        return device ?: throw IllegalStateException("الكاميرا ما فتحتش")
    }

    private fun createSession(
        device: CameraDevice,
        surfaces: List<android.view.Surface>,
        handler: Handler,
    ): CameraCaptureSession {
        val latch = CountDownLatch(1)
        var session: CameraCaptureSession? = null
        var failure: Exception? = null
        @Suppress("DEPRECATION")
        device.createCaptureSession(
            surfaces,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    session = configured
                    latch.countDown()
                }

                override fun onConfigureFailed(configured: CameraCaptureSession) {
                    failure = IllegalStateException("جلسة الكاميرا فشلت")
                    latch.countDown()
                }
            },
            handler,
        )
        check(latch.await(10, TimeUnit.SECONDS)) { "جلسة الكاميرا ما بدأتش" }
        failure?.let { throw it }
        return session ?: throw IllegalStateException("جلسة الكاميرا ما بدأتش")
    }

    private fun takePhoto(front: Boolean): File {
        val thread = HandlerThread("vigil-capture").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(1280, 960, ImageFormat.JPEG, 2)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        try {
            device = openCamera(cameraId(front), handler)
            session = createSession(device, listOf(reader.surface), handler)
            val latch = CountDownLatch(1)
            var bytes: ByteArray? = null
            reader.setOnImageAvailableListener({ r ->
                r.acquireLatestImage()?.use { image ->
                    val buffer = image.planes[0].buffer
                    bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                }
                latch.countDown()
            }, handler)
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.JPEG_QUALITY, 85)
            }.build()
            session.capture(request, null, handler)
            check(latch.await(15, TimeUnit.SECONDS)) { "الصورة ما اتاخدتش" }
            val data = bytes ?: throw IllegalStateException("الصورة فاضية")
            return File(cacheDir, "capture-${System.currentTimeMillis()}.jpg").apply {
                writeBytes(data)
            }
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { reader.close() }
            thread.quitSafely()
        }
    }

    private fun supportedVideoSize(id: String): android.util.Size {
        val characteristics = getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
        val sizes = characteristics
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(MediaRecorder::class.java)
            ?.filter { it.width >= 320 && it.height >= 240 }
            .orEmpty()
        // Prefer a broadly supported 4:3 size near VGA instead of assuming every camera
        // accepts 640x480 as a MediaRecorder output.
        return sizes.minByOrNull { size ->
            kotlin.math.abs(size.width.toDouble() / size.height - 4.0 / 3.0) * 1000.0 +
                kotlin.math.abs(size.width.toLong() * size.height - 307200L).toDouble() / 307200.0
        } ?: android.util.Size(640, 480)
    }

    private fun recordVideo(front: Boolean): File {
        val thread = HandlerThread("vigil-video").apply { start() }
        val handler = Handler(thread.looper)
        val file = File(cacheDir, "capture-${System.currentTimeMillis()}.mp4")
        val id = cameraId(front)
        val size = supportedVideoSize(id)
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var recordingCompleted = false
        try {
            recorder.apply {
                if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                }
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(file.absolutePath)
                setVideoEncodingBitRate(1_000_000)
                setVideoFrameRate(24)
                setVideoSize(size.width, size.height)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(64_000)
                    setAudioSamplingRate(44_100)
                }
                prepare()
            }
            device = openCamera(id, handler)
            session = createSession(device, listOf(recorder.surface), handler)
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(recorder.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }.build()
            session.setRepeatingRequest(request, null, handler)
            recorder.start()
            Thread.sleep(CapturePolicy.VIDEO_SECONDS * 1000L)
            recorder.stop()
            recordingCompleted = true
            return file
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { recorder.release() }
            if (!recordingCompleted) file.delete()
            thread.quitSafely()
        }
    }

    private fun recordAudio(): File {
        check(hasPermission(Manifest.permission.RECORD_AUDIO)) { "صلاحية المايك مش ممنوحة" }
        val file = File(cacheDir, "capture-${System.currentTimeMillis()}.m4a")
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        var recordingCompleted = false
        try {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(file.absolutePath)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000)
                setAudioSamplingRate(44_100)
                prepare()
                start()
            }
            Thread.sleep(CapturePolicy.AUDIO_SECONDS * 1000L)
            recorder.stop()
            recordingCompleted = true
            return file
        } finally {
            runCatching { recorder.release() }
            if (!recordingCompleted) file.delete()
        }
    }

    private fun log(title: String, detail: String) {
        runCatching {
            EventLog(this).tryAdd(LogEntry(System.currentTimeMillis(), title, detail, "التصوير"))
        }
    }

    companion object {
        private const val CHANNEL_ID = "vigil_capture"
        private const val NOTIFICATION_ID = 4207
        private const val ACTION_STOP = "com.deeper.vigil.action.STOP_CAPTURE"
        private const val EXTRA_FORCE = "force"
        private const val EXTRA_STEPS = "steps"

        /** Queue capture for the automatic retry from VigilAdmin after unlock. */
        fun start(context: Context, force: Boolean = false) {
            val settings = com.deeper.vigil.data.VigilSettings(context)
            val intent = Intent(context, CaptureService::class.java)
                .putExtra(EXTRA_FORCE, force)
            if (force) {
                val steps = settings.pendingCaptureSteps
                if (steps.isNotEmpty()) {
                    intent.putStringArrayListExtra(EXTRA_STEPS, ArrayList(steps))
                }
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: Exception) {
                val plan = CapturePolicy.plan(
                    settings.capturePhotos,
                    settings.captureVideos,
                    settings.captureAudio,
                )
                queuePendingCapture(settings, plan)
            }
        }

        private fun queuePendingCapture(
            settings: VigilSettings,
            plan: List<CapturePolicy.Step>,
        ) {
            if (plan.isEmpty()) return
            settings.pendingCaptureSteps = plan.map { it.name }.toSet()
            settings.pendingCapture = true
        }
    }
}
