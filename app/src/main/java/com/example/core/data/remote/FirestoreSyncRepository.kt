package com.example.core.data.remote

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.TaskEntity
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.ServerTimestamp
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

@Keep
@IgnoreExtraProperties
data class FirestoreTaskRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val listType: String = "PRIMARY_FOCUS",
    val priority: String = "MEDIUM",
    val status: String = "TODO",
    val category: String = "عمومی",
    val fixedEvent: Boolean = false,
    val estimatedMinutes: Int? = null,
    val scheduledAtUtc: Long? = null,
    val completedAtUtc: Long? = null,
    val recurrenceRule: String = "NONE",
    val recurrenceInterval: Int = 1,
    val scheduledTimeZoneId: String = "",
    val nextStepHint: String = "",
    val syncRevision: Long = 1L,
    val isDeleted: Boolean = false,
    val deletedAtUtc: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreNoteRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val content: String = "",
    val category: String = "ایده",
    val summary: String = "",
    val syncRevision: Long = 1L,
    val isDeleted: Boolean = false,
    val deletedAtUtc: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

data class CloudSnapshot<T>(
    val records: List<T>,
    val isFromCache: Boolean,
    val hasPendingWrites: Boolean
)

class AccountSyncMismatchException(message: String) : IllegalStateException(message)

interface RemoteSyncClient {
    suspend fun taskExists(docId: String, expectedUid: String): Result<Boolean> = Result.success(false)
    suspend fun noteExists(docId: String, expectedUid: String): Result<Boolean> = Result.success(false)
    suspend fun createTask(task: TaskEntity, expectedUid: String): Result<Unit>
    suspend fun updateTask(task: TaskEntity, expectedUid: String): Result<Unit>
    suspend fun deleteTask(docId: String, expectedUid: String): Result<Unit>
    suspend fun createNote(note: NoteEntity, expectedUid: String): Result<Unit>
    suspend fun updateNote(note: NoteEntity, expectedUid: String): Result<Unit>
    suspend fun deleteNote(docId: String, expectedUid: String): Result<Unit>
}

class FirestoreSyncRepository(context: Context) : RemoteSyncClient {

    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(
        context.applicationContext.getString(R.string.firestore_database_id)
    )

    private fun requireMatchingUserId(expectedUid: String? = null): String {
        val activeUid = Firebase.auth.currentUser?.uid
            ?: throw AccountSyncMismatchException("کاربر وارد حساب کاربری نشده است.")
        if (!expectedUid.isNullOrBlank() && activeUid != expectedUid) {
            throw AccountSyncMismatchException("حساب کاربری فعال تغییر کرده است؛ همگام‌سازی حساب قبلی متوقف شد.")
        }
        return activeUid
    }

    private fun tasksCollection(uid: String) =
        firestore.collection("users").document(uid).collection("tasks")

    private fun notesCollection(uid: String) =
        firestore.collection("users").document(uid).collection("notes")

