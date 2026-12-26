package com.local.mobiletelemetry

/**
 * Configuration for [MobileTelemetry] injected at build time from `local.properties` / `BuildConfig`.
 */
data class TelemetryConfig(
    val appCode: String,
    val appId: String,
    val versionName: String,
    val versionCode: Int,
    val gitSha: String,
    val buildType: String,
    val buildTime: String,
    val repo: String,
    val token: String,
    val heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_INTERVAL_MS,
) {
    val isConfigured: Boolean
        get() = repo.isNotBlank() && token.isNotBlank()

    val fingerprint: String
        get() = "$versionName|$versionCode|$gitSha|$buildType"

    companion object {
        const val DEFAULT_HEARTBEAT_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L
    }
}
