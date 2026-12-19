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

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController

internal class OrbSkin(private val host: BubbleSkinHost) : BubbleSkin {
    private val context: Context get() = host.context

    private val viewSize = host.sdp(64)
    // The pill's idle circle is the reference every design matches, so they are all the same object
    // at rest and only their decoration differs.
    private val coreSize = host.sdp(48)
    private val iconInset = host.sdp(11)
    private val coreRadiusPx = coreSize / 2f
    private val minGlowPx = host.sdpf(2f)
    private val maxGlowPx = host.sdpf(8f)

    override val visualInset: Int = (viewSize - coreSize) / 2

    private val glow = GlowView(context)
    private val core = View(context).apply {
        background = host.circle(R.color.dictate_overlay_accent)
        elevation = host.sdpf(6f)
    }
    private val icon = ImageView(context).apply {
        setImageResource(R.drawable.ic_dictate_overlay_mic)
        setPadding(iconInset, iconInset, iconInset, iconInset)
        elevation = host.sdpf(6f)
        imageTintList = ColorStateList.valueOf(host.contrastForeground(host.accentColor))
    }
    private var breatheAnim: ValueAnimator? = null
    private var smoothed = 0f

    override val shapeWidth: Int get() = viewSize
    override val shapeHeight: Int get() = viewSize

    override val root: View = FrameLayout(context).apply {
        addView(glow, FrameLayout.LayoutParams(viewSize, viewSize))
        addView(core, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
        addView(icon, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
    }

    override fun applyState(state: DictateController.UiState) {
        stopBreathe()
        when (state) {
            is DictateController.UiState.Recording -> {
                setCore(R.color.dictate_overlay_recording)
                setGlyph(R.drawable.ic_dictate_overlay_stop)
                glow.glowColor = host.color(R.color.dictate_overlay_recording)
                smoothed = 0f
                setGlow(0f) // the ticker drives it from the live amplitude
            }
            is DictateController.UiState.Transcribing -> {
                setCore(R.color.dictate_overlay_accent)
                setGlyph(R.drawable.ic_dictate_overlay_mic)
                startBreathe(R.color.dictate_overlay_accent)
            }
            is DictateController.UiState.Rewording -> {
                setCore(R.color.dictate_overlay_accent)
                setGlyph(R.drawable.ic_dictate_overlay_mic)
                startBreathe(R.color.dictate_overlay_rewording)
            }
            else -> {
                setCore(R.color.dictate_overlay_accent)
                setGlyph(R.drawable.ic_dictate_overlay_mic)
                setGlow(0f)
            }
        }
    }

    override fun showFlash(kind: BubbleFlashKind) {
        stopBreathe()
        setGlow(0f)
        when (kind) {
            BubbleFlashKind.ERROR -> {
                setCore(R.color.dictate_overlay_recording)
                setGlyph(R.drawable.ic_dictate_overlay_error)
            }
            BubbleFlashKind.SUCCESS -> {
                setCore(R.color.dictate_overlay_success)
                setGlyph(R.drawable.ic_dictate_overlay_check)
            }
        }
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) {
        smoothed += (level - smoothed) * 0.35f
        setGlow(smoothed)
    }

    override fun destroy() {
        stopBreathe()
    }

    private fun setCore(colorRes: Int) {
        core.background = host.circle(colorRes)
        icon.imageTintList = ColorStateList.valueOf(host.contrastForeground(host.color(colorRes)))
    }

    private fun setGlyph(resId: Int) {
        icon.setImageResource(resId)
        icon.alpha = 1f
    }

    /** Drives the glow radius/alpha and a subtle orb scale from a 0..1 level. */
    private fun setGlow(level: Float) {
        val l = level.coerceIn(0f, 1f)
        glow.level = l
        glow.invalidate()
        val s = 1f + l * 0.08f
        core.scaleX = s
        core.scaleY = s
        icon.scaleX = s
        icon.scaleY = s
    }

    private fun startBreathe(colorRes: Int) {
        glow.glowColor = host.color(colorRes)
        breatheAnim?.cancel()
        breatheAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1100
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { setGlow(0.2f + 0.5f * (it.animatedValue as Float)) }
            start()
        }
    }

    private fun stopBreathe() {
        breatheAnim?.cancel()
        breatheAnim = null
    }

    private inner class GlowView(context: Context) : View(context) {
        var glowColor: Int = host.color(R.color.dictate_overlay_accent)
        var level: Float = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            if (level <= 0.01f || width == 0) return
            val cx = width / 2f
            val cy = height / 2f
            val glowR = coreRadiusPx + minGlowPx + level * maxGlowPx
            if (glowR <= coreRadiusPx) return
            val inner = (coreRadiusPx / glowR).coerceIn(0f, 0.95f)
            val a = (50 + level * 150f).toInt().coerceIn(0, 255)
            val rgb = glowColor and 0x00FFFFFF
            val cIn = rgb or (a shl 24)
            paint.shader = RadialGradient(
                cx, cy, glowR,
                intArrayOf(cIn, cIn, rgb),
                floatArrayOf(0f, inner, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, glowR, paint)
        }
    }
}
