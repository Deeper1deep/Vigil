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
import android.os.Looper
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
 *
 * Android 14+ refuses to *create* a camera/microphone foreground service from the
 * background, and a plain device admin (not device owner) has no exemption. Creating the
 * service at the second failed unlock therefore throws before any capture can happen.
 * The working model is an armed service: while the owner is visibly in the app (enabling
 * the feature, granting permissions, or opening Vigil), [arm] promotes this service to a
 * visible camera|microphone foreground service and it stays idle-armed. The failed-unlock
 * trigger then only delivers an intent to the already-running service, which Android
 * allows, and the sequence runs on the lock screen. If the service is not armed (for
 * example after a reboot, before the owner opens Vigil once), the trigger queues the
 * steps and posts a tap-to-capture notification; a notification tap is an exempt start.
 */
class CaptureService : Service() {

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var running = false
    @Volatile private var stopRequested = false

    /** Owner pressed Stop/disabled the feature, as opposed to the system destroying us. */
    @Volatile private var ownerStopRequested = false
    @Volatile private var captureTask: Future<*>? = null

    /** One capture sequence waiting its turn; owner requests queue behind the active one. */
    private data class QueuedCapture(
        val force: Boolean,
        val onlySteps: List<CapturePolicy.Step>?,
        val retryAttempt: Int,
        val source: String,
    )

