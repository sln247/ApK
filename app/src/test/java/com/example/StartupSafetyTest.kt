package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.customer.AdminSyncRepository
import com.example.customer.ComplaintCategory
import com.example.customer.ComplaintPriority
import com.example.customer.CustomerAuthHelper
import com.example.customer.CustomerPortalRepository
import com.example.network.AndroidConnectivityObserver
import com.example.updater.AppUpdateConstants
import com.example.updater.InAppUpdateManager
import com.example.webview.WebViewHolder
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StartupSafetyTest {

    @Test
    fun repositoriesAndUpdater_operateSafelyWithoutFirebase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previousOptions = FirebaseApp.getApps(context).firstOrNull()?.options
        try {
            FirebaseApp.clearInstancesForTest()

            assertFalse(FirebaseSafety.isFirebaseAvailable(null))
            assertNull(FirebaseSafety.safeAuthOrNull(null))
            assertNull(FirebaseSafety.safeCurrentUser(null))
            assertNull(FirebaseSafety.safeAuthStateFlow(null).first())

            val adminRepo = AdminSyncRepository(db = null, auth = null)
            assertFalse(adminRepo.verifyAdminStatus(null))
            assertTrue(adminRepo.observeSyncedSubscribers().first().isEmpty())
            assertTrue(adminRepo.observeAppReleases().first().isEmpty())
            assertTrue(
                adminRepo.saveIspPublicConfig(
                    existing = null,
                    ispName = "Rocket ISP",
                    bkashNumber = "01700000000",
                    nagadNumber = "01800000000",
                    rocketNumber = "",
                    supportNotice = ""
                ).isFailure
            )

            val portalRepo = CustomerPortalRepository(db = null, auth = null)
            assertNull(portalRepo.observeIspPublicConfig().first())
            assertNull(portalRepo.observeBillingProfile("cust-1").first())
            assertTrue(
                portalRepo.submitComplaint(
                    userId = "cust-1",
                    subscriberId = "sub-1",
                    phoneNumber = "01700000000",
                    category = ComplaintCategory.SLOW_SPEED,
                    priority = ComplaintPriority.URGENT,
                    subject = "Slow",
                    description = "Details"
                ).isFailure
            )

            assertNull(InAppUpdateManager.observeAppRelease(db = null, appId = AppUpdateConstants.APP_ID_MANAGER).first())
            assertNull(InAppUpdateManager.fetchLatestReleaseOnce(db = null, appId = AppUpdateConstants.APP_ID_MANAGER).getOrNull())
        } finally {
            if (previousOptions != null && FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context, previousOptions)
            }
        }
    }

    @Test
    fun firebaseConfigurationDiagnostic_detectsAllRealProjectResources() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(FirebaseSafety.ensureInitialized(context))

        val diag = FirebaseSafety.diagnoseConfiguration(context)
        assertTrue("Expected google_app_id to be configured", diag.googleAppIdConfigured)
        assertTrue("Expected google_api_key to be configured", diag.googleApiKeyConfigured)
        assertTrue("Expected project_id to be configured", diag.projectIdConfigured)
        assertTrue("Expected default_web_client_id to be configured", diag.webClientIdConfigured)
        assertTrue("Expected firestore_database_id to be configured", diag.firestoreDatabaseIdConfigured)
        assertTrue("Expected FirebaseApp to be initialized", diag.firebaseAppInitialized)
        assertTrue("Expected no missing items, got ${diag.missingItems}", diag.missingItems.isEmpty())
        assertTrue(diag.isFullyConfigured)
        assertEquals("gen-lang-client-0311178457", diag.projectId)
        assertNotNull(FirebaseSafety.safeAuthOrNull(context))
        assertNotNull(FirebaseSafety.safeFirestoreOrNull(context))

        var authError: String? = null
        CustomerAuthHelper.onGoogleSignInClicked(
            context = context,
            credentialManager = null,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            onAuthSuccess = {},
            onAuthError = { authError = it },
            onAuthCancelled = {}
        )
        assertNotNull(authError)
    }

    @Test
    fun safeWebClientIdOrNull_neverReturnsPlaceholder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clientId = FirebaseSafety.safeWebClientIdOrNull(context)
        if (clientId != null) {
            assertFalse(clientId.startsWith("YOUR_", ignoreCase = true))
            assertFalse(clientId.contains("PLACEHOLDER", ignoreCase = true))
        }
    }

    @Test
    fun crashActivity_launchesCleanlyWithDiagnosticExtras() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, CrashActivity::class.java).apply {
            putExtra(CrashActivity.EXTRA_ERROR_TITLE, "IllegalStateException")
            putExtra(CrashActivity.EXTRA_ERROR_SUMMARY, "Startup guard diagnostic test")
            putExtra(CrashActivity.EXTRA_STACK_TRACE, "java.lang.IllegalStateException: Startup guard diagnostic test")
        }
        val activity = Robolectric.buildActivity(CrashActivity::class.java, intent).setup().get()
        assertNotNull(activity)
        assertEquals("IllegalStateException", activity.intent.getStringExtra(CrashActivity.EXTRA_ERROR_TITLE))
    }

    @Test
    fun webViewHolder_andConnectivityObserver_handleEdgeCasesSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val holder = WebViewHolder()
        // In Robolectric, WebView creation returns either a WebView or null without throwing
        val wv = runCatching { holder.getOrCreateWebViewOrNull(context) {} }.getOrNull()
        if (wv == null) {
            assertTrue(holder.lastCreationError == null || holder.lastCreationError!!.isNotBlank())
        }

        val observer = AndroidConnectivityObserver(context)
        val connected = observer.checkNow()
        assertEquals(observer.isOnline.value, connected)
        observer.unregister()
    }

    @Test
    fun crashHandler_persistsAndConsumesPendingCrashReport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(RocketCrashHandler.isCrashProcess(context))

        RocketCrashHandler.clearPendingCrashReport(context)
        assertNull(RocketCrashHandler.consumePendingCrashIntent(context))

        RocketCrashHandler.persistCrashReport(
            context = context,
            title = "IllegalStateException",
            summary = "Simulated startup failure",
            fullTrace = "java.lang.IllegalStateException: Simulated startup failure"
        )

        val recoveredIntent = RocketCrashHandler.consumePendingCrashIntent(context)
        assertNotNull(recoveredIntent)
        assertEquals("IllegalStateException", recoveredIntent?.getStringExtra(CrashActivity.EXTRA_ERROR_TITLE))
        assertNull(RocketCrashHandler.consumePendingCrashIntent(context))
    }
}
