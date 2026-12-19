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
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.ui.DictateLatticeSphereView

/**
 * A dot orb (#253): a constellation wiring itself while it waits and the same one racing, red and
 * riding the voice, while recording — then a wave rolling through it while the transcript comes back,
 * and a sphere twisting itself apart and back together while that text is reworded.
 *
 * It carries no mic or stop glyph at all: every state already has its own unmistakable motion, and a
 * badge on top only fought the dots for the middle of the button. Only the terminal error/success marks
 * remain, because those say something the motion does not.
 */
internal class LatticeSkin(private val host: BubbleSkinHost) : BubbleSkin {
    private val context: Context get() = host.context

    private val viewSize = host.sdp(64)
    private val coreSize = host.sdp(48)
    private val iconInset = (viewSize - host.sdp(22)) / 2

    override val visualInset: Int = (viewSize - coreSize) / 2

    private val sphere = DictateLatticeSphereView(context, sizeScale = host.sizeScale)
        .apply { bodyDiameter = coreSize.toFloat() }
    private val icon = ImageView(context).apply {
        setPadding(iconInset, iconInset, iconInset, iconInset)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        alpha = 0f
    }

    override val shapeWidth: Int get() = viewSize
    override val shapeHeight: Int get() = viewSize

    override val root: View = FrameLayout(context).apply {
        addView(sphere, FrameLayout.LayoutParams(viewSize, viewSize))
        addView(icon, FrameLayout.LayoutParams(viewSize, viewSize))
    }

    /**
     * The same tinted dark substrate the dots sit on — opaque here, unlike the orb itself: the sphere
     * can afford to be translucent because it is covered in dots, while a lone glyph on a see-through
     * disc would lose its contrast over a light app.
     */
    override fun sideButtonBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(ColorUtils.blendARGB(host.accentColor, Color.BLACK, 0.58f))
    }

    override fun applyState(state: DictateController.UiState) {
        icon.alpha = 0f
        when (state) {
            is DictateController.UiState.Recording -> {
                sphere.setPaused(state.paused)
                // The same constellation as at rest, turned red and run at the tempo the library
                // actually ships it at — six times the idle one. Because the mode does not change, the
                // motion carries straight on from wherever it was instead of restarting.
                sphere.setMode(
                    DictateLatticeSphereView.Mode.WEB,
                    host.color(R.color.dictate_overlay_recording),
                    speedScale = RECORDING_SPEED_UP,
                )
            }
            is DictateController.UiState.Transcribing -> {
                sphere.setPaused(false)
                sphere.setMode(DictateLatticeSphereView.Mode.WAVE, host.color(R.color.dictate_overlay_accent))
            }
            is DictateController.UiState.Rewording -> {
                sphere.setPaused(false)
                sphere.setMode(DictateLatticeSphereView.Mode.RUBIK, host.color(R.color.dictate_overlay_rewording))
            }
            else -> {
                sphere.setPaused(false)
                sphere.setMode(DictateLatticeSphereView.Mode.WEB, host.accentColor)
            }
        }
    }

    /**
     * The terminal marks stay on the *idle* motion, only recoloured: a flash is the button on its way
     * back to rest, so putting a different mode on screen for a second read as yet another state.
     */
    override fun showFlash(kind: BubbleFlashKind) {
        sphere.setPaused(false)
        when (kind) {
            BubbleFlashKind.ERROR -> {
                showGlyph(R.drawable.ic_dictate_overlay_error)
                sphere.setMode(DictateLatticeSphereView.Mode.WEB, host.color(R.color.dictate_overlay_recording))
            }
            BubbleFlashKind.SUCCESS -> {
                showGlyph(R.drawable.ic_dictate_overlay_check)
                sphere.setMode(DictateLatticeSphereView.Mode.WEB, host.color(R.color.dictate_overlay_success))
            }
        }
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) = sphere.pushLevel(level)

    override fun destroy() = sphere.stop()

    private fun showGlyph(resId: Int) {
        icon.alpha = 1f
        icon.setImageResource(resId)
    }

    companion object {
        /** Lattice (#253): recording runs its idle constellation at the tempo the library ships it at. */
        private const val RECORDING_SPEED_UP = 6f
    }
}
