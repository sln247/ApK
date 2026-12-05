package com.rocketisp.customer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.rocketisp.customer.R
import com.rocketisp.customer.data.CustomerAuthHelper
import com.rocketisp.customer.data.CustomerPortalRepository
import com.rocketisp.customer.data.CustomerSessionPrefs
import com.rocketisp.customer.model.IspPublicConfig
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.StatusSuccess
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun CustomerPppoeLoginScreen(
    currentCloudUser: FirebaseUser?,
    credentialManager: CredentialManager,
    isAutoSigningIn: Boolean,
    onLoginSuccess: (subscriberId: String) -> Unit,
    hasAppUpdateAvailable: Boolean = false,
    onCheckAppUpdate: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: CustomerLoginViewModel = viewModel()
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) { CustomerPortalRepository(context) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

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

    val submitCredentialsLogin: () -> Unit = submit@{
        focusManager.clearFocus(force = true)
        if (!viewModel.validateInputs()) return@submit

        val trimmedUser = uiState.username.trim()
        val trimmedPass = uiState.password.trim()
        val alreadySignedInUser = Firebase.auth.currentUser

        scope.launch {
            val cloudUserResult = if (alreadySignedInUser != null) {
                viewModel.markVerifyingCredentials()
                Result.success(alreadySignedInUser)
            } else {
                viewModel.markConnectingCloud()
                CustomerAuthHelper.signInWithGoogle(context, credentialManager).also { res ->
                    if (res.isSuccess) viewModel.markVerifyingCredentials()
                }
            }

            cloudUserResult.fold(
                onSuccess = { user ->
                    val linkResult = repository.linkSubscriberWithPppoeCredentials(
                        userId = user.uid,
                        pppoeUsername = trimmedUser,
                        pppoePassword = trimmedPass,
                        existingProfile = null
                    )
                    linkResult.fold(
                        onSuccess = { synced ->
                            CustomerSessionPrefs.saveSession(
                                context = context,
                                subscriberKey = synced.subscriberKey,
                                subscriberId = synced.subscriberId
                            )
                            viewModel.markSuccess(synced.subscriberId)
                            onLoginSuccess(synced.subscriberId)
                        },
                        onFailure = { err ->
                            viewModel.markError(err.message ?: "Login failed. Check your credentials.")
                        }
                    )
                },
                onFailure = { err ->
                    viewModel.markError(err.message ?: "Firebase Auth connection failed.")
                }
            )
        }
    }

    val connectGoogleFirebaseAuth: () -> Unit = {
        focusManager.clearFocus(force = true)
        viewModel.markConnectingCloud()
        CustomerAuthHelper.onGoogleSignInClicked(
            context = context,
            credentialManager = credentialManager,
            scope = scope,
            onAuthSuccess = {
                viewModel.markCloudConnected()
            },
            onAuthError = { msg ->
                viewModel.markError(msg)
            },
            onAuthCancelled = {
                viewModel.clearTransientState()
            }
        )
    }

    val switchFirebaseAuthAccount: () -> Unit = {
        focusManager.clearFocus(force = true)
        viewModel.clearTransientState()
        CustomerSessionPrefs.clearSession(context)
        CustomerAuthHelper.signOut(credentialManager, scope)
    }

    CustomerLoginContent(
        uiState = uiState,
        isAutoSigningIn = isAutoSigningIn,
        connectedEmail = currentCloudUser?.email,
        isCloudConnected = currentCloudUser != null,
        ispName = ispConfig?.ispName,
        supportNotice = ispConfig?.supportNotice,
        onUsernameChange = viewModel::onUsernameChange,
        onClearUsername = viewModel::clearUsername,
        onPasswordChange = viewModel::onPasswordChange,
        onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
        onSubmit = submitCredentialsLogin,
        onGoogleSignInClick = connectGoogleFirebaseAuth,
        onSwitchAccountClick = switchFirebaseAuthAccount,
        hasAppUpdateAvailable = hasAppUpdateAvailable,
        onCheckAppUpdate = onCheckAppUpdate,
        modifier = modifier
    )
}

