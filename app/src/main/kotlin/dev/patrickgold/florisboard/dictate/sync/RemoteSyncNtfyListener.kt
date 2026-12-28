package dev.patrickgold.florisboard.dictate.sync

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight SSE listener on the user's ntfy topic that triggers [DictateRemoteSync.syncNow]
 * whenever HandyASR publishes a `dik-sync` ping.
 */
internal class RemoteSyncNtfyListener(
    private val server: String,
    private val topic: String,
    private val onSyncPing: () -> Unit,
) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (server.isBlank() || topic.isBlank() || job?.isActive == true) return
        val streamUrl = "${server.trimEnd('/')}/${topic.trim()}/json"
        job = scope.launch(Dispatchers.IO) {
            var backoffMs = 5_000L
            while (isActive) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 15_000
                        readTimeout = 90_000
                    }
                    if (conn.responseCode in 200..299) {
                        backoffMs = 5_000L
                        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                            while (isActive) {
                                val line = reader.readLine() ?: break
                                if (line.isBlank()) continue
                                handleEventLine(line)
                            }
                        }
                    } else {
                        Log.w(TAG, "ntfy SSE returned HTTP ${conn.responseCode}")
                    }
                } catch (e: Exception) {
                    if (isActive) {
                        Log.d(TAG, "ntfy SSE reconnect in ${backoffMs}ms: ${e.message}")
                    }
                } finally {
                    runCatching { conn?.disconnect() }
                }
                if (isActive) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
                }
            }
        }
    }

    private fun handleEventLine(jsonLine: String) {
        val obj = runCatching { JSONObject(jsonLine) }.getOrNull() ?: return
        if (obj.optString("event") != "message") return
        val title = obj.optString("title")
        val tags = obj.optJSONArray("tags")
        var hasSyncTag = false
        if (tags != null) {
            for (i in 0 until tags.length()) {
                if (tags.optString(i) == SYNC_TAG) {
                    hasSyncTag = true
                    break
                }
            }
        }
        val sender = obj.optString("message")
        if ((hasSyncTag || title == SYNC_TAG) && !sender.startsWith("from=DIK")) {
            Log.i(TAG, "Received dik-sync ping via ntfy")
            onSyncPing()
        }
    }

    companion object {
        const val SYNC_TAG = "dik-sync"
        private const val TAG = "DictateRemoteSync"
    }
}
