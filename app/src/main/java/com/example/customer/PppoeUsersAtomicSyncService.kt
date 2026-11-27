package com.example.customer

import android.content.Context
import com.example.webview.UrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

interface AtomicPppoeUsersWriter {
    suspend fun clearAndBatchWrite(
        records: List<ExtractedMainPanelSubscriber>,
        syncBatchId: String
    ): AdminSyncRepository.AtomicPppoeUsersBatchOutcome
}

data class PppoeUsersAtomicSyncResult(
    val success: Boolean,
    val fetchedCount: Int = 0,
    val clearedCount: Int = 0,
    val writtenCount: Int = 0,
    val totalBatchOperations: Int = 0,
    val usedSingleAtomicBatch: Boolean = false,
    val syncBatchId: String = "",
    val directorySyncedCount: Int = 0,
    val needsPanelLogin: Boolean = false,
    val needsAdminGoogleAuth: Boolean = false,
    val usedWebViewFallback: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Synchronizes the Firestore `'pppoe_users'` collection atomically with the authoritative
 * endpoint [UrlPolicy.CLIENT_LIST_URL] (`https://rocketinternet.ispdigital.cloud/MACResellerClient/Index`).
 *
 * Precondition guard: `'pppoe_users'` is NEVER cleared when the endpoint requires login,
 * fails, or yields zero valid PPPoE records. Once valid records are retrieved, stale
 * documents are deleted and retrieved records are written atomically via Firestore `WriteBatch`
 * (within one single atomic batch when total operations <= 500, or bounded chunked batches otherwise).
 */
class PppoeUsersAtomicSyncService internal constructor(
    private val endpointFetcher: suspend (String, (suspend () -> AutoSyncSnapshot?)?) -> EndpointFetchResult,
    private val atomicWriter: AtomicPppoeUsersWriter,
    private val directoryMirror: (suspend (EndpointFetchResult, String) -> PppoeEndpointSyncResult)? = null,
    private val batchIdProvider: () -> String = { UUID.randomUUID().toString() }
) {
    constructor(
        context: Context,
        adminSyncRepository: AdminSyncRepository = AdminSyncRepository(context),
        clientListSyncService: PppoeClientListSyncService = PppoeClientListSyncService(
            context = context,
            adminSyncRepository = adminSyncRepository
        )
    ) : this(
        endpointFetcher = { endpointUrl, fallbackFetcher ->
            clientListSyncService.fetchRecordsFromEndpoint(
                endpointUrl = endpointUrl,
                webViewFallbackFetcher = fallbackFetcher
            )
        },
        atomicWriter = object : AtomicPppoeUsersWriter {
            override suspend fun clearAndBatchWrite(
                records: List<ExtractedMainPanelSubscriber>,
                syncBatchId: String
            ): AdminSyncRepository.AtomicPppoeUsersBatchOutcome {
                return adminSyncRepository.replacePppoeUsersCollectionAtomically(
                    rows = records,
                    syncBatchId = syncBatchId
                )
            }
        },
        directoryMirror = { fetched, fallbackPassword ->
            clientListSyncService.synchronizeWithRetrievedRecords(
                records = fetched.subscribers,
                ispName = fetched.ispName,
                bkashNumber = fetched.bkashNumber,
                nagadNumber = fetched.nagadNumber,
                rocketNumber = fetched.rocketNumber,
                fallbackPortalPassword = fallbackPassword,
                usedWebViewFallback = fetched.usedWebViewFallback,
                syncPppoeUsersCollection = false
            )
        }
    )

    private val syncMutex = Mutex()

    suspend fun syncPppoeUsersAtomically(
        endpointUrl: String = UrlPolicy.CLIENT_LIST_URL,
        fallbackPortalPassword: String = MainPanelDomBridge.defaultPppoePortalPassword(),
        webViewFallbackFetcher: (suspend () -> AutoSyncSnapshot?)? = null
    ): PppoeUsersAtomicSyncResult = syncMutex.withLock {
        val normalizedEndpoint = endpointUrl.trim().ifBlank { UrlPolicy.CLIENT_LIST_URL }
        val fetched = runCatching {
            endpointFetcher(normalizedEndpoint, webViewFallbackFetcher)
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            return@withLock PppoeUsersAtomicSyncResult(
                success = false,
                errorMessage = err.message ?: "Failed to fetch PPPoE users from $normalizedEndpoint."
            )
        }

        val validRecords = fetched.subscribers
            .filter { row ->
                val trimmedId = row.subscriberId.trim()
                val key = MainPanelDomBridge.normalizeSubscriberKey(trimmedId)
                !MainPanelDomBridge.isJunkSubscriberIdentifier(trimmedId) &&
                    trimmedId.length >= 2 &&
                    key.length in 2..40
            }
            .distinctBy { MainPanelDomBridge.normalizeSubscriberKey(it.subscriberId) }

        if (validRecords.isEmpty()) {
            return@withLock PppoeUsersAtomicSyncResult(
                success = false,
                needsPanelLogin = fetched.needsPanelLogin,
                usedWebViewFallback = fetched.usedWebViewFallback,
                errorMessage = fetched.errorMessage
                    ?: "No valid PPPoE user records retrieved from $normalizedEndpoint; pppoe_users preserved."
            )
        }

        val batchId = batchIdProvider()
        val batchOutcome = runCatching {
            atomicWriter.clearAndBatchWrite(validRecords, batchId)
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            return@withLock PppoeUsersAtomicSyncResult(
                success = false,
                fetchedCount = validRecords.size,
                syncBatchId = batchId,
                usedWebViewFallback = fetched.usedWebViewFallback,
                errorMessage = err.message ?: "Atomic Firestore batch failed while updating pppoe_users."
            )
        }

        if (batchOutcome.needsAdminAuth || batchOutcome.errorMessage != null) {
            return@withLock PppoeUsersAtomicSyncResult(
                success = false,
                fetchedCount = validRecords.size,
                clearedCount = batchOutcome.clearedCount,
                writtenCount = batchOutcome.writtenCount,
                totalBatchOperations = batchOutcome.totalOperations,
                usedSingleAtomicBatch = batchOutcome.usedSingleAtomicBatch,
                syncBatchId = batchOutcome.syncBatchId.ifBlank { batchId },
                needsAdminGoogleAuth = batchOutcome.needsAdminAuth,
                usedWebViewFallback = fetched.usedWebViewFallback,
                errorMessage = batchOutcome.errorMessage
            )
        }

        val mirrorResult = directoryMirror?.invoke(
            fetched.copy(subscribers = validRecords),
            fallbackPortalPassword
        )

        PppoeUsersAtomicSyncResult(
            success = true,
            fetchedCount = validRecords.size,
            clearedCount = batchOutcome.clearedCount,
            writtenCount = batchOutcome.writtenCount,
            totalBatchOperations = batchOutcome.totalOperations,
            usedSingleAtomicBatch = batchOutcome.usedSingleAtomicBatch,
            syncBatchId = batchOutcome.syncBatchId.ifBlank { batchId },
            directorySyncedCount = mirrorResult?.syncedCount ?: validRecords.size,
            needsPanelLogin = false,
            needsAdminGoogleAuth = mirrorResult?.needsAdminGoogleAuth ?: false,
            usedWebViewFallback = fetched.usedWebViewFallback,
            errorMessage = mirrorResult?.errorMessage
        )
    }
}