@Composable
fun CustomerLoginContent(
    uiState: CustomerLoginUiState,
    isAutoSigningIn: Boolean,
    connectedEmail: String?,
    isCloudConnected: Boolean,
    ispName: String?,
    supportNotice: String?,
    onUsernameChange: (String) -> Unit,
    onClearUsername: () -> Unit,
    onPasswordChange: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onSubmit: () -> Unit,
    onGoogleSignInClick: () -> Unit,
    onSwitchAccountClick: () -> Unit,
    hasAppUpdateAvailable: Boolean = false,
    onCheckAppUpdate: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val passwordFocusRequester = remember { FocusRequester() }
    val busy = isAutoSigningIn || uiState.isBusy

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colorScheme.secondary,
        unfocusedBorderColor = colorScheme.outline,
        errorBorderColor = colorScheme.error,
        focusedLabelColor = colorScheme.secondary,
        unfocusedLabelColor = colorScheme.onSurfaceVariant,
        focusedLeadingIconColor = colorScheme.secondary,
        unfocusedLeadingIconColor = colorScheme.onSurfaceVariant,
        focusedTextColor = colorScheme.onSurface,
        unfocusedTextColor = colorScheme.onSurface,
        cursorColor = colorScheme.secondary
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colorScheme.background,
                        colorScheme.surface
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .testTag("customer_auth_screen"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colorScheme.surface,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, colorScheme.outline.copy(alpha = 0.85f)),
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
        ) {
            ProvideSafeTextToolbar {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp)
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            painter = painterResource(id = R.drawable.img_rocket_logo),
                            contentDescription = stringResource(R.string.cd_brand_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .align(Alignment.Center)
                        )
                        if (onCheckAppUpdate != null) {
                            IconButton(
                                onClick = onCheckAppUpdate,
                                modifier = Modifier
                                    .size(48.dp)
                                    .align(Alignment.TopEnd)
                                    .testTag("customer_login_check_update_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.SystemUpdate,
                                        contentDescription = stringResource(R.string.action_check_updates),
                                        tint = if (hasAppUpdateAvailable) StatusSuccess else colorScheme.onSurfaceVariant
                                    )
                                    if (hasAppUpdateAvailable) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(StatusSuccess)
                                                .align(Alignment.TopEnd)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!ispName.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            color = colorScheme.primaryContainer,
                            shape = CircleShape
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = null,
                                    tint = colorScheme.secondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = ispName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colorScheme.secondary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = stringResource(R.string.customer_auth_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = stringResource(R.string.customer_auth_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    if (!supportNotice.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            color = colorScheme.primary.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colorScheme.secondary.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = supportNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    OutlinedTextField(
                        value = uiState.username,
                        onValueChange = onUsernameChange,
                        label = { Text(stringResource(R.string.label_id_ip_pppoe_short)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null
                            )
                        },
                        trailingIcon = if (uiState.username.isNotEmpty() && !busy) {
                            {
                                IconButton(
                                    onClick = onClearUsername,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("customer_pppoe_username_clear")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Clear,
                                        contentDescription = stringResource(R.string.cd_clear_username),
                                        tint = colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        isError = uiState.usernameError != null,
                        supportingText = uiState.usernameError?.let {
                            {
                                Text(
                                    text = stringResource(R.string.login_error_username_required),
                                    modifier = Modifier.testTag("login_username_error")
                                )
                            }
                        },
                        enabled = !busy,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { passwordFocusRequester.requestFocus() }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_pppoe_username_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = uiState.password,
                        onValueChange = onPasswordChange,
                        label = { Text(stringResource(R.string.customer_pppoe_password_label)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = onTogglePasswordVisibility,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("customer_pppoe_password_toggle")
                            ) {
                                Icon(
                                    imageVector = if (uiState.passwordVisible) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (uiState.passwordVisible) {
                                            R.string.cd_hide_password
                                        } else {
                                            R.string.cd_show_password
                                        }
                                    ),
                                    tint = colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        isError = uiState.passwordError != null,
                        supportingText = uiState.passwordError?.let {
                            {
                                Text(
                                    text = stringResource(R.string.login_error_password_required),
                                    modifier = Modifier.testTag("login_password_error")
                                )
                            }
                        },
                        enabled = !busy,
                        singleLine = true,
                        visualTransformation = if (uiState.passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (!busy) onSubmit() }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(passwordFocusRequester)
                            .testTag("customer_pppoe_password_input")
                    )

                    AnimatedVisibility(
                        visible = uiState.authError != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                color = colorScheme.errorContainer.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("login_error_banner")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = uiState.authError.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Button(
                        onClick = onSubmit,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colorScheme.primary,
                            contentColor = colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("customer_pppoe_login_button")
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                color = colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (isAutoSigningIn ||
                                    uiState.submissionState is LoginSubmissionState.ConnectingCloud
                                ) {
                                    stringResource(R.string.login_connecting_cloud)
                                } else {
                                    stringResource(R.string.login_verifying_credentials)
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Login,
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

                    Spacer(modifier = Modifier.height(18.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HorizontalDivider(
                            color = colorScheme.outline,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = stringResource(R.string.login_or_divider),
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        )
                        HorizontalDivider(
                            color = colorScheme.outline,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (!isCloudConnected) {
                        OutlinedButton(
                            onClick = onGoogleSignInClick,
                            enabled = !busy,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colorScheme.outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("google_signin_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.customer_signin_google),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    } else {
                        Surface(
                            color = colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("firebase_auth_status_row")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = null,
                                    tint = StatusSuccess,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(
                                        R.string.login_cloud_connected,
                                        connectedEmail?.takeIf { it.isNotBlank() }
                                            ?: stringResource(R.string.login_cloud_connected_fallback)
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = onSwitchAccountClick,
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("google_switch_account_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.login_switch_account),
                                        color = colorScheme.secondary,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        softWrap = false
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
