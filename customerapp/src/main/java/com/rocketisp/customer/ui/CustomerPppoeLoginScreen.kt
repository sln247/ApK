package com.rocketisp.customer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.rocketisp.customer.R
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.data.PppoeClaimUtils
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.model.MfsGateway
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.LightTextSecondary
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RocketBlue
import com.rocketisp.customer.ui.theme.RocketCyan
import com.rocketisp.customer.ui.theme.RocketNavy
import com.rocketisp.customer.ui.theme.RocketNavyDeep
import com.rocketisp.customer.ui.theme.RocketNavyElevated
import com.rocketisp.customer.ui.theme.RocketNavySurface
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusSuccess
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun CustomerPppoeLoginScreen(
    currentCloudUser: FirebaseUser?,
    credentialManager: CredentialManager,
    isAutoSigningIn: Boolean,
    onLoginSuccess: (subscriberId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) { CustomerPortalRepository(context) }

    var ispConfig by remember { mutableStateOf<IspPublicConfig?>(null) }
    LaunchedEffect(currentCloudUser?.uid) {
        if (currentCloudUser != null) {
            repository.observeIspPublicConfig()
                .catch { emit(null) }
                .collect { cfg -> ispConfig = cfg }
        } else {
            ispConfig = null
        }
    }

    var pppoeUsername by remember { mutableStateOf("") }
    var pppoePassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val busy = isAutoSigningIn || isLoading

    val submitLogin: () -> Unit = {
        focusManager.clearFocus(force = true)
        authError = null
        val trimmedUser = pppoeUsername.trim()
        val key = PppoeClaimUtils.normalizeSubscriberKey(trimmedUser)
        val trimmedPass = pppoePassword.trim()

        if (trimmedUser.length !in 2..40 || key.length < 2) {
            authError = "Enter your valid ID/IP (PPPoE Username)."
        } else if (trimmedPass.length !in 4..64) {
            authError = "Enter your PPPoE / Portal Password (at least 4 characters)."
        } else {
            isLoading = true
            scope.launch {
                val cloudUser = if (Firebase.auth.currentUser != null) {
                    Result.success(Firebase.auth.currentUser!!)
                } else {
                    CustomerAuthHelper.signInWithGoogle(context, credentialManager)
                }

                cloudUser.fold(
                    onSuccess = { user ->
                        val linkResult = repository.linkSubscriberWithPppoeCredentials(
                            userId = user.uid,
                            pppoeUsername = trimmedUser,
                            pppoePassword = trimmedPass,
                            existingProfile = null
                        )
                        isLoading = false
                        linkResult.fold(
                            onSuccess = { synced ->
                                CustomerSessionPrefs.saveSession(
                                    context = context,
                                    subscriberKey = synced.subscriberKey,
                                    subscriberId = synced.subscriberId
                                )
                                onLoginSuccess(synced.subscriberId)
                            },
                            onFailure = { err ->
                                authError = err.message ?: "PPPoE login failed."
                            }
                        )
                    },
                    onFailure = { err ->
                        isLoading = false
                        authError = err.message ?: "Cloud verification failed."
                    }
                )
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(RocketNavyDeep, RocketNavy)
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
            .testTag("customer_auth_screen"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = RocketNavySurface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .border(1.dp, RocketNavyElevated, RoundedCornerShape(24.dp))
        ) {
            ProvideSafeTextToolbar {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(26.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_rocket_logo),
                        contentDescription = stringResource(R.string.cd_brand_logo),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(18.dp))
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Surface(
                        color = RocketNavyElevated,
                        shape = CircleShape
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = RocketCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = ispConfig?.ispName?.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.customer_portal_badge),
                                style = MaterialTheme.typography.labelMedium,
                                color = RocketCyan
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = stringResource(R.string.customer_auth_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = PureWhite,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = stringResource(R.string.customer_auth_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = LightTextSecondary,
                        textAlign = TextAlign.Center
                    )

                    if (!ispConfig?.supportNotice.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            color = RocketBlue.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, RocketCyan.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = RocketCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = ispConfig?.supportNotice.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PureWhite
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MfsGateway.entries.forEach { gateway ->
                            Surface(
                                color = gateway.accentSurface,
                                shape = CircleShape,
                                modifier = Modifier.border(
                                    1.dp,
                                    gateway.brandColor.copy(alpha = 0.65f),
                                    CircleShape
                                )
                            ) {
                                Text(
                                    text = gateway.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PureWhite,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    OutlinedTextField(
                        value = pppoeUsername,
                        onValueChange = {
                            pppoeUsername = it
                            authError = null
                        },
                        label = { Text(stringResource(R.string.label_id_ip_pppoe_short)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = RocketCyan
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RocketCyan,
                            unfocusedBorderColor = RocketNavyElevated,
                            focusedLabelColor = RocketCyan,
                            unfocusedLabelColor = LightTextSecondary,
                            focusedTextColor = PureWhite,
                            unfocusedTextColor = PureWhite,
                            cursorColor = RocketCyan
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_pppoe_username_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = pppoePassword,
                        onValueChange = {
                            pppoePassword = it
                            authError = null
                        },
                        label = { Text(stringResource(R.string.customer_pppoe_password_label)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = RocketCyan
                            )
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("customer_pppoe_password_toggle")
                            ) {
                                Icon(
                                    imageVector = if (passwordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                    ),
                                    tint = LightTextSecondary
                                )
                            }
                        },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (!busy) submitLogin()
                            }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RocketCyan,
                            unfocusedBorderColor = RocketNavyElevated,
                            focusedLabelColor = RocketCyan,
                            unfocusedLabelColor = LightTextSecondary,
                            focusedTextColor = PureWhite,
                            unfocusedTextColor = PureWhite,
                            cursorColor = RocketCyan
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_pppoe_password_input")
                    )

                    if (authError != null) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            color = StatusError.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, StatusError.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        ) {
                            Text(
                                text = authError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = PureWhite,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Button(
                        onClick = submitLogin,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RocketBlue,
                            contentColor = PureWhite
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("customer_pppoe_login_button")
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                color = PureWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (isAutoSigningIn) "Connecting Cloud…" else "Verifying PPPoE…",
                                style = MaterialTheme.typography.labelLarge
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Router,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.customer_signin_pppoe),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (currentCloudUser != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = StatusSuccess,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = currentCloudUser.email.orEmpty().ifBlank { "Cloud Connected" },
                                style = MaterialTheme.typography.labelSmall,
                                color = LightTextSecondary
                            )
                            TextButton(
                                onClick = {
                                    CustomerSessionPrefs.clearSession(context)
                                    CustomerAuthHelper.signOut(credentialManager, scope)
                                }
                            ) {
                                Text("Switch", color = RocketCyan, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else {
                        Text(
                            text = "Cloud Sync: Google verification prompts automatically once when logging in.",
                            style = MaterialTheme.typography.labelSmall,
                            color = LightTextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
