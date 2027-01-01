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
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.ui.DictateCompactBarModel

/**
 * HandyASR-inspired single-row compact floating bar (`1-Zeilen-Kompakt`):
 * - Idle: compact circular mic button (same footprint as [PillSkin] at rest).
 * - Recording / Paused: flat rounded pill with live horizontal dB meter with peak-hold
 *   (or amber "Paused" label) + tabular `m:ss` timer, and inline Pause / Transcribe / Stop.
 *   Tapping the meter/timer area stops the recording and presses Enter after insertion.
 * - Transcribing / Rewording: compact working pill with spinner, Mic button (disables auto-submit,
 *   inserts the previous transcript in the background, and immediately starts a new recording),
 *   Enter toggle button (Enter icon when inactive, crossed-out Enter icon when auto-submit is active),
 *   and red X Abort.
 */
internal class HandyCompactBarSkin(
    private val host: BubbleSkinHost,
    private val actions: BubbleBarActions,
) : BubbleSkin {
    private enum class Mode { IDLE, RECORDING, WORKING, FLASH }

    private val context: Context get() = host.context
    private val screenWidthPx: Int get() = context.resources.displayMetrics.widthPixels

    private val idleSize = host.sdp(48)
    private val barHeight = host.sdp(60)
    private val btnSize = host.sdp(48)
    private val btnPad = host.sdp(10)
    private val btnGap = host.sdp(4)
    private val horizontalPad = host.sdp(6)

    private val maxBarWidth: Int
        get() = host.sdp(216).coerceAtMost((screenWidthPx - host.dp(16)).coerceAtLeast(idleSize * 3))
    private val workingBarWidth: Int
        get() = host.sdp(216).coerceAtMost(maxBarWidth)

    override val ownsInlineControls: Boolean = true
    override val shapeHeight: Int = barHeight
    override val canvasOverhang: Int get() = (maxBarWidth - idleSize).coerceAtLeast(0)
    override val canvasWidth: Int get() = idleSize + 2 * canvasOverhang
    override val shapeWidth: Int
        get() = when {
            minimized && (mode == Mode.RECORDING || mode == Mode.WORKING) -> idleSize
            mode == Mode.IDLE || mode == Mode.FLASH -> idleSize
            mode == Mode.RECORDING -> maxBarWidth
            else -> workingBarWidth
        }

    private var mode = Mode.IDLE
    private var mirrored: Boolean? = null
    private var segmented = false
    private var inFlightSegments = 0
    private var autoSplitEnabled = false
    private var minimized = false
    private var lastAppliedUiState: DictateController.UiState = DictateController.UiState.Idle
    private var pendingSendEnter = false
    private var editableFocused = true
    private var lastElapsedMs = 0L
    private var displayedSecond = -1L
    private var spinAnim: ValueAnimator? = null
    private var partialSpinAnim: ValueAnimator? = null

    private val isDarkTheme: Boolean
        get() = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val surfaceColor: Int
        get() = if (isDarkTheme) 0xF5161D24.toInt() else 0xF7FFFFFF.toInt()
    private val borderColor: Int
        get() = if (isDarkTheme) 0x24FFFFFF else 0x200F172A
    private val primaryTextColor: Int
        get() = if (isDarkTheme) 0xFFEEF3F7.toInt() else 0xFF141C24.toInt()
    private val mutedTextColor: Int
        get() = if (isDarkTheme) 0xFF8B9BB0.toInt() else 0xFF5C6B7A.toInt()
    private val btnSurfaceColor: Int
        get() = if (isDarkTheme) 0xFF222C36.toInt() else 0xFFF1F5F9.toInt()
    private val pausedAmberColor = 0xFFF59E0B.toInt()

    private val bg = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = barHeight / 2f
        setColor(host.accentColor)
    }

    // Idle / flash icon
    private val idleIcon = ImageView(context).apply {
        setImageResource(R.drawable.ic_dictate_overlay_mic)
        imageTintList = ColorStateList.valueOf(host.contrastForeground(host.accentColor))
    }

    // Inline buttons
    private val pauseBtn = makeRoundButton(R.drawable.ic_dictate_overlay_pause, primaryTextColor)
    private val sendBtn = ImageView(context).apply {
        setImageResource(R.drawable.ic_dictate_overlay_transcribe)
        imageTintList = ColorStateList.valueOf(host.accentColor)
        setPadding(btnPad, btnPad, btnPad, btnPad)
    }
    private val autoSplitBadge = TextView(context).apply {
        text = "A"
        setTextColor(host.contrastForeground(host.accentColor))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, host.sdpf(8.5f))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(host.accentColor)
        }
        visibility = View.GONE
    }
    private val sendBtnContainer = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(btnSurfaceColor)
            setStroke(host.dp(1).coerceAtLeast(1), borderColor)
        }
        addView(sendBtn, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ))
        addView(autoSplitBadge, FrameLayout.LayoutParams(host.sdp(14), host.sdp(14), Gravity.TOP or Gravity.END))
    }
    private val stopBtn = makeRoundButton(R.drawable.ic_dictate_overlay_stop, primaryTextColor)
    private val recordAgainBtn = makeRoundButton(R.drawable.ic_dictate_overlay_mic, host.accentColor)
    private val enterBtn = makeRoundButton(R.drawable.ic_dictate_overlay_enter, primaryTextColor)
    private val abortBtn = makeRoundButton(
        R.drawable.ic_dictate_overlay_close,
        host.color(R.color.dictate_overlay_recording),
    )

    // Center meter + timer column
    private val meterView = DbLevelMeterView(context)
    private val pausedLabel = TextView(context).apply {
        text = context.getString(R.string.dictate__overlay_paused)
        setTextColor(pausedAmberColor)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, host.sdpf(9.5f))
        gravity = Gravity.CENTER
        isSingleLine = true
        visibility = View.GONE
    }
    private val timerText = TextView(context).apply {
        setTextColor(mutedTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, host.sdpf(10.5f))
        fontFeatureSettings = "tnum"
        gravity = Gravity.CENTER
        isSingleLine = true
        textDirection = View.TEXT_DIRECTION_LTR
        text = formatElapsed(0)
    }
    private val centerCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(meterView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            host.sdp(14),
        ))
        addView(pausedLabel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            host.sdp(14),
        ))
        addView(timerText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = host.sdp(2) })
    }

    // Working spinner + label
    private val workSpinner = ImageView(context).apply {
        setImageResource(R.drawable.ic_dictate_overlay_spinner)
        imageTintList = ColorStateList.valueOf(host.accentColor)
        visibility = View.GONE
    }
    private val workSpinnerSlot = FrameLayout(context).apply {
        visibility = View.GONE
        addView(workSpinner, FrameLayout.LayoutParams(host.sdp(22), host.sdp(22), Gravity.CENTER))
    }
    private val workLabel = TextView(context).apply {
        setTextColor(primaryTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, host.sdpf(12.5f))
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }

    private val barRow: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = bg
        elevation = host.sdpf(6f)
        minimumHeight = barHeight
        minimumWidth = idleSize
        setPadding(host.sdp(12), 0, host.sdp(12), 0)

        addView(idleIcon, LinearLayout.LayoutParams(host.sdp(24), host.sdp(24)))
        addView(centerCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = host.sdp(4)
            marginEnd = host.sdp(6)
        })
        addView(workSpinnerSlot, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = host.sdp(2)
            marginEnd = host.sdp(4)
        })
        addView(workLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = host.sdp(4)
        })
        addView(pauseBtn, btnLp(marginEnd = btnGap))
        addView(sendBtnContainer, btnLp(marginEnd = btnGap))
        addView(stopBtn, btnLp(marginEnd = 0))
        addView(recordAgainBtn, btnLp(marginEnd = btnGap))
        addView(enterBtn, btnLp(marginEnd = btnGap))
        addView(abortBtn, btnLp(marginEnd = 0))
    }

    override val root: View = FrameLayout(context).apply {
        minimumWidth = idleSize + 2 * canvasOverhang
        minimumHeight = barHeight
        clipChildren = false
        clipToPadding = false
        elevation = host.sdpf(6f)
        addView(barRow, FrameLayout.LayoutParams(idleSize, barHeight))
    }

    @SuppressLint("RtlHardcoded")
    override fun onAnchorSideChanged(onRight: Boolean) {
        if (mirrored == onRight) return
        mirrored = onRight
        val overhang = canvasOverhang
        barRow.layoutParams = (barRow.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = (if (onRight) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL
            leftMargin = if (onRight) 0 else overhang
            rightMargin = if (onRight) overhang else 0
        }
    }

    override fun applyState(state: DictateController.UiState) {
        lastAppliedUiState = state
        stopSpin()
        when (state) {
            is DictateController.UiState.Recording -> {
                mode = Mode.RECORDING
                if (state.accumulatedMs == 0L && !state.paused) {
                    meterView.reset()
                    lastElapsedMs = 0L
                    displayedSecond = 0L
                }
                if (minimized) {
                    showMinimizedRestoreButton()
                    return
                }
                applyBarStyle(active = true)
                idleIcon.visibility = View.GONE
                centerCol.visibility = View.VISIBLE
                workSpinnerSlot.visibility = View.GONE
                workSpinner.visibility = View.GONE
                workLabel.visibility = View.GONE
                pauseBtn.visibility = View.VISIBLE
                sendBtnContainer.visibility = View.VISIBLE
                updateSendOrMinimizeButton()
                stopBtn.visibility = View.VISIBLE
                recordAgainBtn.visibility = View.GONE
                enterBtn.visibility = View.GONE
                abortBtn.visibility = View.GONE

                if (state.paused) {
                    meterView.visibility = View.GONE
                    pausedLabel.visibility = View.VISIBLE
                    pauseBtn.setImageResource(DictateCompactBarModel.pauseIconRes(paused = true))
                    styleRoundButton(pauseBtn, pausedAmberColor, ColorUtils.setAlphaComponent(pausedAmberColor, 40))
                } else {
                    pausedLabel.visibility = View.GONE
                    meterView.visibility = View.VISIBLE
                    pauseBtn.setImageResource(DictateCompactBarModel.pauseIconRes(paused = false))
                    styleRoundButton(pauseBtn, primaryTextColor, btnSurfaceColor)
                }
                refreshTimerDisplay()
                updateBarSize(maxBarWidth)
            }
            is DictateController.UiState.Transcribing -> {
                mode = Mode.WORKING
                if (minimized) showMinimizedRestoreButton() else showWorking(R.string.dictate__overlay_transcribing)
            }
            is DictateController.UiState.Rewording -> {
                mode = Mode.WORKING
                if (minimized) showMinimizedRestoreButton() else showWorking(R.string.dictate__overlay_rewording)
            }
            else -> {
                minimized = false
                mode = Mode.IDLE
                stopPartialSpin()
                applyBarStyle(active = false, circleColor = host.accentColor)
                showSingleCircleIcon(R.drawable.ic_dictate_overlay_mic, host.accentColor)
            }
        }
    }

    override fun showFlash(kind: BubbleFlashKind) {
        mode = Mode.FLASH
        stopSpin()
        stopPartialSpin()
        val (colorRes, iconRes) = when (kind) {
            BubbleFlashKind.ERROR -> R.color.dictate_overlay_recording to R.drawable.ic_dictate_overlay_error
            BubbleFlashKind.SUCCESS -> R.color.dictate_overlay_success to R.drawable.ic_dictate_overlay_check
        }
        val c = host.color(colorRes)
        applyBarStyle(active = false, circleColor = c)
        showSingleCircleIcon(iconRes, c)
    }

    override fun onRecordingTick(level: Float, elapsedMs: Long) {
        meterView.push(level)
        lastElapsedMs = elapsedMs
        val sec = elapsedMs / 1000L
        if (sec != displayedSecond) {
            displayedSecond = sec
            refreshTimerDisplay()
        }
    }

    override fun onSegmentedChanged(segmented: Boolean, inFlight: Int) {
        this.segmented = segmented
        this.inFlightSegments = inFlight
        if (inFlight > 0 && !autoSplitEnabled) {
            startPartialSpin()
        } else {
            stopPartialSpin()
        }
    }

    override fun onPendingSendEnterChanged(pending: Boolean) {
        pendingSendEnter = pending
        updateEnterButtonStyle()
    }

    override fun onAutoSplitChanged(enabled: Boolean) {
        autoSplitEnabled = enabled
        updateSendOrMinimizeButton()
    }

    override fun onMinimizedChanged(minimized: Boolean) {
        if (this.minimized == minimized) return
        this.minimized = minimized
        if (minimized && (mode == Mode.RECORDING || mode == Mode.WORKING)) {
            showMinimizedRestoreButton()
        } else {
            applyState(lastAppliedUiState)
        }
    }

    private fun updateSendOrMinimizeButton() {
        if (autoSplitEnabled) {
            stopPartialSpin()
            sendBtn.setImageResource(R.drawable.ic_dictate_overlay_minimize)
            sendBtn.imageTintList = ColorStateList.valueOf(primaryTextColor)
            autoSplitBadge.visibility = View.GONE
        } else {
            sendBtn.setImageResource(R.drawable.ic_dictate_overlay_transcribe)
            sendBtn.imageTintList = ColorStateList.valueOf(host.accentColor)
            autoSplitBadge.visibility = View.GONE
            if (inFlightSegments > 0) startPartialSpin()
        }
    }

    private fun showMinimizedRestoreButton() {
        stopSpin()
        stopPartialSpin()
        val isRecording = mode == Mode.RECORDING
        val isPaused = (lastAppliedUiState as? DictateController.UiState.Recording)?.paused == true
        val circleColor = when {
            isRecording && isPaused -> pausedAmberColor
            isRecording -> host.color(R.color.dictate_overlay_recording)
            else -> host.accentColor
        }
        val iconRes = if (isRecording) {
            DictateCompactBarModel.pauseIconRes(paused = isPaused)
        } else {
            R.drawable.ic_dictate_overlay_restore
        }
        applyBarStyle(active = false, circleColor = circleColor)
        showSingleCircleIcon(iconRes, circleColor)
    }

    override fun onEditableFocusChanged(focused: Boolean) {
        if (editableFocused == focused) return
        editableFocused = focused
        if (mode == Mode.RECORDING) {
            applyBarStyle(active = true)
            refreshTimerDisplay()
        }
    }

    private fun refreshTimerDisplay() {
        val warn = shouldWarnNoFocus(mode == Mode.RECORDING, editableFocused)
        timerText.text = formatTimerText(lastElapsedMs, warn)
        timerText.setTextColor(if (warn) pausedAmberColor else mutedTextColor)
    }

    override fun onTapAt(localX: Float, localY: Float): Boolean {
        if (mode == Mode.IDLE || mode == Mode.FLASH) return false
        if (minimized) {
            if (mode == Mode.RECORDING) {
                actions.togglePause()
            } else {
                actions.setMinimized(false)
            }
            return true
        }
        val rowW = barRow.width
        if (rowW <= 0 || shapeWidth <= 0) return true
        val mappedX = localX * (rowW.toFloat() / shapeWidth.toFloat())
        val rowH = barRow.height.takeIf { it > 0 } ?: shapeHeight
        val slop = host.dp(4)

        fun visibleBounds(v: View): RectBounds? =
            if (v.visibility == View.VISIBLE) RectBounds(v.left, v.top, v.right, v.bottom) else null

        when (
            resolveTap(
                mappedX = mappedX,
                localY = localY,
                slop = slop,
                barHeight = rowH,
                pauseBounds = visibleBounds(pauseBtn),
                sendBounds = visibleBounds(sendBtnContainer),
                stopBounds = visibleBounds(stopBtn),
                recordAgainBounds = visibleBounds(recordAgainBtn),
                enterBounds = visibleBounds(enterBtn),
                abortBounds = visibleBounds(abortBtn),
                meterColBounds = visibleBounds(centerCol),
            )
        ) {
            TapTarget.PAUSE -> actions.togglePause()
            TapTarget.SEND -> if (autoSplitEnabled) actions.setMinimized(true) else actions.flushSegment()
            TapTarget.STOP -> actions.stopRecording()
            TapTarget.STOP_AND_ENTER -> actions.stopRecordingAndEnter()
            TapTarget.RECORD_AGAIN -> actions.startRecordingWhileTranscribing()
            TapTarget.ENTER -> actions.togglePendingSendEnter()
            TapTarget.ABORT -> actions.cancelRecording()
            TapTarget.NONE -> Unit
        }
        return true
    }

    internal data class RectBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    internal enum class TapTarget { PAUSE, SEND, STOP, STOP_AND_ENTER, RECORD_AGAIN, ENTER, ABORT, NONE }

    internal enum class EnterButtonIcon { ENTER, ENTER_OFF }

    companion object {
        internal fun shouldWarnNoFocus(isRecording: Boolean, editableFocused: Boolean): Boolean =
            isRecording && !editableFocused

        internal fun formatElapsed(ms: Long): String = DictateCompactBarModel.formatElapsed(ms)

        internal fun formatTimerText(elapsedMs: Long, warnNoFocus: Boolean): String =
            DictateCompactBarModel.formatTimerText(elapsedMs, warnNoFocus)

        internal fun enterIconFor(pendingSendEnter: Boolean): EnterButtonIcon =
            if (pendingSendEnter) EnterButtonIcon.ENTER_OFF else EnterButtonIcon.ENTER
        internal fun resolveTap(
            mappedX: Float,
            localY: Float,
            slop: Int,
            barHeight: Int,
            pauseBounds: RectBounds?,
            sendBounds: RectBounds?,
            stopBounds: RectBounds?,
            recordAgainBounds: RectBounds? = null,
            enterBounds: RectBounds? = null,
            abortBounds: RectBounds?,
            meterColBounds: RectBounds?,
        ): TapTarget {
            fun hits(b: RectBounds?): Boolean =
                b != null && mappedX >= (b.left - slop) && mappedX <= (b.right + slop) &&
                    localY >= (b.top - slop) && localY <= (b.bottom + slop)

            return when {
                hits(pauseBounds) -> TapTarget.PAUSE
                hits(sendBounds) -> TapTarget.SEND
                hits(stopBounds) -> TapTarget.STOP
                hits(recordAgainBounds) -> TapTarget.RECORD_AGAIN
                hits(enterBounds) -> TapTarget.ENTER
                hits(abortBounds) -> TapTarget.ABORT
                meterColBounds != null && mappedX >= 0f && mappedX <= (meterColBounds.right + slop) &&
                    localY >= 0f && localY <= barHeight.toFloat() -> TapTarget.STOP_AND_ENTER
                else -> TapTarget.NONE
            }
        }
    }

    override fun destroy() {
        stopSpin()
        stopPartialSpin()
    }

    private fun showWorking(labelRes: Int) {
        mode = Mode.WORKING
        stopPartialSpin()
        applyBarStyle(active = true)
        idleIcon.visibility = View.GONE
        centerCol.visibility = View.GONE
        pauseBtn.visibility = View.GONE
        sendBtnContainer.visibility = View.GONE
        stopBtn.visibility = View.GONE
        workSpinnerSlot.visibility = View.VISIBLE
        workSpinner.visibility = View.VISIBLE
        workLabel.visibility = View.GONE
        workLabel.text = context.getString(labelRes)
        recordAgainBtn.visibility = View.VISIBLE
        enterBtn.visibility = View.VISIBLE
        updateEnterButtonStyle()
        abortBtn.visibility = View.VISIBLE
        updateBarSize(workingBarWidth)
        startSpin()
    }

    private fun showSingleCircleIcon(resId: Int, bgColor: Int) {
        centerCol.visibility = View.GONE
        workSpinnerSlot.visibility = View.GONE
        workSpinner.visibility = View.GONE
        workLabel.visibility = View.GONE
        pauseBtn.visibility = View.GONE
        sendBtnContainer.visibility = View.GONE
        stopBtn.visibility = View.GONE
        recordAgainBtn.visibility = View.GONE
        enterBtn.visibility = View.GONE
        abortBtn.visibility = View.GONE
        idleIcon.visibility = View.VISIBLE
        idleIcon.setImageResource(resId)
        idleIcon.imageTintList = ColorStateList.valueOf(host.contrastForeground(bgColor))
        updateBarSize(idleSize)
    }

    private fun applyBarStyle(active: Boolean, circleColor: Int = host.accentColor) {
        if (active) {
            val warn = shouldWarnNoFocus(mode == Mode.RECORDING, editableFocused)
            bg.setColor(surfaceColor)
            bg.setStroke(
                if (warn) host.dp(2).coerceAtLeast(2) else host.dp(1).coerceAtLeast(1),
                if (warn) pausedAmberColor else borderColor,
            )
            barRow.setPadding(horizontalPad, 0, horizontalPad, 0)
        } else {
            bg.setColor(circleColor)
            bg.setStroke(0, Color.TRANSPARENT)
            barRow.setPadding(host.sdp(12), 0, host.sdp(12), 0)
        }
    }

    private fun updateBarSize(width: Int) {
        val height = if (minimized || mode == Mode.IDLE || mode == Mode.FLASH) idleSize else barHeight
        val lp = barRow.layoutParams
        lp.width = width
        lp.height = height
        barRow.layoutParams = lp
    }

    private fun makeRoundButton(iconRes: Int, tint: Int): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        setPadding(btnPad, btnPad, btnPad, btnPad)
        styleRoundButton(this, tint, btnSurfaceColor)
    }

    private fun updateEnterButtonStyle() {
        enterBtn.setImageResource(DictateCompactBarModel.enterIconRes(pendingSendEnter))
        if (pendingSendEnter) {
            styleRoundButton(enterBtn, host.accentColor, ColorUtils.setAlphaComponent(host.accentColor, 40))
        } else {
            styleRoundButton(enterBtn, primaryTextColor, btnSurfaceColor)
        }
    }

    private fun styleRoundButton(btn: ImageView, tint: Int, fill: Int) {
        btn.imageTintList = ColorStateList.valueOf(tint)
        btn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(host.dp(1).coerceAtLeast(1), borderColor)
        }
    }

    private fun btnLp(marginEnd: Int) = LinearLayout.LayoutParams(btnSize, btnSize).apply {
        this.marginEnd = marginEnd
    }

    private fun startSpin() {
        spinAnim?.cancel()
        spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 900
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { workSpinner.rotation = it.animatedValue as Float }
            start()
        }
    }

    private fun stopSpin() {
        spinAnim?.cancel()
        spinAnim = null
        workSpinner.rotation = 0f
    }

    private fun startPartialSpin() {
        sendBtn.setImageResource(R.drawable.ic_dictate_overlay_spinner)
        if (partialSpinAnim?.isRunning == true) return
        partialSpinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 800
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { sendBtn.rotation = it.animatedValue as Float }
            start()
        }
    }

    private fun stopPartialSpin() {
        partialSpinAnim?.cancel()
        partialSpinAnim = null
        sendBtn.rotation = 0f
        if (autoSplitEnabled) {
            sendBtn.setImageResource(R.drawable.ic_dictate_overlay_minimize)
            sendBtn.imageTintList = ColorStateList.valueOf(primaryTextColor)
        } else {
            sendBtn.setImageResource(R.drawable.ic_dictate_overlay_transcribe)
            sendBtn.imageTintList = ColorStateList.valueOf(host.accentColor)
        }
    }

    /** Horizontal dB level meter with peak-hold indicator matching HandyASR's RecordingOverlay. */
    private inner class DbLevelMeterView(context: Context) : View(context) {
        private var level = 0f
        private var peak = 0f
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(mutedTextColor, 64)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = host.accentColor
        }
        private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
        }
        private val trackRect = RectF()
        private val fillRect = RectF()

        fun push(rawLevel: Float) {
            val clamped = rawLevel.coerceIn(0f, 1f)
            level = clamped
            peak = if (clamped > peak) clamped else peak * 0.92f + clamped * 0.08f
            invalidate()
        }

        fun reset() {
            level = 0f
            peak = 0f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barH = host.dpf(8f).coerceAtMost(h)
            val top = (h - barH) / 2f
            val r = barH / 2f
            trackRect.set(0f, top, w, top + barH)
            canvas.drawRoundRect(trackRect, r, r, trackPaint)

            val fillW = (w * level).coerceIn(0f, w)
            if (fillW > 0f) {
                fillRect.set(0f, top, fillW, top + barH)
                canvas.drawRoundRect(fillRect, r, r, fillPaint)
            }

            val peakW = host.dpf(2f)
            val peakX = (w * peak).coerceIn(0f, w - peakW)
            canvas.drawRect(peakX, top, peakX + peakW, top + barH, peakPaint)
        }
    }
}
