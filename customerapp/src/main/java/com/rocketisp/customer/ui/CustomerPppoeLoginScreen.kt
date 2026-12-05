package com.rocketisp.customer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import com.rocketisp.customer.ui.components.LanguageToggleChip
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.components.RocketGradientButton
import com.rocketisp.customer.ui.theme.CardBorderBlue
import com.rocketisp.customer.ui.theme.CyanAccent
import com.rocketisp.customer.ui.theme.DeepNavy
import com.rocketisp.customer.ui.theme.ElectricBlue
import com.rocketisp.customer.ui.theme.InkPrimary
import com.rocketisp.customer.ui.theme.InkSecondary
import com.rocketisp.customer.ui.theme.LightBackground
import com.rocketisp.customer.ui.theme.LocalAppStrings
import com.rocketisp.customer.ui.theme.PureWhite
import com.rocketisp.customer.ui.theme.RoyalBlue
import com.rocketisp.customer.ui.theme.SoftBlueTint
import com.rocketisp.customer.ui.theme.StatusError
import com.rocketisp.customer.ui.theme.StatusErrorSoft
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
    val strings = LocalAppStrings.current
    val passwordFocusRequester = remember { FocusRequester() }
    val busy = isAutoSigningIn || uiState.isBusy

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = LightBackground,
        unfocusedContainerColor = LightBackground.copy(alpha = 0.7f),
        focusedBorderColor = RoyalBlue,
        unfocusedBorderColor = CardBorderBlue,
        errorBorderColor = StatusError,
        focusedLabelColor = RoyalBlue,
        unfocusedLabelColor = InkSecondary,
        focusedLeadingIconColor = RoyalBlue,
        unfocusedLeadingIconColor = InkSecondary,
        focusedTextColor = InkPrimary,
        unfocusedTextColor = InkPrimary,
        cursorColor = RoyalBlue
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LightBackground)
            .testTag("customer_auth_screen")
    ) {
        // Subtle cityscape & blue accent glow at the bottom
        LoginBottomSkylineBackdrop(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .align(Alignment.BottomCenter)
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
        ) {
            // Curved Deep Navy -> Royal Blue Hero Top Wave
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(232.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val wavePath = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(w, 0f)
                        lineTo(w, h * 0.74f)
                        quadraticTo(w * 0.5f, h * 1.04f, 0f, h * 0.74f)
                        close()
                    }
                    drawPath(
                        path = wavePath,
                        brush = Brush.linearGradient(
                            colors = listOf(DeepNavy, RoyalBlue, ElectricBlue),
                            start = Offset.Zero,
                            end = Offset(w, h)
                        )
                    )
                    // Soft cyan ambient glow
                    drawCircle(
                        color = CyanAccent.copy(alpha = 0.14f),
                        radius = w * 0.34f,
                        center = Offset(w * 0.85f, h * 0.25f)
                    )
                    drawCircle(
                        color = PureWhite.copy(alpha = 0.06f),
                        radius = w * 0.26f,
                        center = Offset(w * 0.15f, h * 0.35f)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        LanguageToggleChip(onDarkSurface = true)

                        if (onCheckAppUpdate != null) {
                            IconButton(
                                onClick = onCheckAppUpdate,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("customer_login_check_update_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Surface(
                                        color = PureWhite.copy(alpha = 0.15f),
                                        shape = CircleShape,
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.SystemUpdate,
                                                contentDescription = strings.checkUpdates,
                                                tint = if (hasAppUpdateAvailable) CyanAccent else PureWhite,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    if (hasAppUpdateAvailable) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(StatusSuccess)
                                                .align(Alignment.TopEnd)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = DeepNavy,
                        shadowElevation = 10.dp,
                        border = BorderStroke(2.dp, CyanAccent.copy(alpha = 0.65f)),
                        modifier = Modifier.size(72.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_rocket_logo),
                            contentDescription = stringResource(R.string.cd_brand_logo),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Rocket ",
                            style = MaterialTheme.typography.headlineSmall,
                            color = PureWhite,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Care",
                            style = MaterialTheme.typography.headlineSmall,
                            color = CyanAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = strings.brandTagline,
                        style = MaterialTheme.typography.labelSmall,
                        color = PureWhite.copy(alpha = 0.85f)
                    )
                }
            }

            // Elevated Crisp White Login Card overlapping the wave
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = PureWhite,
                border = BorderStroke(1.dp, CardBorderBlue),
                modifier = Modifier
                    .offset(y = (-24).dp)
                    .padding(horizontal = 18.dp)
                    .widthIn(max = 430.dp)
                    .fillMaxWidth()
                    .shadow(
                        elevation = 14.dp,
                        shape = RoundedCornerShape(28.dp),
                        ambientColor = RoyalBlue.copy(alpha = 0.14f),
                        spotColor = DeepNavy.copy(alpha = 0.18f)
                    )
            ) {
                ProvideSafeTextToolbar {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)
                    ) {
                        if (!ispName.isNullOrBlank()) {
                            Surface(
                                color = SoftBlueTint,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, CardBorderBlue)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = null,
                                        tint = RoyalBlue,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = ispName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = DeepNavy,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        Text(
                            text = strings.welcomeBack,
                            style = MaterialTheme.typography.headlineSmall,
                            color = DeepNavy,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = strings.loginSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkSecondary,
                            textAlign = TextAlign.Center
                        )

                        if (!supportNotice.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Surface(
                                color = SoftBlueTint,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, RoyalBlue.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = null,
                                        tint = RoyalBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = supportNotice,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkPrimary
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        OutlinedTextField(
                            value = uiState.username,
                            onValueChange = onUsernameChange,
                            label = { Text(strings.subscriberIdLabel) },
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
                                            tint = InkSecondary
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
                                        text = strings.usernameError,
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
                            shape = RoundedCornerShape(16.dp),
                            colors = fieldColors,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("customer_pppoe_username_input")
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = uiState.password,
                            onValueChange = onPasswordChange,
                            label = { Text(strings.passwordLabel) },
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
                                        tint = InkSecondary
                                    )
                                }
                            },
                            isError = uiState.passwordError != null,
                            supportingText = uiState.passwordError?.let {
                                {
                                    Text(
                                        text = strings.passwordError,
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
                            shape = RoundedCornerShape(16.dp),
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
                                    color = StatusErrorSoft,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.45f)),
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
                                            tint = StatusError,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = uiState.authError.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = InkPrimary
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        RocketGradientButton(
                            onClick = onSubmit,
                            enabled = !busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("customer_pppoe_login_button")
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    color = PureWhite,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (isAutoSigningIn ||
                                        uiState.submissionState is LoginSubmissionState.ConnectingCloud
                                    ) {
                                        strings.connectingCloud
                                    } else {
                                        strings.signingIn
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = PureWhite
                                )
                            } else {
                                Text(
                                    text = strings.signInButton,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = PureWhite
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    tint = PureWhite,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            HorizontalDivider(
                                color = CardBorderBlue,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = strings.orDivider,
                                style = MaterialTheme.typography.labelSmall,
                                color = InkSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            )
                            HorizontalDivider(
                                color = CardBorderBlue,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        if (!isCloudConnected) {
                            OutlinedButton(
                                onClick = onGoogleSignInClick,
                                enabled = !busy,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, CardBorderBlue),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = LightBackground.copy(alpha = 0.55f),
                                    contentColor = InkPrimary
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("google_signin_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AccountCircle,
                                    contentDescription = null,
                                    tint = RoyalBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = strings.continueWithGoogle,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        } else {
                            Surface(
                                color = SoftBlueTint,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, CardBorderBlue),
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
                                        text = strings.cloudConnectedPrefix.format(
                                            connectedEmail?.takeIf { it.isNotBlank() }
                                                ?: strings.connectedLabel
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = InkSecondary,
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
                                            text = strings.switchAccount,
                                            color = RoyalBlue,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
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

            Spacer(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}

@Composable
private fun LoginBottomSkylineBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barHeights = listOf(0.32f, 0.55f, 0.42f, 0.72f, 0.36f, 0.62f, 0.48f, 0.78f, 0.40f, 0.58f, 0.35f, 0.50f)
        val colW = w / barHeights.size
        barHeights.forEachIndexed { idx, ratio ->
            val bh = h * ratio
            drawRect(
                color = Color(0xFF155EEF).copy(alpha = if (idx % 2 == 0) 0.08f else 0.05f),
                topLeft = Offset(idx * colW + 2f, h - bh),
                size = Size(colW - 4f, bh)
            )
        }
    }
}
