package dev.patrickgold.florisboard.dictate.sync

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

internal data class RemoteFileSnapshot(
    val contentUtf8: String,
    val sha: String,
)

/**
 * Minimal GitHub Contents API client for reading and updating `dictate-handy-sync/state.json`.
 */
internal class GitHubSyncClient(
    private val repo: String,
    private val token: String,
    private val path: String = DEFAULT_SYNC_PATH,
    private val apiBaseUrl: String = "https://api.github.com",
) {
    private val fileUrl: String
        get() = "$apiBaseUrl/repos/$repo/contents/${path.trimStart('/')}"

    private fun headers(): Map<String, String> = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
        "User-Agent" to "DictateKeyboard-Sync",
    )

    fun fetchFile(): Result<RemoteFileSnapshot?> {
        val conn = (URL(fileUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doInput = true
            headers().forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            when (code) {
                200 -> {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val obj = JSONObject(body)
                    val sha = obj.getString("sha")
                    val encoded = obj.getString("content").replace("\n", "").replace("\r", "")
                    val decoded = String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
                    Result.success(RemoteFileSnapshot(decoded, sha))
                }
                404 -> Result.success(null)
                else -> {
                    val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    Result.failure(IOException("GitHub sync GET failed: HTTP $code ${err.take(200)}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn.disconnect()
        }
    }

    fun putFile(contentUtf8: String, sha: String?, message: String): Result<String> {
        val encoded = Base64.getEncoder().encodeToString(contentUtf8.toByteArray(Charsets.UTF_8))
        val payload = JSONObject().apply {
            put("message", message)
            put("content", encoded)
            if (sha != null) put("sha", sha)
        }.toString()

        val conn = (URL(fileUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doInput = true
            doOutput = true
            headers().forEach { (k, v) -> setRequestProperty(k, v) }
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code in 200..299) {
                val newSha = JSONObject(body).optJSONObject("content")?.optString("sha").orEmpty()
                Result.success(newSha)
            } else {
                Result.failure(IOException("GitHub sync PUT failed: HTTP $code ${body.take(200)}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val DEFAULT_SYNC_PATH = "dictate-handy-sync/state.json"
        private const val TIMEOUT_MS = 15_000
    }
}
