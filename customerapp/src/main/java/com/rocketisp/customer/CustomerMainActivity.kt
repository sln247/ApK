package com.rocketisp.customer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.authStateFlow
import com.rocketisp.customer.ui.CustomerPortalScreen
import com.rocketisp.customer.ui.CustomerPppoeLoginScreen
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.RocketCareTheme
import com.rocketisp.customer.ui.theme.RocketNavy
import kotlinx.coroutines.launch

class CustomerMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF0A1C32.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF0A1C32.toInt())
        )

        setContent {
            val scope = rememberCoroutineScope()
            val snackbarHostState = remember { SnackbarHostState() }
            val credentialManager = remember { CredentialManager.create(this) }
            val currentUser by remember { Firebase.auth.authStateFlow() }
                .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)
            val activeSession by remember {
                CustomerSessionPrefs.observeActiveSession(applicationContext)
            }.collectAsStateWithLifecycle(
                initialValue = CustomerSessionPrefs.getCurrentSession(applicationContext)
            )

            var isAutoSigningIn by remember { mutableStateOf(Firebase.auth.currentUser == null) }

            LaunchedEffect(Unit) {
                CustomerAuthHelper.attemptAutoSignIn(
                    context = this@CustomerMainActivity,
                    credentialManager = credentialManager,
                    scope = scope,
                    onAuthSuccess = { isAutoSigningIn = false },
                    onUnauthenticated = { isAutoSigningIn = false }
                )
            }

            RocketCareTheme(darkTheme = true) {
                ProvideSafeTextToolbar {
                    Scaffold(
                        containerColor = RocketNavy,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        snackbarHost = {
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.imePadding()
                            )
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            val activeUser = currentUser
                            val session = activeSession
                            if (activeUser == null || session == null) {
                                CustomerPppoeLoginScreen(
                                    currentCloudUser = activeUser,
                                    credentialManager = credentialManager,
                                    isAutoSigningIn = isAutoSigningIn,
                                    onLoginSuccess = { subId ->
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                message = "Logged in as PPPoE: $subId",
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    }
                                )
                            } else {
                                key(activeUser.uid, session.subscriberKey) {
                                    CustomerPortalScreen(
                                        currentUserId = activeUser.uid,
                                        userDisplayName = session.subscriberId,
                                        userEmail = "PPPoE / ID: ${session.subscriberId}",
                                        fallbackSubscriberKey = session.subscriberKey,
                                        credentialManager = credentialManager,
                                        onShowMessage = { message ->
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    message = message,
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
