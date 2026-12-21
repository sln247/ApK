package com.example

import com.example.customer.AdminSyncRepository
import com.example.customer.resolveCustomerCloudSyncError
import org.junit.Assert.assertEquals
import org.junit.Test

class CustomerCloudSyncStatusTest {

    @Test
    fun successfulCloudSyncDoesNotReportAnError() {
        assertEquals(
            null,
            resolveCustomerCloudSyncError(AdminSyncRepository.CloudAutoSyncOutcome(uploadedSubscribers = 52))
        )
    }

    @Test
    fun missingCloudRepositoryIsNotReportedAsSuccessfulSync() {
        assertEquals(
            "Firebase Cloud Sync is unavailable; records were saved locally only.",
            resolveCustomerCloudSyncError(null)
        )
    }

    @Test
    fun missingAdminAuthenticationIsReported() {
        assertEquals(
            "Admin Google authentication is required to sync customers to Firebase.",
            resolveCustomerCloudSyncError(
                AdminSyncRepository.CloudAutoSyncOutcome(needsAdminAuth = true)
            )
        )
    }

    @Test
    fun cloudWriteFailureIsReported() {
        assertEquals(
            "Firestore permission denied",
            resolveCustomerCloudSyncError(
                AdminSyncRepository.CloudAutoSyncOutcome(errorMessage = "Firestore permission denied")
            )
        )
    }
}
