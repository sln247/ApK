package com.rocketisp.customer

import android.app.ActivityManager
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

data class PersistedCareCrashReport(
    val title: String,
    val summary: String,
    val stackTrace: String,
    val timestampMs: Long
)

object RocketCareCrashHandler {
    private const val TAG = "RocketCareCrashHandler"
    private const val CRASH_PREFS = "rocket_care_crash_prefs"
    private const val KEY_PENDING = "pending_crash"
    private const val KEY_TITLE = "crash_title"
    private const val KEY_SUMMARY = "crash_summary"
    private const val KEY_TRACE = "crash_trace"
    private const val KEY_TIMESTAMP = "crash_timestamp_ms"
    private const val REPORT_FILE_NAME = "last_crash_report.txt"
    private const val MAX_RECOVERY_AGE_MS = 10 * 60 * 1000L

    @Volatile
    private var installed = false
    private val handlingCrash = AtomicBoolean(false)

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext ?: context
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                if (!handlingCrash.compareAndSet(false, true)) {
                    previousHandler?.uncaughtException(thread, throwable)
                    return@setDefaultUncaughtExceptionHandler
                }
                val handled = launchCrashScreen(appContext, thread, throwable)
                if (handled) {
                    runCatching { Thread.sleep(300L) }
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
            val title = throwable::class.java.simpleName.ifBlank { "RuntimeException" }
            val summary = throwable.message ?: "Unexpected application error"
            val fullTrace = buildDiagnosticReport(
                appName = "Rocket Care",
                threadName = thread.name,
                throwable = throwable,
                stackTrace = sw.toString()
            )
            Log.e(TAG, "Uncaught exception captured by RocketCareCrashHandler:\n$fullTrace")
            persistCrashReport(context, title, summary, fullTrace)

            val intent = buildCrashIntent(context, title, summary, fullTrace)
            context.startActivity(intent)
            true
        } catch (err: Throwable) {
            Log.e(TAG, "Failed to launch CrashActivity", err)
            false
        }
    }

    internal fun buildCrashIntent(
        context: Context,
        title: String,
        summary: String,
        stackTrace: String
    ): Intent = Intent(context, CrashActivity::class.java).apply {
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
        putExtra(CrashActivity.EXTRA_ERROR_TITLE, title)
        putExtra(CrashActivity.EXTRA_ERROR_SUMMARY, summary)
        putExtra(CrashActivity.EXTRA_STACK_TRACE, stackTrace)
    }

    internal fun persistCrashReport(
        context: Context,
        title: String,
        summary: String,
        fullTrace: String
    ) {
        val now = System.currentTimeMillis()
        runCatching {
            context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PENDING, true)
                .putString(KEY_TITLE, title)
                .putString(KEY_SUMMARY, summary)
                .putString(KEY_TRACE, fullTrace)
                .putLong(KEY_TIMESTAMP, now)
                .commit()
        }
        runCatching {
            File(context.filesDir, REPORT_FILE_NAME).writeText(fullTrace)
        }
    }

    fun readPersistedCrashReport(context: Context): PersistedCareCrashReport? {
        return runCatching {
            val prefs = context.applicationContext.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_PENDING, false)) return null
            val ts = prefs.getLong(KEY_TIMESTAMP, 0L)
            if (ts <= 0L || (System.currentTimeMillis() - ts) > MAX_RECOVERY_AGE_MS) {
                clearPendingCrashReport(context)
                return null
            }
            val title = prefs.getString(KEY_TITLE, "").orEmpty().ifBlank { "Unexpected Error" }
            val summary = prefs.getString(KEY_SUMMARY, "").orEmpty()
                .ifBlank { "An unexpected runtime error interrupted the previous session." }
            val trace = prefs.getString(KEY_TRACE, "").orEmpty().ifBlank {
                runCatching { File(context.applicationContext.filesDir, REPORT_FILE_NAME).readText() }.getOrDefault("")
            }.ifBlank { "$title: $summary" }
            PersistedCareCrashReport(title = title, summary = summary, stackTrace = trace, timestampMs = ts)
        }.getOrNull()
    }

    fun consumePendingCrashIntent(context: Context): Intent? {
        val report = readPersistedCrashReport(context) ?: return null
        clearPendingCrashReport(context)
        return buildCrashIntent(context, report.title, report.summary, report.stackTrace)
    }

    fun clearPendingCrashReport(context: Context) {
        runCatching {
            context.applicationContext.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_PENDING)
                .apply()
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
        val processName = resolveCurrentProcessName(context)
        return processName.endsWith(":crash") ||
            processName == "${context.packageName}:crash"
    }

    private fun resolveCurrentProcessName(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val apiName = runCatching { Application.getProcessName() }.getOrNull()
            if (!apiName.isNullOrBlank()) return apiName
        }
        val cmdline = runCatching {
            File("/proc/self/cmdline").readText().trim { it <= ' ' || it == '\u0000' }
        }.getOrNull()
        if (!cmdline.isNullOrBlank()) return cmdline

        val pid = Process.myPid()
        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        return runCatching {
            am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
        }.getOrNull().orEmpty()
    }
}

