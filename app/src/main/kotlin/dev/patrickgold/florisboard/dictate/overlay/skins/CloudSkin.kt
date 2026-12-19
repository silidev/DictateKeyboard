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
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.ui.AudioReactiveCloudOrbView

internal class CloudSkin(private val host: BubbleSkinHost) : BubbleSkin {
    private val context: Context get() = host.context

    private val viewSize = host.sdp(64)
    private val coreSize = host.sdp(48)
    private val idleInset = host.sdp(13)

    override val visualInset: Int = (viewSize - coreSize) / 2

    private val cloud = AudioReactiveCloudOrbView(context)
    private val icon = ImageView(context).apply {
        elevation = host.sdpf(6f)
    }

    override val shapeWidth: Int get() = viewSize
    override val shapeHeight: Int get() = viewSize

    override val root: View = FrameLayout(context).apply {
        // The cloud spans the whole button so it has room to grow while recording; a small glyph
        // overlays it as the idle/terminal affordance (there is no glyph while recording).
        addView(cloud, FrameLayout.LayoutParams(viewSize, viewSize, Gravity.CENTER))
        addView(icon, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
        minimumWidth = viewSize
        minimumHeight = viewSize
    }

    /** Cut from the same sky as the cloud, down to the dark glyph it puts on that surface. */
    override fun sideButtonBackground(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        AudioReactiveCloudOrbView.SURFACE_GRADIENT,
    ).apply { shape = GradientDrawable.OVAL }

    override val sideButtonForeground: Int = CLOUD_GLYPH_COLOR

    override fun applyState(state: DictateController.UiState) {
        when (state) {
            is DictateController.UiState.Recording -> {
                cloud.setPaused(state.paused)
                cloud.setLevel(0f) // the shared level ticker takes over immediately after this state update
                cloud.setMode(AudioReactiveCloudOrbView.Mode.LISTENING)
                icon.visibility = View.INVISIBLE // the growing, turbulent cloud alone signals recording
            }
            is DictateController.UiState.Transcribing,
            is DictateController.UiState.Rewording -> {
                cloud.setPaused(false)
                cloud.setMode(AudioReactiveCloudOrbView.Mode.THINKING)
                icon.visibility = View.INVISIBLE // the cloud draws its own activity spinner
            }
            else -> showIdle()
        }
    }

    override fun showFlash(kind: BubbleFlashKind) {
        // Keep the cloud alive and tint the whole field, so the terminal feedback stays part of the
        // same design instead of swapping in a detached colored circle.
        cloud.setPaused(false)
        when (kind) {
            BubbleFlashKind.ERROR -> {
                cloud.setMode(AudioReactiveCloudOrbView.Mode.ERROR)
                showGlyph(R.drawable.ic_dictate_overlay_error, idleInset, Color.WHITE, 0.95f)
            }
            BubbleFlashKind.SUCCESS -> {
                cloud.setMode(AudioReactiveCloudOrbView.Mode.SUCCESS)
                showGlyph(R.drawable.ic_dictate_overlay_check, idleInset, Color.WHITE, 0.95f)
            }
        }
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) {
        cloud.setLevel(level)
    }

    override fun destroy() {
        cloud.stop()
    }

    // Idle: the cloud itself is the button, with a mic hint so it reads as "tap to dictate".
    private fun showIdle() {
        cloud.setPaused(false)
        cloud.setMode(AudioReactiveCloudOrbView.Mode.IDLE)
        showGlyph(R.drawable.ic_dictate_overlay_mic, idleInset, CLOUD_GLYPH_COLOR, 0.9f)
    }

    private fun showGlyph(resId: Int, inset: Int, tint: Int, alpha: Float) {
        icon.visibility = View.VISIBLE
        icon.setImageResource(resId)
        icon.setPadding(inset, inset, inset, inset)
        icon.imageTintList = ColorStateList.valueOf(tint)
        icon.alpha = alpha
    }

    companion object {
        private const val CLOUD_GLYPH_COLOR = 0xFF343B8F.toInt()
    }
}
