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

import kotlin.test.Test
import kotlin.test.assertEquals

class PendingFocusInsertTest {
    @Test
    fun `arm sets isArmed true`() {
        val pending = PendingFocusInsert()
        assertEquals(false, pending.isArmed)
        pending.arm("hello", nowMs = 1_000L, currentFocusSeq = 5L)
        assertEquals(true, pending.isArmed)
    }

    @Test
    fun `focus update during grace period returns None`() {
        val pending = PendingFocusInsert()
        pending.arm("hello", nowMs = 1_000L, currentFocusSeq = 5L)
        assertEquals(
            PendingFocusInsert.Action.None,
            pending.onFocusUpdate(editableFocused = true, focusSeq = 6L, nowMs = 1_200L),
        )
        assertEquals(true, pending.isArmed)
    }

    @Test
    fun `focus update with same focusSeq returns None`() {
        val pending = PendingFocusInsert()
        pending.arm("hello", nowMs = 1_000L, currentFocusSeq = 5L)
        assertEquals(
            PendingFocusInsert.Action.None,
            pending.onFocusUpdate(editableFocused = true, focusSeq = 5L, nowMs = 1_500L),
        )
        assertEquals(true, pending.isArmed)
    }

    @Test
    fun `focus update after grace period with newer focusSeq triggers Insert and disarms`() {
        val pending = PendingFocusInsert()
        pending.arm("hello", nowMs = 1_000L, currentFocusSeq = 5L)
        assertEquals(
            PendingFocusInsert.Action.Insert("hello"),
            pending.onFocusUpdate(editableFocused = true, focusSeq = 6L, nowMs = 1_250L),
        )
        assertEquals(false, pending.isArmed)
    }

    @Test
    fun `expiration returns Expired and checkExpired returns text`() {
        val p1 = PendingFocusInsert()
        p1.arm("hello", nowMs = 1_000L, currentFocusSeq = 5L)
        assertEquals(
            PendingFocusInsert.Action.Expired("hello"),
            p1.onFocusUpdate(editableFocused = true, focusSeq = 6L, nowMs = 21_000L),
        )
        assertEquals(false, p1.isArmed)

        val p2 = PendingFocusInsert()
        p2.arm("world", nowMs = 1_000L, currentFocusSeq = 5L)
        assertEquals(null, p2.checkExpired(nowMs = 20_999L))
        assertEquals("world", p2.checkExpired(nowMs = 21_000L))
        assertEquals(false, p2.isArmed)
    }

    @Test
    fun `cancel disarms so subsequent focus updates return None`() {
        val pending = PendingFocusInsert()
        pending.arm("hello", nowMs = 1_000L, currentFocusSeq = 5L)
        pending.cancel()
        assertEquals(false, pending.isArmed)
        assertEquals(
            PendingFocusInsert.Action.None,
            pending.onFocusUpdate(editableFocused = true, focusSeq = 6L, nowMs = 2_000L),
        )
    }
}
