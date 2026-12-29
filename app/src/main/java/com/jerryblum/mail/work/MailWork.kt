package com.jerryblum.mail.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jerryblum.mail.data.SyncStatus
import com.jerryblum.mail.graph
import java.util.concurrent.TimeUnit

/** Tells Gmail about changes made offline, sends what the user has sent, and fetches what is new. */
class MailWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = applicationContext.graph
        if (graph.settings.account == null) return Result.success()
        val status = graph.repo.sync()
        val sent = graph.repo.flushOutbox()
        return if ((status == SyncStatus.OFFLINE || !sent) && status != SyncStatus.SIGN_IN && runAttemptCount < 6) Result.retry() else Result.success()
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "sync", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MailWork>(15, TimeUnit.MINUTES).setConstraints(online).build(),
            )
        }

        /** A safety net in case the app is closed before its own timer fires. */
        fun flush(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "flush", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<MailWork>().setConstraints(online).setInitialDelay(20, TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
            )
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelAllWork() }
    }
}
