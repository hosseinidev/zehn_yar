package com.example.core.data.remote

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.data.repo.ZehnYarRepository

class CloudSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val requestedOwnerId = inputData.getString(KEY_OWNER_ID).orEmpty()
        val activeOwnerId = ActiveOwnerResolver.resolveActiveOwnerId(applicationContext)
        if (!shouldSyncForOwner(requestedOwnerId, activeOwnerId)) {
            return Result.success()
        }

        return runCatching {
            val db = AppDatabase.getInstance(applicationContext)
            val prefsRepo = UserPreferencesRepository(applicationContext, activeOwnerId)
            val firestoreSync = FirestoreSyncRepository.createIfAvailable(applicationContext)
                ?: return Result.success()
            val repo = ZehnYarRepository(
                db = db,
                prefsRepo = prefsRepo,
                firestoreSync = firestoreSync,
                ownerId = activeOwnerId,
                appContext = applicationContext
            )
            val allSynced = repo.flushPendingCloudSync()
            if (allSynced) Result.success() else Result.retry()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME_PREFIX = "zehnyar_pending_cloud_sync"
        const val KEY_OWNER_ID = "owner_id"

        fun uniqueWorkName(ownerId: String): String =
            if (ownerId.isBlank()) WORK_NAME_PREFIX else "${WORK_NAME_PREFIX}_$ownerId"

        fun shouldSyncForOwner(requestedOwnerId: String, activeOwnerId: String): Boolean {
            if (activeOwnerId.isBlank()) return false
            if (requestedOwnerId.isNotBlank() && requestedOwnerId != activeOwnerId) return false
            return true
        }

        fun enqueue(
            context: Context,
            ownerId: String = ActiveOwnerResolver.resolveActiveOwnerId(context)
        ) {
            if (ownerId.isBlank()) return
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = OneTimeWorkRequestBuilder<CloudSyncWorker>()
                    .setConstraints(constraints)
                    .setInputData(workDataOf(KEY_OWNER_ID to ownerId))
                    .build()
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    uniqueWorkName(ownerId),
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }
        }

        fun cancelForOwner(context: Context, ownerId: String) {
            if (ownerId.isBlank()) return
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .cancelUniqueWork(uniqueWorkName(ownerId))
            }
        }
    }
}
