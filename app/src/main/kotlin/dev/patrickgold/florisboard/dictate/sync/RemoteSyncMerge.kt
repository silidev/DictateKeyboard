package dev.patrickgold.florisboard.dictate.sync

/**
 * Pure 3-way merge for Word Replacements and Prompts between DIK (local) and the shared GitHub state (remote).
 * Non-conflicting additions, updates, and deletions propagate automatically.
 * Conflicts (both sides changed differently from base) are left untouched on both sides and reported.
 */
object RemoteSyncMerge {
    fun merge(
        base: SyncState,
        local: SyncState,
        remote: SyncState,
    ): RemoteSyncMergeResult {
        val rep = mergeMap(
            kind = "replacement",
            baseMap = base.replacements.associateBy { it.key() },
            localMap = local.replacements.associateBy { it.key() },
            remoteMap = remote.replacements.associateBy { it.key() },
            summary = { "${it.from} -> ${it.to}" },
        )
        val prm = mergeMap(
            kind = "prompt",
            baseMap = base.prompts.associateBy { it.key() },
            localMap = local.prompts.associateBy { it.key() },
            remoteMap = remote.prompts.associateBy { it.key() },
            summary = { it.name },
        )

        val localMergedReplacements = rep.localResult.sortedBy { it.key() }
        val remoteMergedReplacements = rep.remoteResult.sortedBy { it.key() }
        val localMergedPrompts = prm.localResult.sortedBy { it.key() }
        val remoteMergedPrompts = prm.remoteResult.sortedBy { it.key() }

        val localOut = SyncState(
            version = 1,
            replacements = localMergedReplacements,
            prompts = localMergedPrompts,
        )
        val remoteOut = SyncState(
            version = 1,
            replacements = remoteMergedReplacements,
            prompts = remoteMergedPrompts,
        )
        val nextBase = SyncState(
            version = 1,
            replacements = rep.baseResult.sortedBy { it.key() },
            prompts = prm.baseResult.sortedBy { it.key() },
        )

        val localChanged = localOut.replacements != local.replacements.sortedBy { it.key() } ||
            localOut.prompts != local.prompts.sortedBy { it.key() }
        val remoteChanged = remoteOut.replacements != remote.replacements.sortedBy { it.key() } ||
            remoteOut.prompts != remote.prompts.sortedBy { it.key() }

        return RemoteSyncMergeResult(
            merged = localOut,
            nextBase = nextBase,
            conflicts = rep.conflicts + prm.conflicts,
            changes = rep.changes + prm.changes,
            localChanged = localChanged,
            remoteChanged = remoteChanged,
        )
    }

    private data class MapMergeResult<T>(
        val localResult: List<T>,
        val remoteResult: List<T>,
        val baseResult: List<T>,
        val conflicts: List<SyncConflict>,
        val changes: List<String>,
    )

    private fun <T> mergeMap(
        kind: String,
        baseMap: Map<String, T>,
        localMap: Map<String, T>,
        remoteMap: Map<String, T>,
        summary: (T) -> String,
    ): MapMergeResult<T> {
        val allKeys = (baseMap.keys + localMap.keys + remoteMap.keys).toSortedSet()
        val localOut = mutableListOf<T>()
        val remoteOut = mutableListOf<T>()
        val baseOut = mutableListOf<T>()
        val conflicts = mutableListOf<SyncConflict>()
        val changes = mutableListOf<String>()

        for (k in allKeys) {
            val b = baseMap[k]
            val l = localMap[k]
            val r = remoteMap[k]

            if (l == r) {
                if (l != null) {
                    localOut.add(l)
                    remoteOut.add(l)
                    baseOut.add(l)
                }
                continue
            }

            if (b == null) {
                when {
                    l != null && r == null -> {
                        localOut.add(l)
                        remoteOut.add(l)
                        baseOut.add(l)
                        changes.add("DIK->Remote $kind add: ${summary(l)}")
                    }
                    r != null && l == null -> {
                        localOut.add(r)
                        remoteOut.add(r)
                        baseOut.add(r)
                        changes.add("Remote->DIK $kind add: ${summary(r)}")
                    }
                    else -> {
                        // Added differently on both sides -> keep each side untouched & keep base empty
                        if (l != null) localOut.add(l)
                        if (r != null) remoteOut.add(r)
                        conflicts.add(SyncConflict(kind, k, l?.let(summary), r?.let(summary)))
                    }
                }
                continue
            }

            val lSame = (l == b)
            val rSame = (r == b)
            when {
                lSame && !rSame -> {
                    if (r != null) {
                        localOut.add(r)
                        remoteOut.add(r)
                        baseOut.add(r)
                        changes.add("Remote->DIK $kind update: ${summary(r)}")
                    } else {
                        changes.add("Remote->DIK $kind delete: ${summary(b)}")
                    }
                }
                rSame && !lSame -> {
                    if (l != null) {
                        localOut.add(l)
                        remoteOut.add(l)
                        baseOut.add(l)
                        changes.add("DIK->Remote $kind update: ${summary(l)}")
                    } else {
                        changes.add("DIK->Remote $kind delete: ${summary(b)}")
                    }
                }
                else -> {
                    // Both diverged differently from base -> leave both untouched, keep old base entry
                    if (l != null) localOut.add(l)
                    if (r != null) remoteOut.add(r)
                    baseOut.add(b)
                    conflicts.add(SyncConflict(kind, k, l?.let(summary), r?.let(summary)))
                }
            }
        }

        return MapMergeResult(localOut, remoteOut, baseOut, conflicts, changes)
    }

    /**
     * Extracts only the remote-facing portion of [SyncState] for uploading (keeps each side's
     * conflicting entry untouched on both local and remote).
     */
    fun buildRemoteUploadState(
        base: SyncState,
        local: SyncState,
        remote: SyncState,
        updatedAt: String,
        updatedBy: String,
    ): SyncState {
        val rep = mergeMap(
            kind = "replacement",
            baseMap = base.replacements.associateBy { it.key() },
            localMap = local.replacements.associateBy { it.key() },
            remoteMap = remote.replacements.associateBy { it.key() },
            summary = { "${it.from} -> ${it.to}" },
        )
        val prm = mergeMap(
            kind = "prompt",
            baseMap = base.prompts.associateBy { it.key() },
            localMap = local.prompts.associateBy { it.key() },
            remoteMap = remote.prompts.associateBy { it.key() },
            summary = { it.name },
        )
        return SyncState(
            version = 1,
            updatedAt = updatedAt,
            updatedBy = updatedBy,
            replacements = rep.remoteResult.sortedBy { it.key() },
            prompts = prm.remoteResult.sortedBy { it.key() },
        )
    }
}
