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

private val WHITESPACE_REGEX = Regex("\\s+")
private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

private val SEND_LABELS = setOf(
    "send",
    "send message",
    "send prompt",
    "send chat",
    "submit",
    "submit prompt",
    "senden",
    "nachricht senden",
    "absenden",
    "abschicken",
    "prompt senden",
)

private val NEGATIVE_WORDS = setOf(
    "voice",
    "audio",
    "mic",
    "microphone",
    "sprache",
    "spracheingabe",
    "attach",
    "attachment",
    "anhang",
    "cancel",
    "abbrechen",
    "close",
    "schließen",
    "delete",
    "löschen",
    "clear",
    "stop",
    "call",
    "anruf",
    "invite",
    "einladen",
)

private val SEND_ID_TOKENS = setOf("send", "submit", "senden")

private val NEGATIVE_ID_TOKENS = setOf(
    "voice",
    "audio",
    "mic",
    "microphone",
    "sprache",
    "attach",
    "attachment",
    "anhang",
    "cancel",
    "close",
    "delete",
    "clear",
    "stop",
    "call",
    "invite",
    "emoji",
    "sticker",
    "gif",
    "camera",
    "photo",
    "image",
    "file",
    "search",
    "edit",
    "retry",
    "resend",
    "unsend",
)

private fun normalizeLabel(value: CharSequence?): String {
    if (value == null) return ""
    return value.toString().trim().lowercase().replace(WHITESPACE_REGEX, " ")
}

private fun containsNegativeWord(normalized: String): Boolean {
    if (normalized.isEmpty()) return false
    val tokens = normalized.split(' ')
    return tokens.any { it in NEGATIVE_WORDS }
}

/**
 * Returns true if the node's [text], [contentDesc], or [resourceId] identifies a chat send/submit
 * button and does not match any negative label/token (voice, attach, call, cancel, etc.).
 */
internal fun isSendButtonLabel(
    text: CharSequence?,
    contentDesc: CharSequence?,
    resourceId: String?,
): Boolean {
    val normText = normalizeLabel(text)
    val normDesc = normalizeLabel(contentDesc)
    if (containsNegativeWord(normText) || containsNegativeWord(normDesc)) return false
    if (normText in SEND_LABELS || normDesc in SEND_LABELS) return true

    val localId = resourceId?.substringAfterLast('/')?.lowercase()?.trim().orEmpty()
    if (localId.isEmpty()) return false
    val idTokens = localId.split(NON_ALNUM_REGEX).filter { it.isNotEmpty() }
    if (idTokens.any { it in NEGATIVE_ID_TOKENS }) return false
    return idTokens.any { it in SEND_ID_TOKENS }
}

/**
 * Searches from the closest ancestor scopes around [focused] up to [maxAncestorDepth], then falls
 * back to [root], for a visible, enabled, non-editable send button matching [isSendButtonLabel].
 *
 * Never returns [focused] itself or any of its ancestors. When a matching node is not directly
 * clickable (e.g. React Native / Meta Aura wrapping a label child in a clickable View), walks up
 * at most 2 parents to find a clickable, enabled, visible, non-editable wrapper.
 */
internal fun <N> findSendButton(
    focused: N?,
    root: N?,
    parent: (N) -> N?,
    children: (N) -> List<N>,
    isClickable: (N) -> Boolean,
    isEnabled: (N) -> Boolean,
    isEditable: (N) -> Boolean,
    isVisible: (N) -> Boolean,
    textOf: (N) -> CharSequence?,
    descOf: (N) -> CharSequence?,
    idOf: (N) -> String?,
    maxAncestorDepth: Int = 4,
    maxSearchDepth: Int = 6,
): N? {
    val focusedAncestors = HashSet<N>()
    var cur = focused
    while (cur != null && focusedAncestors.add(cur)) {
        cur = parent(cur)
    }

    val scopes = ArrayList<N>()
    val seenScopes = HashSet<N>()
    var ancestor = focused?.let(parent)
    var depth = 0
    while (ancestor != null && depth < maxAncestorDepth) {
        if (seenScopes.add(ancestor)) scopes.add(ancestor)
        ancestor = parent(ancestor)
        depth++
    }
    if (root != null && seenScopes.add(root)) {
        scopes.add(root)
    }

    fun resolveClickableTarget(match: N): N? {
        if (isClickable(match) && match !in focusedAncestors) return match
        var wrapper = parent(match)
        var up = 0
        while (wrapper != null && up < 2) {
            if (wrapper in focusedAncestors) return null
            if (isClickable(wrapper) && isEnabled(wrapper) && isVisible(wrapper) && !isEditable(wrapper)) {
                return wrapper
            }
            wrapper = parent(wrapper)
            up++
        }
        return null
    }

    fun searchScope(scope: N): N? {
        val queue = ArrayDeque<Pair<N, Int>>()
        val visited = HashSet<N>()
        queue.add(scope to 0)
        visited.add(scope)

        while (queue.isNotEmpty()) {
            val (node, d) = queue.removeFirst()
            if (node != focused && !isEditable(node)) {
                if (isVisible(node) && isEnabled(node) && isSendButtonLabel(textOf(node), descOf(node), idOf(node))) {
                    resolveClickableTarget(node)?.let { return it }
                }
            }
            if (d < maxSearchDepth) {
                for (child in children(node)) {
                    if (visited.add(child)) {
                        queue.add(child to (d + 1))
                    }
                }
            }
        }
        return null
    }

    for (scope in scopes) {
        searchScope(scope)?.let { return it }
    }
    return null
}