class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(0xFF071B55.toInt()),
                navigationBarStyle = SystemBarStyle.light(
                    0xFFFFFFFF.toInt(),
                    0xFF071B55.toInt()
                )
            )
        }

        val persisted = RocketCareCrashHandler.readPersistedCrashReport(this)
        RocketCareCrashHandler.clearPendingCrashReport(this)

        val errorTitle = intent.getStringExtra(EXTRA_ERROR_TITLE).orEmpty()
            .ifBlank { persisted?.title.orEmpty() }
            .ifBlank { "Unexpected Error" }
        val errorSummary = intent.getStringExtra(EXTRA_ERROR_SUMMARY).orEmpty()
            .ifBlank { persisted?.summary.orEmpty() }
            .ifBlank { "An unexpected runtime error prevented the screen from continuing." }
        val stackTrace = intent.getStringExtra(EXTRA_STACK_TRACE).orEmpty()
            .ifBlank { persisted?.stackTrace.orEmpty() }
            .ifBlank { "$errorTitle: $errorSummary" }

        val composeOk = runCatching {
            setContent {
                MaterialTheme(colorScheme = SafeCareCrashLightColors) {
                    CrashDiagnosticsScreen(
                        errorTitle = errorTitle,
                        errorSummary = errorSummary,
                        stackTrace = stackTrace,
                        onCopyError = {
                            copyReportToClipboard(stackTrace)
                        },
                        onRestartApp = {
                            restartMainActivity()
                        }
                    )
                }
            }
        }.isSuccess

        if (!composeOk) {
            renderEmergencyFallbackView(errorTitle, errorSummary, stackTrace)
        }
    }

    private fun restartMainActivity() {
        RocketCareCrashHandler.clearPendingCrashReport(this)
        val restartIntent = Intent(this, CustomerMainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            putExtra(EXTRA_SKIP_CRASH_CHECK, true)
        }
        startActivity(restartIntent)
        finish()
        exitProcess(0)
    }

    private fun renderEmergencyFallbackView(
        errorTitle: String,
        errorSummary: String,
        stackTrace: String
    ) {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFFF5F8FF.toInt())
            setPadding(36, 72, 36, 48)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val header = TextView(this).apply {
            text = "Rocket Care Diagnostics\n$errorTitle"
            textSize = 18f
            setTextColor(0xFF071B55.toInt())
        }
        val body = TextView(this).apply {
            text = "\n$errorSummary\n\n$stackTrace"
            textSize = 12f
            setTextIsSelectable(true)
            setTextColor(0xFF1E293B.toInt())
        }
        column.addView(header)
        column.addView(body)
        scroll.addView(column)
        setContentView(scroll)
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
        const val EXTRA_SKIP_CRASH_CHECK = "extra_skip_crash_check"
    }
}

private val SafeCareCrashLightColors = lightColorScheme(
    primary = Color(0xFF155EEF),
    onPrimary = Color.White,
    background = Color(0xFFF5F8FF),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF4FF),
    onSurfaceVariant = Color(0xFF334155),
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEF2F2),
    onErrorContainer = Color(0xFF7F1D1D),
    outlineVariant = Color(0xFFD6E4FF)
)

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
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.SansSerif),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = errorTitle,
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.SansSerif),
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
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.SansSerif),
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
                    Text(
                        text = if (copied) "Copied Error" else "Copy Error",
                        fontFamily = FontFamily.SansSerif
                    )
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
                    Text("Restart App", fontFamily = FontFamily.SansSerif)
                }
            }
        }
    }
}
