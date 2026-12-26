package com.local.mobiletelemetry

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

internal data class HttpResponse(
    val code: Int,
    val body: String,
)

internal interface HttpTransport {
    fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String? = null,
    ): HttpResponse
}

internal class UrlConnectionTransport(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 15_000,
) : HttpTransport {
    override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doInput = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            HttpResponse(code, text)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Minimal GitHub REST Contents API client (`PUT /repos/{owner}/{repo}/contents/{path}`).
 */
internal class GitHubContentsClient(
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val apiBaseUrl: String = "https://api.github.com",
) {
    fun putFile(
        repo: String,
        token: String,
        path: String,
        contentUtf8: String,
        commitMessage: String,
        overwriteExisting: Boolean,
    ): Result<Unit> {
        val cleanPath = path.trimStart('/')
        val url = "$apiBaseUrl/repos/$repo/contents/$cleanPath"
        val headers = mapOf(
            "Authorization" to "Bearer $token",
            "Accept" to "application/vnd.github+json",
            "X-GitHub-Api-Version" to "2022-11-28",
            "User-Agent" to "MobileTelemetry-Android",
        )
        val encoded = Base64.getEncoder().encodeToString(contentUtf8.toByteArray(Charsets.UTF_8))

        val maxAttempts = if (overwriteExisting) 2 else 1
        for (attempt in 1..maxAttempts) {
            val existingSha = if (overwriteExisting) {
                val shaRes = fetchSha(url, headers)
                if (shaRes.isFailure) return Result.failure(shaRes.exceptionOrNull()!!)
                shaRes.getOrNull()
            } else {
                null
            }

            val payload = JSONObject().apply {
                put("message", commitMessage)
                put("content", encoded)
                if (existingSha != null) put("sha", existingSha)
            }.toString()

            val putRes = try {
                transport.request("PUT", url, headers, payload)
            } catch (e: IOException) {
                return Result.failure(e)
            }

            if (putRes.code in 200..299) {
                return Result.success(Unit)
            }
            if (putRes.code == 409 && overwriteExisting && attempt < maxAttempts) {
                continue
            }
            return Result.failure(IOException("GitHub API PUT failed: HTTP ${putRes.code} ${putRes.body.take(200)}"))
        }
        return Result.failure(IOException("GitHub API PUT exhausted retries"))
    }

    private fun fetchSha(url: String, headers: Map<String, String>): Result<String?> {
        val res = try {
            transport.request("GET", url, headers, null)
        } catch (e: IOException) {
            return Result.failure(e)
        }
        return when (res.code) {
            200 -> {
                val sha = JSONObject(res.body).optString("sha", "").ifBlank { null }
                Result.success(sha)
            }
            404 -> Result.success(null)
            else -> Result.failure(IOException("GitHub API GET failed: HTTP ${res.code} ${res.body.take(200)}"))
        }
    }
}