    private val requestQueue = java.util.ArrayDeque<QueuedCapture>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        armed = false
        stopRequested = true
        captureTask?.cancel(true)
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val settings = VigilSettings(this)
        when (intent?.action) {
            ACTION_STOP, ACTION_DISARM -> {
                // Owner pressed Stop on the notification or switched the feature off:
                // end any capture, disarm, and do not retry pending steps behind their back.
                armed = false
                stopRequested = true
                ownerStopRequested = true
                synchronized(requestQueue) { requestQueue.clear() }
                captureTask?.cancel(true)
                settings.pendingCapture = false
                settings.pendingCaptureSteps = emptySet()
                settings.captureJournal = ""
                cancelPendingNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_ARM, null -> {
                // ARM is only sent while the owner visibly uses the app; a null intent is a
                // sticky restart after the system killed the armed service. Re-promotion
                // from the background may be refused, which is handled below.
                if (!settings.dualCameraEvidenceEnabled) {
                    armed = false
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (!running) {
                    sweepStaleCaptureFiles(this)
                    recoverJournal(this)
                }
                val plan = CapturePolicy.plan(
                    settings.capturePhotos,
                    settings.captureVideos,
                    settings.captureAudio,
                )
                val runnable = runnable(plan)
                if (runnable.isEmpty()) {
                    log("تعذر تجهيز التصوير", "مفيش خطوات قابلة للتشغيل بالصلاحيات الحالية")
                    armed = false
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (running) {
                    armed = true
                    return START_STICKY
                }
                return try {
                    promote(runnable, capturing = false)
                    armed = true
                    log("التصوير جاهز", "خدمة التصوير مفعّلة ومستنية محاولتين فتح غلط")
                    START_STICKY
                } catch (error: Exception) {
                    armed = false
                    log("تعذر تجهيز التصوير", error.message ?: "Android رفض تشغيل خدمة الكاميرا")
                    stopSelf(startId)
                    START_NOT_STICKY
                }
            }
        }
        // Capture trigger: failed-unlock threshold, owner test, pending retry, or a tap on
        // the pending-capture notification.
        val force = intent?.getBooleanExtra(EXTRA_FORCE, false) == true
        val fullPlan = intent?.getBooleanExtra(EXTRA_FULL_PLAN, false) == true
        val retryAttempt = intent?.getIntExtra(EXTRA_RETRY, 0) ?: 0
        val source = intent?.getStringExtra(EXTRA_SOURCE).orEmpty()
        val queueIfRunning = intent?.getBooleanExtra(EXTRA_QUEUE_IF_RUNNING, false) == true
        val onlySteps = if (fullPlan) {
            null
        } else {
            intent?.getStringArrayListExtra(EXTRA_STEPS)
                ?.let { CapturePolicy.orderedSteps(it) }
                ?.takeIf { it.isNotEmpty() }
        }
        val requestedPlan = onlySteps ?: CapturePolicy.plan(
            settings.capturePhotos,
            settings.captureVideos,
            settings.captureAudio,
        )
        if (running) {
            // An explicit owner request (/photo, /video, /audio, /lost) waits its turn
            // behind the active sequence instead of being dropped. Intruder/pending
            // triggers keep the old drop behaviour: the running sequence (or the pending
            // set it leaves behind) already covers them, and queueing them would record
            // the same steps twice, past the cooldown.
            if (queueIfRunning && settings.dualCameraEvidenceEnabled) {
                submitCapture(force, onlySteps, retryAttempt, source)
            }
            return if (armed) START_STICKY else START_NOT_STICKY
        }
        sweepStaleCaptureFiles(this)
        recoverJournal(this)
        if (!settings.dualCameraEvidenceEnabled) {
            // A trigger must never queue or notify while the owner has the feature off.
            if (!armed) stopSelf(startId)
            return if (armed) START_STICKY else START_NOT_STICKY
        }
        if (runnable(requestedPlan).isEmpty()) {
            log("تعذر بدء التصوير", "صلاحية الكاميرا والمايك مش ممنوحة")
            settings.pendingCapture = false
            settings.pendingCaptureSteps = emptySet()
            if (!armed) stopSelf(startId)
            return if (armed) START_STICKY else START_NOT_STICKY
        }
        if (!armed) {
            // Not armed: promotion only succeeds from a visible activity or a notification
            // tap. A lock-screen trigger lands here after a reboot and must queue instead.
            try {
                promote(runnable(requestedPlan), capturing = true)
                armed = settings.dualCameraEvidenceEnabled
            } catch (error: Exception) {
                log(
                    "التسجيل مؤجل",
                    error.message ?: "Android رفض بدء الكاميرا من الخلفية؛ هيظهر إشعار للبدء بلمسة",
                )
                queuePendingCapture(this, settings, requestedPlan)
                stopSelf(startId)
                return START_NOT_STICKY
            }
        } else {
            updateNotification(capturing = true)
        }
        // Reset cancellation only when a genuinely new capture task is about to start.
        // A duplicate start must never undo a Stop request for the active task.
        stopRequested = false
        ownerStopRequested = false
        submitCapture(force, onlySteps, retryAttempt, source)
        return if (armed) START_STICKY else START_NOT_STICKY
    }

    private fun runnable(plan: List<CapturePolicy.Step>): List<CapturePolicy.Step> =
        CapturePolicy.runnableSteps(
            plan,
            camera = hasPermission(Manifest.permission.CAMERA),
            microphone = hasPermission(Manifest.permission.RECORD_AUDIO),
        )

    /**
     * Enqueues one sequence and, if none is executing, starts the drain loop on the single
     * executor thread. Sequences therefore never overlap: an owner request that arrives
     * mid-sequence runs right after it, with its own journal and evidence event.
     */
    private fun submitCapture(
        force: Boolean,
        onlySteps: List<CapturePolicy.Step>?,
        retryAttempt: Int,
        source: String = "",
    ) {
        synchronized(requestQueue) {
            if (requestQueue.size >= MAX_QUEUED_REQUESTS) {
                log("طلب تصوير اترفض", "طابور التصوير مليان ($MAX_QUEUED_REQUESTS طلبات مستنية)")
                return
            }
            requestQueue.addLast(QueuedCapture(force, onlySteps, retryAttempt, source))
            if (running) return
            running = true
            captureActive = true
        }
        captureTask = executor.submit {
            try {
                while (true) {
                    val request = synchronized(requestQueue) {
                        val next = requestQueue.pollFirst()
                        if (next == null) running = false
                        next
                    } ?: break
                    runCapture(request.force, request.onlySteps, request.retryAttempt, request.source)
                    if (stopRequested) {
                        // Owner Stop (or destroy) ends the whole queue, not just this
                        // sequence: queued requests must not resurrect behind their back.
                        synchronized(requestQueue) { requestQueue.clear() }
                        break
                    }
                }
            } finally {
                synchronized(requestQueue) {
                    if (!running) captureActive = false
                }
                if (!running && armed && VigilSettings(this).dualCameraEvidenceEnabled) {
                    // Stay armed for the next trigger; only the notification text changes.
                    updateNotification(capturing = false)
                } else if (!running) {
                    armed = false
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    /**
     * Promotes to a camera|microphone foreground service covering exactly the sensors the
     * plan needs and the owner granted. The microphone type must be latched at arm time:
     * adding it later, from the lock screen, is exactly what Android refuses.
     */
    private fun promote(plan: List<CapturePolicy.Step>, capturing: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "حماية Vigil", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = buildNotification(capturing)
        if (Build.VERSION.SDK_INT >= 29) {
            var foregroundType = 0
            if (CapturePolicy.needsCamera(plan)) {
                foregroundType = foregroundType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (CapturePolicy.needsMicrophone(plan) &&
                hasPermission(Manifest.permission.RECORD_AUDIO)
            ) {
                foregroundType = foregroundType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            check(foregroundType != 0) { "مفيش صلاحية كاميرا أو مايك للخطة المطلوبة" }
            startForeground(NOTIFICATION_ID, notification, foregroundType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(capturing: Boolean): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            4208,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(
                if (capturing) "Vigil بيسجل أدلة دلوقتي" else "حماية تصوير Vigil مفعّلة"
            )
            .setContentText(
                if (capturing) {
                    "صورة وفيديو أمامي وخلفي وصوت. اضغط إيقاف لإنهائه فورًا."
                } else {
                    "بعد محاولتين فتح غلط: صورة وفيديو أمامي وخلفي وصوت 10 ثواني."
                }
            )
            .setOngoing(true)
            // Never reveal on a secure lock screen that evidence capture is armed/running.
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(android.R.drawable.ic_media_pause, "إيقاف", stopIntent)
            .build()
    }

    private fun updateNotification(capturing: Boolean) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification(capturing))
        }
    }

    private fun cancelPendingNotification() {
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(PENDING_NOTIFICATION_ID)
        }
    }

    private fun runCapture(
        force: Boolean,
        onlySteps: List<CapturePolicy.Step>? = null,
        retryAttempt: Int = 0,
        source: String = "",
    ) {
        val settings = VigilSettings(this)
        val now = System.currentTimeMillis()
        if (!CapturePolicy.shouldRun(now, settings.lastCaptureAt, force)) {
            log("التصوير في فترة تهدئة", "اتسجلت أدلة من قريب؛ المحاولة دي اتخطت")
            return
        }
        if (!settings.dualCameraEvidenceEnabled) {
            if (source.isNotEmpty()) log("طلب تصوير اتلغى", "تصوير الأدلة اتقفل من الإعدادات قبل ما الطلب يتنفذ: $source")
            return
        }
        if (source.isNotEmpty()) log("بدأ تسجيل بأمر المالك", source)
        val requested = onlySteps ?: CapturePolicy.plan(
            settings.capturePhotos,
            settings.captureVideos,
            settings.captureAudio,
        )
        val plan = runnable(requested)
        val dropped = requested - plan.toSet()
        if (dropped.isNotEmpty()) {
            log(
                "خطوات اتخطت لصلاحية ناقصة",
                dropped.joinToString("، ") { stepLabel(it) },
            )
        }
        if (plan.isEmpty()) {
            // Nothing can run until the owner grants a permission in the app; queueing
            // this forever would retry a capture that can never succeed.
            settings.pendingCapture = false
            settings.pendingCaptureSteps = emptySet()
            return
        }
        if (!force) settings.lastCaptureAt = now
        val eventId = "capture-$now"
        val store = EvidenceStore(this)
        var saved = 0
        val savedSteps = mutableListOf<CapturePolicy.Step>()
        val failed = mutableListOf<CapturePolicy.Step>()
        // Journal the plan (commit) before the first step: if the process is killed
        // mid-sequence, recovery queues exactly the steps not yet completed.
        settings.captureJournal = CaptureJournal.encode(eventId, plan, emptyList())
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
                savedSteps += step
                settings.captureJournal =
                    CaptureJournal.encode(eventId, plan, savedSteps)
                log("اتسجل دليل", stepLabel(step))
                if (step == CapturePolicy.Step.FRONT_PHOTO) {
                    // Send the front photo to Telegram immediately, on its own thread, so
                    // the owner sees the intruder while video/audio are still recording.
                    // The full delivery at the end of the sequence remains the backstop.
                    runCatching {
                        Thread {
                            runCatching {
                                EvidenceDelivery.deliverPending(
                                    applicationContext,
                                    telegramOnly = true,
                                )
                            }
                        }.apply { isDaemon = true }.start()
                    }
                }
            } catch (error: Exception) {
                failed += step
                log("تعذر حفظ دليل", "${stepLabel(step)}: ${error.message}")
            } finally {
                file.delete()
            }
        }
        if (stopRequested) {
            // Owner stopped it: remaining steps must not be resurrected by recovery.
            // A system destroy also sets stopRequested (onDestroy) but is not the owner's
            // choice, so the journal stays and recovery re-queues the remaining steps.
            if (ownerStopRequested) settings.captureJournal = ""
            return
        }
        settings.captureJournal = ""
        if (saved > 0) {
            runCatching { EvidenceDelivery.deliverPending(applicationContext) }
        }
        // Steps recovered from a killed sequence may already be pending; a sequence must
        // only clear the pending steps it actually saved, never lose the rest.
        val stillPending = (settings.pendingCaptureSteps - savedSteps.map { it.name }.toSet()) +
            failed.map { it.name }
        if (failed.isNotEmpty()) {
            // Keep failed steps pending on both the initial attempt and an unlock retry.
            // A retry must never erase a video that failed while the camera was unavailable.
            settings.pendingCapture = true
            settings.pendingCaptureSteps = stillPending
            if (saved == 0) settings.lastCaptureAt = 0L
            log("أدلة معلقة", "لسه ${failed.size} دليل ما اتسجلش")
            if (armed && retryAttempt == 0) {
                // The camera is often busy for a moment on the lock screen. One delayed
                // retry of just the failed steps, in spec order, while still armed.
                val retrySteps = CapturePolicy.orderedSteps(failed.map { it.name })
                Handler(Looper.getMainLooper()).postDelayed(
                    {
                        if (armed && !ownerStopRequested &&
                            VigilSettings(this).dualCameraEvidenceEnabled
                        ) {
                            stopRequested = false
                            updateNotification(capturing = true)
                            submitCapture(
                                force = true,
                                onlySteps = retrySteps,
                                retryAttempt = 1,
                                source = "إعادة محاولة خطوات فشلت",
                            )
                        }
                    },
                    RETRY_DELAY_MS,
                )
            } else {
                queuePendingCapture(
                    this,
                    settings,
                    CapturePolicy.orderedSteps(stillPending),
                )
            }
        } else if (stillPending.isNotEmpty()) {
            settings.pendingCapture = true
            settings.pendingCaptureSteps = stillPending
        } else {
            settings.pendingCapture = false
            settings.pendingCaptureSteps = emptySet()
            cancelPendingNotification()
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

    private fun supportedPhotoSize(id: String): android.util.Size {
        val characteristics = getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
        val sizes = characteristics
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.JPEG)
            ?.filter { it.width >= 320 && it.height >= 240 }
            .orEmpty()
        // Never assume 1280x960 exists: many front cameras do not offer it as a JPEG size
        // and session configuration then fails. Prefer a supported 4:3 size near it.
        return sizes.minByOrNull { size ->
            kotlin.math.abs(size.width.toDouble() / size.height - 4.0 / 3.0) * 1000.0 +
                kotlin.math.abs(size.width.toLong() * size.height - 1_228_800L).toDouble() / 1_228_800.0
        } ?: android.util.Size(1280, 960)
    }

    private fun takePhoto(front: Boolean): File {
        val thread = HandlerThread("vigil-capture").apply { start() }
        val handler = Handler(thread.looper)
        val id = cameraId(front)
        val size = supportedPhotoSize(id)
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        try {
            device = openCamera(id, handler)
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
            return captureTempFile("jpg").apply {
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
        val file = captureTempFile("mp4")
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
        val file = captureTempFile("m4a")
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

    /**
     * Plaintext capture temps live in noBackupFilesDir (never backed up, unlike cacheDir
     * content that some backup/restore paths can carry) and are deleted after encryption.
     */
    private fun captureTempFile(extension: String): File =
        File(noBackupFilesDir, "capture-${System.currentTimeMillis()}-${System.nanoTime()}.$extension")

    private fun log(title: String, detail: String) {
        runCatching {
            EventLog(this).tryAdd(LogEntry(System.currentTimeMillis(), title, detail, "التصوير"))
        }
    }

    companion object {
        private const val CHANNEL_ID = "vigil_capture"
        private const val PENDING_CHANNEL_ID = "vigil_capture_pending"
        private const val NOTIFICATION_ID = 4207
        private const val PENDING_NOTIFICATION_ID = 4209
        private const val ACTION_ARM = "com.deeper.vigil.action.ARM_CAPTURE"
        private const val ACTION_CAPTURE = "com.deeper.vigil.action.CAPTURE"
        private const val ACTION_DISARM = "com.deeper.vigil.action.DISARM_CAPTURE"
        private const val ACTION_STOP = "com.deeper.vigil.action.STOP_CAPTURE"
        private const val EXTRA_FORCE = "force"
        private const val EXTRA_FULL_PLAN = "full_plan"
        private const val EXTRA_RETRY = "retry"
        private const val EXTRA_STEPS = "steps"
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_QUEUE_IF_RUNNING = "queue_if_running"
        private const val MAX_QUEUED_REQUESTS = 8
        private const val RETRY_DELAY_MS = 15_000L
        private const val STALE_TEMP_MS = 30 * 60_000L

        @Volatile
        private var armed = false

        /** True while a capture sequence is executing; guards journal recovery. */
        @Volatile
        private var captureActive = false

        /**
         * If a previous sequence was killed mid-capture, queue its remaining steps via the
         * pending-capture mechanism (tap notification / ticker retry) and clear the journal.
         * Completed steps are never re-queued. No-op while a sequence is running, since the
         * journal then belongs to that live sequence. Cooldown is untouched: lastCaptureAt
         * was already committed when the killed sequence started.
         */
        fun recoverJournal(context: Context) {
            if (captureActive) return
            runCatching {
                val settings = VigilSettings(context)
                val journal = CaptureJournal.decode(settings.captureJournal) ?: return@runCatching
                val remaining = journal.remaining
                settings.captureJournal = ""
                // Feature switched off after the kill: never queue or notify behind the
                // owner's back; the journal is simply discarded.
                if (!settings.dualCameraEvidenceEnabled) return@runCatching
                if (remaining.isEmpty()) return@runCatching
                val union = CapturePolicy.orderedSteps(
                    settings.pendingCaptureSteps + remaining.map { it.name }
                )
                queuePendingCapture(context, settings, union)
                EventLog(context).tryAdd(
                    LogEntry(
                        System.currentTimeMillis(),
                        "أدلة معلقة من تسجيل اتقطع",
                        "التسجيل وقف في النص، ولسه ${remaining.size} خطوة معلقة: " +
                            remaining.joinToString("، ") { it.name },
                        "التصوير",
                    )
                )
            }
        }

        /**
         * Deletes stale plaintext capture temps (current noBackupFilesDir location and the
         * legacy cacheDir one). Age-guarded so a live sequence's file is never touched.
         */
        fun sweepStaleCaptureFiles(context: Context) {
            runCatching {
                val cutoff = System.currentTimeMillis() - STALE_TEMP_MS
                listOf(context.noBackupFilesDir, context.cacheDir).forEach { dir ->
                    dir?.listFiles()
                        ?.filter {
                            it.isFile && it.name.startsWith("capture-") &&
                                it.lastModified() in 1 until cutoff
                        }
                        ?.forEach { runCatching { it.delete() } }
                }
            }
        }

        /** True while the visible camera|microphone service is promoted and idle-ready. */
        fun isArmed(): Boolean = armed

        /** True while a capture sequence is executing (owner requests queue behind it). */
        fun isCapturing(): Boolean = captureActive

        enum class RequestStatus {
            /** Armed and idle: the sequence was handed to the running service. */
            STARTED,

            /** Armed but busy: queued behind the active sequence, runs right after it. */
            QUEUED_BEHIND_ACTIVE,

            /** Not armed: steps persisted as pending with a tap-to-capture notification. */
            QUEUED_TAP_TO_CAPTURE,

            /** No requested step can run with the permissions currently granted. */
            NO_PERMISSION,

            /** The owner has camera evidence switched off in settings. */
            FEATURE_DISABLED,
        }

        data class RequestResult(
            val status: RequestStatus,
            /** Steps that will run (permission-filtered, spec order). */
            val steps: List<CapturePolicy.Step>,
            /** Requested steps dropped for a missing permission. */
            val droppedSteps: List<CapturePolicy.Step>,
        )

        /**
         * Explicit owner capture request (/photo, /video, /audio, /lost front photo).
         *
         * Bypasses the intruder cooldown ([EXTRA_FORCE]) and the per-type settings
         * toggles — the owner asked for exactly [steps] — but never the arming model:
         * armed, the intent is delivered to the already-foreground service and queues
         * behind any active sequence; not armed, the steps join the pending set and a
         * tap-to-capture notification is posted, because Android 14+ refuses to create
         * a camera/microphone foreground service from a background command. Evidence
         * flows through the same journal/EvidenceStore/delivery pipeline as an intruder
         * sequence. [source] is only a log label (who asked), never a credential.
         */
        fun requestCapture(
            context: Context,
            steps: List<CapturePolicy.Step>,
            source: String,
        ): RequestResult {
            recoverJournal(context)
            val settings = VigilSettings(context)
            val ordered = CapturePolicy.orderedSteps(steps.map { it.name })
            if (!settings.dualCameraEvidenceEnabled) {
                return RequestResult(RequestStatus.FEATURE_DISABLED, emptyList(), ordered)
            }
            val runnable = CapturePolicy.runnableSteps(
                ordered,
                camera = hasCameraPermission(context),
                microphone = hasMicrophonePermission(context),
            )
            val dropped = ordered - runnable.toSet()
            if (runnable.isEmpty()) {
                return RequestResult(RequestStatus.NO_PERMISSION, emptyList(), dropped)
            }
            if (!armed) {
                // Union with any intruder steps already pending: an owner request must
                // never erase evidence steps that were waiting for the same tap.
                val union = CapturePolicy.orderedSteps(
                    settings.pendingCaptureSteps + runnable.map { it.name }
                )
                queuePendingCapture(context, settings, union)
                return RequestResult(RequestStatus.QUEUED_TAP_TO_CAPTURE, runnable, dropped)
            }
            val wasCapturing = captureActive
            val intent = Intent(context, CaptureService::class.java)
                .setAction(ACTION_CAPTURE)
                .putExtra(EXTRA_FORCE, true)
                .putExtra(EXTRA_QUEUE_IF_RUNNING, true)
                .putExtra(EXTRA_SOURCE, source)
                .putStringArrayListExtra(EXTRA_STEPS, ArrayList(runnable.map { it.name }))
            val delivered = runCatching {
                // Delivering to an already-foreground service is allowed from the
                // background; creating one here is what Android refuses.
                context.startService(intent)
                true
            }.recoverCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
            if (!delivered) {
                val union = CapturePolicy.orderedSteps(
                    settings.pendingCaptureSteps + runnable.map { it.name }
                )
                queuePendingCapture(context, settings, union)
                return RequestResult(RequestStatus.QUEUED_TAP_TO_CAPTURE, runnable, dropped)
            }
            return RequestResult(
                if (wasCapturing) RequestStatus.QUEUED_BEHIND_ACTIVE else RequestStatus.STARTED,
                runnable,
                dropped,
            )
        }

        fun hasCameraPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

        fun hasMicrophonePermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        /**
         * Arms the capture service. Call only while the owner visibly uses the app:
         * Android 14+ only lets a camera/microphone foreground service be created then
         * (or from a notification tap), never from a lock-screen background trigger.
         */
        fun arm(context: Context): Boolean {
            // Preview has no camera/mic/FGS permissions; startForeground(camera|mic)
            // inside the service would throw SecurityException and crash the trial.
            if (context.packageName.endsWith(".preview")) return false
            val settings = VigilSettings(context)
            if (!settings.dualCameraEvidenceEnabled) return false
            sweepStaleCaptureFiles(context)
            recoverJournal(context)
            val intent = Intent(context, CaptureService::class.java).setAction(ACTION_ARM)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
        }

        fun disarm(context: Context) {
            val intent = Intent(context, CaptureService::class.java).setAction(ACTION_DISARM)
            if (armed) {
                runCatching { context.startService(intent) }
            } else {
                runCatching { context.stopService(intent) }
            }
        }

        /**
         * Requests a capture. When armed this only delivers an intent to the running
         * foreground service, so it works from the lock screen. When not armed it tries
         * to promote (visible activity / notification tap) and otherwise queues the steps
         * with a tap-to-capture notification. [fullPlan] is the owner test button: it must
         * run the whole sequence, never just a leftover pending subset.
         */
        fun start(context: Context, force: Boolean = false, fullPlan: Boolean = false) {
            if (context.packageName.endsWith(".preview")) return
            // A killed sequence's remaining steps join the pending set first, so neither
            // the pending-subset path nor the queue-full-plan fallback can lose them or
            // re-capture steps that already completed.
            recoverJournal(context)
            val settings = VigilSettings(context)
            val intent = Intent(context, CaptureService::class.java)
                .setAction(ACTION_CAPTURE)
                .putExtra(EXTRA_FORCE, force)
                .putExtra(EXTRA_FULL_PLAN, fullPlan)
            var steps: List<CapturePolicy.Step> = emptyList()
            if (force && !fullPlan) {
                steps = CapturePolicy.orderedSteps(settings.pendingCaptureSteps)
                if (steps.isNotEmpty()) {
                    intent.putStringArrayListExtra(
                        EXTRA_STEPS,
                        ArrayList(steps.map { it.name }),
                    )
                }
            }
            if (!settings.dualCameraEvidenceEnabled) return
            val delivered = runCatching {
                if (armed) {
                    // Delivering to an already-foreground service is allowed from the
                    // background; creating one here is what Android refuses.
                    context.startService(intent)
                } else {
                    ContextCompat.startForegroundService(context, intent)
                }
                true
            }.recoverCatching {
                // Some OEM builds still refuse the plain delivery; one foreground-service
                // attempt before queueing, never a retry loop.
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
            if (!delivered) {
                val plan = steps.ifEmpty {
                    CapturePolicy.plan(
                        settings.capturePhotos,
                        settings.captureVideos,
                        settings.captureAudio,
                    )
                }
                queuePendingCapture(context, settings, plan)
            }
        }

        /**
         * Persists pending steps in spec order and posts the tap-to-capture notification.
         * The tap is a user interaction with a notification, which is an exempt start for
         * a camera/microphone foreground service even from the background.
         */
        private fun queuePendingCapture(
            context: Context,
            settings: VigilSettings,
            plan: List<CapturePolicy.Step>,
        ) {
            if (plan.isEmpty()) return
            val ordered = CapturePolicy.orderedSteps(plan.map { it.name })
            settings.pendingCaptureSteps = ordered.map { it.name }.toSet()
            settings.pendingCapture = true
            runCatching {
                val manager = context.getSystemService(NotificationManager::class.java)
                    ?: return@runCatching
                manager.createNotificationChannel(
                    NotificationChannel(
                        PENDING_CHANNEL_ID,
                        "أدلة Vigil المعلقة",
                        NotificationManager.IMPORTANCE_HIGH,
                    )
                )
                val captureIntent = Intent(context, CaptureService::class.java)
                    .setAction(ACTION_CAPTURE)
                    .putExtra(EXTRA_FORCE, true)
                    .putStringArrayListExtra(
                        EXTRA_STEPS,
                        ArrayList(ordered.map { it.name }),
                    )
                val pendingIntent = PendingIntent.getService(
                    context,
                    4210,
                    captureIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notification = Notification.Builder(context, PENDING_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_lock_lock)
                    .setContentTitle("Vigil: أدلة معلقة")
                    .setContentText("اضغط لبدء تسجيل الصورة والفيديو والصوت دلوقتي")
                    .setContentIntent(pendingIntent)
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .build()
                manager.notify(PENDING_NOTIFICATION_ID, notification)
            }
        }
    }
}

/**
 * Pure encode/decode for the capture journal persisted in VigilSettings.captureJournal:
 * `eventId|PLAN,STEPS|COMPLETED,STEPS`. Kept Android-free so it is unit-testable.
 */
internal object CaptureJournal {

    data class Entry(
        val eventId: String,
        val plan: List<CapturePolicy.Step>,
        val completed: List<CapturePolicy.Step>,
    ) {
        /** Plan steps not yet saved, in plan order; these are what recovery re-queues. */
        val remaining: List<CapturePolicy.Step>
            get() = plan.filter { it !in completed }
    }

    fun encode(
        eventId: String,
        plan: List<CapturePolicy.Step>,
        completed: List<CapturePolicy.Step>,
    ): String = listOf(
        eventId,
        plan.joinToString(",") { it.name },
        completed.joinToString(",") { it.name },
    ).joinToString("|")

    /** Null for empty/malformed journals: recovery then simply has nothing to re-queue. */
    fun decode(raw: String): Entry? {
        if (raw.isBlank()) return null
        val parts = raw.split("|")
        if (parts.size != 3 || parts[0].isBlank()) return null
        val plan = parseSteps(parts[1]) ?: return null
        if (plan.isEmpty()) return null
        val completed = parseSteps(parts[2]) ?: return null
        return Entry(parts[0], plan, completed.filter { it in plan })
    }

    private fun parseSteps(raw: String): List<CapturePolicy.Step>? {
        if (raw.isBlank()) return emptyList()
        val steps = raw.split(",").map { name ->
            CapturePolicy.Step.entries.firstOrNull { it.name == name } ?: return null
        }
        return steps.distinct()
    }
}