    private suspend inline fun executeOp(
        operation: OperationType,
        path: String,
        crossinline block: suspend () -> Unit
    ): Result<Unit> = runCatching {
        try {
            block()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, operation, path)
            throw e
        }
    }

    fun observeUserTasksWithMetadata(uid: String): Flow<CloudSnapshot<FirestoreTaskRecord>> {
        val path = "users/$uid/tasks"
        return tasksCollection(uid)
            .snapshots(MetadataChanges.INCLUDE)
            .map { snapshot ->
                val records = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirestoreTaskRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                CloudSnapshot(
                    records = records,
                    isFromCache = snapshot.metadata.isFromCache,
                    hasPendingWrites = snapshot.metadata.hasPendingWrites()
                )
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, path)
                throw error
            }
    }

    fun observeUserTasks(uid: String): Flow<List<FirestoreTaskRecord>> =
        observeUserTasksWithMetadata(uid).map { it.records }

    fun observeUserNotesWithMetadata(uid: String): Flow<CloudSnapshot<FirestoreNoteRecord>> {
        val path = "users/$uid/notes"
        return notesCollection(uid)
            .snapshots(MetadataChanges.INCLUDE)
            .map { snapshot ->
                val records = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirestoreNoteRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                CloudSnapshot(
                    records = records,
                    isFromCache = snapshot.metadata.isFromCache,
                    hasPendingWrites = snapshot.metadata.hasPendingWrites()
                )
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, path)
                throw error
            }
    }

    fun observeUserNotes(uid: String): Flow<List<FirestoreNoteRecord>> =
        observeUserNotesWithMetadata(uid).map { it.records }

    override suspend fun taskExists(docId: String, expectedUid: String): Result<Boolean> {
        val uid = runCatching { requireMatchingUserId(expectedUid) }
            .getOrElse { return Result.failure(it) }
        val safeDocId = docId.trim().take(128).ifBlank { return Result.success(false) }
        val path = "users/$uid/tasks/$safeDocId"
        return runCatching {
            try {
                tasksCollection(uid).document(safeDocId).get().await().exists()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                handleFirestoreError(e, OperationType.GET, path)
                throw e
            }
        }
    }

    override suspend fun noteExists(docId: String, expectedUid: String): Result<Boolean> {
        val uid = runCatching { requireMatchingUserId(expectedUid) }
            .getOrElse { return Result.failure(it) }
        val safeDocId = docId.trim().take(128).ifBlank { return Result.success(false) }
        val path = "users/$uid/notes/$safeDocId"
        return runCatching {
            try {
                notesCollection(uid).document(safeDocId).get().await().exists()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                handleFirestoreError(e, OperationType.GET, path)
                throw e
            }
        }
    }

    suspend fun createTask(task: TaskEntity): Result<Unit> = createTask(task, task.ownerId)

    override suspend fun createTask(task: TaskEntity, expectedUid: String): Result<Unit> {
        val uid = runCatching { requireMatchingUserId(expectedUid.ifBlank { task.ownerId }) }
            .getOrElse { return Result.failure(it) }
        val docId = docIdForTask(task)
        val path = "users/$uid/tasks/$docId"
        return executeOp(OperationType.CREATE, path) {
            tasksCollection(uid).document(docId).set(buildTaskCreateMap(uid, task)).await()
        }
    }

    suspend fun updateTask(task: TaskEntity): Result<Unit> = updateTask(task, task.ownerId)

    override suspend fun updateTask(task: TaskEntity, expectedUid: String): Result<Unit> {
        val uid = runCatching { requireMatchingUserId(expectedUid.ifBlank { task.ownerId }) }
            .getOrElse { return Result.failure(it) }
        val docId = docIdForTask(task)
        val path = "users/$uid/tasks/$docId"
        return executeOp(OperationType.UPDATE, path) {
            // Never recreate on NOT_FOUND: missing doc means another device deleted it remotely.
            tasksCollection(uid).document(docId).update(buildTaskUpdateMap(task)).await()
        }
    }

    suspend fun deleteTask(docId: String): Result<Unit> = deleteTask(docId, "")

    override suspend fun deleteTask(docId: String, expectedUid: String): Result<Unit> {
        val uid = runCatching { requireMatchingUserId(expectedUid) }
            .getOrElse { return Result.failure(it) }
        val safeDocId = docId.trim().take(128).ifBlank { return Result.success(Unit) }
        val path = "users/$uid/tasks/$safeDocId"
        return executeOp(OperationType.DELETE, path) {
            tasksCollection(uid).document(safeDocId).delete().await()
        }
    }

    suspend fun deleteTask(taskId: Long): Result<Unit> = deleteTask("task_$taskId", "")

    suspend fun createNote(note: NoteEntity): Result<Unit> = createNote(note, note.ownerId)

    override suspend fun createNote(note: NoteEntity, expectedUid: String): Result<Unit> {
        val uid = runCatching { requireMatchingUserId(expectedUid.ifBlank { note.ownerId }) }
            .getOrElse { return Result.failure(it) }
        val docId = docIdForNote(note)
        val path = "users/$uid/notes/$docId"
        return executeOp(OperationType.CREATE, path) {
            notesCollection(uid).document(docId).set(buildNoteCreateMap(uid, note)).await()
        }
    }

    suspend fun updateNote(note: NoteEntity): Result<Unit> = updateNote(note, note.ownerId)

    override suspend fun updateNote(note: NoteEntity, expectedUid: String): Result<Unit> {
        val uid = runCatching { requireMatchingUserId(expectedUid.ifBlank { note.ownerId }) }
            .getOrElse { return Result.failure(it) }
        val docId = docIdForNote(note)
        val path = "users/$uid/notes/$docId"
        return executeOp(OperationType.UPDATE, path) {
            // Never recreate on NOT_FOUND: missing doc means another device deleted it remotely.
            notesCollection(uid).document(docId).update(buildNoteUpdateMap(note)).await()
        }
    }

    suspend fun deleteNote(docId: String): Result<Unit> = deleteNote(docId, "")

    override suspend fun deleteNote(docId: String, expectedUid: String): Result<Unit> {
        val uid = runCatching { requireMatchingUserId(expectedUid) }
            .getOrElse { return Result.failure(it) }
        val safeDocId = docId.trim().take(128).ifBlank { return Result.success(Unit) }
        val path = "users/$uid/notes/$safeDocId"
        return executeOp(OperationType.DELETE, path) {
            notesCollection(uid).document(safeDocId).delete().await()
        }
    }

    suspend fun deleteNote(noteId: Long): Result<Unit> = deleteNote("note_$noteId", "")

    private fun docIdForTask(task: TaskEntity): String =
        task.syncId.ifBlank { "task_${task.id}" }.take(128)

    private fun docIdForNote(note: NoteEntity): String =
        note.syncId.ifBlank { "note_${note.id}" }.take(128)

    private fun buildTaskCreateMap(uid: String, task: TaskEntity): Map<String, Any> = buildMap<String, Any?> {
        put("userId", uid)
        put("title", task.title.trim().take(MAX_TITLE_LENGTH).ifBlank { "کار جدید" })
        put("description", task.description.take(MAX_LONG_TEXT_LENGTH))
        put("listType", sanitizeListType(task.listType))
        put("priority", sanitizePriority(task.priority))
        put("status", sanitizeStatus(task.status))
        put("category", task.category.trim().take(60).ifBlank { "عمومی" })
        put("fixedEvent", task.isFixedEvent)
        put("estimatedMinutes", task.estimatedMinutes?.coerceIn(1, 600))
        put("scheduledAtUtc", task.scheduledAtUtc)
        put("completedAtUtc", task.completedAtUtc)
        put("recurrenceRule", sanitizeRecurrenceRule(task.recurrenceRule))
        put("recurrenceInterval", task.recurrenceInterval.coerceIn(1, 365))
        put("scheduledTimeZoneId", task.scheduledTimeZoneId.take(64))
        put("nextStepHint", task.nextStepHint.take(MAX_LONG_TEXT_LENGTH))
        put("syncRevision", task.syncRevision.coerceAtLeast(1L))
        put("isDeleted", task.isDeleted)
        put("deletedAtUtc", task.deletedAtUtc)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun buildTaskUpdateMap(task: TaskEntity): Map<String, Any> = buildMap<String, Any?> {
        put("title", task.title.trim().take(MAX_TITLE_LENGTH).ifBlank { "کار جدید" })
        put("description", task.description.take(MAX_LONG_TEXT_LENGTH))
        put("listType", sanitizeListType(task.listType))
        put("priority", sanitizePriority(task.priority))
        put("status", sanitizeStatus(task.status))
        put("category", task.category.trim().take(60).ifBlank { "عمومی" })
        put("fixedEvent", task.isFixedEvent)
        put("estimatedMinutes", task.estimatedMinutes?.coerceIn(1, 600) ?: FieldValue.delete())
        put("scheduledAtUtc", task.scheduledAtUtc ?: FieldValue.delete())
        put("completedAtUtc", task.completedAtUtc ?: FieldValue.delete())
        put("recurrenceRule", sanitizeRecurrenceRule(task.recurrenceRule))
        put("recurrenceInterval", task.recurrenceInterval.coerceIn(1, 365))
        put("scheduledTimeZoneId", task.scheduledTimeZoneId.take(64))
        put("nextStepHint", task.nextStepHint.take(MAX_LONG_TEXT_LENGTH))
        put("syncRevision", task.syncRevision.coerceAtLeast(1L))
        put("isDeleted", task.isDeleted)
        put("deletedAtUtc", task.deletedAtUtc ?: FieldValue.delete())
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun buildNoteCreateMap(uid: String, note: NoteEntity): Map<String, Any> = buildMap<String, Any?> {
        val safeTitle = note.title.trim().take(MAX_TITLE_LENGTH).ifBlank { "یادداشت" }
        val safeContent = note.content.trim().take(MAX_LONG_TEXT_LENGTH).ifBlank { safeTitle }
        put("userId", uid)
        put("title", safeTitle)
        put("content", safeContent)
        put("category", note.category.trim().take(60).ifBlank { "ایده" })
        put("summary", note.summary.take(MAX_LONG_TEXT_LENGTH))
        put("syncRevision", note.syncRevision.coerceAtLeast(1L))
        put("isDeleted", note.isDeleted)
        put("deletedAtUtc", note.deletedAtUtc)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun buildNoteUpdateMap(note: NoteEntity): Map<String, Any> = buildMap<String, Any?> {
        val safeTitle = note.title.trim().take(MAX_TITLE_LENGTH).ifBlank { "یادداشت" }
        val safeContent = note.content.trim().take(MAX_LONG_TEXT_LENGTH).ifBlank { safeTitle }
        put("title", safeTitle)
        put("content", safeContent)
        put("category", note.category.trim().take(60).ifBlank { "ایده" })
        put("summary", note.summary.take(MAX_LONG_TEXT_LENGTH))
        put("syncRevision", note.syncRevision.coerceAtLeast(1L))
        put("isDeleted", note.isDeleted)
        put("deletedAtUtc", note.deletedAtUtc ?: FieldValue.delete())
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun sanitizeListType(value: String): String =
        value.trim().take(64).ifBlank { "PRIMARY_FOCUS" }

    private fun sanitizePriority(value: String): String =
        if (value in listOf("URGENT", "HIGH", "MEDIUM", "LOW")) value else "MEDIUM"

    private fun sanitizeStatus(value: String): String =
        if (value in listOf("TODO", "IN_PROGRESS", "DONE", "POSTPONED")) value else "TODO"

    private fun sanitizeRecurrenceRule(value: String): String =
        if (value in listOf("NONE", "DAILY", "WEEKLY", "MONTHLY", "CUSTOM_HOURS", "CUSTOM_DAYS", "CUSTOM_WEEKS")) {
            value
        } else {
            "NONE"
        }

    companion object {
        private const val MAX_TITLE_LENGTH = 500
        private const val MAX_LONG_TEXT_LENGTH = 100_000

        fun createIfAvailable(context: Context): FirestoreSyncRepository? {
            val appCtx = context.applicationContext
            val initialized = runCatching { FirebaseApp.getApps(appCtx).isNotEmpty() }.getOrDefault(false)
            if (!initialized) return null
            return runCatching { FirestoreSyncRepository(appCtx) }.getOrNull()
        }

        fun parseLocalIdFromDocId(docId: String, prefix: String): Long? =
            docId.removePrefix(prefix).toLongOrNull()
    }
}
