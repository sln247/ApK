package com.example.customer

import android.content.Context
import com.example.FirebaseSafety
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * Coordinates lifecycle-safe clearing of the local Firestore persistence cache.
 *
 * Clearing Firestore's SQLite persistence cache requires terminating the active
 * [FirebaseFirestore] instance, calling [FirebaseFirestore.clearPersistence], and
 * then obtaining a fresh instance via [getFirestore]. Repositories observe [cacheEpoch]
 * so active snapshot listeners rebind cleanly after a cache wipe.
 */
object FirestoreCacheManager {

    private val mutex = Mutex()
    private val _cacheEpoch = MutableStateFlow(0L)
    val cacheEpoch: StateFlow<Long> = _cacheEpoch.asStateFlow()

    fun getFirestoreOrNull(context: Context): FirebaseFirestore? =
        FirebaseSafety.safeFirestoreOrNull(context)

    fun getFirestore(context: Context): FirebaseFirestore {
        return getFirestoreOrNull(context)
            ?: throw IllegalStateException("Firebase Cloud database is not configured in this build.")
    }

    suspend fun clearLocalPersistenceCache(context: Context): Result<Unit> = mutex.withLock {
        val appContext = context.applicationContext
        val result = runCatching {
            val instance = getFirestoreOrNull(appContext)
                ?: throw IllegalStateException("Firebase Cloud database is not configured.")
            instance.terminate().await()
            instance.clearPersistence().await()
            Unit
        }
        _cacheEpoch.value = _cacheEpoch.value + 1L
        result
    }
}
