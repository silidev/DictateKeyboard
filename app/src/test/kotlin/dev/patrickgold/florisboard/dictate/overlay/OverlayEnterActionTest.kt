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

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import dev.patrickgold.florisboard.dictate.DictateFloatingButtonMeterEnterAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun `maps configured meter enter action to KeyEvent meta state`() {
        assertEquals(
            0,
            DictateAccessibilityService.resolveEnterMetaState(DictateFloatingButtonMeterEnterAction.ENTER),
        )
        assertEquals(
            KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON,
            DictateAccessibilityService.resolveEnterMetaState(DictateFloatingButtonMeterEnterAction.CTRL_ENTER),
        )
        assertEquals(
            KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON,
            DictateAccessibilityService.resolveEnterMetaState(DictateFloatingButtonMeterEnterAction.SHIFT_ENTER),
        )
        assertEquals(
            KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON,
            DictateAccessibilityService.resolveEnterMetaState(DictateFloatingButtonMeterEnterAction.ALT_ENTER),
        )
    }

    @Test
    fun `isSendButtonLabel matches send labels and resource IDs while rejecting non-send buttons`() {
        assertTrue(isSendButtonLabel("Senden", null, null))
        assertTrue(isSendButtonLabel(null, "Nachricht senden", null))
        assertTrue(isSendButtonLabel("Send", null, null))
        assertTrue(isSendButtonLabel(null, "Send message", null))
        assertTrue(isSendButtonLabel("Absenden", null, null))
        assertTrue(isSendButtonLabel(null, null, "com.facebook.aura:id/hatch-send-button"))
        assertTrue(isSendButtonLabel(null, null, "com.example:id/btn_send"))

        assertFalse(isSendButtonLabel(null, "Spracheingabe", null))
        assertFalse(isSendButtonLabel(null, "Anhang hinzufügen", null))
        assertFalse(isSendButtonLabel(null, "Sprachanruf starten", null))
        assertFalse(isSendButtonLabel(null, null, "com.facebook.aura:id/hatch-voice-call-button"))
        assertFalse(isSendButtonLabel("Abbrechen", null, "com.example:id/cancel_send"))
        assertFalse(isSendButtonLabel(null, "Delete", "com.example:id/delete"))
    }

    private data class FakeNode(
        val id: String,
        val text: String? = null,
        val desc: String? = null,
        val resourceId: String? = null,
        val clickable: Boolean = false,
        val enabled: Boolean = true,
        val editable: Boolean = false,
        val visible: Boolean = true,
        var parent: FakeNode? = null,
        val children: MutableList<FakeNode> = mutableListOf(),
    ) {
        fun addChild(child: FakeNode): FakeNode {
            child.parent = this
            children.add(child)
            return child
        }
    }

    @Test
    fun `findSendButton finds sibling send button in Muse-like composer and ignores voice or container`() {
        val root = FakeNode("root")
        val distantSend = root.addChild(FakeNode("distant-send", desc = "Senden", clickable = true))
        val composerRow = root.addChild(FakeNode("composer-row", desc = "Senden", clickable = true))
        composerRow.addChild(FakeNode("attach", desc = "Anhang hinzufügen", clickable = true))
        val input = composerRow.addChild(FakeNode("input", resourceId = "hatch-message-input", clickable = true, editable = true))
        val sendBtn = composerRow.addChild(FakeNode("send", desc = "Senden", clickable = true))

        val found = findSendButton(
            focused = input,
            root = root,
            parent = { it.parent },
            children = { it.children },
            isClickable = { it.clickable },
            isEnabled = { it.enabled },
            isEditable = { it.editable },
            isVisible = { it.visible },
            textOf = { it.text },
            descOf = { it.desc },
            idOf = { it.resourceId },
        )
        assertEquals(sendBtn, found)
        assertFalse(found == distantSend)
        assertFalse(found == composerRow)
        assertFalse(found == input)
    }

    @Test
    fun `findSendButton resolves clickable wrapper around non-clickable label child`() {
        val root = FakeNode("root")
        val composerRow = root.addChild(FakeNode("composer-row"))
        val input = composerRow.addChild(FakeNode("input", editable = true, clickable = true))
        val sendWrapper = composerRow.addChild(FakeNode("send-wrapper", clickable = true))
        sendWrapper.addChild(FakeNode("send-icon", desc = "Senden", clickable = false))

        val found = findSendButton(
            focused = input,
            root = root,
            parent = { it.parent },
            children = { it.children },
            isClickable = { it.clickable },
            isEnabled = { it.enabled },
            isEditable = { it.editable },
            isVisible = { it.visible },
            textOf = { it.text },
            descOf = { it.desc },
            idOf = { it.resourceId },
        )
        assertEquals(sendWrapper, found)
    }
}
