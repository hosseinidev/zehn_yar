package com.example.core.data.repo

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth

/**
 * Resolves the currently active local account namespace (`ownerId`) safely
 * even in background receivers/workers or JVM unit tests where FirebaseApp may not be initialized.
 * Empty string ("") represents the local guest namespace.
 */
object ActiveOwnerResolver {
    fun resolveActiveOwnerId(context: Context): String {
        return runCatching {
            val appCtx = context.applicationContext ?: context
            if (FirebaseApp.getApps(appCtx).isEmpty()) {
                runCatching { FirebaseApp.initializeApp(appCtx) }
            }
            if (FirebaseApp.getApps(appCtx).isNotEmpty()) {
                Firebase.auth.currentUser?.uid.orEmpty()
            } else {
                ""
            }
        }.getOrDefault("")
    }
}
