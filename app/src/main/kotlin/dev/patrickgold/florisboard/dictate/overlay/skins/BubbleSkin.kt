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

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import dev.patrickgold.florisboard.dictate.DictateController

/** A transient, non-state flash shown briefly on the button. */
internal enum class BubbleFlashKind { ERROR, SUCCESS }

/**
 * Narrow host surface exposed by [dev.patrickgold.florisboard.dictate.overlay.DictateBubbleController]
 * to its [BubbleSkin] implementations.
 */
internal interface BubbleSkinHost {
    val context: Context
    val accentColor: Int
    val sizeScale: Float
    val cancelSize: Int
    fun color(colorRes: Int): Int
    fun contrastForeground(bg: Int): Int
    fun lighten(color: Int, amount: Float): Int
    fun darken(color: Int, amount: Float): Int
    fun dp(value: Int): Int
    fun dpf(value: Float): Float
    fun sdp(value: Int): Int
    fun sdpf(value: Float): Float
    fun circle(colorRes: Int): GradientDrawable
}

/** Callback surface for skins with inline controls ([BubbleSkin.ownsInlineControls] == true). */
internal interface BubbleBarActions {
    fun openHistoryAndPasteMenu()
    fun pasteLast()
    fun togglePause()
    fun flushSegment()
    fun stopRecording()
    fun stopRecordingAndEnter()
    fun togglePendingSendEnter()
    fun startRecordingWhileTranscribing()
    fun cancelRecording()
    fun setMinimized(minimized: Boolean)
}

/** Strategy that renders the bubble for a given design; owned by the controller. */
internal interface BubbleSkin {
    /**
     * Explicit width in px for the visual canvas window when wider than the screen (avoids Android's
     * WRAP_CONTENT clamping to screenWidth); null keeps WRAP_CONTENT.
     */
    val canvasWidth: Int? get() = null

    /** True when the skin renders its own inline controls (suppressing external cancel/pause windows). */
    val ownsInlineControls: Boolean get() = false

    /**
     * Handles a tap at ([localX], [localY]) in [root] touch-window coordinates.
     * Return true if an inline control consumed the tap, false to fall back to the default tap action.
     */
    fun onTapAt(localX: Float, localY: Float): Boolean = false

    /** Notifies the skin when segmented/longform mode or in-flight segment count changes. */
    fun onSegmentedChanged(segmented: Boolean, inFlight: Int) {}

    /** Notifies the skin when pending Enter-after-transcription state changes. */
    fun onPendingSendEnterChanged(pending: Boolean) {}

    /** Notifies the skin when Auto-Split (DictateLongformMode.AUTO) is enabled or disabled. */
    fun onAutoSplitChanged(enabled: Boolean) {}

    /** Notifies the skin when the overlay is minimized to a single restore button or restored. */
    fun onMinimizedChanged(minimized: Boolean) {}

    /** Notifies the skin when editable text field focus changes. */
    fun onEditableFocusChanged(focused: Boolean) {}
    /**
     * The visuals. Laid out in the untouchable canvas window, which is never resized while it is on
     * screen, so a design that changes shape has to do so *inside* its root.
     */
    val root: View

    /**
     * The footprint of the shape as it settles in the current state, in px: what the touch window is
     * sized to, and what every geometry question (travel, clamping, the side buttons) is asked about.
     * Reported for the settled state as soon as the state is applied, even while an animation is
     * still on its way there, so the touch window and the cancel button are placed once rather than
     * dragged along frame by frame. The height must equal the root's.
     */
    val shapeWidth: Int
    val shapeHeight: Int

    /**
     * How far [root] reaches beyond the shape on the wall side, in px.
     *
     * A design that grows inwards needs room to grow into, and the canvas gives it that room on
     * *both* sides of the button — as much beyond the wall (off-screen, which FLAG_LAYOUT_NO_LIMITS
     * allows) as inboard — so the canvas is symmetric about the button and changing sides moves
     * nothing but the direction of growth. This is the width of that room; the fixed designs have none.
     */
    val canvasOverhang: Int get() = 0

    /**
     * Transparent margin between the window edge and the shape the user actually sees, in px.
     *
     * The glow designs reserve a ring of empty space for their halo, the pill none at all. Measuring
     * the wall gap and the cancel button from the window edge therefore parked them at visibly
     * different distances depending on the design; both subtract this instead.
     */
    val visualInset: Int get() = 0

    /**
     * Fill for the round cancel/undo buttons beside the bubble, and the colour of the glyph on it.
     *
     * The flat designs are happy with the shared neutral disc, but beside a cloud, an aurora or a dot
     * orb that same disc read as a control borrowed from another app. Returning null keeps the shared
     * one; a design that has a surface of its own cuts the button from it.
     */
    fun sideButtonBackground(): GradientDrawable? = null
    val sideButtonForeground: Int? get() = null

    /**
     * Which side of the screen the bubble is parked at, told to the skin whenever it changes.
     *
     * Only a design that *grows* has anything to do with it. A design that stays the same size never
     * moves its glyph, so the default is to ignore it; see the pill's override for why the side
     * matters there (#399).
     */
    fun onAnchorSideChanged(onRight: Boolean) {}

    fun applyState(state: DictateController.UiState)
    fun showFlash(kind: BubbleFlashKind)
    fun onRecordingTick(level: Float, elapsedMs: Long)
    fun destroy()
}
