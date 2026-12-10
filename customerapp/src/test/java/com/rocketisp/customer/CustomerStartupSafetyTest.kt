package com.rocketisp.customer

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.model.ComplaintCategory
import com.rocketisp.customer.model.ComplaintPriority
import com.rocketisp.customer.updater.AppUpdateConstants
import com.rocketisp.customer.updater.InAppUpdateManager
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
class CustomerStartupSafetyTest {

    @Test
    fun repositoryAndUpdater_operateSafelyWithoutFirebase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previousOptions = FirebaseApp.getApps(context).firstOrNull()?.options
        try {
            FirebaseApp.clearInstancesForTest()

            assertFalse(FirebaseSafety.isFirebaseAvailable(null))
            assertNull(FirebaseSafety.safeAuthOrNull(null))
            assertNull(FirebaseSafety.safeCurrentUser(null))
            assertNull(FirebaseSafety.safeAuthStateFlow(null).first())

            val repo = CustomerPortalRepository(db = null, auth = null)
            assertNull(repo.observeIspPublicConfig().first())
            assertTrue(repo.observeNotices().first().isEmpty())
            assertNull(repo.observeBillingProfile("cust-1").first())
            assertTrue(
                repo.submitComplaint(
                    userId = "cust-1",
                    subscriberId = "sub-1",
                    phoneNumber = "01700000000",
                    category = ComplaintCategory.CONNECTION_DOWN,
                    priority = ComplaintPriority.URGENT,
                    subject = "Line Issue",
                    description = "No internet"
                ).isFailure
            )

            assertNull(InAppUpdateManager.observeAppRelease(db = null, appId = AppUpdateConstants.APP_ID_CARE).first())
            assertNull(InAppUpdateManager.fetchLatestReleaseOnce(db = null, appId = AppUpdateConstants.APP_ID_CARE).getOrNull())
        } finally {
            if (previousOptions != null && FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context, previousOptions)
            }
        }
    }

    @Test
    fun firebaseConfigurationDiagnostic_detectsAllRealProjectResources() = runBlocking {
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

        val signInResult = CustomerAuthHelper.signInWithGoogle(context, credentialManager = null)
        assertTrue(signInResult.isFailure)
        assertNotNull(signInResult.exceptionOrNull()?.message)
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
            putExtra(CrashActivity.EXTRA_ERROR_SUMMARY, "Rocket Care startup guard test")
            putExtra(CrashActivity.EXTRA_STACK_TRACE, "java.lang.IllegalStateException: Rocket Care startup guard test")
        }
        val activity = Robolectric.buildActivity(CrashActivity::class.java, intent).setup().get()
        assertNotNull(activity)
        assertEquals("IllegalStateException", activity.intent.getStringExtra(CrashActivity.EXTRA_ERROR_TITLE))
    }

    @Test
    fun crashHandler_persistsAndConsumesPendingCrashReport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(RocketCareCrashHandler.isCrashProcess(context))

        RocketCareCrashHandler.clearPendingCrashReport(context)
        assertNull(RocketCareCrashHandler.consumePendingCrashIntent(context))

        RocketCareCrashHandler.persistCrashReport(
            context = context,
            title = "IllegalStateException",
            summary = "Simulated Rocket Care startup failure",
            fullTrace = "java.lang.IllegalStateException: Simulated Rocket Care startup failure"
        )

        val recoveredIntent = RocketCareCrashHandler.consumePendingCrashIntent(context)
        assertNotNull(recoveredIntent)
        assertEquals("IllegalStateException", recoveredIntent?.getStringExtra(CrashActivity.EXTRA_ERROR_TITLE))
        assertNull(RocketCareCrashHandler.consumePendingCrashIntent(context))

        val emptyIntentActivity = Robolectric.buildActivity(CrashActivity::class.java, Intent(context, CrashActivity::class.java)).setup().get()
        assertNotNull(emptyIntentActivity)
    }
}
