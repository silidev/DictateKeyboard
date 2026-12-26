package com.local.mobiletelemetry

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight GitHub-backed telemetry, crash-capture, and manual log uploader for Android apps.
 */
object MobileTelemetry {

    private val initialized = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor()
    private val client = GitHubContentsClient()

    @Volatile
    private var activeConfig: TelemetryConfig? = null

    fun init(context: Context, config: TelemetryConfig) {
        val appContext = context.applicationContext
        activeConfig = config
        if (!initialized.compareAndSet(false, true)) {
            return
        }

        val queue = TelemetryQueue(appContext)
        installCrashHandler(queue, config)

        if (!config.isConfigured) {
            return
        }

        executor.execute {
            val nowMs = System.currentTimeMillis()
            if (queue.shouldSendStartupStatus(config.fingerprint, nowMs, config.heartbeatIntervalMs)) {
                queue.enqueueStatus(buildStatusJson(config, nowMs))
            }
            flushQueue(queue, config, startupFingerprint = config.fingerprint, startupNowMs = nowMs)
        }
    }

    fun isConfigured(): Boolean = activeConfig?.isConfigured == true

    fun sendLogsNow(
        context: Context,
        extraLogText: String = "",
        onResult: ((Result<String>) -> Unit)? = null,
    ) {
        val config = activeConfig
        if (config == null || !config.isConfigured) {
            postResult(
                onResult,
                Result.failure(IllegalStateException("MobileTelemetry nicht konfiguriert (kein Token im Build)")),
            )
            return
        }

        val appContext = context.applicationContext
        executor.execute {
            val queue = TelemetryQueue(appContext)
            val nowMs = System.currentTimeMillis()
            val payload = buildManualLogPayload(config, extraLogText, nowMs)
            queue.enqueueLog("manual", payload, nowMs)

            val flushRes = flushQueue(queue, config)
            if (flushRes.isSuccess) {
                postResult(onResult, Result.success("Logs an GitHub gesendet (${config.versionName} / ${config.gitSha})"))
            } else {
                val msg = flushRes.exceptionOrNull()?.message ?: "Netzwerkfehler"
                postResult(onResult, Result.failure(IllegalStateException("Offline – in Warteschlange gespeichert ($msg)")))
            }
        }
    }

    private fun installCrashHandler(queue: TelemetryQueue, config: TelemetryConfig) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val report = buildString {
                    appendLine("appCode=${config.appCode}")
                    appendLine("appId=${config.appId}")
                    appendLine("versionName=${config.versionName} (${config.versionCode})")
                    appendLine("gitSha=${config.gitSha} (${config.buildType})")
                    appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
                    appendLine("timestamp=${Instant.now()}")
                    appendLine("thread=${thread.name}")
                    appendLine()
                    append(sw.toString())
                }
                queue.enqueueLog("crash", report)
            } catch (_: Throwable) {
                // Never block the original crash handler
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun flushQueue(
        queue: TelemetryQueue,
        config: TelemetryConfig,
        startupFingerprint: String? = null,
        startupNowMs: Long = 0L,
    ): Result<Unit> {
        val deviceSlug = TelemetryQueue.sanitizeSlug(Build.MODEL ?: "android")
        val appSlug = TelemetryQueue.sanitizeSlug(config.appCode)
        val basePath = "devices/$deviceSlug/$appSlug"

        queue.readPendingStatus()?.let { statusJson ->
            val res = client.putFile(
                repo = config.repo,
                token = config.token,
                path = "$basePath/status.json",
                contentUtf8 = statusJson,
                commitMessage = "status: $appSlug on $deviceSlug (${config.versionName} ${config.gitSha})",
                overwriteExisting = true,
            )
            if (res.isFailure) return res
            queue.clearPendingStatus()
            if (startupFingerprint != null) {
                queue.markStartupStatusSent(startupFingerprint, startupNowMs)
            }
        }

        for (logFile in queue.listPendingLogs()) {
            val content = logFile.readText(Charsets.UTF_8)
            val res = client.putFile(
                repo = config.repo,
                token = config.token,
                path = "$basePath/logs/${logFile.name}",
                contentUtf8 = content,
                commitMessage = "log: $appSlug ${logFile.name}",
                overwriteExisting = false,
            )
            if (res.isFailure) return res
            queue.deleteFile(logFile)
        }
        return Result.success(Unit)
    }

    private fun buildStatusJson(config: TelemetryConfig, nowMs: Long): String = JSONObject().apply {
        put("appCode", config.appCode)
        put("appId", config.appId)
        put("versionName", config.versionName)
        put("versionCode", config.versionCode)
        put("gitSha", config.gitSha)
        put("buildType", config.buildType)
        put("buildTime", config.buildTime)
        put("deviceModel", Build.MODEL ?: "unknown")
        put("deviceManufacturer", Build.MANUFACTURER ?: "unknown")
        put("androidRelease", Build.VERSION.RELEASE ?: "unknown")
        put("sdkInt", Build.VERSION.SDK_INT)
        put("reportedAt", Instant.ofEpochMilli(nowMs).toString())
        put("event", "startup")
    }.toString(2)

    private fun buildManualLogPayload(config: TelemetryConfig, extraLogText: String, nowMs: Long): String = buildString {
        appendLine("=== MobileTelemetry Manual Log ===")
        appendLine("appCode=${config.appCode}")
        appendLine("appId=${config.appId}")
        appendLine("versionName=${config.versionName} (${config.versionCode})")
        appendLine("gitSha=${config.gitSha} (${config.buildType})")
        appendLine("buildTime=${config.buildTime}")
        appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
        appendLine("timestamp=${Instant.ofEpochMilli(nowMs)}")
        if (extraLogText.isNotBlank()) {
            appendLine()
            appendLine("=== App Diagnostics ===")
            appendLine(extraLogText.trim())
        }
        val logcat = readRecentLogcat()
        if (logcat.isNotBlank()) {
            appendLine()
            appendLine("=== Logcat (tail) ===")
            appendLine(logcat)
        }
    }

    private fun readRecentLogcat(): String = try {
        val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "300")
            .redirectErrorStream(true)
            .start()
        val text = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        proc.waitFor()
        text.trim()
    } catch (_: Throwable) {
        ""
    }

    private fun postResult(onResult: ((Result<String>) -> Unit)?, result: Result<String>) {
        if (onResult == null) return
        Handler(Looper.getMainLooper()).post { onResult(result) }
    }
}
