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

import dev.patrickgold.florisboard.dictate.DictateController.AbortAction
import dev.patrickgold.florisboard.dictate.DictateController.UiState
import kotlin.test.Test
import kotlin.test.assertEquals

class DictateAbortActionTest {
    @Test
    fun `transcribing state resolves to stop transcription`() {
        assertEquals(
            AbortAction.STOP_TRANSCRIPTION,
            DictateController.resolveAbortAction(UiState.Transcribing(startedAtMs = 1L)),
        )
    }

    @Test
    fun `rewording state resolves to cancel rewording`() {
        assertEquals(
            AbortAction.CANCEL_REWORDING,
            DictateController.resolveAbortAction(UiState.Rewording(label = "Polish")),
        )
    }

    @Test
    fun `recording idle and error states resolve to cancel or discard recording`() {
        assertEquals(
            AbortAction.CANCEL_OR_DISCARD_RECORDING,
            DictateController.resolveAbortAction(UiState.Recording(startedAtMs = 1L)),
        )
        assertEquals(
            AbortAction.CANCEL_OR_DISCARD_RECORDING,
            DictateController.resolveAbortAction(UiState.Idle),
        )
        assertEquals(
            AbortAction.CANCEL_OR_DISCARD_RECORDING,
            DictateController.resolveAbortAction(UiState.Error(message = "err")),
        )
    }

    @Test
    fun `cancelled segmented session does not commit result`() {
        assertEquals(false, DictateController.shouldCommitSegmentedResult(cancelled = true))
        assertEquals(true, DictateController.shouldCommitSegmentedResult(cancelled = false))
    }
}
