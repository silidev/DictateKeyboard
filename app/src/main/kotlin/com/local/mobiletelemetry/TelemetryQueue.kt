package com.local.mobiletelemetry

import android.content.Context
import java.io.File

/**
 * File-backed offline queue and startup-throttle state for [MobileTelemetry].
 */
internal class TelemetryQueue(context: Context) {

    private val queueDir = File(context.filesDir, "mobile_telemetry_queue").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("mobile_telemetry_prefs", Context.MODE_PRIVATE)
    private val statusFile = File(queueDir, "pending_status.json")

    fun shouldSendStartupStatus(fingerprint: String, nowMs: Long, intervalMs: Long): Boolean {
        val lastFp = prefs.getString(KEY_LAST_FINGERPRINT, null)
        val lastSent = prefs.getLong(KEY_LAST_SENT_AT_MS, 0L)
        return Companion.shouldSendStartupStatus(fingerprint, nowMs, lastFp, lastSent, intervalMs)
    }

    fun markStartupStatusSent(fingerprint: String, nowMs: Long) {
        prefs.edit()
            .putString(KEY_LAST_FINGERPRINT, fingerprint)
            .putLong(KEY_LAST_SENT_AT_MS, nowMs)
            .apply()
    }

    fun enqueueStatus(json: String) {
        synchronized(LOCK) {
            statusFile.writeText(json, Charsets.UTF_8)
        }
    }

    fun readPendingStatus(): String? = synchronized(LOCK) {
        if (statusFile.isFile) statusFile.readText(Charsets.UTF_8) else null
    }

    fun clearPendingStatus() {
        synchronized(LOCK) {
            if (statusFile.exists()) statusFile.delete()
        }
    }

    fun enqueueLog(kind: String, content: String, nowMs: Long = System.currentTimeMillis()): File {
        synchronized(LOCK) {
            val safeKind = sanitizeSlug(kind).ifEmpty { "log" }
            val trimmed = if (content.length > MAX_LOG_CHARS) {
                "...[truncated]\n" + content.takeLast(MAX_LOG_CHARS)
            } else {
                content
            }
            val file = File(queueDir, "${nowMs}_${safeKind}.txt")
            file.writeText(trimmed, Charsets.UTF_8)
            evictOldLogsIfNeeded()
            return file
        }
    }

    fun listPendingLogs(): List<File> = synchronized(LOCK) {
        (queueDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: emptyArray())
            .sortedBy { it.name }
    }

    fun deleteFile(file: File) {
        synchronized(LOCK) {
            if (file.exists()) file.delete()
        }
    }

    private fun evictOldLogsIfNeeded() {
        val logs = (queueDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: emptyArray())
            .sortedBy { it.name }
        val excess = logs.size - MAX_QUEUED_LOGS
        if (excess > 0) {
            logs.take(excess).forEach { it.delete() }
        }
    }

    companion object {
        private const val KEY_LAST_FINGERPRINT = "last_fingerprint"
        private const val KEY_LAST_SENT_AT_MS = "last_sent_at_ms"
        private const val MAX_LOG_CHARS = 128 * 1024
        private const val MAX_QUEUED_LOGS = 20
        private val LOCK = Any()

        internal fun shouldSendStartupStatus(
            fingerprint: String,
            nowMs: Long,
            lastFingerprint: String?,
            lastSentAtMs: Long,
            intervalMs: Long,
        ): Boolean {
            if (lastFingerprint == null || lastFingerprint != fingerprint) return true
            if (lastSentAtMs <= 0L) return true
            return (nowMs - lastSentAtMs) >= intervalMs
        }

        internal fun sanitizeSlug(raw: String): String {
            val cleaned = raw.trim()
                .replace(Regex("[^A-Za-z0-9._-]+"), "-")
                .trim('-', '.')
            return cleaned.ifEmpty { "unknown" }
        }
    }
}
