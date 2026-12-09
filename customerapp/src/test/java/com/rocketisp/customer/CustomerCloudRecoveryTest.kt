package com.rocketisp.customer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.model.CloudDeviceInfo
import com.rocketisp.customer.model.CloudPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CustomerCloudRecoveryTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context) ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:577070306230:android:697d9a51cf86cf0ecf2717")
                    .setApiKey("test-api-key")
                    .setProjectId("gen-lang-client-0311178457")
                    .build()
            )
        }
        CustomerSessionPrefs.clearSession(context)
    }

    @Test
    fun customerSessionPrefs_roundTripsAndClearsOnRevocation() {
        assertNull(CustomerSessionPrefs.getCurrentSession(context))

        CustomerSessionPrefs.saveSession(context, "rocket_raihan", "Rocket.Raihan")
        val saved = CustomerSessionPrefs.getCurrentSession(context)
        assertEquals("rocket_raihan", saved?.subscriberKey)
        assertEquals("Rocket.Raihan", saved?.subscriberId)

        CustomerSessionPrefs.clearSession(context)
        assertNull(CustomerSessionPrefs.getCurrentSession(context))
    }

    @Test
    fun resolveCustomerDeviceId_andModels_matchSchemaConstraints() {
        val repo = CustomerPortalRepository(context)
        val devId1 = repo.resolveCustomerDeviceId(context)
        val devId2 = repo.resolveCustomerDeviceId(context)
        assertEquals(devId1, devId2)
        assertEquals(32, devId1.length)
        assertTrue(devId1.all { it in '0'..'9' || it in 'a'..'f' })

        val device = CloudDeviceInfo(
            deviceId = devId1,
            userId = "cust_1",
            appId = "rocket_care",
            deviceName = "Samsung Galaxy",
            appVersionName = "1.2",
            authorized = true,
            revoked = false
        )
        assertEquals("ANDROID", device.platform)

        val prefs = CloudPreferences(userId = "cust_1", language = "BN")
        assertEquals("BN", prefs.language)
        assertTrue(prefs.noticeAlertsEnabled)
    }
}
