package com.deeper.vigil.evidence

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.deeper.vigil.notify.AlertDispatcher
import java.util.concurrent.TimeUnit

/**
 * Durable retry path for evidence and queued alerts.
 *
 * WorkManager persists this work across process death and reboot. It is a fallback for the
 * foreground service ticker, not a promise of immediate delivery; Android controls scheduling.
 */
class EvidenceDeliveryWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result = try {
        val alertsDrained = AlertDispatcher.flushQueue(applicationContext)
        val summary = EvidenceDelivery.deliverPending(applicationContext)
        if (!alertsDrained || summary.failed > 0) Result.retry() else Result.success()
    } catch (_: Exception) {
        Result.retry()
    }
}

object EvidenceDeliveryScheduler {

    private const val PERIODIC_WORK = "vigil-evidence-and-alert-retry"

    private fun networkConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun ensureScheduled(context: Context) {
        // Best-effort: enqueueing network-constrained work touches ConnectivityManager
        // (ACCESS_NETWORK_STATE). A build without it (preview) must not crash on open;
        // the foreground-service ticker remains the primary delivery path.
        if (context.packageName.endsWith(".preview")) return
        runCatching {
            val request = PeriodicWorkRequestBuilder<EvidenceDeliveryWorker>(15, TimeUnit.MINUTES)
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }

    fun enqueueNow(context: Context) {
        if (context.packageName.endsWith(".preview")) return
        runCatching {
            val request = OneTimeWorkRequestBuilder<EvidenceDeliveryWorker>()
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(request)
        }
    }
}
