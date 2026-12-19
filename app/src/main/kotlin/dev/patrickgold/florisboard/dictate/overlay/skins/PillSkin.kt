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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController

internal class PillSkin(private val host: BubbleSkinHost) : BubbleSkin {
    private val context: Context get() = host.context

    // Match the ring design's overall footprint, scaled by the chosen size.
    private val pillHeight = host.sdp(48)
    private val iconSize = host.sdp(24)
    private val pad = host.sdp(12)
    private val timerWidth = host.sdp(48)
    private val waveWidth = host.sdp(48)
    // The row reads icon, waveform, timer outwards from the button (#399): the waveform is what the
    // button is doing, so it belongs against it, and the elapsed time is the piece you glance at.
    private val waveMarginStart = host.sdp(8)
    private val waveMarginEnd = host.sdp(8)
    private val timerMarginEnd = host.sdp(2)
    // What the opened pill measures, from the same values the layout below is built with — keep the
    // two in step. Pinning to this is what stops the timer from ever resizing the overlay window.
    private val expandedContentWidth =
        waveMarginStart + waveWidth + waveMarginEnd + timerWidth + timerMarginEnd

    private val bg = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = pillHeight / 2f
        setColor(host.color(R.color.dictate_overlay_accent))
    }
    private val icon = ImageView(context).apply {
        setImageResource(R.drawable.ic_dictate_overlay_mic)
        imageTintList = ColorStateList.valueOf(host.contrastForeground(host.accentColor))
    }
    private val timer = TextView(context).apply {
        setTextColor(host.color(R.color.dictate_overlay_icon))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, host.sdpf(14f))
        // Tabular figures and an exact width: the reserved minimum from #231 held the ordinary values
        // steady, but anything wider than it still grew the pill, so the width is fixed outright (#253).
        fontFeatureSettings = "tnum"
        isSingleLine = true
        gravity = Gravity.CENTER
        // The pill mirrors itself when it is parked at the right edge (see [onAnchorSideChanged]), and
        // that flips the paragraph direction of everything inside it. An elapsed time is not a
        // sentence — it reads the same way round wherever the bubble sits.
        textDirection = View.TEXT_DIRECTION_LTR
    }
    // Thinner bars: more bars across a similar width than the ring's waveform.
    private val wave = WaveformView(host, barCount = 13)

    // The timer + waveform live in this container, which grows from 0 width (circle) to its content
    // width (pill) when recording starts, so the circle→pill transition animates instead of jumping.
    private val expand = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        visibility = View.GONE
        addView(wave, LinearLayout.LayoutParams(waveWidth, host.sdp(20)).apply {
            marginStart = waveMarginStart
            marginEnd = waveMarginEnd
        })
        addView(timer, LinearLayout.LayoutParams(
            timerWidth,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = timerMarginEnd })
    }

    private var spinAnim: ValueAnimator? = null
    private var expandAnim: ValueAnimator? = null
    private var displayedSecond = -1L

    /** Which way the row currently runs, or null before the side has ever been told. */
    private var mirrored: Boolean? = null

    /** Whether the pill has been told to open: what [shapeWidth] answers for, even mid-animation. */
    private var settledExpanded = false

    override val shapeWidth: Int
        get() = if (settledExpanded) pillHeight + expandedContentWidth else pillHeight
    override val shapeHeight: Int = pillHeight
    override val canvasOverhang: Int = expandedContentWidth

    /** The pill itself: the button, and the waveform and timer that unfold from it. */
    private val row: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = bg
        elevation = host.sdpf(6f)
        minimumHeight = pillHeight
        minimumWidth = pillHeight
        setPadding(pad, 0, pad, 0)
        addView(icon, LinearLayout.LayoutParams(iconSize, iconSize))
        addView(expand, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /**
     * The canvas the pill opens inside: the open pill's width and the same again on the far side,
     * with the button in the middle, so the window never has to change size or position while the
     * row grows away from the wall. [onAnchorSideChanged] pins the row to one end of it.
     */
    override val root: View = FrameLayout(context).apply {
        minimumWidth = pillHeight + 2 * expandedContentWidth
        minimumHeight = pillHeight
        clipChildren = false
        clipToPadding = false
        // The window's surface is padded for the *root's* shadow (ViewRootImpl sizes the surface
        // insets from the root's Z). The canvas has no outline and casts none; this only keeps the
        // room the row's shadow needs.
        elevation = host.sdpf(6f)
        addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, pillHeight))
    }

    /**
     * Keeps the button under the finger that tapped it, whichever side of the screen it is on (#399).
     */
    @SuppressLint("RtlHardcoded")
    override fun onAnchorSideChanged(onRight: Boolean) {
        if (mirrored == onRight) return
        mirrored = onRight
        row.layoutDirection = if (onRight) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        // The button sits in the middle of the canvas whichever way round: the row is pinned to the
        // wall-side end with the far side's room left as a margin, and grows inwards from there.
        row.layoutParams = (row.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = (if (onRight) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
            leftMargin = if (onRight) 0 else expandedContentWidth
            rightMargin = if (onRight) expandedContentWidth else 0
        }
    }

    override fun applyState(state: DictateController.UiState) {
        stopSpin()
        when (state) {
            is DictateController.UiState.Recording -> {
                setColor(R.color.dictate_overlay_recording)
                icon.alpha = 1f
                icon.rotation = 0f
                icon.setImageResource(R.drawable.ic_dictate_overlay_stop)
                wave.reset()
                timer.text = formatElapsed(0)
                displayedSecond = 0L
                setExpanded(true)
            }
            is DictateController.UiState.Transcribing -> busySpinner(R.color.dictate_overlay_accent)
            is DictateController.UiState.Rewording -> busySpinner(R.color.dictate_overlay_rewording)
            else -> {
                setColor(R.color.dictate_overlay_accent)
                icon.alpha = 1f
                icon.rotation = 0f
                icon.setImageResource(R.drawable.ic_dictate_overlay_mic)
                setExpanded(false)
            }
        }
    }

    override fun showFlash(kind: BubbleFlashKind) {
        stopSpin()
        icon.alpha = 1f
        icon.rotation = 0f
        setExpanded(false)
        when (kind) {
            BubbleFlashKind.ERROR -> {
                setColor(R.color.dictate_overlay_recording)
                icon.setImageResource(R.drawable.ic_dictate_overlay_error)
            }
            BubbleFlashKind.SUCCESS -> {
                setColor(R.color.dictate_overlay_success)
                icon.setImageResource(R.drawable.ic_dictate_overlay_check)
            }
        }
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) {
        wave.push(level)
        // The tick arrives with the audio level, twenty times a second; the label changes once.
        val second = elapsedMs / 1000L
        if (second != displayedSecond) {
            displayedSecond = second
            timer.text = formatElapsed(elapsedMs)
        }
    }

    override fun destroy() {
        stopSpin()
        expandAnim?.cancel()
    }

    private fun busySpinner(colorRes: Int) {
        setColor(colorRes)
        setExpanded(false)
        icon.alpha = 1f
        icon.setImageResource(R.drawable.ic_dictate_overlay_spinner)
        spinAnim?.cancel()
        spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { icon.rotation = it.animatedValue as Float }
            start()
        }
    }

    /** Animates the expand container open (pill) or closed (circle). */
    private fun setExpanded(expanded: Boolean) {
        settledExpanded = expanded
        expandAnim?.cancel()
        if (expanded) {
            expand.visibility = View.VISIBLE
            val target = expandedContentWidth
            expandAnim = ValueAnimator.ofInt(expand.width, target).apply {
                duration = 240
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val w = it.animatedValue as Int
                    setExpandWidth(w)
                    expand.alpha = if (target > 0) (w.toFloat() / target).coerceIn(0f, 1f) else 1f
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        // Stays at the exact width. Handing it back to WRAP_CONTENT was the opening the
                        // timer could still grow through, once its text outran the reserved minimum.
                        setExpandWidth(target)
                        expand.alpha = 1f
                    }
                })
                start()
            }
        } else {
            val start = if (expand.width > 0) expand.width else 0
            if (start == 0 || expand.visibility != View.VISIBLE) {
                setExpandWidth(0)
                expand.visibility = View.GONE
                return
            }
            expandAnim = ValueAnimator.ofInt(start, 0).apply {
                duration = 200
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val w = it.animatedValue as Int
                    setExpandWidth(w)
                    expand.alpha = (w.toFloat() / start).coerceIn(0f, 1f)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        expand.visibility = View.GONE
                    }
                })
                start()
            }
        }
    }

    private fun setExpandWidth(w: Int) {
        val lp = expand.layoutParams
        lp.width = w
        expand.layoutParams = lp
    }

    private fun stopSpin() {
        spinAnim?.cancel()
        spinAnim = null
        icon.rotation = 0f
    }

    private fun setColor(colorRes: Int) {
        bg.setColor(host.color(colorRes))
        val fg = host.contrastForeground(host.color(colorRes))
        icon.imageTintList = ColorStateList.valueOf(fg)
        timer.setTextColor(fg)
    }

    private fun formatElapsed(ms: Long): String {
        val totalSec = (ms / 1000).toInt()
        return "%d:%02d".format(totalSec / 60, totalSec % 60)
    }
}
