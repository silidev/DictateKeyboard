package dev.patrickgold.florisboard.dictate.sync

import kotlinx.serialization.Serializable

@Serializable
data class SyncState(
    val version: Int = 1,
    val updatedAt: String = "",
    val updatedBy: String = "",
    val replacements: List<SyncReplacement> = emptyList(),
    val prompts: List<SyncPrompt> = emptyList(),
)

@Serializable
data class SyncReplacement(
    val from: String,
    val to: String,
    val wholeWord: Boolean = true,
    val caseSensitive: Boolean = false,
) {
    fun key(): String = if (caseSensitive) from else from.lowercase()
}

@Serializable
data class SyncPrompt(
    val name: String,
    val prompt: String,
) {
    fun key(): String = name.trim().lowercase()
}

data class SyncConflict(
    val kind: String,
    val key: String,
    val localSummary: String?,
    val remoteSummary: String?,
)

data class RemoteSyncMergeResult(
    val merged: SyncState,
    val nextBase: SyncState,
    val conflicts: List<SyncConflict>,
    val changes: List<String>,
    val localChanged: Boolean,
    val remoteChanged: Boolean,
)

@Serializable
data class RemotePrefCommand(
    val id: String,
    val key: String,
    val value: String = "",
    val op: String = "set",
)
