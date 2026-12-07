package com.example.ui.components

import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.JsDialogState
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalBlue
import com.example.webview.SafeActionModeWebView

@Composable
fun ExitConfirmationDialog(
    onConfirmExit: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = stringResource(R.string.exit_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = stringResource(R.string.exit_dialog_message),
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmExit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RoyalBlue,
                    contentColor = PureWhite
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("exit_confirm_button")
            ) {
                Text(text = stringResource(R.string.exit_dialog_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("exit_cancel_button")
            ) {
                Text(
                    text = stringResource(R.string.exit_dialog_cancel),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    )
}

@Composable
fun JsBridgeDialog(
    dialogState: JsDialogState,
    onDismiss: (confirmed: Boolean, promptValue: String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var promptValue by remember(dialogState) {
        mutableStateOf(
            if (dialogState is JsDialogState.Prompt) dialogState.defaultValue else ""
        )
    }

    val titleRes = when (dialogState) {
        is JsDialogState.Alert -> R.string.js_dialog_title_notice
        is JsDialogState.Confirm -> R.string.js_dialog_title_confirm
        is JsDialogState.Prompt -> R.string.js_dialog_title_prompt
    }

    AlertDialog(
        onDismissRequest = {
            focusManager.clearFocus(force = true)
            onDismiss(false, "")
        },
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            ProvideSafeTextToolbar {
                Column {
                    Text(
                        text = dialogState.message,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (dialogState is JsDialogState.Prompt) {
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = promptValue,
                            onValueChange = { promptValue = it },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("js_prompt_input")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onDismiss(true, promptValue)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = RoyalBlue,
                    contentColor = PureWhite
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("js_dialog_confirm_button")
            ) {
                Text(text = stringResource(R.string.js_dialog_confirm))
            }
        },
        dismissButton = {
            if (dialogState !is JsDialogState.Alert) {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onDismiss(false, "")
                    },
                    modifier = Modifier.testTag("js_dialog_cancel_button")
                ) {
                    Text(text = stringResource(R.string.js_dialog_cancel))
                }
            }
        }
    )
}

@Composable
fun PopupWebViewDialog(
    popupWebView: WebView,
    onClose: () -> Unit
) {
    DisposableEffect(popupWebView) {
        onDispose {
            (popupWebView as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
        }
    }

    Dialog(
        onDismissRequest = {
            (popupWebView as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
            onClose()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ProvideSafeTextToolbar {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(12.dp)
                    .testTag("popup_webview_dialog")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(listOf(DeepNavy, RoyalBlue))
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = CyanAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                text = stringResource(R.string.popup_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = {
                                (popupWebView as? SafeActionModeWebView)?.finishActiveFloatingActionMode()
                                onClose()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("popup_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = PureWhite
                            )
                        }
                    }

                    AndroidView(
                        factory = {
                            (popupWebView.parent as? ViewGroup)?.removeView(popupWebView)
                            popupWebView.apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}
