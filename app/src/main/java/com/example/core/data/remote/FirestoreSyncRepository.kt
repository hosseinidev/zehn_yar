package com.example.core.data.remote

import android.content.Context
import androidx.annotation.Keep
import com.example.R
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.TaskEntity
import com.google.firebase.Firebase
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
    @ServerTimestamp val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

class FirestoreSyncRepository(context: Context) {

    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(
        context.applicationContext.getString(R.string.firestore_database_id)
    )

    private fun requireUserId(): String =
        Firebase.auth.currentUser?.uid
            ?: throw IllegalStateException("کاربر وارد حساب کاربری نشده است.")

    private fun tasksCollection(uid: String) =
        firestore.collection("users").document(uid).collection("tasks")

    private fun notesCollection(uid: String) =
        firestore.collection("users").document(uid).collection("notes")

    fun observeUserTasks(uid: String): Flow<List<FirestoreTaskRecord>> {
        val path = "users/$uid/tasks"
        return tasksCollection(uid)
            .snapshots(MetadataChanges.INCLUDE)
            .map { snapshot ->
                snapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirestoreTaskRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, path)
                throw error
            }
    }

    fun observeUserNotes(uid: String): Flow<List<FirestoreNoteRecord>> {
        val path = "users/$uid/notes"
        return notesCollection(uid)
            .snapshots(MetadataChanges.INCLUDE)
            .map { snapshot ->
                snapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        FirestoreNoteRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, path)
                throw error
            }
    }

    suspend fun createTask(task: TaskEntity): Result<Unit> = runCatching {
        val uid = requireUserId()
        val docId = docIdForTask(task.id)
        val path = "users/$uid/tasks/$docId"
        try {
            tasksCollection(uid).document(docId).set(buildTaskCreateMap(uid, task)).await()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, OperationType.CREATE, path)
            throw e
        }
        Unit
    }

    suspend fun updateTask(task: TaskEntity): Result<Unit> = runCatching {
        val uid = requireUserId()
        val docId = docIdForTask(task.id)
        val path = "users/$uid/tasks/$docId"
        try {
            tasksCollection(uid).document(docId).update(buildTaskUpdateMap(task)).await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                tasksCollection(uid).document(docId).set(buildTaskCreateMap(uid, task)).await()
            } else {
                handleFirestoreError(e, OperationType.UPDATE, path)
                throw e
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, OperationType.UPDATE, path)
            throw e
        }
        Unit
    }

    suspend fun deleteTask(taskId: Long): Result<Unit> = runCatching {
        val uid = requireUserId()
        val docId = docIdForTask(taskId)
        val path = "users/$uid/tasks/$docId"
        try {
            tasksCollection(uid).document(docId).delete().await()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, OperationType.DELETE, path)
            throw e
        }
        Unit
    }

    suspend fun createNote(note: NoteEntity): Result<Unit> = runCatching {
        val uid = requireUserId()
        val docId = docIdForNote(note.id)
        val path = "users/$uid/notes/$docId"
        try {
            notesCollection(uid).document(docId).set(buildNoteCreateMap(uid, note)).await()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, OperationType.CREATE, path)
            throw e
        }
        Unit
    }

    suspend fun updateNote(note: NoteEntity): Result<Unit> = runCatching {
        val uid = requireUserId()
        val docId = docIdForNote(note.id)
        val path = "users/$uid/notes/$docId"
        try {
            notesCollection(uid).document(docId).update(buildNoteUpdateMap(note)).await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                notesCollection(uid).document(docId).set(buildNoteCreateMap(uid, note)).await()
            } else {
                handleFirestoreError(e, OperationType.UPDATE, path)
                throw e
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, OperationType.UPDATE, path)
            throw e
        }
        Unit
    }

    suspend fun deleteNote(noteId: Long): Result<Unit> = runCatching {
        val uid = requireUserId()
        val docId = docIdForNote(noteId)
        val path = "users/$uid/notes/$docId"
        try {
            notesCollection(uid).document(docId).delete().await()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleFirestoreError(e, OperationType.DELETE, path)
            throw e
        }
        Unit
    }

    private fun docIdForTask(localId: Long): String = "task_$localId"
    private fun docIdForNote(localId: Long): String = "note_$localId"

    private fun buildTaskCreateMap(uid: String, task: TaskEntity): Map<String, Any> = buildMap<String, Any?> {
        put("userId", uid)
        put("title", task.title.trim().take(200).ifBlank { "کار جدید" })
        put("description", task.description.take(2000))
        put("listType", sanitizeListType(task.listType))
        put("priority", sanitizePriority(task.priority))
        put("status", sanitizeStatus(task.status))
        put("category", task.category.trim().take(60).ifBlank { "عمومی" })
        put("fixedEvent", task.isFixedEvent)
        put("estimatedMinutes", task.estimatedMinutes?.coerceIn(1, 600))
        put("scheduledAtUtc", task.scheduledAtUtc)
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun buildTaskUpdateMap(task: TaskEntity): Map<String, Any> = buildMap<String, Any?> {
        put("title", task.title.trim().take(200).ifBlank { "کار جدید" })
        put("description", task.description.take(2000))
        put("listType", sanitizeListType(task.listType))
        put("priority", sanitizePriority(task.priority))
        put("status", sanitizeStatus(task.status))
        put("category", task.category.trim().take(60).ifBlank { "عمومی" })
        put("fixedEvent", task.isFixedEvent)
        put("estimatedMinutes", task.estimatedMinutes?.coerceIn(1, 600))
        put("scheduledAtUtc", task.scheduledAtUtc)
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun buildNoteCreateMap(uid: String, note: NoteEntity): Map<String, Any> = buildMap<String, Any?> {
        val safeTitle = note.title.trim().take(200).ifBlank { "یادداشت" }
        val safeContent = note.content.trim().take(5000).ifBlank { safeTitle }
        put("userId", uid)
        put("title", safeTitle)
        put("content", safeContent)
        put("category", note.category.trim().take(60).ifBlank { "ایده" })
        put("summary", note.summary.take(1000))
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun buildNoteUpdateMap(note: NoteEntity): Map<String, Any> = buildMap<String, Any?> {
        val safeTitle = note.title.trim().take(200).ifBlank { "یادداشت" }
        val safeContent = note.content.trim().take(5000).ifBlank { safeTitle }
        put("title", safeTitle)
        put("content", safeContent)
        put("category", note.category.trim().take(60).ifBlank { "ایده" })
        put("summary", note.summary.take(1000))
        put("updatedAt", FieldValue.serverTimestamp())
    }.filterValues { it != null }.mapValues { it.value!! }

    private fun sanitizeListType(value: String): String =
        if (value in listOf("PRIMARY_FOCUS", "BACKLOG_LIFE")) value else "PRIMARY_FOCUS"

    private fun sanitizePriority(value: String): String =
        if (value in listOf("URGENT", "HIGH", "MEDIUM", "LOW")) value else "MEDIUM"

    private fun sanitizeStatus(value: String): String =
        if (value in listOf("TODO", "IN_PROGRESS", "DONE", "POSTPONED")) value else "TODO"

    companion object {
        fun parseLocalIdFromDocId(docId: String, prefix: String): Long? =
            docId.removePrefix(prefix).toLongOrNull()
    }
}
