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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShakeFlushDetectorTest {
    @Test
    fun `single acceleration peak does not trigger`() {
        val core = ShakeDetectorCore()
        assertFalse(core.onLinearAcceleration(10f, 0f, 0f, 1000L))
        assertFalse(core.onLinearAcceleration(1f, 0f, 0f, 1100L))
    }

    @Test
    fun `back and forth flick within window triggers`() {
        val core = ShakeDetectorCore()
        assertFalse(core.onLinearAcceleration(9f, 0f, 0f, 1000L))
        assertTrue(core.onLinearAcceleration(-9f, 0f, 0f, 1120L))
    }

    @Test
    fun `sub-threshold motion does not trigger`() {
        val core = ShakeDetectorCore()
        assertFalse(core.onLinearAcceleration(3f, 2f, 1f, 1000L))
        assertFalse(core.onLinearAcceleration(-3f, -2f, -1f, 1120L))
    }

    @Test
    fun `peaks wider apart than window do not trigger`() {
        val core = ShakeDetectorCore()
        assertFalse(core.onLinearAcceleration(9f, 0f, 0f, 1000L))
        assertFalse(core.onLinearAcceleration(-9f, 0f, 0f, 1600L))
    }

    @Test
    fun `cooldown suppresses immediate follow-up and allows later flick`() {
        val core = ShakeDetectorCore()
        assertFalse(core.onLinearAcceleration(9f, 0f, 0f, 1000L))
        assertTrue(core.onLinearAcceleration(-9f, 0f, 0f, 1120L))

        // Inside 1500 ms cooldown
        assertFalse(core.onLinearAcceleration(10f, 0f, 0f, 2000L))
        assertFalse(core.onLinearAcceleration(-10f, 0f, 0f, 2120L))

        // After cooldown expires (1120 + 1500 = 2620)
        assertFalse(core.onLinearAcceleration(9f, 0f, 0f, 2700L))
        assertTrue(core.onLinearAcceleration(-9f, 0f, 0f, 2820L))
    }
}
