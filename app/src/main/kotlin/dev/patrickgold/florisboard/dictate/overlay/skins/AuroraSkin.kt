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
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.ui.DictateAuroraOrbView

/**
 * A thinking orb (#253): coloured light moving inside a sphere, in the visual language AI interfaces
 * have converged on. Every state is the same orb at a different temperament rather than a different
 * widget — it drifts when idle, swells with the voice while recording, and churns while the transcript
 * is being worked on, so the button never has to swap in a spinner to say it is busy.
 *
 * Drawn rather than composed from views: three blurred blobs orbiting inside a clipped circle is a
 * handful of drawing calls, where the same look in views would need layers, masks and a blur pass.
 * The blur wants a software layer, which is why the view asks for one.
 */
internal class AuroraSkin(private val host: BubbleSkinHost) : BubbleSkin {
    private val context: Context get() = host.context

    // Same footprint as the ring, orb and cloud designs: a 64dp window with a 44dp body inside it.
    // Drawn edge to edge it looked markedly bigger than the rest, since those keep the outer ring for
    // glow rather than for the shape itself.
    private val viewSize = host.sdp(64)
    private val coreSize = host.sdp(48)
    private val iconInset = (viewSize - host.sdp(22)) / 2

    override val visualInset: Int = (viewSize - coreSize) / 2

    private val orb = DictateAuroraOrbView(context).apply { bodyRadius = coreSize / 2f }
    // No mic or stop glyph: the orb's temperament already says which state it is in, and a badge on top
    // only fought the light inside it. Only the terminal marks below still get one.
    private val icon = ImageView(context).apply {
        setPadding(iconInset, iconInset, iconInset, iconInset)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        alpha = 0f
    }

    override val shapeWidth: Int get() = viewSize
    override val shapeHeight: Int get() = viewSize

    override val root: View = FrameLayout(context).apply {
        addView(orb, FrameLayout.LayoutParams(viewSize, viewSize))
        addView(icon, FrameLayout.LayoutParams(viewSize, viewSize))
    }

    /** Lit from up-left and falling off into the shaded body: the orb's own shading, in miniature. */
    override fun sideButtonBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        gradientType = GradientDrawable.RADIAL_GRADIENT
        colors = intArrayOf(host.lighten(host.accentColor, 0.4f), host.darken(host.accentColor, 0.55f))
        setGradientCenter(0.34f, 0.28f)
        gradientRadius = host.cancelSize * 0.9f
    }

    override fun applyState(state: DictateController.UiState) {
        icon.alpha = 0f
        when (state) {
            is DictateController.UiState.Recording ->
                orb.setMood(DictateAuroraOrbView.Mood.RECORDING, host.color(R.color.dictate_overlay_recording))
            is DictateController.UiState.Transcribing ->
                thinking(R.color.dictate_overlay_accent)
            is DictateController.UiState.Rewording ->
                thinking(R.color.dictate_overlay_rewording)
            else -> orb.setMood(DictateAuroraOrbView.Mood.IDLE, host.accentColor)
        }
    }

    private fun thinking(colorRes: Int) {
        orb.setMood(DictateAuroraOrbView.Mood.THINKING, host.color(colorRes))
    }

    override fun showFlash(kind: BubbleFlashKind) {
        icon.alpha = 1f
        when (kind) {
            BubbleFlashKind.ERROR -> {
                icon.setImageResource(R.drawable.ic_dictate_overlay_error)
                orb.setMood(DictateAuroraOrbView.Mood.IDLE, host.color(R.color.dictate_overlay_recording))
            }
            BubbleFlashKind.SUCCESS -> {
                icon.setImageResource(R.drawable.ic_dictate_overlay_check)
                orb.setMood(DictateAuroraOrbView.Mood.IDLE, host.color(R.color.dictate_overlay_success))
            }
        }
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) = orb.pushLevel(level)

    override fun destroy() = orb.stop()
}
