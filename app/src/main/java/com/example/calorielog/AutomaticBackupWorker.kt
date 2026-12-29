package com.example.calorielog

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.time.LocalDate

class AutomaticBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val manager = BackupManager(applicationContext, CalorieRepository(applicationContext))
        val state = manager.state()
        if (state.directoryUri == null) return Result.success()
        if (state.lastSuccess?.startsWith(LocalDate.now().toString()) == true) return Result.success()
        return if (manager.createAutomaticBackupIfDue()) Result.success() else Result.retry()
    }
}
