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
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController

private enum class RingMode { SOLID, SPIN, PULSE }

internal class RingSkin(private val host: BubbleSkinHost) : BubbleSkin {
    private val context: Context get() = host.context

    // Filled core with the ring set a touch outside it: a small transparent gap so the ring reads as a
    // ring, but not so wide that it looks detached (a middle ground between the two earlier extremes).
    private val viewSize = host.sdp(64)
    private val coreSize = host.sdp(40)
    private val iconInset = host.sdp(10)
    private val ringStrokePx = host.sdpf(3f)
    private val ringRadiusPx = host.sdpf(25f)

    /** The ring spans 50dp of the 64dp window; the rest is room for its glow. */
    override val visualInset: Int = (viewSize - host.sdp(50)) / 2

    private val ring = RingView(context)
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
    private val wave = WaveformView(host).apply {
        visibility = View.GONE
        elevation = host.sdpf(6f)
    }
    private var ringAnim: ValueAnimator? = null

    override val shapeWidth: Int get() = viewSize
    override val shapeHeight: Int get() = viewSize

    override val root: View = FrameLayout(context).apply {
        addView(ring, FrameLayout.LayoutParams(viewSize, viewSize))
        addView(core, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
        addView(icon, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
        addView(wave, FrameLayout.LayoutParams(host.sdp(24), host.sdp(16), Gravity.CENTER))
    }

    override fun applyState(state: DictateController.UiState) {
        when (state) {
            is DictateController.UiState.Recording -> {
                setCore(R.color.dictate_overlay_recording)
                showWave(true)
                pulseRing(R.color.dictate_overlay_recording)
            }
            is DictateController.UiState.Transcribing -> {
                setCore(R.color.dictate_overlay_accent)
                showGlyph(R.drawable.ic_dictate_overlay_mic)
                spinRing(R.color.dictate_overlay_accent)
            }
            is DictateController.UiState.Rewording -> {
                setCore(R.color.dictate_overlay_accent)
                showGlyph(R.drawable.ic_dictate_overlay_mic)
                spinRing(R.color.dictate_overlay_rewording)
            }
            else -> {
                setCore(R.color.dictate_overlay_accent)
                showGlyph(R.drawable.ic_dictate_overlay_mic)
                setSolidRing(R.color.dictate_overlay_accent)
            }
        }
    }

    override fun showFlash(kind: BubbleFlashKind) {
        when (kind) {
            BubbleFlashKind.ERROR -> {
                setCore(R.color.dictate_overlay_recording)
                showGlyph(R.drawable.ic_dictate_overlay_error)
                setSolidRing(R.color.dictate_overlay_recording)
            }
            BubbleFlashKind.SUCCESS -> {
                setCore(R.color.dictate_overlay_success)
                showGlyph(R.drawable.ic_dictate_overlay_check)
                setSolidRing(R.color.dictate_overlay_success)
            }
        }
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) {
        wave.push(level)
    }

    override fun destroy() {
        ringAnim?.cancel()
        ringAnim = null
    }

    private fun setCore(colorRes: Int) {
        core.background = host.circle(colorRes)
        icon.imageTintList = ColorStateList.valueOf(host.contrastForeground(host.color(colorRes)))
    }

    private fun showGlyph(resId: Int) {
        icon.setImageResource(resId)
        icon.alpha = 1f
        icon.visibility = View.VISIBLE
        wave.visibility = View.GONE
    }

    private fun showWave(show: Boolean) {
        wave.visibility = if (show) View.VISIBLE else View.GONE
        icon.visibility = if (show) View.GONE else View.VISIBLE
        if (show) wave.reset()
    }

    private fun setSolidRing(colorRes: Int) {
        ringAnim?.cancel()
        ringAnim = null
        ring.ringColor = host.color(colorRes)
        ring.mode = RingMode.SOLID
        ring.invalidate()
    }

    private fun spinRing(colorRes: Int) {
        ring.ringColor = host.color(colorRes)
        ring.mode = RingMode.SPIN
        ringAnim?.cancel()
        ringAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener {
                ring.spinDeg = it.animatedValue as Float
                ring.invalidate()
            }
            start()
        }
    }

    private fun pulseRing(colorRes: Int) {
        ring.ringColor = host.color(colorRes)
        ring.mode = RingMode.PULSE
        ringAnim?.cancel()
        ringAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 480
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                ring.pulse = it.animatedValue as Float
                ring.invalidate()
            }
            start()
        }
    }

    private inner class RingView(context: Context) : View(context) {
        var ringColor: Int = host.color(R.color.dictate_overlay_accent)
        var mode: RingMode = RingMode.SOLID
        var spinDeg: Float = 0f
        var pulse: Float = 0f

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val oval = RectF()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = ringRadiusPx
            paint.color = ringColor
            paint.alpha = 255
            paint.strokeWidth = ringStrokePx
            when (mode) {
                RingMode.SOLID -> canvas.drawCircle(cx, cy, r, paint)
                RingMode.SPIN -> {
                    oval.set(cx - r, cy - r, cx + r, cy + r)
                    canvas.drawArc(oval, spinDeg, 270f, false, paint)
                }
                RingMode.PULSE -> {
                    // A strong heartbeat: the ring grows and thickens and brightens with the pulse.
                    paint.strokeWidth = ringStrokePx + pulse * host.sdpf(4f)
                    paint.alpha = (170 + pulse * 85f).toInt().coerceIn(0, 255)
                    canvas.drawCircle(cx, cy, r + pulse * host.sdpf(3f), paint)
                }
            }
        }
    }
}
