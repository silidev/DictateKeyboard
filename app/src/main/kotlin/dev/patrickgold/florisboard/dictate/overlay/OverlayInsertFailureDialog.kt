/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.patrickgold.florisboard.R
import kotlin.math.roundToInt

/**
 * Persistent, high-contrast foreground alert shown when an overlay text insertion is refused by
 * the target app. Stays pinned on screen above apps, dialogs, and keyboards until explicitly
 * dismissed via its OK button, and swallows outside taps so the user never misses a failed
 * insertion or loses dictated text.
 */
internal class OverlayInsertFailureDialog(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onInsertOnNextFocus: ((String) -> Unit)? = null,
) {
    private data class Payload(
        val message: String,
        val rescuedText: String,
        val screenshot: Bitmap? = null,
        val expanded: Boolean = false,
    )

    private var pendingPayload: Payload? = null
    private var overlayView: View? = null
    private var added = false
    private var screenOn = true

    /**
     * Shows (or refreshes) the persistent foreground alert with [message], [rescuedText], and an
     * optional [screenshot] captured when dictation started. Triggers a triple-pulse alert vibration.
     */
    fun show(message: String, rescuedText: String, screenshot: Bitmap? = null) {
        val oldShot = pendingPayload?.screenshot
        if (oldShot != null && oldShot !== screenshot && !oldShot.isRecycled) {
            oldShot.recycle()
        }
        val payload = Payload(message, rescuedText, screenshot)
        pendingPayload = payload
        vibrateAlert()
        if (screenOn) attachView(payload)
    }

    /**
     * Tracks screen power state: hides the window while the screen is off (to avoid burning onto
     * always-on displays) while retaining the payload so it returns immediately on wake.
     */
    fun setScreenOn(on: Boolean) {
        screenOn = on
        if (!on) {
            detachView()
        } else {
            val payload = pendingPayload
            if (payload != null && !added) attachView(payload)
        }
    }

    /** Re-attaches an active alert so it stays above newly added overlay windows (e.g. the bubble). */
    fun bringToFront() {
        if (added && screenOn) {
            pendingPayload?.let { attachView(it) }
        }
    }

    /** Clears the pending alert, recycles any held screenshot, and removes its window. */
    fun dismiss() {
        val shot = pendingPayload?.screenshot
        pendingPayload = null
        detachView()
        if (shot != null && !shot.isRecycled) shot.recycle()
    }

    private fun attachView(payload: Payload) {
        detachView()
        val view = buildView(payload)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        overlayView = view
        runCatching {
            windowManager.addView(view, lp)
            added = true
        }
    }

    private fun detachView() {
        val view = overlayView
        if (added && view != null) {
            runCatching { windowManager.removeView(view) }
        }
        added = false
        overlayView = null
    }

    private fun buildView(payload: Payload): View {
        val dm = context.resources.displayMetrics
        val maxWidth = (dm.widthPixels * 0.90f).roundToInt()
        val shot = payload.screenshot?.takeIf { !it.isRecycled }
        val maxTextHeight = if (shot != null) dp(140) else dp(180)
        val maxShotHeight = if (payload.expanded) {
            (dm.heightPixels * 0.72f).roundToInt()
        } else {
            minOf(dp(220), (dm.heightPixels * 0.30f).roundToInt())
        }

        val header = TextView(context).apply {
            text = "\u26A0 ${context.getString(R.string.dictate__overlay_insert_failed_title)}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setBackgroundColor(COLOR_HEADER_RED)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }

        val messageView = TextView(context).apply {
            text = payload.message
            setTextColor(COLOR_TEXT_MESSAGE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }

        val rescuedTextView = TextView(context).apply {
            text = payload.rescuedText
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }

        val rescuedScroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(maxTextHeight, MeasureSpec.AT_MOST),
                )
            }
        }.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpf(10f)
                setColor(COLOR_TEXT_BOX_BG)
                setStroke(dp(1).coerceAtLeast(1), COLOR_TEXT_BOX_BORDER)
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addView(
                rescuedTextView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val copyButton = TextView(context).apply {
            text = context.getString(R.string.dictate__overlay_insert_failed_copy)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            background = roundedRect(COLOR_COPY_BUTTON, dpf(10f))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                copyToClipboard(payload.rescuedText)
                android.widget.Toast.makeText(
                    context,
                    R.string.dictate__overlay_insert_failed_copied,
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
                dismiss()
            }
        }

        val dismissButton = TextView(context).apply {
            text = context.getString(R.string.dictate__overlay_insert_failed_dismiss)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            background = roundedRect(COLOR_DISMISS_BUTTON, dpf(10f))
            setPadding(dp(24), dp(10), dp(24), dp(10))
            setOnClickListener { dismiss() }
        }

        val insertNextButton = TextView(context).apply {
            text = context.getString(R.string.dictate__overlay_insert_failed_insert_next)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedRect(COLOR_INSERT_NEXT_BUTTON, dpf(10f))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            visibility = if (onInsertOnNextFocus != null) View.VISIBLE else View.GONE
            setOnClickListener {
                val text = payload.rescuedText
                dismiss()
                onInsertOnNextFocus?.invoke(text)
            }
        }

        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(copyButton)
            addView(
                dismissButton,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(10) },
            )
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(messageView)
            if (shot != null) {
                val shotLabel = TextView(context).apply {
                    text = context.getString(R.string.dictate__overlay_insert_failed_screenshot_label)
                    setTextColor(COLOR_TEXT_MESSAGE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
                val shotHint = TextView(context).apply {
                    text = context.getString(
                        if (payload.expanded) {
                            R.string.dictate__overlay_insert_failed_screenshot_shrink
                        } else {
                            R.string.dictate__overlay_insert_failed_screenshot_enlarge
                        },
                    )
                    setTextColor(0xFFA0A0A8.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val shotImage = object : ImageView(context) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        super.onMeasure(
                            widthMeasureSpec,
                            MeasureSpec.makeMeasureSpec(maxShotHeight, MeasureSpec.AT_MOST),
                        )
                    }
                }.apply {
                    setImageBitmap(shot)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpf(8f)
                        setColor(COLOR_TEXT_BOX_BG)
                        setStroke(dp(1).coerceAtLeast(1), COLOR_TEXT_BOX_BORDER)
                    }
                    clipToOutline = true
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    setOnClickListener {
                        val toggled = payload.copy(expanded = !payload.expanded)
                        pendingPayload = toggled
                        attachView(toggled)
                    }
                }
                addView(
                    shotLabel,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(10) },
                )
                addView(
                    shotImage,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(6)
                        gravity = Gravity.CENTER_HORIZONTAL
                    },
                )
                addView(
                    shotHint,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(4) },
                )
            }
            if (!payload.expanded) {
                addView(
                    rescuedScroll,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(12) },
                )
            }
            addView(
                insertNextButton,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(14) },
            )
            addView(
                buttonRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) },
            )
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpf(18f)
                setColor(COLOR_CARD_BG)
                setStroke(dp(2.5f).coerceAtLeast(2), COLOR_CARD_STROKE)
            }
            clipToOutline = true
            elevation = dpf(16f)
            isClickable = true
            addView(
                header,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                body,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        return FrameLayout(context).apply {
            setBackgroundColor(COLOR_SCRIM)
            isClickable = true
            // Swallow outside taps intentionally so the alert cannot be dismissed accidentally.
            setOnClickListener { }
            addView(
                card,
                FrameLayout.LayoutParams(
                    maxWidth,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val copied = runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("Dictate", text)) }
        if (copied.isSuccess) DictateAccessibilityService.lastClipText = text
    }

    private fun vibrateAlert() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (vibrator.hasVibrator()) {
                vibrator.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0L, 90L, 60L, 90L, 60L, 160L), -1),
                )
            }
        }
    }

    private fun roundedRect(color: Int, radiusPx: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(color)
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun dp(value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    private fun dpf(value: Float): Float = value * context.resources.displayMetrics.density

    private companion object {
        private val COLOR_SCRIM = Color.argb(196, 0, 0, 0)
        private const val COLOR_CARD_BG = 0xFF1C1C1E.toInt()
        private const val COLOR_CARD_STROKE = 0xFFEF5350.toInt()
        private const val COLOR_HEADER_RED = 0xFFC62828.toInt()
        private const val COLOR_TEXT_MESSAGE = 0xFFF2F2F7.toInt()
        private const val COLOR_TEXT_BOX_BG = 0xFF101012.toInt()
        private const val COLOR_TEXT_BOX_BORDER = 0xFF3A3A3C.toInt()
        private const val COLOR_COPY_BUTTON = 0xFF2C2C2E.toInt()
        private const val COLOR_INSERT_NEXT_BUTTON = 0xFF2E7D32.toInt()
        private const val COLOR_DISMISS_BUTTON = 0xFFD32F2F.toInt()
    }
}
