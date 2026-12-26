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
    fun `volume up stops recording when enabled`() {
        assertEquals(
            VolumeKeyAction.STOP,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = false,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = false,
            ),
        )
        assertEquals(
            VolumeKeyAction.STOP,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = false,
            ),
        )
        assertEquals(
            VolumeKeyAction.CONSUME_ONLY,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = false,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = false,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = false,
            ),
        )
        assertEquals(
            VolumeKeyAction.NONE,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = false,
                volumeUpStopEnabled = false,
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = false,
            ),
        )
    }

    @Test
    fun `volume down delays flush when double press stop is enabled`() {
        assertEquals(
            VolumeKeyAction.FLUSH_DELAYED,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = false,
            ),
        )
        assertEquals(
            VolumeKeyAction.FLUSH_IMMEDIATE,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = false,
                isSegmented = true,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = false,
                isDoublePress = false,
            ),
        )
    }

    @Test
    fun `volume down double press stops and enters even when paused or not segmented`() {
        assertEquals(
            VolumeKeyAction.STOP_AND_ENTER,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = false,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = false,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = true,
            ),
        )
        assertEquals(
            VolumeKeyAction.CONSUME_ONLY,
            resolveVolumeKeyAction(
                keyCode = KeyEvent.KEYCODE_VOLUME_DOWN,
                isActionDown = true,
                repeatCount = 0,
                isRecording = true,
                isPaused = true,
                isSegmented = false,
                volumeUpStopEnabled = true,
                volumeDownFlushEnabled = false,
                volumeDownDoubleStopEnabled = true,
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
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = false,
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
                volumeDownFlushEnabled = true,
                volumeDownDoubleStopEnabled = true,
                isDoublePress = true,
            ),
        )
    }
}
