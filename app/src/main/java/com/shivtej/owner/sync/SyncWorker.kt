package com.shivtej.owner.sync

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.flow.first
import com.shivtej.owner.App
import java.util.concurrent.TimeUnit

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        if (App.dbRefusal != null) return Result.success()   // the database is refused: nothing is opened or changed
        val app = applicationContext as App
        if (app.prefs.ownerCode.isBlank()) return Result.success()
        // the app already synced a moment ago and nothing is waiting to go up: no second full download
        // (before, every change ran one sync in the app AND one here, so the phone was "SYNCING" all the time)
        val justSynced = System.currentTimeMillis() - app.prefs.lastSync < 60_000L && app.repo.pendingCount() == 0
        val skip = justSynced || app.sync.state.value.running
        val ok = if (skip) true else app.sync.syncNow()
        // udhaar reminder check (staff bills and orders now arrive by push, not from this worker)
        runCatching { com.shivtej.owner.util.UdhaarReminder.dailyCheck(app) }
        // day close: send/bring back saved days, and the 9:30 pm reminder
        runCatching { com.shivtej.owner.util.DayClose.dailyCheck(app) }
        runCatching { com.shivtej.owner.util.Transport.sync(app) }
        if (!skip) runCatching { com.shivtej.owner.ui.PhotoCache.syncAll(applicationContext, app.repo.productsNow()) }
        return if (ok) Result.success() else Result.retry()
    }

    companion object {
        private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints()).build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun enqueueNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints()).build()
            WorkManager.getInstance(ctx)
                .enqueueUniqueWork("sync-now", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
