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

import dev.patrickgold.florisboard.dictate.DictateController.UiState
import kotlin.test.Test
import kotlin.test.assertEquals

class DictateRecordingResilienceTest {
    @Test
    fun `state cannot be overwritten while recording`() {
        assertEquals(false, DictateController.canOverwriteState(UiState.Recording(1L), isDetached = false))
    }

    @Test
    fun `detached job cannot overwrite state`() {
        assertEquals(false, DictateController.canOverwriteState(UiState.Transcribing(startedAtMs = 1L), isDetached = true))
    }

    @Test
    fun `attached job can overwrite non-recording state`() {
        assertEquals(true, DictateController.canOverwriteState(UiState.Transcribing(startedAtMs = 1L), isDetached = false))
    }

    @Test
    fun `silence route loss never aborts recording`() {
        assertEquals(false, DictateController.shouldAbortRecordingOnRouteLoss("silence", swapSucceeded = false))
    }

    @Test
    fun `recovered read error does not abort recording`() {
        assertEquals(false, DictateController.shouldAbortRecordingOnRouteLoss("readError", swapSucceeded = true))
    }

    @Test
    fun `unrecovered read error aborts recording`() {
        assertEquals(true, DictateController.shouldAbortRecordingOnRouteLoss("readError", swapSucceeded = false))
    }
}
