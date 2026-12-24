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

import android.view.inputmethod.EditorInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverlayEnterActionTest {
    @Test
    fun `returns null when imeOptions is missing or declares no enter action`() {
        assertNull(DictateAccessibilityService.resolveExplicitEditorAction(null))
        assertNull(DictateAccessibilityService.resolveExplicitEditorAction(EditorInfo.IME_ACTION_NONE))
        assertNull(DictateAccessibilityService.resolveExplicitEditorAction(EditorInfo.IME_ACTION_UNSPECIFIED))
        assertNull(
            DictateAccessibilityService.resolveExplicitEditorAction(
                EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            ),
        )
    }

    @Test
    fun `returns explicit editor action while preserving unrelated flags`() {
        assertEquals(
            EditorInfo.IME_ACTION_SEND,
            DictateAccessibilityService.resolveExplicitEditorAction(EditorInfo.IME_ACTION_SEND),
        )
        assertEquals(
            EditorInfo.IME_ACTION_SEARCH,
            DictateAccessibilityService.resolveExplicitEditorAction(EditorInfo.IME_ACTION_SEARCH),
        )
        assertEquals(
            EditorInfo.IME_ACTION_GO,
            DictateAccessibilityService.resolveExplicitEditorAction(EditorInfo.IME_ACTION_GO),
        )
        assertEquals(
            EditorInfo.IME_ACTION_DONE,
            DictateAccessibilityService.resolveExplicitEditorAction(EditorInfo.IME_ACTION_DONE),
        )
        assertEquals(
            EditorInfo.IME_ACTION_SEARCH,
            DictateAccessibilityService.resolveExplicitEditorAction(
                EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI,
            ),
        )
    }
}
