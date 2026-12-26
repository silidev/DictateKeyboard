/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate

import kotlin.test.Test
import kotlin.test.assertEquals

class DictatePauseAutoSplitTest {
    @Test
    fun `flushes segment on pause only when auto-split is active`() {
        assertEquals(
            true,
            DictateController.shouldFlushSegmentOnPause(
                wasPaused = false,
                longformMode = DictateLongformMode.AUTO,
            ),
        )
        assertEquals(
            false,
            DictateController.shouldFlushSegmentOnPause(
                wasPaused = false,
                longformMode = DictateLongformMode.MANUAL,
            ),
        )
        assertEquals(
            false,
            DictateController.shouldFlushSegmentOnPause(
                wasPaused = false,
                longformMode = DictateLongformMode.OFF,
            ),
        )
    }

    @Test
    fun `does not flush segment on resume regardless of longform mode`() {
        DictateLongformMode.entries.forEach { mode ->
            assertEquals(
                false,
                DictateController.shouldFlushSegmentOnPause(
                    wasPaused = true,
                    longformMode = mode,
                ),
            )
        }
    }
}
