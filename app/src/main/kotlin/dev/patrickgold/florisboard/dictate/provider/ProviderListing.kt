/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.provider

/**
 * Which providers the settings show where, now that there are more than twenty of them.
 *
 * The providers screen used to list every preset, set up or not, so the two or three a person actually
 * uses were somewhere in a column of two dozen, and both active-provider pickers offered every one of them
 * too — including all the ones that could only ever answer "no API key" at the moment of dictating. Now the
 * screen lists the user's own and keeps the rest one tap away behind "Add a provider", and the pickers
 * offer only what works.
 *
 * Answered here rather than in the composables so the rules can be tested without Android.
 */
object ProviderListing {

    /**
     * Always on the providers screen, set up or not: the two ways to dictate without an account anywhere
     * else. Dictate Cloud is bought inside the app and the on-device engine needs only a download, so
     * hiding them until they were set up would hide them from exactly the people they are for.
     */
    val pinnedIds: Set<String> = setOf(ProviderRegistry.LOCAL.id, ProviderRegistry.CLOUD.id)

    /**
     * Whether [preset] can be used right now.
     *
     * Stricter than the setup wizard's rule for one kind of provider. Ollama needs no key, so to the
     * question "does the active provider work" it counts as set up from the first launch — right there,
     * and wrong here, where it would put Ollama on everyone's list. A keyless preset counts once its
     * account has been saved, which is the only sign that someone meant to use it.
     *
     * The on-device engine counts when either of its two models is on disk, because the dictation path
     * falls back from one to the other.
     */
    fun isSetUp(
        preset: ProviderPreset,
        accounts: ProviderAccounts,
        isModelInstalled: (String) -> Boolean,
    ): Boolean {
        if (preset.transcriptionApi == TranscriptionApi.LOCAL_ONDEVICE) {
            val account = accounts.getOrEmpty(preset.id)
            val oneShot = account.transcriptionModel.ifBlank { preset.defaultTranscriptionModel.orEmpty() }
            return listOf(oneShot, account.realtimeModel).any { it.isNotBlank() && isModelInstalled(it) }
        }
        val account = accounts[preset.id] ?: return false
        return isAccountSetUp(account, preset, isModelInstalled)
    }

    /** Whether a specific [account] backed by [preset] (primary or additional instance) can be used right now. */
    fun isAccountSetUp(
        account: ProviderAccount,
        preset: ProviderPreset,
        isModelInstalled: (String) -> Boolean,
    ): Boolean {
        if (preset.transcriptionApi == TranscriptionApi.LOCAL_ONDEVICE) {
            val oneShot = account.transcriptionModel.ifBlank { preset.defaultTranscriptionModel.orEmpty() }
            return listOf(oneShot, account.realtimeModel).any { it.isNotBlank() && isModelInstalled(it) }
        }
        return if (account.requiresCredential) account.hasKey else true
    }

    /** Additional instances of built-in presets (`"<presetId>:<uuid>"`), sorted by preset and name. */
    fun presetInstances(accounts: ProviderAccounts): List<ProviderAccount> =
        accounts.accounts.values
            .filter { it.isPresetInstance }
            .sortedWith(compareBy({ it.effectivePresetId }, { it.displayName.lowercase() }, { it.providerId }))

    /** Suggests a distinguishable default name for a new additional instance of [preset]. */
    fun nextInstanceDisplayName(preset: ProviderPreset, accounts: ProviderAccounts): String {
        val existingCount = accounts.accounts.values.count {
            !it.isCustom && it.effectivePresetId == preset.id
        }
        val base = preset.displayName
        var n = (existingCount + 1).coerceAtLeast(2)
        val usedNames = accounts.accounts.values.mapTo(mutableSetOf()) { it.displayName.trim().lowercase() }
        while ("$base $n".lowercase() in usedNames) n++
        return "$base $n"
    }

    /**
     * Whether [preset]'s row stands on the providers screen rather than behind "Add a provider".
     *
     * A provider that is active for either job stays listed even when it is not set up: that is the one
     * row somebody has to be able to find to fix it — a fresh install's default provider without a key,
     * say.
     */
    fun isListed(
        preset: ProviderPreset,
        accounts: ProviderAccounts,
        activeIds: Set<String>,
        isModelInstalled: (String) -> Boolean,
    ): Boolean = preset.id in pinnedIds || preset.id in activeIds || isSetUp(preset, accounts, isModelInstalled)

    /**
     * Whether an active-provider picker offers [preset]: set up, or already the choice.
     *
     * The second half is not a courtesy. A picker whose ticked option has vanished would have nothing
     * ticked, and confirming it would quietly keep a provider nobody can see.
     */
    fun isPickable(
        preset: ProviderPreset,
        accounts: ProviderAccounts,
        selectedId: String,
        isModelInstalled: (String) -> Boolean,
    ): Boolean = preset.id == selectedId || isSetUp(preset, accounts, isModelInstalled)

