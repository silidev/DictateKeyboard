/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.overlay.skins

import dev.patrickgold.florisboard.dictate.overlay.skins.HandyCompactBarSkin.EnterButtonIcon
import dev.patrickgold.florisboard.dictate.overlay.skins.HandyCompactBarSkin.RectBounds
import dev.patrickgold.florisboard.dictate.overlay.skins.HandyCompactBarSkin.TapTarget
import kotlin.test.Test
import kotlin.test.assertEquals

class HandyCompactBarTapTest {
    private val barHeight = 120
    private val slop = 8
    private val meterCol = RectBounds(left = 20, top = 28, right = 180, bottom = 92)
    private val pauseBtn = RectBounds(left = 188, top = 12, right = 284, bottom = 108)
    private val sendBtn = RectBounds(left = 292, top = 12, right = 388, bottom = 108)
    private val stopBtn = RectBounds(left = 396, top = 12, right = 492, bottom = 108)
    private val recordAgainBtn = RectBounds(left = 188, top = 12, right = 284, bottom = 108)
    private val enterBtn = RectBounds(left = 292, top = 12, right = 388, bottom = 108)
    private val abortBtn = RectBounds(left = 396, top = 12, right = 492, bottom = 108)

    private fun resolveRecording(x: Float, y: Float): TapTarget = HandyCompactBarSkin.resolveTap(
        mappedX = x,
        localY = y,
        slop = slop,
        barHeight = barHeight,
        pauseBounds = pauseBtn,
        sendBounds = sendBtn,
        stopBounds = stopBtn,
        abortBounds = null,
        meterColBounds = meterCol,
    )

    @Test
    fun `tapping meter area stops and sends enter`() {
        assertEquals(TapTarget.STOP_AND_ENTER, resolveRecording(x = 100f, y = 60f))
        assertEquals(TapTarget.STOP_AND_ENTER, resolveRecording(x = 100f, y = 0f))
        assertEquals(TapTarget.STOP_AND_ENTER, resolveRecording(x = 100f, y = barHeight.toFloat()))
        assertEquals(TapTarget.STOP_AND_ENTER, resolveRecording(x = 4f, y = 60f))
    }

    @Test
    fun `pause button wins over meter area on shared slop boundary`() {
        assertEquals(TapTarget.PAUSE, resolveRecording(x = 184f, y = 60f))
        assertEquals(TapTarget.PAUSE, resolveRecording(x = 236f, y = 60f))
    }

    @Test
    fun `inline recording buttons resolve to their own actions`() {
        assertEquals(TapTarget.SEND, resolveRecording(x = 340f, y = 60f))
        assertEquals(TapTarget.STOP, resolveRecording(x = 444f, y = 60f))
    }

    @Test
    fun `working mode disables meter tap and resolves record again, enter, and abort`() {
        val leftTap = HandyCompactBarSkin.resolveTap(
            mappedX = 100f,
            localY = 60f,
            slop = slop,
            barHeight = barHeight,
            pauseBounds = null,
            sendBounds = null,
            stopBounds = null,
            recordAgainBounds = recordAgainBtn,
            enterBounds = enterBtn,
            abortBounds = abortBtn,
            meterColBounds = null,
        )
        val recordAgainTap = HandyCompactBarSkin.resolveTap(
            mappedX = 236f,
            localY = 60f,
            slop = slop,
            barHeight = barHeight,
            pauseBounds = null,
            sendBounds = null,
            stopBounds = null,
            recordAgainBounds = recordAgainBtn,
            enterBounds = enterBtn,
            abortBounds = abortBtn,
            meterColBounds = null,
        )
        val enterTap = HandyCompactBarSkin.resolveTap(
            mappedX = 340f,
            localY = 60f,
            slop = slop,
            barHeight = barHeight,
            pauseBounds = null,
            sendBounds = null,
            stopBounds = null,
            recordAgainBounds = recordAgainBtn,
            enterBounds = enterBtn,
            abortBounds = abortBtn,
            meterColBounds = null,
        )
        val abortTap = HandyCompactBarSkin.resolveTap(
            mappedX = 444f,
            localY = 60f,
            slop = slop,
            barHeight = barHeight,
            pauseBounds = null,
            sendBounds = null,
            stopBounds = null,
            recordAgainBounds = recordAgainBtn,
            enterBounds = enterBtn,
            abortBounds = abortBtn,
            meterColBounds = null,
        )
        assertEquals(TapTarget.NONE, leftTap)
        assertEquals(TapTarget.RECORD_AGAIN, recordAgainTap)
        assertEquals(TapTarget.ENTER, enterTap)
        assertEquals(TapTarget.ABORT, abortTap)
    }

    @Test
    fun `working mode hides enter target when enter button is gone`() {
        val hiddenEnterTap = HandyCompactBarSkin.resolveTap(
            mappedX = 340f,
            localY = 60f,
            slop = slop,
            barHeight = barHeight,
            pauseBounds = null,
            sendBounds = null,
            stopBounds = null,
            enterBounds = null,
            abortBounds = abortBtn,
            meterColBounds = null,
        )
        val abortTap = HandyCompactBarSkin.resolveTap(
            mappedX = 444f,
            localY = 60f,
            slop = slop,
            barHeight = barHeight,
            pauseBounds = null,
            sendBounds = null,
            stopBounds = null,
            enterBounds = null,
            abortBounds = abortBtn,
            meterColBounds = null,
        )
        assertEquals(TapTarget.NONE, hiddenEnterTap)
        assertEquals(TapTarget.ABORT, abortTap)
    }

    @Test
    fun `tapping outside bar vertical bounds resolves to none`() {
        assertEquals(TapTarget.NONE, resolveRecording(x = 100f, y = -1f))
        assertEquals(TapTarget.NONE, resolveRecording(x = 100f, y = barHeight + 1f))
    }

    @Test
    fun `enter button icon reflects auto-submit state`() {
        assertEquals(EnterButtonIcon.ENTER, HandyCompactBarSkin.enterIconFor(false))
        assertEquals(EnterButtonIcon.ENTER_OFF, HandyCompactBarSkin.enterIconFor(true))
    }

    @Test
    fun `focus warning only triggers while recording without editable focus`() {
        assertEquals(false, HandyCompactBarSkin.shouldWarnNoFocus(isRecording = false, editableFocused = false))
        assertEquals(false, HandyCompactBarSkin.shouldWarnNoFocus(isRecording = false, editableFocused = true))
        assertEquals(false, HandyCompactBarSkin.shouldWarnNoFocus(isRecording = true, editableFocused = true))
        assertEquals(true, HandyCompactBarSkin.shouldWarnNoFocus(isRecording = true, editableFocused = false))
    }

    @Test
    fun `timer text adds warning prefix when focus is missing`() {
        assertEquals("0:05", HandyCompactBarSkin.formatTimerText(5_000L, warnNoFocus = false))
        assertEquals("\u26A0 0:05", HandyCompactBarSkin.formatTimerText(5_000L, warnNoFocus = true))
    }
}
