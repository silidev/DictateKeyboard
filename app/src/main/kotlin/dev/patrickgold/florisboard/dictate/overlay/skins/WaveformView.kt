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

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import dev.patrickgold.florisboard.R

/** A small rolling bar waveform fed normalized 0..1 mic levels. */
internal class WaveformView(
    private val host: BubbleSkinHost,
    barCount: Int = DEFAULT_BAR_COUNT,
) : View(host.context) {
    var barColor: Int = host.color(R.color.dictate_overlay_icon)
    private val levels = FloatArray(barCount)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun push(level: Float) {
        for (i in 0 until levels.size - 1) levels[i] = levels[i + 1]
        levels[levels.size - 1] = level.coerceIn(0f, 1f)
        invalidate()
    }

    fun reset() {
        levels.fill(0f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val n = levels.size
        val gap = host.dpf(2f)
        val barW = (width - gap * (n - 1)) / n
        val radius = barW / 2f
        val cy = height / 2f
        val minH = host.dpf(4f)
        val maxH = height - host.dpf(2f)
        paint.color = barColor
        for (i in 0 until n) {
            val h = (minH + levels[i] * (maxH - minH)).coerceIn(minH, height.toFloat())
            val left = i * (barW + gap)
            canvas.drawRoundRect(left, cy - h / 2f, left + barW, cy + h / 2f, radius, radius, paint)
        }
    }

    companion object {
        private const val DEFAULT_BAR_COUNT = 7
    }
}
