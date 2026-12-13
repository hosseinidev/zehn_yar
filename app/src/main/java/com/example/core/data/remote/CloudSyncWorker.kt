package com.example.core.data.remote

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ZehnYarRepository

class CloudSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ownerId = ActiveOwnerResolver.resolveActiveOwnerId(applicationContext)
        if (ownerId.isBlank()) return Result.success()

        return runCatching {
            val db = AppDatabase.getInstance(applicationContext)
            val prefsRepo = UserPreferencesRepository(applicationContext, ownerId)
            val firestoreSync = FirestoreSyncRepository.createIfAvailable(applicationContext)
                ?: return Result.retry()
            val repo = ZehnYarRepository(
                db = db,
                prefsRepo = prefsRepo,
                firestoreSync = firestoreSync,
                ownerId = ownerId,
                appContext = applicationContext
            )
            val allSynced = repo.flushPendingCloudSync()
            if (allSynced) Result.success() else Result.retry()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "zehnyar_pending_cloud_sync"

        fun enqueue(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = OneTimeWorkRequestBuilder<CloudSyncWorker>()
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }
        }
    }
}
