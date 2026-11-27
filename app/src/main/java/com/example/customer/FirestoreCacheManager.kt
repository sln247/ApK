package com.example.customer

import android.content.Context
import com.example.R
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

    fun getFirestore(context: Context): FirebaseFirestore {
        val appContext = context.applicationContext
        val databaseId = appContext.getString(R.string.firestore_database_id)
        return FirebaseFirestore.getInstance(databaseId)
    }

    suspend fun clearLocalPersistenceCache(context: Context): Result<Unit> = mutex.withLock {
        val appContext = context.applicationContext
        val result = runCatching {
            val instance = getFirestore(appContext)
            instance.terminate().await()
            instance.clearPersistence().await()
            Unit
        }
        _cacheEpoch.value = _cacheEpoch.value + 1L
        result
    }
}
