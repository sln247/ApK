package com.rocketisp.customer

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rocketisp.customer.ui.components.ProvideSafeTextToolbar
import com.rocketisp.customer.ui.theme.RocketCareTheme
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

object RocketCareCrashHandler {
    private const val TAG = "RocketCareCrashHandler"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext ?: context
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                val handled = launchCrashScreen(appContext, thread, throwable)
                if (handled) {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                } else {
                    previousHandler?.uncaughtException(thread, throwable)
                }
            }
            installed = true
        }
    }

    private fun launchCrashScreen(
        context: Context,
        thread: Thread,
        throwable: Throwable
    ): Boolean {
        return try {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val fullTrace = buildDiagnosticReport(
                appName = "Rocket Care",
                threadName = thread.name,
                throwable = throwable,
                stackTrace = sw.toString()
            )
            Log.e(TAG, "Uncaught exception captured by RocketCareCrashHandler:\n$fullTrace")
            val intent = Intent(context, CrashActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
                putExtra(CrashActivity.EXTRA_ERROR_TITLE, throwable::class.java.simpleName.ifBlank { "RuntimeException" })
                putExtra(CrashActivity.EXTRA_ERROR_SUMMARY, throwable.message ?: "Unexpected application error")
                putExtra(CrashActivity.EXTRA_STACK_TRACE, fullTrace)
            }
            context.startActivity(intent)
            true
        } catch (err: Throwable) {
            Log.e(TAG, "Failed to launch CrashActivity", err)
            false
        }
    }

    private fun buildDiagnosticReport(
        appName: String,
        threadName: String,
        throwable: Throwable,
        stackTrace: String
    ): String {
        return buildString {
            appendLine("=== $appName Crash Report ===")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Package: ${BuildConfig.APPLICATION_ID}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Thread: $threadName")
            appendLine("Exception: ${throwable::class.java.name}: ${throwable.message.orEmpty()}")
            appendLine()
            append(stackTrace.take(12_000))
        }
    }

    fun isCrashProcess(context: Context): Boolean {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            ""
        }
        return processName.endsWith(":crash") ||
            processName == "${context.packageName}:crash"
    }
}

class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF071B55.toInt()),
            navigationBarStyle = SystemBarStyle.light(
                0xFFFFFFFF.toInt(),
                0xFF071B55.toInt()
            )
        )

        val errorTitle = intent.getStringExtra(EXTRA_ERROR_TITLE).orEmpty()
            .ifBlank { "Unexpected Error" }
        val errorSummary = intent.getStringExtra(EXTRA_ERROR_SUMMARY).orEmpty()
            .ifBlank { "An unexpected runtime error prevented the screen from continuing." }
        val stackTrace = intent.getStringExtra(EXTRA_STACK_TRACE).orEmpty()
            .ifBlank { "$errorTitle: $errorSummary" }

        setContent {
            RocketCareTheme(darkTheme = false) {
                ProvideSafeTextToolbar {
                    CrashDiagnosticsScreen(
                        errorTitle = errorTitle,
                        errorSummary = errorSummary,
                        stackTrace = stackTrace,
                        onCopyError = {
                            copyReportToClipboard(stackTrace)
                        },
                        onRestartApp = {
                            val restartIntent = Intent(this, CustomerMainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            }
                            startActivity(restartIntent)
                            finish()
                            exitProcess(0)
                        }
                    )
                }
            }
        }
    }

    private fun copyReportToClipboard(report: String): Boolean {
        return runCatching {
            val clipboard = getSystemService(ClipboardManager::class.java) ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText("Rocket Care Crash Report", report))
            true
        }.getOrDefault(false)
    }

    companion object {
        const val EXTRA_ERROR_TITLE = "extra_error_title"
        const val EXTRA_ERROR_SUMMARY = "extra_error_summary"
        const val EXTRA_STACK_TRACE = "extra_stack_trace"
    }
}

@Composable
private fun CrashDiagnosticsScreen(
    errorTitle: String,
    errorSummary: String,
    stackTrace: String,
    onCopyError: () -> Boolean,
    onRestartApp: () -> Unit
) {
    var copied by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .background(
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(12.dp)
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = "Error diagnostics",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Rocket Care Diagnostics",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = errorTitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = errorSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(14.dp)
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                SelectionContainer {
                    Text(
                        text = stackTrace,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = {
                        copied = onCopyError()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("crash_copy_button")
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (copied) "Copied Error" else "Copy Error")
                }

                OutlinedButton(
                    onClick = onRestartApp,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("crash_restart_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Restart App")
                }
            }
        }
    }
}
