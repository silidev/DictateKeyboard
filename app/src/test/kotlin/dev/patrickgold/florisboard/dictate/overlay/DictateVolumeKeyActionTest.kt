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
import dev.patrickgold.florisboard.dictate.overlay.DictateAccessibilityService.Companion.VolumeKeyAction
import dev.patrickgold.florisboard.dictate.overlay.DictateAccessibilityService.Companion.resolveVolumeKeyAction
import kotlin.test.Test
import kotlin.test.assertEquals

class DictateVolumeKeyActionTest {
    @Test
    fun `volume down flushes immediately when segmented and unpaused`() {
        assertEquals(
            VolumeKeyAction.FLUSH,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = false,
            ),
        )
        assertEquals(
            VolumeKeyAction.NONE,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = false,
            ),
        )
    }

    @Test
    fun `volume up delays single stop when double press stop is enabled`() {
        assertEquals(
            VolumeKeyAction.STOP_DELAYED,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = false,
                volumeUpStopEnabled = true,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = false,
            ),
        )
        assertEquals(
            VolumeKeyAction.STOP_IMMEDIATE,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeUpDoubleStopEnabled = false,
                volumeDownFlushEnabled = true,
                isDoublePress = false,
            ),
        )
    }

    @Test
    fun `volume up double press stops and enters even when paused or single stop disabled`() {
        assertEquals(
            VolumeKeyAction.STOP_AND_ENTER,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = false,
                volumeUpStopEnabled = false,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = true,
            ),
        )
        assertEquals(
            VolumeKeyAction.CONSUME_ONLY,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = false,
                volumeUpStopEnabled = false,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = false,
            ),
        )
    }

    @Test
    fun `ignores volume keys when not recording`() {
        assertEquals(
            VolumeKeyAction.NONE,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = false,
                isPaused = false,
                isSegmented = false,
                volumeUpStopEnabled = true,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = true,
            ),
        )
        assertEquals(
            VolumeKeyAction.NONE,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = false,
                isPaused = false,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeUpDoubleStopEnabled = true,
                volumeDownFlushEnabled = true,
                isDoublePress = false,
            ),
        )
    }
}