    /**
     * What the transcription picker offers, as `id to name`, in the order it offers them: the pickable
     * presets with on-device first (issue #228), additional preset instances right alongside, then the
     * user's own endpoints by name.
     *
     * One list for every place that lets the provider be switched — the settings dialog and the keyboard's
     * own picker (issue #431) — so the two can never disagree about what is set up.
     */
    fun transcriptionChoices(
        accounts: ProviderAccounts,
        selectedId: String,
        isModelInstalled: (String) -> Boolean,
    ): List<Pair<String, String>> = buildList {
        val instancesByPreset = presetInstances(accounts).groupBy { it.effectivePresetId }
        ProviderRegistry.presets
            .sortedByDescending { it.transcriptionApi == TranscriptionApi.LOCAL_ONDEVICE }
            .forEach { preset ->
                if (ProviderRegistry.transcribesAt(preset, accounts[preset.id]?.customBaseUrl.orEmpty()) &&
                    isPickable(preset, accounts, selectedId, isModelInstalled)
                ) {
                    add(preset.id to displayNameOf(preset.id, accounts))
                }
                instancesByPreset[preset.id].orEmpty().forEach { instance ->
                    val pickable = instance.providerId == selectedId ||
                        isAccountSetUp(instance, preset, isModelInstalled)
                    if (pickable && ProviderRegistry.transcribesAt(preset, instance.customBaseUrl)) {
                        add(instance.providerId to displayNameOf(instance.providerId, accounts))
                    }
                }
            }
        accounts.accounts.values
            .filter { it.isCustom }
            .sortedBy { it.displayName.lowercase() }
            .forEach { add(it.providerId to customLabel(it)) }
    }

    /** What the rewording picker offers, as `id to name`, including multi-instance built-in presets. */
    fun rewordingChoices(
        accounts: ProviderAccounts,
        selectedId: String,
        isModelInstalled: (String) -> Boolean,
    ): List<Pair<String, String>> = buildList {
        val instancesByPreset = presetInstances(accounts).groupBy { it.effectivePresetId }
        ProviderRegistry.presets
            .filter { it.capabilities.chat }
            .forEach { preset ->
                if (isPickable(preset, accounts, selectedId, isModelInstalled)) {
                    add(preset.id to displayNameOf(preset.id, accounts))
                }
                instancesByPreset[preset.id].orEmpty().forEach { instance ->
                    val pickable = instance.providerId == selectedId ||
                        isAccountSetUp(instance, preset, isModelInstalled)
                    if (pickable) {
                        add(instance.providerId to displayNameOf(instance.providerId, accounts))
                    }
                }
            }
        accounts.accounts.values
            .filter { it.isCustom }
            .sortedBy { it.displayName.lowercase() }
            .forEach { add(it.providerId to customLabel(it)) }
    }

    /**
     * The name a provider goes by wherever one is named: an account's own user-given display name if set,
     * else the preset's own name (with a short suffix for unnamed secondary instances), else custom label.
     * An id nothing answers to is shown as itself rather than as nothing.
     */
    fun displayNameOf(id: String, accounts: ProviderAccounts): String {
        val account = accounts[id]
        account?.displayName?.takeIf { it.isNotBlank() }?.let { return it }
        val preset = account?.builtInPreset ?: ProviderAccount.presetById(id)
        if (preset != null) {
            return if (':' in id) "${preset.displayName} (${id.substringAfter(':').take(4)})" else preset.displayName
        }
        return account?.let(::customLabel) ?: id
    }

    /** Label for a custom endpoint: its user-given name, or a generic fallback. */
    fun customLabel(account: ProviderAccount): String = account.displayName.ifBlank { "Custom server" }

    /** The chips above the add-provider list. Several at once narrow the list further, never widen it. */
    enum class Filter { TRANSCRIPTION, REWORDING, REALTIME, EU }

    /** Whether [preset] matches the search [query] (by name, any case) and every one of [filters]. */
    fun matches(preset: ProviderPreset, query: String, filters: Set<Filter>): Boolean {
        val q = query.trim()
        if (q.isNotEmpty() && !preset.displayName.contains(q, ignoreCase = true)) return false
        return filters.all { filter ->
            when (filter) {
                Filter.TRANSCRIPTION -> preset.capabilities.transcription
                Filter.REWORDING -> preset.capabilities.chat
                Filter.REALTIME -> preset.supportsRealtime
                Filter.EU -> preset.servesFromEu
            }
        }
    }
}
