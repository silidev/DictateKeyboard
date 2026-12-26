/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.overlay

/**
 * Pure state machine for "Insert on next field" after an overlay insert failure.
 * Armed with the rescued text and a safety timeout; fires once when an editable field
 * subsequently gains or receives focus after a short grace period.
 */
internal class PendingFocusInsert(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val armGraceMs: Long = DEFAULT_ARM_GRACE_MS,
) {
    sealed interface Action {
        data object None : Action
        data class Insert(val text: String) : Action
        data class Expired(val text: String) : Action
    }

    private data class Entry(
        val text: String,
        val armedAtMs: Long,
        val expiresAtMs: Long,
        val armedFocusSeq: Long,
    )

    private var entry: Entry? = null

    val isArmed: Boolean get() = entry != null

    fun arm(text: String, nowMs: Long, currentFocusSeq: Long) {
        entry = Entry(
            text = text,
            armedAtMs = nowMs,
            expiresAtMs = nowMs + timeoutMs,
            armedFocusSeq = currentFocusSeq,
        )
    }

    fun cancel() {
        entry = null
    }

    fun onFocusUpdate(editableFocused: Boolean, focusSeq: Long, nowMs: Long): Action {
        val current = entry ?: return Action.None
        if (nowMs >= current.expiresAtMs) {
            entry = null
            return Action.Expired(current.text)
        }
        if (editableFocused &&
            focusSeq > current.armedFocusSeq &&
            nowMs >= current.armedAtMs + armGraceMs
        ) {
            entry = null
            return Action.Insert(current.text)
        }
        return Action.None
    }

    fun checkExpired(nowMs: Long): String? {
        val current = entry ?: return null
        if (nowMs < current.expiresAtMs) return null
        entry = null
        return current.text
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 20_000L
        const val DEFAULT_ARM_GRACE_MS = 250L
    }
}
