package com.example.core.data.remote

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import org.json.JSONObject

enum class OperationType {
    CREATE,
    UPDATE,
    DELETE,
    LIST,
    GET,
    WRITE
}

fun handleFirestoreError(
    error: Throwable,
    operationType: OperationType,
    path: String?
) {
    val user = runCatching { Firebase.auth.currentUser }.getOrNull()
    val payload = JSONObject().apply {
        put("error", error.message ?: error.toString())
        put("operationType", operationType.name.lowercase())
        put("path", path ?: "")
        put("userId", user?.uid ?: "")
        put("email", user?.email ?: "")
    }
    Log.e("FirestoreError", payload.toString(), error)
}

fun toFriendlyFirestoreMessageFa(error: Throwable): String {
    val ffe = error as? FirebaseFirestoreException
    return when (ffe?.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "دسترسی ابری مجاز نیست؛ لطفاً دوباره با حساب گوگل وارد شوید."
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "اتصال به سرور ابری موقتاً در دسترس نیست؛ تغییرات به‌صورت محلی ذخیره شد."
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "نشست کاربری منقضی شده است؛ لطفاً دوباره وارد شوید."
        else -> error.localizedMessage ?: "خطا در همگام‌سازی ابری اطلاعات."
    }
}
