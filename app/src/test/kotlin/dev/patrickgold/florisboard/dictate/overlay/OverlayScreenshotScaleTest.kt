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

class OverlayScreenshotScaleTest {
    @Test
    fun `keeps dimensions when already within max`() {
        assertEquals(720 to 960, DictateAccessibilityService.computeScaledSize(720, 960, 960))
        assertEquals(640 to 480, DictateAccessibilityService.computeScaledSize(640, 480, 960))
    }

    @Test
    fun `scales portrait and landscape screenshots proportionally`() {
        assertEquals(443 to 960, DictateAccessibilityService.computeScaledSize(1440, 3120, 960))
        assertEquals(960 to 443, DictateAccessibilityService.computeScaledSize(3120, 1440, 960))
    }

    @Test
    fun `returns zero pair for invalid inputs`() {
        assertEquals(0 to 0, DictateAccessibilityService.computeScaledSize(0, 100, 960))
        assertEquals(0 to 0, DictateAccessibilityService.computeScaledSize(100, -5, 960))
        assertEquals(0 to 0, DictateAccessibilityService.computeScaledSize(100, 100, 0))
    }
}
