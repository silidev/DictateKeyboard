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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import android.content.res.ColorStateList
import android.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisAppActivity
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.DictateLanguages
import dev.patrickgold.florisboard.dictate.DictateLongformMode
import dev.patrickgold.florisboard.dictate.DictateScreenAwake
import dev.patrickgold.florisboard.dictate.importer.TranscribeShareActivity
import dev.patrickgold.florisboard.dictate.recognition.RecognitionBridge
import dev.patrickgold.florisboard.dictate.DictateFloatingButtonDesign
import dev.patrickgold.florisboard.dictate.DictateFloatingButtonShowWhen
import dev.patrickgold.florisboard.dictate.DictateFloatingButtonSize
import dev.patrickgold.florisboard.dictate.data.history.DictateHistoryEntry
import dev.patrickgold.florisboard.dictate.data.history.DictateHistoryStore
import dev.patrickgold.florisboard.dictate.data.prompts.PromptModel
import dev.patrickgold.florisboard.dictate.data.prompts.PromptsDatabaseHelper
import dev.patrickgold.florisboard.dictate.data.prompts.snippetBody
import dev.patrickgold.florisboard.dictate.overlay.skins.AuroraSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.BubbleBarActions
import dev.patrickgold.florisboard.dictate.overlay.skins.BubbleFlashKind
import dev.patrickgold.florisboard.dictate.overlay.skins.BubbleSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.BubbleSkinHost
import dev.patrickgold.florisboard.dictate.overlay.skins.CloudSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.HandyCompactBarSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.LatticeSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.OrbSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.PillSkin
import dev.patrickgold.florisboard.dictate.overlay.skins.RingSkin
import dev.patrickgold.florisboard.lib.devtools.flogDebug
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

/**
 * Owns the floating dictation button (issue #88): a small draggable bubble shown over other apps via a
 * [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY] window (no draw-over-apps permission needed —
 * the window is hosted by the accessibility service). The bubble appears whenever an editable field is
 * focused (or a dictation is in flight), toggles recording on tap, snaps to the nearest screen edge when
 * dragged, and routes the result through [DictateController] with [DictateController.OutputTarget.OVERLAY]
 * so the text is injected into the focused field.
 *
 * The bubble is two windows. The visuals sit in an *untouchable* window as big as the largest shape the
 * design can take, which never changes size or position while it is on screen except to be dragged; the
 * finger meets a transparent window on top of it, sized to the shape the user sees. See [positionVisual]
 * for why — in one sentence: a window that is resized on every frame of an animation is not drawn in
 * step with its own position on this platform.
 *
 * The visuals are provided by a [BubbleSkin] — [RingSkin], [PillSkin], [OrbSkin], or [CloudSkin] — selected by the
 * `floatingButtonDesign` preference. While recording, a level ticker feeds the chosen skin the shared
 * normalized microphone level.
 *
 * Created and owned by [DictateAccessibilityService], which also provides the foreground-microphone
 * promotion the recording needs while the app is in the background.
 */
class DictateBubbleController(private val service: DictateAccessibilityService) {

    private val context: Context get() = service
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val prefs by FlorisPreferenceStore

    /**
     * The transparent touch window's view, sized to the shape the user sees. Every geometry question —
     * travel, clamping, where the side buttons go — is asked of this one; the canvas follows it.
     */
    private var rootView: View? = null
    private var betaBadgeView: TextView? = null
    private var skin: BubbleSkin? = null
    private var params: WindowManager.LayoutParams? = null
    private var added = false

    /** The canvas window the skin draws in — [BubbleSkin.root] under these params; see [positionVisual]. */
    private var visualParams: WindowManager.LayoutParams? = null
    private var visualAdded = false

    /** Secondary cancel button shown beside the bubble while recording. */
    private var cancelView: View? = null
    private var cancelParams: WindowManager.LayoutParams? = null
    private var cancelAdded = false
    private val cancelSize get() = sdp(34)

    /** Optional undo button shown beside the bubble right after a dictation (issue #133). */
    private var undoView: View? = null
    private var undoParams: WindowManager.LayoutParams? = null
    private var undoAdded = false
    private val undoSize get() = sdp(34)

    /** Optional pause/resume button shown beside the bubble while recording, after the cancel button. */
    private var pauseView: View? = null
    private var pauseIcon: ImageView? = null
    private var pauseParams: WindowManager.LayoutParams? = null
    private var pauseAdded = false
    private var pauseShowJob: Job? = null
    private val pauseSize get() = sdp(34)

    /** The live caption above (or below) the bubble while a streaming dictation runs (discussion #453). */
    private var previewView: TextView? = null
    private var previewHost: FrameLayout? = null
    private var previewParams: WindowManager.LayoutParams? = null
    private var previewAdded = false

    /**
     * Distance between the bubble's visible shape and the cancel/undo button beside it.
     *
     * Measured generously on purpose: the orb and cloud designs *grow* while recording — their glow and
     * their surface reach well past the body they are at rest — and a gap tuned to the resting shape put
     * the button inside that halo exactly when it was on screen.
     */
    private val sideButtonGap get() = sdp(14)
    /** True from when a dictation just finished until the next recording starts or undo is tapped. */
    private var justDictated = false

    /** Long-press rewording menu window. */
    private var menuView: View? = null
    private var menuAdded = false

    /** Persistent foreground alert shown when an overlay text insertion is refused by the target app. */
    private val insertFailureDialog = OverlayInsertFailureDialog(
        service,
        windowManager,
        onInsertOnNextFocus = ::armInsertOnNextFocus,
    )
    private val pendingFocusInsert = PendingFocusInsert()
    private var pendingFocusTimeoutJob: Job? = null
    /** Scaled-down in-memory screenshot taken when overlay dictation starts; shown if insert fails. */
    private var startScreenshot: Bitmap? = null
    private var startScreenshotSeq = 0L

    private var currentDesign = DictateFloatingButtonDesign.PILL
    private var sizeScale = DictateFloatingButtonSize.MEDIUM.scale
    private var accentColor = 0xFF30B7E6.toInt()

    /**
     * Where the bubble is parked, as an intent rather than as a pixel pair (issue #323): which side, and
     * how far along the travel. The single source of truth for placement — every geometry the window ends
     * up in derives its coordinates from this, which is what lets a position survive a rotation, a fold,
     * or a move into split screen.
     */
    private var anchor: BubbleAnchor = BubbleAnchor.Default

    /**
     * Whether [anchor] describes a placement that actually happened — restored from preferences, or read
     * back off the bubble on screen — rather than the untouched default.
     *
     * What it guards is the first layout pass. A restored position arrives immediately when the service
     * starts, long before the bubble has been measured, and the default placement runs at the moment it
     * is: without this, every service restart threw the remembered position away and dropped the bubble
     * back at the right edge.
     */
    private var anchorIsPlaced = false

    /** Whether the bubble is currently anchored to the right edge (drives which way the pill expands). */
    private val anchoredToRight: Boolean get() = anchor.edge == BubbleEdge.RIGHT

    /**
     * Set until the bubble has been placed at its default spot (right edge, vertically centered) once the
     * view is first measured. The window params can't compute that before the bubble's size is known, so
     * the default placement is finalized in the first layout pass — with a margin regardless of the
     * snap-to-edge setting (unlike snapping, which only adds the margin when enabled).
     */
    private var needsInitialPlacement = true

    /** The app the bubble is currently floating over; the key its position is filed under. */
    private var currentPackage: String? = null

    /** While true a transient error/success flash owns the visuals; live-state updates are suppressed. */
    private var holding = false
    private var holdJob: Job? = null

    /** The deferred adding of the cancel button; see [manageCancel]. */
    private var cancelShowJob: Job? = null

    /** Polls the mic level while recording to drive the waveform. */
    private var tickerJob: Job? = null

    /** Animates the horizontal snap-to-edge after a drag. */
    private var snapAnim: ValueAnimator? = null

    /** Idle auto-dim: shrinks/fades the bubble to a small dot after a while; restored on touch. */
    private var dimJob: Job? = null
    private var dimmed = false
    private var overlayMinimized = false
    /** Original Y coordinate before hiding the keyboard and shifting the overlay down on recording start. */
    private var keyboardShiftSavedY: Int? = null
    private var idleShownPrev = false

    /** The state of the previous emission, used to tell a successful finish (busy → idle) from a cancel. */
    private var prevState: DictateController.UiState = DictateController.UiState.Idle

    /** The latest Recording state (timer source for the ticker), or null when not recording. */
    private var recordingState: DictateController.UiState.Recording? = null

    /** The last state pushed to the skin; lets us skip redundant re-applies (combine re-emits on focus). */
    private var lastAppliedState: DictateController.UiState? = null

    /**
     * Whether the bubble started the in-flight dictation. Used to attribute a terminal Error/success state
     * to the overlay (so it is surfaced here) without reacting to a keyboard-driven dictation that happens
     * while the bubble is also visible. A keyboard-driven one that the user left for another app is the
     * exception; see [reportTerminalState].
     */
    private var weStartedDictation = false

    /** Inputs that decide whether the bubble is shown and how it looks, combined from prefs + service. */
    private data class Inputs(
        val enabled: Boolean,
        val showWhen: DictateFloatingButtonShowWhen,
        val focused: Boolean,
        val dictateKeyboardActive: Boolean,
        val state: DictateController.UiState,
    )

    /** [Inputs] plus the design/size/color prefs and the IME-visible signal; one combined emission. */
    private data class Emission(
        val inputs: Inputs,
        val design: DictateFloatingButtonDesign,
        val size: DictateFloatingButtonSize,
        val imeVisible: Boolean,
        val accentColor: Int,
    )

    /** An [Emission] and the three signals from outside the bubble that can suppress it. */
    private data class Surroundings(
        val emission: Emission,
        val recognitionActive: Boolean,
        val screenOn: Boolean,
        val allowedInApp: Boolean,
    )

    private val shakeDetector = ShakeFlushDetector(context) {
        val state = DictateController.state.value
        if (state is DictateController.UiState.Recording &&
            !state.paused &&
            DictateController.segmentedRecording.value &&
            prefs.dictate.floatingButtonShakeFlushSegment.get()
        ) {
            vibrateTapIfEnabled()
            DictateController.flushSegment(context)
        }
    }

    /** Starts observing the feature toggle + focus + design + dictation state to drive the bubble. */
    fun start() {
        scope.launch {
            // The live caption (#453) follows the stream's text and the dictation's state; whether the bubble
            // itself is up is asked inside, since a hidden bubble has nothing to caption.
            combine(DictateController.interimText, DictateController.state) { text, state -> text to state }
                .collect { (text, state) -> managePreview(text, state) }
        }
        scope.launch {
            // A long-form dictation (#460) is known to be one only just after it reached Recording, and
            // stops being one just before it leaves it, so the pause slot also follows this flag.
            combine(
                DictateController.segmentedRecording,
                DictateController.segmentsInFlight,
            ) { segmented, inFlight -> segmented to inFlight }.collect { (segmented, inFlight) ->
                managePause(DictateController.state.value, added)
                skin?.onSegmentedChanged(segmented, inFlight)
            }
        }
        scope.launch {
            DictateController.segmentFlushCount.collect { count -> if (count > 0) pulseNext() }
        }
        scope.launch {
            DictateController.pendingSendEnter.collect { pending ->
                skin?.onPendingSendEnterChanged(pending)
            }
        }
        scope.launch {
            prefs.dictate.longformMode.asFlow().collect { mode ->
                skin?.onAutoSplitChanged(mode == DictateLongformMode.AUTO)
            }
        }
        scope.launch {
            DictateAccessibilityService.editableFocused.collect { focused ->
                skin?.onEditableFocusChanged(focused)
            }
        }
        scope.launch {
            combine(
                DictateAccessibilityService.editableFocused,
                DictateAccessibilityService.editableFocusSeq,
            ) { focused, seq -> focused to seq }.collect { (focused, seq) ->
                handlePendingFocusInsert(focused, seq)
            }
        }
        scope.launch {
            combine(
                DictateController.state,
                DictateController.segmentedRecording,
                prefs.dictate.floatingButtonShakeFlushSegment.asFlow(),
            ) { state, segmented, shakeEnabled ->
                shakeEnabled && segmented && state is DictateController.UiState.Recording && !state.paused
            }.collect { active ->
                if (active) shakeDetector.start() else shakeDetector.stop()
            }
        }
        scope.launch {
            DictateAccessibilityService.foregroundPackage.collect { pkg -> onForegroundPackageChanged(pkg) }
        }
        scope.launch {
            val base = combine(
                prefs.dictate.floatingButtonEnabled.asFlow(),
                prefs.dictate.floatingButtonShowWhen.asFlow(),
                DictateAccessibilityService.editableFocused,
                DictateAccessibilityService.dictateKeyboardActive,
                DictateController.state,
            ) { enabled, showWhen, focused, dictateKeyboard, state ->
                Inputs(enabled, showWhen, focused, dictateKeyboard, state)
            }
            val emissions = combine(
                base,
                prefs.dictate.floatingButtonDesign.asFlow(),
                prefs.dictate.floatingButtonSize.asFlow(),
                DictateAccessibilityService.imeVisible,
                prefs.dictate.floatingButtonColor.asFlow(),
            ) { inputs, design, size, imeVisible, color ->
                Emission(inputs, design, size, imeVisible, color.toArgb())
            }
            // Whether this app is one the button may appear over at all (#392). Built from the same
            // foreground-package flow the per-app anchors already ride on, so nothing new has to watch for
            // the app changing — a window change updates that flow, and the filter re-decides with it.
            val allowedInApp = combine(
                DictateAccessibilityService.foregroundPackage,
                prefs.dictate.floatingButtonAppScope.asFlow(),
                prefs.dictate.floatingButtonApps.asFlow(),
            ) { pkg, scope, apps ->
                BubbleApps.allows(scope, apps.toSet(), pkg)
            }
            combine(
                emissions,
                RecognitionBridge.active,
                DictateAccessibilityService.screenOn,
                allowedInApp,
            ) { emission, recogActive, screenOn, appAllowed ->
                Surroundings(emission, recogActive, screenOn, appAllowed)
            }.collect { (emission, recogActive, screenOn, appAllowed) ->
                val (inputs, design, size, imeVisible, accent) = emission
                val (enabled, showWhen, focused, dictateKeyboard, state) = inputs
                if (design != currentDesign || size.scale != sizeScale || accent != accentColor) {
                    currentDesign = design
                    sizeScale = size.scale
                    accentColor = accent
                    rebuildSkin()
                }
                // The Dictate keyboard is on screen when it is the selected IME *and* an IME window is
                // visible. While it is up it already has its own mic, so hide the bubble (unless the user
                // opted in). Using the IME-visible signal (not the dictation state) means a keyboard-driven
                // dictation keeps the bubble hidden, while a bubble-driven one — which opens no IME window —
                // still keeps it shown.
                val dictateKeyboardShown = dictateKeyboard && imeVisible
                val hiddenByOwnKeyboard = dictateKeyboardShown && !showWhen.besideDictateKeyboard
                // The rule itself lives in [BubbleVisibility], where it can be asked without a phone. Note
                // that a bubble is *removed* rather than faded: alpha or GONE is a request to a compositor
                // we do not control, and that compositor is exactly the part behaving unexpectedly here.
                val show = BubbleVisibility.shouldShow(
                    enabled = enabled,
                    focused = focused,
                    keyboardRequired = showWhen.keyboardRequired,
                    keyboardShown = imeVisible,
                    state = state,
                    hiddenByOwnKeyboard = hiddenByOwnKeyboard,
                    recognitionActive = recogActive,
                    screenOn = screenOn,
                    allowedInApp = appAllowed,
                    alwaysShow = showWhen.alwaysShow,
                )
                // Read before this emission shows or hides the button: a failure ends what pinned it, so
                // the button may be leaving with this very state (see [reportTerminalState]).
                val wasShown = added
                if (show) ensureShown() else hide()
                // The rewording menu is a window of its own and does not come down with hide(). Tied to the
                // screen alone on purpose: taking it away whenever the bubble hides would be a different
                // change, about focus, not about the screen. The app filter is the exception, and for the
                // same reason it beats everything else: "nothing over this app" has to mean every window
                // we own, and a menu left standing would be the one that stayed (#392).
                if (!screenOn || !appAllowed) hidePromptMenu()
                insertFailureDialog.setScreenOn(screenOn)
                // A dictation that starts while the check or the error mark is still up takes over at once
                // (#502). The flash only says how the last one ended, and someone who taps again is already
                // past it. Left standing, it swallowed this Recording: the pill opened only when the flash
                // ran out, its timer stuck at 0:00 and no waveform. The same goes for a re-send from the
                // error mark (#160), which goes straight to Transcribing.
                if (holding && BubbleVisibility.pinsBubble(state)) endHold()
                recordingState = state as? DictateController.UiState.Recording
                applyState(state)
                manageForeground(state)
                manageTicker(state)
                manageKeepScreenOn(state)
                manageCancel(state, show)
                managePause(state, show)
                // Track when a dictation just finished so the undo button is offered only in that
                // window (until the next recording), not perpetually from a stale cached result.
                if (state is DictateController.UiState.Recording) {
                    justDictated = false
                } else if (state is DictateController.UiState.Idle &&
                    (prevState is DictateController.UiState.Transcribing || prevState is DictateController.UiState.Rewording)
                ) {
                    justDictated = true
                }
                manageUndo(state, show)
                if (!BubbleVisibility.pinsBubble(state)) {
                    restoreKeyboardShiftIfNeeded()
                }
                reportTerminalState(state, wasShown, dictateKeyboardShown)
                // Auto-dim only while idle and shown; restore (and stop the timer) otherwise.
                val idleShown = state is DictateController.UiState.Idle && show
                if (idleShown && !idleShownPrev) scheduleDim()
                if (!idleShown) {
                    cancelDim()
                    applyDim(false)
                }
                idleShownPrev = idleShown
                prevState = state
            }
        }
    }

    /** Tears everything down: stops observing, removes the window and drops the foreground state. */
    fun destroy() {
        cancelPendingFocusInsert()
        scope.cancel()
        shakeDetector.stop()
        stopTicker()
        cancelDim()
        snapAnim?.cancel()
        hidePromptMenu()
        insertFailureDialog.dismiss()
        clearStartScreenshot()
        hide()
        skin?.destroy()
        service.stopMicForeground()
    }

    // --- Window add/remove -----------------------------------------------------------------------

    private fun ensureShown() {
        if (added) return
        val view = rootView ?: createView().also { rootView = it }
        val visual = skin?.root ?: return
        resetDimVisualsImmediate()
        val lp = params ?: createParams().also { params = it }
        val vlp = visualParams ?: createVisualParams().also { visualParams = it }
        syncShapeSize() // sizes the touch window to the shape; nothing is on screen yet, so nothing is pushed
        positionVisual() // and derives the canvas from it, likewise
        runCatching {
            // The canvas first, so the touch window lands above it. Input would not care either way — the
            // canvas is untouchable — but the seam is easier to reason about with the invisible one on top.
            if (!visualAdded) {
                windowManager.addView(visual, vlp)
                visualAdded = true
            }
            windowManager.addView(view, lp)
            added = true
            insertFailureDialog.bringToFront()
        }
    }

    private fun hide() {
        val view = rootView
        if (added && view != null) runCatching { windowManager.removeView(view) }
        added = false
        val visual = skin?.root
        if (visualAdded && visual != null) runCatching { windowManager.removeView(visual) }
        visualAdded = false
        // Reset the dim so a re-shown bubble starts fully visible and cancel any in-flight dim animator.
        resetDimVisualsImmediate()
        idleShownPrev = false
        hideCancel()
        pauseShowJob?.cancel()
        hidePause()
        hideUndo()
        hidePreview()
    }

    // --- Cancel button (shown while recording) ---------------------------------------------------

    private fun manageCancel(state: DictateController.UiState, shown: Boolean) {
        if (skin?.ownsInlineControls == true) {
            cancelShowJob?.cancel()
            cancelShowJob = null
            hideCancel()
            return
        }
        if (shown && state is DictateController.UiState.Recording && prefs.dictate.floatingButtonCancelEnabled.get()) {
            if (cancelAdded || cancelShowJob?.isActive == true) return
            // A few frames later: adding a window is a round trip to the window manager, and the pill's
            // first step is drawn in this very frame. The button fades in over the opening anyway, so
            // nobody sees the difference — while the first frame no longer carries the cost.
            cancelShowJob = scope.launch {
                delay(CANCEL_SHOW_DELAY_MS)
                if (added && DictateController.state.value is DictateController.UiState.Recording) showCancel()
            }
        } else {
            cancelShowJob?.cancel()
            cancelShowJob = null
            hideCancel()
        }
    }

    private fun showCancel() {
        if (cancelAdded) return
        val v = cancelView ?: createCancelView().also { cancelView = it }
        val lp = cancelParams ?: createCancelParams().also { cancelParams = it }
        runCatching {
            // It lands at the far end of the *settled* pill straight away (the touch window is sized to
            // the settled shape), so it fades in over the pill's opening rather than popping up alone.
            service.noteOwnWindowChange()
            v.alpha = 0f
            windowManager.addView(v, lp)
            cancelAdded = true
            positionCancel()
            v.animate().alpha(1f).setDuration(240).start()
        }
    }

    private fun hideCancel() {
        val v = cancelView
        if (cancelAdded && v != null) {
            service.noteOwnWindowChange()
            runCatching { windowManager.removeView(v) }
        }
        cancelAdded = false
    }

    private fun createCancelView(): View {
        val size = cancelSize
        val pad = sdp(7)
        val icon = sideButtonIcon(R.drawable.ic_dictate_overlay_close, pad)
        return sideButtonHost(icon, size).apply {
            contentDescription = context.getString(R.string.dictate__action_cancel)
            setOnClickListener {
                if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
                // In long-form this keeps what has been transcribed and drops only the part being recorded,
                // like the keyboard's bin (#183, #460); otherwise it throws the recording away.
                DictateController.cancelOrDiscardSegment(context)
            }
        }
    }

    private fun createCancelParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
    }

    // --- Pause button (shown while recording, if wanted), or Next in long-form ---------------------

    /**
     * The pause/resume button (e-mail, 2026-10-20): the keyboard's recording bar always had one, the bubble
     * only paused by itself when another app took the audio focus. It appears with the cancel button, a
     * slot further out, and swaps its glyph with the state — the bubble already shows a paused recording,
     * and its timer already leaves the pauses out.
     *
     * In a long-form dictation the same slot holds the Next button instead (#460), as on the keyboard, where
     * Next replaces pause. It needs no tick in "Extra buttons": choosing long-form is the request for it, and
     * without it the "Next button" mode would have no way to cut at all.
     */
    private fun managePause(state: DictateController.UiState, shown: Boolean) {
        if (skin?.ownsInlineControls == true) {
            pauseShowJob?.cancel()
            pauseShowJob = null
            hidePause()
            return
        }
        val wanted = DictateController.segmentedRecording.value || prefs.dictate.floatingButtonPauseEnabled.get()
        if (shown && state is DictateController.UiState.Recording && wanted) {
            if (pauseAdded) {
                updatePauseIcon(state.paused)
                return
            }
            if (pauseShowJob?.isActive == true) return
            // The same few frames' grace as the cancel button, for the same reason (see [manageCancel]).
            pauseShowJob = scope.launch {
                delay(CANCEL_SHOW_DELAY_MS)
                val current = DictateController.state.value
                if (added && current is DictateController.UiState.Recording) showPause(current.paused)
            }
        } else {
            pauseShowJob?.cancel()
            pauseShowJob = null
            hidePause()
        }
    }

    private fun showPause(paused: Boolean) {
        if (pauseAdded) return
        val v = pauseView ?: createPauseView().also { pauseView = it }
        val lp = pauseParams ?: createCancelParams().also { pauseParams = it }
        runCatching {
            service.noteOwnWindowChange()
            v.alpha = 0f
            updatePauseIcon(paused)
            windowManager.addView(v, lp)
            pauseAdded = true
            positionPause()
            v.animate().alpha(1f).setDuration(240).start()
        }
    }

    private fun hidePause() {
        val v = pauseView
        if (pauseAdded && v != null) {
            service.noteOwnWindowChange()
            runCatching { windowManager.removeView(v) }
        }
        pauseAdded = false
    }

    private fun createPauseView(): View {
        val icon = sideButtonIcon(R.drawable.ic_dictate_overlay_pause, sdp(7)).also { pauseIcon = it }
        return sideButtonHost(icon, pauseSize).apply {
            setOnClickListener {
                if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
                // Asked at the tap, not remembered from the glyph: both are read from the same flow.
                if (DictateController.segmentedRecording.value) {
                    DictateController.flushSegment(context)
                } else {
                    DictateController.togglePause(context)
                }
            }
        }
    }

    /**
     * Next in a long-form dictation; otherwise pause while it records and resume while it is paused. The
     * description says the same to TalkBack.
     */
    private fun updatePauseIcon(paused: Boolean) {
        val next = DictateController.segmentedRecording.value
        pauseIcon?.setImageResource(
            when {
                next -> R.drawable.ic_dictate_overlay_next
                paused -> R.drawable.ic_dictate_overlay_resume
                else -> R.drawable.ic_dictate_overlay_pause
            },
        )
        pauseView?.contentDescription = context.getString(
            when {
                next -> R.string.dictate__action_next_segment
                paused -> R.string.dictate__action_resume
                else -> R.string.dictate__action_pause
            },
        )
    }

    /**
     * A short press-like pulse of the Next button on every cut, the bubble's version of the flash the
     * keyboard's Next button gives (#170): a cut by Smart auto-split happens without a tap, and this is how
     * it shows. It shrinks rather than grows, so it never reaches past the button's own window.
     */
    private fun pulseNext() {
        val v = pauseView ?: return
        if (!pauseAdded || !DictateController.segmentedRecording.value) return
        v.animate().cancel()
        v.alpha = 1f // a cut during the fade-in would otherwise leave it half see-through
        v.scaleX = 0.7f
        v.scaleY = 0.7f
        v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator()).start()
    }

    // --- Live caption (shown while a streaming dictation runs, discussion #453) --------------------

    /**
     * Shows the end of the running transcript in a small card by the bubble, while the field still gets
     * nothing until stop (#357). It needs a stream or a long-form dictation, whose segments come back while
     * it records (#460): with plain batch transcription there is no text before the stop, so the card never
     * appears. Not touchable — it must never catch a tap meant for the app under it
     * — and hidden from accessibility services, so TalkBack does not speak into the microphone.
     */
    private fun managePreview(text: String, state: DictateController.UiState) {
        val shown = added && !dimmed && !overlayMinimized && state is DictateController.UiState.Recording &&
            text.isNotBlank() && DictateController.overlayPreviewWanted()
        if (!shown) {
            hidePreview()
            return
        }
        val card = previewView ?: createPreviewView().also { previewView = it }
        val host = previewHost ?: createPreviewHost(card).also { previewHost = it }
        val lp = previewParams ?: createPreviewParams().also { previewParams = it }
        fitPreviewText(card, text)
        // New words only redraw the card inside its window; the window itself moves when the bubble does.
        if (!previewAdded) {
            // Placed before it is added, so its first frame is already where it belongs.
            positionPreview()
            runCatching {
                service.noteOwnWindowChange()
                windowManager.addView(host, lp)
                previewAdded = true
            }
        }
    }

    private fun hidePreview() {
        val host = previewHost
        if (previewAdded && host != null) {
            service.noteOwnWindowChange()
            runCatching { windowManager.removeView(host) }
        }
        previewAdded = false
    }

    /**
     * Puts the end of [text] into the card, as much of it as fits in [PREVIEW_MAX_LINES] at the card's widest:
     * a character budget first, then a word at a time off the front until the lines fit. The lines decide
     * rather than the characters because a larger system font or a narrower screen needs fewer of them, and
     * a TextView that runs out of lines cuts its *end* — the newest words, the only ones still changing.
     */
    private fun fitPreviewText(v: TextView, text: String) {
        v.maxWidth = previewMaxWidth()
        var shown = BubbleLivePreview.tail(text)
        v.text = shown
        measurePreview(v)
        while (v.lineCount > PREVIEW_MAX_LINES) {
            shown = BubbleLivePreview.dropFirstWord(shown) ?: break
            v.text = shown
            measurePreview(v)
        }
    }

    private fun previewMaxWidth(): Int = (screenWidth() * PREVIEW_MAX_WIDTH).toInt()

    /** The card at its tallest, [PREVIEW_MAX_LINES] lines and its padding, with a pixel or two to spare. */
    private fun previewMaxHeight(card: TextView): Int =
        card.lineHeight * PREVIEW_MAX_LINES + card.paddingTop + card.paddingBottom + dp(2)

    private fun measurePreview(v: TextView) = v.measure(
        View.MeasureSpec.makeMeasureSpec(previewMaxWidth(), View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
    )

    private fun createPreviewView(): TextView = TextView(context).apply {
        setTextColor(color(R.color.dictate_overlay_icon))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        val hz = dp(14)
        val vt = dp(10)
        setPadding(hz, vt, hz, vt)
        background = roundedRect(color(R.color.dictate_overlay_menu_surface), dpf(14f))
        elevation = dpf(6f)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * The window the card sits in, as large as the card can ever get, with the card pinned to the corner that
     * faces the bubble. A window sized to the card itself had to change size *and* position with every new
     * word piece, and the two do not land in the same frame: for a frame the new card was drawn at the old
     * spot, so against the right wall it kept jumping up to 40 px past the pill, to the screen edge. Measured
     * frame by frame on 2026-10-20. Now a word only redraws the card; the window moves with the bubble alone.
     * It is untouchable, so its empty part never takes a tap from the app below.
     */
    private fun createPreviewHost(card: TextView): FrameLayout = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
        // Gives the window surface room for the card's shadow, as [sideButtonHost] explains.
        elevation = dpf(6f)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.RIGHT,
            ),
        )
    }

    private fun createPreviewParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /**
     * Above the bubble, against the same wall, so it reads as the bubble's own and leaves the row of side
     * buttons beside it free; below it when the bubble is parked too close to the top for that.
     */
    private fun positionPreview() {
        val plp = previewParams ?: return
        val host = previewHost ?: return
        val card = previewView ?: return
        val blp = params ?: return
        val bubble = rootView ?: return
        // Always the card's largest size, never WRAP_CONTENT: that let the window manager measure the card
        // against the whole screen, wider than the position was worked out for (reported 2026-10-20).
        val w = previewMaxWidth()
        val h = previewMaxHeight(card)
        plp.width = w
        plp.height = h
        val gap = sdp(8)
        val inset = skin?.visualInset ?: 0
        val bubbleHeight = bubble.height.takeIf { it > 0 } ?: skin?.shapeHeight ?: 0
        val left = leftX()
        plp.x = if (sideIsRight) left + bubble.width - inset - w else left + inset
        plp.x = plp.x.coerceIn(0, (screenWidth() - w).coerceAtLeast(0))
        val above = blp.y - gap - h
        val isAbove = above >= 0
        plp.y = if (isAbove) above else blp.y + bubbleHeight + gap
        plp.y = plp.y.coerceIn(0, (screenHeight() - h).coerceAtLeast(0))
        // The card hugs the corner nearest the bubble: its wall, and the edge towards it. Absolute LEFT/RIGHT,
        // not START/END: the wall is a side of the screen, whatever the language reads in.
        val gravity = (if (isAbove) Gravity.BOTTOM else Gravity.TOP) or
            (if (sideIsRight) Gravity.RIGHT else Gravity.LEFT)
        val clp = card.layoutParams as? FrameLayout.LayoutParams
        if (clp != null && clp.gravity != gravity) {
            clp.gravity = gravity
            card.layoutParams = clp
        }
        if (previewAdded) runCatching { windowManager.updateViewLayout(host, plp) }
    }

    // --- Undo button (shown beside the bubble right after a dictation, issue #133) ----------------

    private fun manageUndo(state: DictateController.UiState, shown: Boolean) {
        // Not while the bubble has auto-dimmed to a dot — the undo button would otherwise be left
        // standing at full size next to a shrunken bubble (issue #133 follow-up).
        val canUndo = shown && !dimmed && state is DictateController.UiState.Idle && justDictated &&
            prefs.dictate.floatingButtonUndoEnabled.get() && DictateController.hasLastDictation()
        if (canUndo) showUndo() else hideUndo()
    }

    private fun showUndo() {
        if (undoAdded) return
        val v = undoView ?: createUndoView().also { undoView = it }
        val lp = undoParams ?: createUndoParams().also { undoParams = it }
        runCatching {
            service.noteOwnWindowChange()
            windowManager.addView(v, lp)
            undoAdded = true
            positionUndo()
        }
    }

    private fun hideUndo() {
        val v = undoView
        if (undoAdded && v != null) {
            service.noteOwnWindowChange()
            runCatching { windowManager.removeView(v) }
        }
        undoAdded = false
    }

    private fun createUndoView(): View {
        val size = undoSize
        val pad = sdp(7)
        val icon = sideButtonIcon(R.drawable.ic_dictate_overlay_undo, pad)
        return sideButtonHost(icon, size).apply {
            setOnClickListener {
                if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
                val ok = DictateController.undoLastDictation(context)
                justDictated = false
                hideUndo()
                if (!ok) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.dictate__floating_button_undo_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun createUndoParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
    }

    private fun positionUndo() {
        val ulp = undoParams ?: return
        val undo = undoView ?: return
        val blp = params ?: return
        val bubble = rootView ?: return
        val uw = undoSize
        val gap = sideButtonGap
        ulp.y = (blp.y + (bubble.height - uw) / 2).coerceIn(0, (screenHeight() - uw).coerceAtLeast(0))
        // Same inward side as the cancel button so it sits beside the bubble and follows drags, and
        // measured to the visible shape the same way so the two never sit at different distances.
        ulp.x = BubbleSideButton.slotX(
            slot = 0, sideIsRight = sideIsRight, bubbleLeft = leftX(), bubbleWidth = bubble.width,
            inset = skin?.visualInset ?: 0, gap = gap, size = uw, screenWidth = screenWidth(),
        )
        if (undoAdded) runCatching { windowManager.updateViewLayout(undo, ulp) }
    }

    /** Beside the cancel button, or in its spot when the cancel button is not wanted. */
    private fun positionPause() {
        val plp = pauseParams ?: return
        val pause = pauseView ?: return
        val blp = params ?: return
        val bubble = rootView ?: return
        val pw = pauseSize
        // Read from the preference, not from whether the cancel button is up yet: both fade in a few frames
        // after the recording starts, and following the window would make the pause button hop outwards.
        val slot = if (prefs.dictate.floatingButtonCancelEnabled.get()) 1 else 0
        val bubbleHeight = bubble.height.takeIf { it > 0 } ?: skin?.shapeHeight ?: pw
        plp.y = (blp.y + (bubbleHeight - pw) / 2).coerceIn(0, (screenHeight() - pw).coerceAtLeast(0))
        plp.x = BubbleSideButton.slotX(
            slot = slot, sideIsRight = sideIsRight, bubbleLeft = leftX(), bubbleWidth = bubble.width,
            inset = skin?.visualInset ?: 0, gap = sideButtonGap, size = pw, screenWidth = screenWidth(),
        )
        if (pauseAdded) runCatching { windowManager.updateViewLayout(pause, plp) }
    }

    /** Keeps every button that is up beside the bubble, and its caption, with it after it moved or resized. */
    private fun positionSideButtons() {
        if (cancelAdded) positionCancel()
        if (pauseAdded) positionPause()
        if (undoAdded) positionUndo()
        if (previewAdded) positionPreview()
    }

    // --- Long-press rewording menu ---------------------------------------------------------------

    private fun onLongPress() {
        val state = DictateController.state.value
        // Holding runs the on-device model on this one dictation, exactly as holding the keyboard's key
        // does — same preference, same guard, so the two buttons never disagree about whether the
        // shortcut exists: while recording it sends there instead of to the cloud (#228), and while a
        // cloud request is still running it takes the recording back from it (#270). With no model
        // downloaded the transcription surfaces the "install one" feedback rather than the hold doing
        // nothing.
        if (prefs.dictate.longPressSendLocalModel.get() && DictateController.canLongPressLocal()) {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            cancelDim()
            applyDim(false)
            DictateController.holdForLocalModel(context)
            return
        }
        if (state is DictateController.UiState.Recording ||
            state is DictateController.UiState.Transcribing ||
            state is DictateController.UiState.Rewording
        ) {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            cancelDim()
            applyDim(false)
            showRecordingContextMenu()
            return
        }
        // Rewording only makes sense when not already recording/transcribing. A parked nudge is neither —
        // and used to make this menu open into nothing, the same way it blocked [applyPrompt] (#339).
        if (state !is DictateController.UiState.Idle && state !is DictateController.UiState.Error &&
            state !is DictateController.UiState.Promo
        ) {
            return
        }
        if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
        cancelDim()
        applyDim(false)
        showPromptMenu()
    }

    private fun showPromptMenu() {
        if (menuAdded) return
        scope.launch {
            val prompts = withContext(Dispatchers.IO) {
                runCatching { PromptsDatabaseHelper.getInstance(context).getAll() }.getOrDefault(emptyList())
            }.filter { !it.name.isNullOrBlank() }
            val pinnedEntries = withContext(Dispatchers.IO) {
                runCatching { DictateHistoryStore.getPinned(context) }.getOrDefault(emptyList())
            }
            if (menuAdded) return@launch
            // Always show the menu — the Live Prompt entry (freeform voice command, #230) is always
            // available even with no saved rewording prompts.
            addPromptMenu(prompts, pinnedEntries)
        }
    }

    private fun addPromptMenu(prompts: List<PromptModel>, pinnedEntries: List<DictateHistoryEntry>) {
        // The rows, and nothing else: the card they sit on is built further down and stays put while
        // these scroll inside it.
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun menuItem(label: String, iconRes: Int, bold: Boolean, onClick: () -> Unit): TextView =
            TextView(context).apply {
                text = label
                setTextColor(color(R.color.dictate_overlay_icon))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                if (bold) setTypeface(typeface, Typeface.BOLD)
                val hz = dp(18)
                val vt = dp(12)
                setPadding(hz, vt, hz, vt)
                // Every row carries an icon, the prompts included: one with and one without would read as
                // a row whose icon failed to load, and the labels would no longer start at one edge.
                setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(14)
                TextViewCompat.setCompoundDrawableTintList(
                    this,
                    ColorStateList.valueOf(color(R.color.dictate_overlay_icon)),
                )
                setOnClickListener { onClick() }
            }
        fun rowParams() = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        // The actions the user has put in this menu (#408) come first, above the rewording prompts and
        // separated from them by a rule: they open a screen instead of dictating, and a row reading
        // "Transcribe a file" in among the saved prompts would read as a third prompt. The hold is the
        // only free gesture this button has (#357), so this menu is where anything new has to go.
        val languages = DictateLanguages.parseSelection(prefs.dictate.inputLanguages.get())
        val actions = BubbleMenuAction.entries.filter {
            it.pref(prefs).get() && (it != BubbleMenuAction.LANGUAGE || languages.size > 1)
        }
        fun divider() = list.addView(menuDivider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1),
        ).apply {
            val m = dp(8)
            topMargin = m
            bottomMargin = m
        })
        val autoOn = prefs.dictate.longformMode.get() == DictateLongformMode.AUTO
        list.addView(
            menuItem(
                context.getString(
                    if (autoOn) R.string.dictate__overlay_auto_split_on else R.string.dictate__overlay_auto_split_off,
                ),
                if (autoOn) R.drawable.ic_dictate_overlay_check else R.drawable.ic_dictate_overlay_transcribe,
                bold = autoOn,
            ) {
                hidePromptMenu()
                vibrateTapIfEnabled()
                DictateController.toggleAutoSplit(context, temporary = true)
            },
            rowParams(),
        )
        if (pinnedEntries.isNotEmpty()) {
            list.addView(
                menuItem(
                    context.getString(R.string.dictate__overlay_pinned_menu, pinnedEntries.size),
                    R.drawable.ic_dictate_pin,
                    bold = true,
                ) {
                    hidePromptMenu()
                    showPinnedPickerMenu(pinnedEntries)
                },
                rowParams(),
            )
        }
        list.addView(
            menuItem(
                context.getString(R.string.dictate__overlay_snippets_menu),
                R.drawable.ic_dictate_prompt_snippet,
                bold = false,
            ) {
                hidePromptMenu()
                showSnippetsPickerMenu(prompts)
            },
            rowParams(),
        )
        if (actions.isEmpty()) divider()
        actions.forEach { action ->
            if (action == BubbleMenuAction.LANGUAGE) {
                // The languages the user dictates in, as the keyboard's language chip lists them on a long
                // press, the active one ticked. A tap makes it active and closes the menu: the language is
                // chosen for the dictation that follows, which starts with the next tap on the button.
                val active = prefs.dictate.activeInputLanguage.get()
                languages.forEach { language ->
                    val name = if (language.code == DictateLanguages.DETECT) {
                        context.getString(R.string.dictate__language_detect)
                    } else {
                        language.displayName()
                    }
                    val isActive = language.code == active
                    val icon = if (isActive) R.drawable.ic_dictate_overlay_check else R.drawable.ic_dictate_language
                    list.addView(
                        menuItem(name, icon, bold = isActive) {
                            hidePromptMenu()
                            DictateController.setLanguage(language.code)
                        },
                        rowParams(),
                    )
                }
                // Apart from the entries that open a screen, which would otherwise read as more languages.
                if (actions.size > 1) divider()
                return@forEach
            }
            list.addView(
                menuItem(context.getString(action.labelRes), action.iconRes, bold = false) {
                    hidePromptMenu()
                    runMenuAction(action)
                },
                rowParams(),
            )
        }
        if (actions.isNotEmpty()) divider()
        // Live Prompt heads the prompts (freeform voice command, #230): records a spoken instruction via
        // the floating button, then rewords it — with the selected text as context, or generating from
        // scratch — and injects the result. The icon is the chip's own on the prompt strip,
        // `Icons.Default.RecordVoiceOver` — the **filled** one: its outlined twin is a different icon and
        // reads as a different thing beside the filled rows around it.
        list.addView(
            menuItem(
                context.getString(R.string.quick_action__dictate_live_prompt),
                R.drawable.ic_dictate_live_prompt,
                bold = true,
            ) {
                hidePromptMenu()
                startingDictation {
                    DictateController.startLivePrompt(context, DictateController.OutputTarget.OVERLAY)
                }
            },
            rowParams(),
        )
        prompts.forEach { prompt ->
            list.addView(
                menuItem(prompt.name.orEmpty(), promptIcon(prompt), bold = false) {
                    hidePromptMenu()
                    DictateController.applyPrompt(
                        context, prompt, target = DictateController.OutputTarget.OVERLAY,
                    )
                },
                rowParams(),
            )
        }
        // The card is as wide as its widest row and no wider — it used to stretch across the whole screen
        // because a ScrollView gives an unparameterised child MATCH_PARENT — and no taller than a share of
        // the screen. Past that only the rows move: the scrolling view sits *inside* the card rather than
        // carrying it, so the rounded shape stays where it is instead of sliding with the list and
        // overscrolling past its own corners.
        val maxWidth = (screenWidth() * MENU_MAX_WIDTH).toInt() - dp(2 * MENU_PADDING_DP)
        val maxHeight = (screenHeight() * MENU_MAX_HEIGHT).toInt() - dp(2 * MENU_PADDING_DP)
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(
                    MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
                )
            }
        }.apply {
            addView(
                list,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            isVerticalScrollBarEnabled = true
            scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        }
        val card = FrameLayout(context).apply {
            background = roundedRect(color(R.color.dictate_overlay_menu_surface), dpf(16f))
            val p = dp(MENU_PADDING_DP)
            setPadding(p, p, p, p)
            // Clip to the background's own outline, so a row scrolling past the top or bottom is cut off
            // by the rounded corner instead of drawing over it.
            clipToOutline = true
            isClickable = true // swallow taps so they don't dismiss via the scrim
            elevation = dpf(8f)
            addView(
                scroll,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        val scrim = FrameLayout(context).apply {
            // Transparent, not a dark full-screen dim: the menu floats over the app without covering the
            // whole screen; the invisible full-screen layer only catches an outside tap to dismiss.
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { hidePromptMenu() }
            addView(card, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        menuView = scrim
        runCatching {
            windowManager.addView(scrim, lp)
            menuAdded = true
        }
    }

    private fun showHistoryAndPasteMenu() {
        if (menuAdded) {
            hidePromptMenu()
            return
        }
        scope.launch {
            val entries: List<DictateHistoryEntry> = withContext(Dispatchers.IO) {
                runCatching { DictateHistoryStore.flow(context).first().take(5) }.getOrDefault(emptyList())
            }
            if (menuAdded) return@launch
            val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            fun addRow(label: String, iconRes: Int, bold: Boolean, onClick: () -> Unit) {
                list.addView(
                    TextView(context).apply {
                        text = label
                        setTextColor(color(R.color.dictate_overlay_icon))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        if (bold) setTypeface(typeface, Typeface.BOLD)
                        maxLines = 2
                        val hz = dp(16)
                        val vt = dp(11)
                        setPadding(hz, vt, hz, vt)
                        setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
                        compoundDrawablePadding = dp(12)
                        TextViewCompat.setCompoundDrawableTintList(
                            this,
                            ColorStateList.valueOf(color(R.color.dictate_overlay_icon)),
                        )
                        setOnClickListener {
                            hidePromptMenu()
                            onClick()
                        }
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            addRow(context.getString(R.string.dictate__overlay_insert), R.drawable.ic_dictate_overlay_paste, bold = true) {
                DictateController.reinsertLastDictationFromOverlay()
            }
            list.addView(menuDivider(), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1),
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
            if (entries.isEmpty()) {
                list.addView(TextView(context).apply {
                    text = context.getString(R.string.dictate__overlay_history_empty)
                    setTextColor(ColorUtils.setAlphaComponent(color(R.color.dictate_overlay_icon), 160))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                })
            } else {
                entries.forEach { entry ->
                    val preview = entry.text.replace('\n', ' ').trim().take(72)
                    addRow(preview, R.drawable.ic_dictate_history, bold = false) {
                        DictateAccessibilityService.injectText(entry.text)
                    }
                }
            }
            val maxWidth = (screenWidth() * MENU_MAX_WIDTH).toInt() - dp(2 * MENU_PADDING_DP)
            val maxHeight = (screenHeight() * MENU_MAX_HEIGHT).toInt() - dp(2 * MENU_PADDING_DP)
            val scroll = object : ScrollView(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(
                        MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
                    )
                }
            }.apply {
                addView(list, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            val card = FrameLayout(context).apply {
                background = roundedRect(color(R.color.dictate_overlay_menu_surface), dpf(16f))
                val p = dp(MENU_PADDING_DP)
                setPadding(p, p, p, p)
                clipToOutline = true
                isClickable = true
                elevation = dpf(8f)
                addView(scroll, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            val scrim = FrameLayout(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { hidePromptMenu() }
                addView(card, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ))
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            )
            menuView = scrim
            runCatching {
                service.noteOwnWindowChange()
                windowManager.addView(scrim, lp)
                menuAdded = true
            }
        }
    }

    private fun showRecordingContextMenu() {
        if (menuAdded) {
            hidePromptMenu()
            return
        }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun menuRow(label: String, iconRes: Int, tintColor: Int, bold: Boolean, onClick: () -> Unit) {
            list.addView(
                TextView(context).apply {
                    text = label
                    setTextColor(tintColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    if (bold) setTypeface(typeface, Typeface.BOLD)
                    maxLines = 2
                    val hz = dp(16)
                    val vt = dp(12)
                    setPadding(hz, vt, hz, vt)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
                    compoundDrawablePadding = dp(12)
                    TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(tintColor))
                    setOnClickListener {
                        hidePromptMenu()
                        onClick()
                    }
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        val iconColor = color(R.color.dictate_overlay_icon)
        val discardColor = color(R.color.dictate_overlay_recording)
        val accent = prefs.dictate.floatingButtonColor.get().toArgb()
        // Unified order (2a): 1. Stop, 2. Stop + Auto-Send, 3. Stop + Smooth dictation.
        menuRow(
            context.getString(R.string.dictate__overlay_stop),
            R.drawable.ic_dictate_overlay_stop,
            iconColor,
            bold = true,
        ) {
            vibrateTapIfEnabled()
            onTap()
        }
        menuRow(
            context.getString(R.string.dictate__overlay_stop_auto_send),
            R.drawable.ic_dictate_overlay_enter,
            iconColor,
            bold = true,
        ) {
            vibrateTapIfEnabled()
            DictateController.stopRecordingAndEnter(context)
        }
        menuRow(
            context.getString(R.string.dictate__overlay_stop_smooth),
            R.drawable.ic_dictate_prompt_auto,
            accent,
            bold = true,
        ) {
            vibrateTapIfEnabled()
            DictateController.stopRecordingAndSmooth(context)
        }
        menuRow(
            context.getString(R.string.dictate__overlay_stop_pin),
            R.drawable.ic_dictate_pin,
            iconColor,
            bold = true,
        ) {
            vibrateTapIfEnabled()
            DictateController.stopRecordingAndPin(context)
        }
        list.addView(menuDivider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1),
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
        if (overlayMinimized) {
            menuRow(
                context.getString(R.string.dictate__overlay_restore_all_buttons),
                R.drawable.ic_dictate_overlay_restore,
                iconColor,
                bold = false,
            ) {
                barActions.setMinimized(false)
            }
        }
        val autoOn = prefs.dictate.longformMode.get() == DictateLongformMode.AUTO
        menuRow(
            context.getString(
                if (autoOn) R.string.dictate__overlay_auto_split_on else R.string.dictate__overlay_auto_split_off,
            ),
            if (autoOn) R.drawable.ic_dictate_overlay_check else R.drawable.ic_dictate_overlay_transcribe,
            if (autoOn) accent else iconColor,
            bold = autoOn,
        ) {
            vibrateTapIfEnabled()
            DictateController.toggleAutoSplit(context, temporary = true)
        }
        list.addView(menuDivider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1),
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        })
        menuRow(
            context.getString(R.string.dictate__overlay_discard_remaining),
            R.drawable.ic_dictate_overlay_close,
            discardColor,
            bold = true,
        ) {
            DictateController.cancelOrDiscardSegment(context)
        }
        val card = FrameLayout(context).apply {
            background = roundedRect(color(R.color.dictate_overlay_menu_surface), dpf(16f))
            val p = dp(MENU_PADDING_DP)
            setPadding(p, p, p, p)
            clipToOutline = true
            isClickable = true
            elevation = dpf(8f)
            addView(list, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ))
        }
        val scrim = FrameLayout(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { hidePromptMenu() }
            addView(card, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        menuView = scrim
        runCatching {
            service.noteOwnWindowChange()
            windowManager.addView(scrim, lp)
            menuAdded = true
        }
    }

    private fun showSnippetsPickerMenu(allPrompts: List<PromptModel>) {
        if (menuAdded) {
            hidePromptMenu()
            return
        }
        val snippets = allPrompts.mapNotNull { p ->
            val body = p.snippetBody() ?: return@mapNotNull null
            Triple(p, body, p.name.orEmpty())
        }
        val iconColor = color(R.color.dictate_overlay_icon)
        val surfaceColor = color(R.color.dictate_overlay_menu_surface)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(12)
            setPadding(p, p, p, p)
        }
        val searchBox = android.widget.EditText(context).apply {
            hint = context.getString(R.string.dictate__overlay_snippets_search_hint)
            setTextColor(iconColor)
            setHintTextColor(ColorUtils.setAlphaComponent(iconColor, 140))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isSingleLine = true
            val hz = dp(12)
            val vt = dp(8)
            setPadding(hz, vt, hz, vt)
            background = roundedRect(ColorUtils.setAlphaComponent(iconColor, 18), dpf(10f))
        }
        container.addView(searchBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(8) })
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun render(query: String) {
            list.removeAllViews()
            val q = query.trim().lowercase()
            val filtered = if (q.isEmpty()) snippets else snippets.filter { (p, body, name) ->
                name.lowercase().contains(q) || body.lowercase().contains(q) ||
                    p.trigger.orEmpty().lowercase().contains(q)
            }
            if (filtered.isEmpty()) {
                list.addView(TextView(context).apply {
                    text = context.getString(R.string.dictate__overlay_snippets_empty)
                    setTextColor(ColorUtils.setAlphaComponent(iconColor, 160))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(dp(12), dp(14), dp(12), dp(14))
                })
                return
            }
            filtered.forEach { (_, body, name) ->
                val display = if (name.isNotBlank()) "$name\n$body" else body
                list.addView(TextView(context).apply {
                    text = display
                    setTextColor(iconColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_dictate_prompt_snippet, 0, 0, 0)
                    compoundDrawablePadding = dp(10)
                    TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(iconColor))
                    setOnClickListener {
                        hidePromptMenu()
                        vibrateTapIfEnabled()
                        DictateController.insertSnippetFromOverlay(context, body)
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        render("")
        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                render(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        val maxHeight = (screenHeight() * 0.50f).toInt()
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
                )
            }
        }.apply { addView(list) }
        container.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        container.addView(menuDivider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1),
        ).apply {
            topMargin = dp(6)
            bottomMargin = dp(4)
        })
        container.addView(TextView(context).apply {
            text = context.getString(R.string.dictate__overlay_snippets_manage)
            setTextColor(prefs.dictate.floatingButtonColor.get().toArgb())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(8))
            setOnClickListener {
                hidePromptMenu()
                openSettingsScreen("settings/dictate/prompts")
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        val cardWidth = (screenWidth() * 0.88f).toInt()
        val card = FrameLayout(context).apply {
            background = roundedRect(surfaceColor, dpf(16f))
            clipToOutline = true
            isClickable = true
            elevation = dpf(8f)
            addView(container, FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val scrim = FrameLayout(context).apply {
            setBackgroundColor(0x44000000)
            setOnClickListener { hidePromptMenu() }
            addView(card, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        menuView = scrim
        runCatching {
            service.noteOwnWindowChange()
            windowManager.addView(scrim, lp)
            menuAdded = true
        }
    }

    private fun showPinnedPickerMenu(pinnedEntries: List<DictateHistoryEntry>) {
        if (menuAdded) {
            hidePromptMenu()
            return
        }
        val iconColor = color(R.color.dictate_overlay_icon)
        val surfaceColor = color(R.color.dictate_overlay_menu_surface)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(12)
            setPadding(p, p, p, p)
        }
        container.addView(TextView(context).apply {
            text = context.getString(R.string.dictate__overlay_pinned_menu, pinnedEntries.size)
            setTextColor(iconColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(6), dp(12), dp(8))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (pinnedEntries.isEmpty()) {
            list.addView(TextView(context).apply {
                text = context.getString(R.string.dictate__overlay_pinned_empty)
                setTextColor(ColorUtils.setAlphaComponent(iconColor, 160))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(12), dp(14), dp(12), dp(14))
            })
        } else {
            pinnedEntries.forEach { entry ->
                val preview = entry.text.replace('\n', ' ').trim()
                val age = android.text.format.DateUtils.getRelativeTimeSpanString(
                    entry.createdAt, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
                ).toString()
                list.addView(TextView(context).apply {
                    text = "$preview\n$age"
                    setTextColor(iconColor)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_dictate_pin, 0, 0, 0)
                    compoundDrawablePadding = dp(10)
                    TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(iconColor))
                    setOnClickListener {
                        hidePromptMenu()
                        vibrateTapIfEnabled()
                        DictateController.insertHistoryEntryFromOverlay(context, entry)
                    }
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        val maxHeight = (screenHeight() * 0.50f).toInt()
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
                )
            }
        }.apply { addView(list) }
        container.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        container.addView(menuDivider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1).coerceAtLeast(1),
        ).apply {
            topMargin = dp(6)
            bottomMargin = dp(4)
        })
        container.addView(TextView(context).apply {
            text = context.getString(R.string.dictate__overlay_pinned_manage)
            setTextColor(prefs.dictate.floatingButtonColor.get().toArgb())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(8))
            setOnClickListener {
                hidePromptMenu()
                openSettingsScreen("settings/dictate/history")
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        val cardWidth = (screenWidth() * 0.88f).toInt()
        val card = FrameLayout(context).apply {
            background = roundedRect(surfaceColor, dpf(16f))
            clipToOutline = true
            isClickable = true
            elevation = dpf(8f)
            addView(container, FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val scrim = FrameLayout(context).apply {
            setBackgroundColor(0x44000000)
            setOnClickListener { hidePromptMenu() }
            addView(card, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        menuView = scrim
        runCatching {
            service.noteOwnWindowChange()
            windowManager.addView(scrim, lp)
            menuAdded = true
        }
    }

    private fun hidePromptMenu() {
        val v = menuView
        if (menuAdded && v != null) runCatching { windowManager.removeView(v) }
        menuAdded = false
        menuView = null
    }

    /**
     * The icon this prompt wears on the keyboard's prompt strip, as a drawable the menu can use.
     *
     * Deliberately the same three-way split as `dictatePromptIcon` — snippet, needs-a-selection,
     * everything else — so a prompt looks the same wherever the user meets it. If that split ever
     * changes, both places change together.
     */
    private fun promptIcon(prompt: PromptModel): Int = when {
        prompt.snippetBody() != null -> R.drawable.ic_dictate_prompt_snippet
        prompt.requiresSelection -> R.drawable.ic_dictate_prompt_selection
        else -> R.drawable.ic_dictate_prompt_auto
    }

    /** Runs one of the menu's actions (#408). The menu is already closed by the time this is called. */
    private fun runMenuAction(action: BubbleMenuAction) = when (action) {
        BubbleMenuAction.LANGUAGE -> Unit // its rows set the language themselves; see addPromptMenu
        BubbleMenuAction.TRANSCRIBE_FILE -> launchFromBubble(TranscribeShareActivity.pickIntent(context))
        BubbleMenuAction.INSERT -> { DictateController.reinsertLastDictationFromOverlay() }
        BubbleMenuAction.HISTORY -> openSettingsScreen("settings/dictate/history")
        BubbleMenuAction.SETTINGS -> openSettingsScreen("settings/dictate")
    }

    /**
     * The hairline that separates the menu's actions (#408) from the prompts below them.
     *
     * It measures itself at **no** width until it is given an exact one. A bare [View] takes the whole
     * width it is offered under an AT_MOST spec, so an ordinary divider made the menu as wide as its cap
     * instead of as wide as its longest row — a line has nothing to say about how wide the card should
     * be. The row above it decides that, and the vertical [LinearLayout] then stretches every
     * MATCH_PARENT child, this one included, to the width it settled on.
     */
    private fun menuDivider(): View = object : View(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val exact = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY
            setMeasuredDimension(
                if (exact) MeasureSpec.getSize(widthMeasureSpec) else 0,
                MeasureSpec.getSize(heightMeasureSpec),
            )
        }
    }.apply {
        setBackgroundColor(ColorUtils.setAlphaComponent(color(R.color.dictate_overlay_icon), 40))
    }

    /**
     * Opens one of our own screens from the bubble, which is the first thing this overlay starts that is
     * not a dictation.
     *
     * A new task because an accessibility service has no activity of its own to grow a back stack on —
     * the same launch the keyboard's error chips already use ([DictateController.openProviderSettings]).
     * Activity starts are allowed from here: a service the system itself binds, which an accessibility
     * service is, is exempt from the background-start restriction.
     */
    private fun launchFromBubble(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /**
     * Opens a settings screen by its deep link. The component is named explicitly rather than left to
     * resolution, and CATEGORY_BROWSABLE is required — without it [FlorisAppActivity] reads a VIEW
     * intent as an extension import and lands somewhere else entirely.
     */
    private fun openSettingsScreen(path: String) = launchFromBubble(
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse("ui://florisboard/$path"),
            context,
            FlorisAppActivity::class.java,
        ).addCategory(Intent.CATEGORY_BROWSABLE),
    )

    private fun roundedRect(colorInt: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
        setColor(colorInt)
    }

    /** Places the cancel button on the inward side of the bubble, vertically centered, tracking its position. */
    private fun positionCancel() {
        val clp = cancelParams ?: return
        val cancel = cancelView ?: return
        val blp = params ?: return
        val bubble = rootView ?: return
        val cw = cancelSize
        val gap = sideButtonGap
        // The skin's pinned height when the view has not measured yet: this runs the moment the button is
        // added, and a height of zero would centre the circle half a diameter above the bubble.
        val bubbleHeight = bubble.height.takeIf { it > 0 } ?: skin?.shapeHeight ?: cw
        clp.y = (blp.y + (bubbleHeight - cw) / 2).coerceIn(0, (screenHeight() - cw).coerceAtLeast(0))
        // Put the cancel button on the side that has more room (the inward side). The side itself is read
        // from [sideIsRight], which the drag updates from the bubble's current centre as it moves — so the
        // button still flips on crossing the middle of the screen, in step with the row beside it.
        // Also measured to the visible shape, so the gap looks the same whichever design is on.
        clp.x = BubbleSideButton.slotX(
            slot = 0, sideIsRight = sideIsRight, bubbleLeft = leftX(), bubbleWidth = bubble.width,
            inset = skin?.visualInset ?: 0, gap = gap, size = cw, screenWidth = screenWidth(),
        )
        if (cancelAdded) runCatching { windowManager.updateViewLayout(cancel, clp) }
    }

    private val skinHost = object : BubbleSkinHost {
        override val context: Context get() = this@DictateBubbleController.context
        override val accentColor: Int get() = this@DictateBubbleController.accentColor
        override val sizeScale: Float get() = this@DictateBubbleController.sizeScale
        override val cancelSize: Int get() = this@DictateBubbleController.cancelSize
        override fun color(colorRes: Int): Int = this@DictateBubbleController.color(colorRes)
        override fun contrastForeground(bg: Int): Int = this@DictateBubbleController.contrastForeground(bg)
        override fun lighten(color: Int, amount: Float): Int = this@DictateBubbleController.lighten(color, amount)
        override fun darken(color: Int, amount: Float): Int = this@DictateBubbleController.darken(color, amount)
        override fun dp(value: Int): Int = this@DictateBubbleController.dp(value)
        override fun dpf(value: Float): Float = this@DictateBubbleController.dpf(value)
        override fun sdp(value: Int): Int = this@DictateBubbleController.sdp(value)
        override fun sdpf(value: Float): Float = this@DictateBubbleController.sdpf(value)
        override fun circle(colorRes: Int): GradientDrawable = this@DictateBubbleController.circle(colorRes)
    }

    private val barActions = object : BubbleBarActions {
        override fun openHistoryAndPasteMenu() = showHistoryAndPasteMenu()
        override fun pasteLast() {
            DictateController.reinsertLastDictationFromOverlay()
        }
        override fun togglePause() {
            DictateController.togglePause(context)
        }
        override fun flushSegment() {
            DictateController.flushSegment(context)
        }
        override fun stopRecording() = onTap()
        override fun stopRecordingAndEnter() {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            DictateController.stopRecordingAndEnter(context)
        }
        override fun togglePendingSendEnter() {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            DictateController.togglePendingSendEnter()
        }
        override fun startRecordingWhileTranscribing() {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            weStartedDictation = true
            captureDictationScreenshot()
            DictateController.startRecordingWhileTranscribing(context, DictateController.OutputTarget.OVERLAY)
        }
        override fun cancelRecording() {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            DictateController.abortActiveOperation(context)
        }
        override fun setMinimized(minimized: Boolean) {
            if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
            overlayMinimized = minimized
            skin?.onMinimizedChanged(minimized)
            syncShapeSize()
            if (added) pushBubble()
            managePreview(DictateController.interimText.value, DictateController.state.value)
        }
    }

    private fun createView(): View {
        val newSkin = when (currentDesign) {
            DictateFloatingButtonDesign.RING -> RingSkin(skinHost)
            DictateFloatingButtonDesign.PILL -> PillSkin(skinHost)
            DictateFloatingButtonDesign.ORB -> OrbSkin(skinHost)
            DictateFloatingButtonDesign.CLOUD -> CloudSkin(skinHost)
            DictateFloatingButtonDesign.AURORA -> AuroraSkin(skinHost)
            DictateFloatingButtonDesign.LATTICE -> LatticeSkin(skinHost)
            DictateFloatingButtonDesign.HANDY_BAR -> HandyCompactBarSkin(skinHost, barActions)
        }
        newSkin.onSegmentedChanged(
            DictateController.segmentedRecording.value,
            DictateController.segmentsInFlight.value,
        )
        newSkin.onPendingSendEnterChanged(DictateController.pendingSendEnter.value)
        newSkin.onAutoSplitChanged(prefs.dictate.longformMode.get() == DictateLongformMode.AUTO)
        newSkin.onMinimizedChanged(overlayMinimized)
        newSkin.onEditableFocusChanged(DictateAccessibilityService.editableFocused.value)
        skin = newSkin
        // Before the first layout pass: a pill built for the right edge has to be mirrored already when it
        // is measured, or its first frame is the unmirrored one. Pushed straight at the skin rather than
        // through [setSide], which would find the side unchanged and tell a skin that no longer exists.
        newSkin.onAnchorSideChanged(sideIsRight)
        // The window the finger meets: a transparent view sized to the shape the user sees. The visuals
        // live in a window of their own — see [positionVisual] for why.
        val root: View = if (BuildConfig.BUILD_TYPE != "release") {
            val badge = TextView(context).apply {
                text = "BETA"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f)
                setTypeface(Typeface.DEFAULT_BOLD)
                includeFontPadding = false
                setPadding(dp(3), dp(1), dp(3), dp(1))
                background = GradientDrawable().apply {
                    setColor(0xFFFF8F00.toInt())
                    cornerRadius = dpf(6f)
                    setStroke(dp(1), 0xCC000000.toInt())
                }
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            betaBadgeView = badge
            FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                addView(
                    badge,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END,
                    ).apply {
                        topMargin = dp(1)
                        marginEnd = dp(1)
                    },
                )
            }
        } else {
            betaBadgeView = null
            View(context)
        }
        attachTouch(root)
        // React only when the view's *width* changes (the pill expanding/collapsing). A plain position
        // change from dragging/snapping also fires this listener, and re-clamping then would fight the
        // drag — pulling the bubble back to the edge mid-drag (flicker). The width check ignores those,
        // so dragging is smooth and it only snaps back on release (via snapToEdge).
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (needsInitialPlacement && right - left > 0) {
                // First time the bubble has a real size: drop it at the default spot (right edge + margin,
                // vertically centered). Independent of snap-to-edge so the margin is always there.
                needsInitialPlacement = false
                applyInitialPlacement()
            } else if (kotlin.math.abs((right - left) - (oldRight - oldLeft)) > dp(2)) {
                // Only real size changes. The pill's running timer used to nudge the width by a fraction of
                // a pixel every second, and repositioning the window on each of those made the whole bubble
                // visibly flicker (#231). This is the invisible touch window now, sized to the settled
                // shape in one step per state, so a nudge cannot reach it at all.
                repositionForSize()
                positionSideButtons() // keep the buttons beside the (resized) pill
            } else if ((bottom - top) != (oldBottom - oldTop)) {
                // Height alone changing never moved the bubble, but the cancel button is centred on that
                // height — and it is placed before the bubble has measured, so at the larger button sizes
                // it ended up sitting slightly high beside the pill until something else nudged it.
                positionSideButtons()
            }
        }
        newSkin.applyState(DictateController.state.value)
        return root
    }

    /** Rebuilds the view with the currently selected skin, preserving whether it was shown. */
    private fun rebuildSkin() {
        val wasShown = added
        hide()
        skin?.destroy()
        skin = null
        rootView = null
        betaBadgeView = null
        visualParams = null
        // The side buttons are built once at the scale in force at the time and then cached, so
        // without dropping them here they kept the size they were born with — which is how a smaller button
        // ended up beside a cancel circle bigger than itself.
        cancelView = null
        cancelParams = null
        pauseView = null
        pauseIcon = null
        pauseParams = null
        previewView = null
        previewHost = null
        previewParams = null
        undoView = null
        undoParams = null
        lastAppliedState = null // fresh skin starts blank; force the next applyState to paint it
        if (wasShown) ensureShown()
    }

    private fun createParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Measured from the wall the bubble is on, not from the left of the screen — see [wallGravity].
            gravity = Gravity.TOP or wallGravity(sideIsRight)
            // Rough seed: a screen's width past that wall, i.e. off-screen on the side it will appear from,
            // so nothing flashes at an edge before the bubble is measured. The exact default (the edge
            // margin, vertically centered) is applied in applyInitialPlacement once we know the bubble's
            // size; the anchor field already points at the same side, so nothing has to say so twice.
            x = -screenWidth()
            y = (screenHeight() * 2 / 5 - dp(28)).coerceAtLeast(0)
        }
    }

    /** Params for the canvas window; see [positionVisual] for what it is and why it is untouchable. */
    private fun createVisualParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            skin?.canvasWidth ?: WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or wallGravity(sideIsRight)
            // Seeded off-screen like the touch window; [positionVisual] derives the real place from it.
            x = -screenWidth()
            y = 0
        }
    }

    // --- Touch: tap toggles dictation, drag repositions + snaps to the edge ----------------------

    private fun attachTouch(view: View) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        var downX = 0f
        var downY = 0f
        var startLeft = 0
        var startY = 0
        var moved = false
        var longPressFired = false
        val longPress = Runnable {
            if (!moved) {
                longPressFired = true
                onLongPress()
            }
        }
        view.setOnTouchListener { v, e ->
            val lp = params ?: return@setOnTouchListener false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startLeft = leftX()
                    startY = lp.y
                    moved = false
                    longPressFired = false
                    snapAnim?.cancel()
                    cancelDim()
                    applyDim(false) // wake the bubble on touch
                    v.postDelayed(longPress, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop) {
                        moved = true
                        v.removeCallbacks(longPress) // a drag cancels the pending long-press
                    }
                    if (moved) {
                        val maxX = (screenWidth() - v.width).coerceAtLeast(0)
                        val maxY = (screenHeight() - v.height).coerceAtLeast(0)
                        val left = (startLeft + dx.toInt()).coerceIn(0, maxX)
                        lp.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        // Turn the row round the instant the bubble's centre crosses the middle, which is
                        // the same instant the cancel button jumps to the other side (#399). Before the new
                        // x is written, since the side is also the wall that x is measured from — and before
                        // the buttons are placed, since mirroring is what decides where their side is.
                        setSide(left + v.width / 2 >= screenWidth() / 2)
                        setLeftX(left)
                        pushBubble()
                        positionSideButtons() // keep the buttons following the bubble
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longPress)
                    when {
                        longPressFired -> Unit // handled by the long-press (prompt menu)
                        !moved -> if (skin?.onTapAt(e.x, e.y) != true) onTap()
                        // When snapping is off the bubble stays where it was dropped (already clamped within
                        // the screen by ACTION_MOVE); otherwise it animates to the nearer side edge.
                        prefs.dictate.floatingButtonSnapToEdge.get() -> snapToEdge()
                    }
                    if (moved) rememberCurrentPosition()
                    if (DictateController.state.value is DictateController.UiState.Idle) {
                        scheduleDim() // restart the idle timer after the interaction
                    } else {
                        cancelDim()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Gap between the screen edge and the shape the user actually sees when the bubble is parked at a side.
     *
     * Every caller has to go through here. There used to be two spellings of it — one subtracting the
     * skin's [BubbleSkin.visualInset] and one not — so the same button sat at two different distances
     * depending on how it got there: dragged and snapped, or laid out afresh after a design, size or colour
     * change. It is measured to the visible shape, so the glow designs' empty halo does not count as part
     * of the gap.
     */
    private fun edgeMargin(maxX: Int): Int =
        (dp(EDGE_MARGIN_DP) - (skin?.visualInset ?: 0)).coerceAtLeast(0).coerceAtMost(maxX / 2)

    /** Animates the bubble to whichever side edge is nearer, clamping the vertical position on screen. */
    private fun snapToEdge() {
        val lp = params ?: return
        val v = rootView ?: return
        val maxX = (screenWidth() - v.width).coerceAtLeast(0)
        val margin = edgeMargin(maxX)
        lp.y = lp.y.coerceIn(0, (screenHeight() - v.height).coerceAtLeast(0))
        // The drag decided which side; read that off the dropped position before animating towards it.
        // After the clamp, so a drop past the bottom edge is anchored where it lands, not where it went.
        captureAnchor()
        // The window is measured from the wall it is on, so the resting place is the same number on either
        // side: the margin.
        val targetX = margin
        snapAnim?.cancel()
        snapAnim = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                lp.x = it.animatedValue as Int
                pushBubble()
                positionSideButtons() // let the buttons ride along to the edge
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    rememberCurrentPosition() // persist the final snapped position for this app
                }
            })
            start()
        }
    }

    /**
     * Keeps the window on screen after a size change (the pill opening or closing).
     *
     * The end the user is pointing at holds still by construction: the window is measured from the wall
     * the bubble is on ([wallGravity]), so the window manager pins that edge itself, in the same relayout
     * that carries the new size. It used to be pinned from here instead, by moving x by the change in
     * width once the layout had happened — one frame after the window had already grown at the old x. On
     * the right the far edge therefore poked out and snapped back on every frame of the open animation,
     * and the small steps at its tail fell under the guard in the layout listener and were never made up
     * at all; the left never needed moving and never juddered.
     *
     * What is left to do is the far end: a snapped bubble is put back at its margin, a free one is kept
     * from running off the opposite edge of the screen.
     */
    private fun repositionForSize() {
        val lp = params ?: return
        val v = rootView ?: return
        if (!added) return
        val maxX = (screenWidth() - v.width).coerceAtLeast(0)
        val maxY = (screenHeight() - v.height).coerceAtLeast(0)
        val snapped = prefs.dictate.floatingButtonSnapToEdge.get()
        val nx = (if (snapped) edgeMargin(maxX) else lp.x).coerceIn(0, maxX)
        val ny = lp.y.coerceIn(0, maxY)
        if (nx != lp.x || ny != lp.y) {
            lp.x = nx
            lp.y = ny
            pushBubble()
        }
    }

    /** Places the bubble at its default spot — right edge with a margin, ~60% up from the bottom — once it
     *  has been measured. Used for the first show; the margin is applied whether or not snap-to-edge is on. */
    private fun applyInitialPlacement() {
        val lp = params ?: return
        val v = rootView ?: return
        // A position remembered from a previous run beats the default. It was restored before the bubble
        // had a size to place it against, so this is the first moment it can actually be honoured.
        if (anchorIsPlaced) {
            applyAnchor()
            return
        }
        val maxX = (screenWidth() - v.width).coerceAtLeast(0)
        val maxY = (screenHeight() - v.height).coerceAtLeast(0)
        val margin = edgeMargin(maxX)
        setLeftX((maxX - margin).coerceAtLeast(0))
        // Vertically center the bubble at ~60% up from the bottom edge (≈40% down from the top).
        lp.y = (screenHeight() * 2 / 5 - v.height / 2).coerceIn(0, maxY)
        // Read the anchor off the spot we just placed, rather than the other way round: the default keeps
        // its margin to the edge, and the margin is a length that only exists once the bubble is measured.
        captureAnchor()
        pushBubble()
    }

    /**
     * The size of the area the bubble's coordinates are measured in — which is **not** the display.
     *
     * `WindowManager.LayoutParams.x/y` are relative to the window's parent frame, and this window does not
     * ask for `FLAG_LAYOUT_IN_SCREEN`, so that frame is the display minus the system decorations. In
     * portrait the difference is only vertical and nothing gives it away. In landscape it is horizontal:
     * on a Galaxy A55 the camera cutout takes a strip off the side, and the frame is 2251 px wide on a
     * 2340 px display. Measuring against the display and placing against the frame put the bubble 89 px
     * further out than there was room for, and it hung over the edge (issue #323, found on hardware).
     *
     * The system-bar insets are subtracted as well as the cutout, even though the frame does not always
     * shrink for them — a gesture bar does not inset it, a three-button navigation bar does, and in
     * landscape that one sits on a side too. Subtracting one too many costs the bubble a few pixels of
     * reach at an edge it was never parked against; subtracting one too few puts it off the screen, where
     * it cannot be dragged back. Only one of those two is recoverable.
     *
     * Read fresh on every call, never cached: the answer changes underneath a running overlay whenever the
     * device is rotated, unfolded or moved into split screen, which is the whole of the issue.
     */
    private fun screenWidth(): Int = screenSize().x

    private fun screenHeight(): Int = screenSize().y

    private fun screenSize(): Point {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return Point(
                (metrics.bounds.width() - insets.left - insets.right).coerceAtLeast(0),
                (metrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(0),
            )
        }
        val dm = context.resources.displayMetrics
        return Point(dm.widthPixels, dm.heightPixels)
    }

    /** How far the bubble can travel horizontally, i.e. the x of the right edge. */
    private fun travelX(): Int = (screenWidth() - (rootView?.width ?: 0)).coerceAtLeast(0)

    /** How far the bubble can travel vertically, i.e. the y of the bottom edge. */
    private fun travelY(): Int = (screenHeight() - (rootView?.height ?: 0)).coerceAtLeast(0)

    /** Reads the anchor back out of wherever the window currently sits. */
    private fun captureAnchor() {
        val lp = params ?: return
        anchor = BubbleAnchor.capture(leftX(), lp.y, travelX(), travelY())
        anchorIsPlaced = true
        syncSkinToAnchor()
    }

    /**
     * Which half of the screen the bubble is on, as the single answer everything that has a side takes
     * its side from: the cancel button, the undo button, the way a growing design lays its row out, and
     * the wall the window itself is measured from — which is what decides which end of the bubble holds
     * still when it changes width (#399, [wallGravity]).
     *
     * It used to be worked out three times over, and that was survivable only as long as the pieces
     * involved could not contradict each other. Once the row itself has a side, they can: the cancel
     * button flips the moment the bubble's centre crosses the middle of the screen, mid-drag, and a row
     * that waited for the drop would have sat the wrong way round against a button that had already
     * moved. One value, set in one place, cannot disagree with itself.
     */
    private var sideIsRight = true

    /**
     * The window gravity for the wall the bubble is on.
     *
     * The window is measured *from that wall*: its x is the gap to the wall, and the edge against the
     * wall is the one the window manager keeps still when the window changes size, in the same relayout
     * that carries the new size. The left side has always worked this way, which is why the pill opened
     * smoothly there; the right side used to be measured from the left as well and moved by hand a frame
     * later, and juddered. Measured from its own wall it is the left side's mirror image.
     *
     * LEFT and RIGHT rather than START and END on purpose: END is resolved through the layout direction,
     * and which wall the bubble is parked at has nothing to do with the language.
     */
    @SuppressLint("RtlHardcoded")
    private fun wallGravity(onRight: Boolean): Int = if (onRight) Gravity.RIGHT else Gravity.LEFT

    /**
     * The window's left edge, whichever wall its params measure from.
     *
     * The controller keeps thinking in left edges — the anchor, the drag and the side buttons all do —
     * and only the params speak in gaps to the wall. [bubbleXFromWall] translates, and is its own inverse,
     * so [setLeftX] is the same conversion the other way round.
     */
    private fun leftX(): Int {
        val lp = params ?: return 0
        return bubbleXFromWall(lp.x, rootView?.width ?: 0, screenWidth(), sideIsRight)
    }

    /** Writes a left edge into the params in the terms of the wall they measure from; not pushed to the window. */
    private fun setLeftX(left: Int) {
        val lp = params ?: return
        lp.x = bubbleXFromWall(left, rootView?.width ?: 0, screenWidth(), sideIsRight)
    }

    /** Pushes the touch window's params to the window manager, and moves the canvas with it. */
    private fun pushBubble() {
        val v = rootView
        val lp = params
        if (added && v != null && lp != null) runCatching { windowManager.updateViewLayout(v, lp) }
        positionVisual()
    }

    /**
     * Puts the canvas window where the touch window says the shape is.
     *
     * Why two windows at all: the pill grows when a recording starts, and a window that grows with it is
     * resized on every frame of that animation. The window manager applies each new size and position in
     * a transaction of its own, the app's buffer for that size arrives in another, and nothing ties the
     * two together for a client-requested resize — `WindowManagerService.relayoutWindow` hands out a sync
     * id only inside a sync group (a transition, an IME animation), never for a plain relayout. Measured
     * on the A55 (2026-09-17, 60 fps screen recording of the open animation): the position advanced on
     * every frame with the requested width while the buffer caught up only every 7–13 frames, so the
     * whole pill, stop glyph included, slid inwards on a stale buffer and jumped back out by 20–40 px on
     * each fresh one, into the shadow margin. Which end the position is measured from (#399) changes
     * nothing about that; the left side was only ever smooth because its position never changes.
     *
     * So the visible window is never resized. It is a canvas as wide as the open pill plus the same again
     * on the far side, centred on the button, and the pill grows *inside* it — an ordinary in-window
     * animation with no relayout involved. Its transparent parts must not swallow taps, so it carries
     * [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE] (accessibility overlays count as trusted overlays,
     * so touches pass straight through to the app), and the window the finger meets is a separate,
     * transparent one sized to the settled shape — resized on a state change, which nobody can see. The
     * two are moved together and land in the same frame, the window manager placing both in one surface
     * placement; and the touch window is invisible in any case, so only the canvas is ever seen moving.
     *
     * The canvas is centred on the button rather than hung off its inboard side so that changing sides
     * mid-drag re-expresses the same frame instead of moving the window — see [BubbleSkin.canvasOverhang].
     */
    private fun positionVisual() {
        val lp = params ?: return
        val vlp = visualParams ?: return
        val s = skin ?: return
        vlp.gravity = Gravity.TOP or wallGravity(sideIsRight)
        // The canvas reaches past the shape on the wall side by its overhang, so it sits that much closer
        // to the wall — off-screen, for the pill. It is as tall as the shape, so y is simply shared.
        vlp.x = lp.x - s.canvasOverhang
        vlp.y = lp.y
        if (visualAdded) runCatching { windowManager.updateViewLayout(s.root, vlp) }
    }

    /**
     * Sizes the touch window to the shape the skin reports for its state. Nobody can see this window, so
     * a size change here costs nothing — which is the whole point of keeping it apart from the canvas.
     */
    private fun syncShapeSize() {
        val lp = params ?: return
        val s = skin ?: return
        if (lp.width == s.shapeWidth && lp.height == s.shapeHeight) return
        lp.width = s.shapeWidth
        lp.height = s.shapeHeight
        val v = rootView
        if (added && v != null) {
            service.noteOwnWindowChange()
            runCatching { windowManager.updateViewLayout(v, lp) }
        }
    }

    /**
     * Moves everything that has a side onto [onRight], if that is not where it already is.
     *
     * The window's params are re-expressed from the new wall first, frame unchanged, and pushed at once:
     * a window still measured from the old wall would grow the wrong way if the pill opened before
     * anything else had reason to update it. The skin is told before the buttons are placed, because
     * mirroring the row is what changes where the inward side *is* — placing them first would put them
     * beside the shape as it was.
     */
    private fun setSide(onRight: Boolean) {
        if (sideIsRight == onRight) return
        val left = leftX() // read through the old wall, before the side changes hands
        sideIsRight = onRight
        params?.let { lp ->
            lp.gravity = Gravity.TOP or wallGravity(onRight)
            setLeftX(left)
            pushBubble()
        }
        skin?.onAnchorSideChanged(onRight)
        positionSideButtons()
    }

    /**
     * Tells the skin which wall the bubble is parked at, so a design that grows can grow the right way
     * (#399). Called from every place the anchor is set — read back off the screen, or restored for an
     * app — and once for each freshly built skin, which is the whole of it: nothing else assigns [anchor].
     */
    private fun syncSkinToAnchor() {
        setSide(anchoredToRight)
    }

    /**
     * Moves the window to where the anchor points on the *current* screen.
     *
     * Deliberately one-way: this never reads the position back. Every caller runs at a moment when the
     * geometry is in flux — a hinge delivers several configuration changes for one movement — and an
     * apply that also captured would fold each intermediate state into the anchor and walk the bubble
     * across the screen.
     */
    private fun applyAnchor() {
        val lp = params ?: return
        val maxX = travelX()
        val maxY = travelY()
        val nx = anchor.toX(maxX, edgeMargin(maxX), prefs.dictate.floatingButtonSnapToEdge.get())
        val ny = anchor.toY(maxY)
        // The only way to observe where the bubble ended up without guessing at a screenshot. Debug builds
        // only; flog compiles out of a release.
        flogDebug {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager.currentWindowMetrics.bounds.let { "${it.width()}x${it.height()}" }
            } else {
                "?"
            }
            "Bubble anchor ${anchor.edge} x=${anchor.xFraction} y=${anchor.yFraction} " +
                "-> ($nx, $ny) travel ${maxX}x$maxY in frame ${screenWidth()}x${screenHeight()} " +
                "of display $display"
        }
        if (nx == leftX() && ny == lp.y) return
        setLeftX(nx)
        lp.y = ny
        pushBubble()
        positionSideButtons()
    }

    /**
     * Puts the bubble back on screen after the screen itself changed shape — rotation, a foldable opening,
     * a move into or out of split screen.
     *
     * Nothing used to react to this at all. The window keeps raw coordinates and carries
     * [WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS], so an x measured on a wider screen was simply
     * drawn past the edge of a narrower one and stayed there; only an unrelated event that happened to
     * re-clamp the position (an app switch, a skin resize) brought it back.
     *
     * Runs regardless of the "remember position per app" setting: that setting decides whether an anchor
     * is filed under a package, not whether the bubble is allowed to stay on screen.
     */
    fun onScreenGeometryChanged() {
        applyAnchor()
        // The metrics can still describe the old screen when the callback arrives. One trip through the
        // view's own queue lands after the window has been laid out again; applying twice costs nothing
        // because the second pass finds the position already correct and returns.
        rootView?.post { applyAnchor() }
    }

    /** Saves the bubble position for the leaving app and restores the position saved for the new app. */
    private fun onForegroundPackageChanged(pkg: String?) {
        if (!prefs.dictate.floatingButtonRememberPosition.get()) {
            currentPackage = pkg
            return
        }
        rememberCurrentPosition()
        currentPackage = pkg
        val saved = pkg?.let { prefs.dictate.floatingButtonPositions.get().toMap()[it] } ?: return
        anchor = saved
        anchorIsPlaced = true
        syncSkinToAnchor()
        applyAnchor()
    }

    /**
     * Files the current position under the foreground app, in preferences rather than in memory.
     *
     * The anchor is read back even when the per-app setting is off: it describes where the bubble *is*,
     * which the next geometry change needs whether or not anyone asked for it to be remembered. Only the
     * filing under a package name is what the setting governs.
     *
     * Nothing is written before the bubble has been placed for the first time. The service can be
     * connected long before the preference store has finished loading — at boot, for instance — and a
     * position for a bubble that has never been on screen would only overwrite the real ones with a
     * default.
     */
    private fun rememberCurrentPosition() {
        if (needsInitialPlacement) return
        captureAnchor()
        if (!prefs.dictate.floatingButtonRememberPosition.get()) return
        val pkg = currentPackage ?: return
        val stored = prefs.dictate.floatingButtonPositions.get().toMap()
        stored.remove(pkg) // re-insert at the back, so the list stays in least-recently-used order
        stored[pkg] = anchor
        // The write is suspending; the read above is not, and is done before the launch so the map cannot
        // be built from a store that a second drag has already moved on from.
        scope.launch { prefs.dictate.floatingButtonPositions.set(BubbleAnchors.of(stored)) }
    }

    private fun scheduleDim() {
        cancelDim()
        if (!BubbleVisibility.canAutoDim(added, prefs.dictate.floatingButtonAutoDim.get(), DictateController.state.value)) return
        dimJob = scope.launch {
            delay(AUTO_DIM_DELAY_MS)
            if (BubbleVisibility.canAutoDim(added, prefs.dictate.floatingButtonAutoDim.get(), DictateController.state.value)) {
                applyDim(true)
            }
        }
    }

    private fun cancelDim() {
        dimJob?.cancel()
        dimJob = null
    }

    /** Cancels any pending/running auto-dim animation and immediately restores full scale and opacity. */
    private fun resetDimVisualsImmediate() {
        cancelDim()
        dimmed = false
        skin?.root?.apply {
            animate().cancel()
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
        }
        betaBadgeView?.apply {
            animate().cancel()
            alpha = 1f
        }
    }

    /** Fades + shrinks the bubble to a small dot (or restores it), pivoting toward the anchored edge. */
    private fun applyDim(dim: Boolean) {
        if (dim && !BubbleVisibility.canAutoDim(added, prefs.dictate.floatingButtonAutoDim.get(), DictateController.state.value)) {
            return
        }
        val view = skin?.root ?: run {
            if (!dim) dimmed = false
            return
        }
        val needsVisualRestore = !dim && (view.scaleX != 1f || view.scaleY != 1f || view.alpha != 1f)
        if (dimmed == dim && !needsVisualRestore) return
        dimmed = dim
        view.animate().cancel()
        betaBadgeView?.animate()?.cancel()
        // Shrink toward the wall the bubble is on, so the dimmed dot stays put instead of appearing to
        // drift toward the middle. [sideIsRight] is read off the live position while dragging, so it is
        // never stale here. The pivot is the button's wall-side edge *inside the canvas*, which reaches
        // past the button on both sides (see [positionVisual]).
        val overhang = skin?.canvasOverhang ?: 0
        view.pivotX = if (sideIsRight) (view.width - overhang).toFloat() else overhang.toFloat()
        view.pivotY = view.height / 2f
        view.animate()
            .alpha(if (dim) 0.45f else 1f)
            .scaleX(if (dim) 0.5f else 1f)
            .scaleY(if (dim) 0.5f else 1f)
            .setDuration(200)
            .start()
        betaBadgeView?.animate()
            ?.alpha(if (dim) 0.45f else 1f)
            ?.setDuration(200)
            ?.start()
        // Keep the undo button in step with the bubble: hide it while dimmed, restore it on wake.
        if (dim) hideUndo() else manageUndo(DictateController.state.value, added)
    }

    internal fun vibrateTapIfEnabled() {
        if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
    }

    private fun vibrateTap() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    private fun onTap() {
        if (floatingButtonTapBuzzes(context, prefs)) vibrateTap()
        val current = DictateController.state.value
        // Recovery (#160): if the previous floating-button dictation failed but its recording was kept
        // (e.g. a flaky signal dropped the upload), a tap re-sends that audio instead of starting a new
        // recording — so the dictation isn't lost just because the bubble has no resend chip of its own.
        if (current is DictateController.UiState.Error &&
            current.action == DictateController.ErrorAction.RESEND
        ) {
            service.startMicForeground()
            weStartedDictation = true
            // Into the field this button is over, also when the keyboard started the dictation (#437).
            DictateController.sendRetainedAudio(context, DictateController.OutputTarget.OVERLAY)
            return
        }
        startingDictation { DictateController.onMicClick(context, DictateController.OutputTarget.OVERLAY) }
    }

    /**
     * Runs anything that may start a bubble dictation, with the microphone promoted to a foreground
     * service first — Android 14 refuses the microphone to a background service, so the promotion has to
     * be in place *before* capture starts. Demoted again when the dictation finishes, see
     * [manageForeground].
     *
     * Asked as "would this start a recording", not as "is the state exactly idle": every resting state the
     * machine can hold — a nudge, an interrupted recording, a failure with nothing to resend — starts one
     * just the same, and getting that wrong means recording without the promotion (#339).
     *
     * Every entry point that records goes through here. The prompt menu's Live Prompt (#230) did not, and
     * so recorded a spoken instruction with no promotion at all — the tap was the only path that had ever
     * been given one.
     */
    private fun hideKeyboardAndShiftDown() {
        if (!prefs.dictate.floatingButtonHideKeyboardShift.get()) return
        val imeHeight = DictateAccessibilityService.hideKeyboardAndMeasureHeight()
        val blp = params ?: return
        if (imeHeight <= 0) return
        if (keyboardShiftSavedY == null) keyboardShiftSavedY = blp.y
        val bh = rootView?.height?.takeIf { it > 0 } ?: skin?.shapeHeight ?: 0
        val maxY = (screenHeight() - bh).coerceAtLeast(0)
        blp.y = (blp.y + imeHeight).coerceIn(0, maxY)
        if (added) {
            pushBubble()
            positionSideButtons()
        }
    }

    private fun restoreKeyboardShiftIfNeeded() {
        val savedY = keyboardShiftSavedY ?: return
        keyboardShiftSavedY = null
        val blp = params ?: return
        val bh = rootView?.height?.takeIf { it > 0 } ?: skin?.shapeHeight ?: 0
        val maxY = (screenHeight() - bh).coerceAtLeast(0)
        blp.y = savedY.coerceIn(0, maxY)
        if (added) {
            pushBubble()
            positionSideButtons()
        }
    }

    private inline fun startingDictation(start: () -> Unit) {
        cancelPendingFocusInsert()
        if (DictateController.canStartRecording()) {
            hideKeyboardAndShiftDown()
            service.startMicForeground()
            weStartedDictation = true
            captureDictationScreenshot()
        }
        start()
    }

    private fun captureDictationScreenshot() {
        val seq = ++startScreenshotSeq
        clearStartScreenshot()
        DictateAccessibilityService.captureScreenshot { bmp ->
            if (seq != startScreenshotSeq) {
                if (bmp != null && !bmp.isRecycled) bmp.recycle()
                return@captureScreenshot
            }
            startScreenshot = bmp
        }
    }

    private fun takeStartScreenshot(): Bitmap? {
        val bmp = startScreenshot
        startScreenshot = null
        return bmp?.takeIf { !it.isRecycled }
    }

    private fun clearStartScreenshot() {
        val bmp = startScreenshot
        startScreenshot = null
        if (bmp != null && !bmp.isRecycled) bmp.recycle()
    }

    private fun armInsertOnNextFocus(text: String) {
        cancelPendingFocusInsert()
        pendingFocusInsert.arm(
            text = text,
            nowMs = SystemClock.uptimeMillis(),
            currentFocusSeq = DictateAccessibilityService.editableFocusSeq.value,
        )
        Toast.makeText(context, R.string.dictate__overlay_insert_next_armed, Toast.LENGTH_SHORT).show()
        pendingFocusTimeoutJob = scope.launch {
            delay(PendingFocusInsert.DEFAULT_TIMEOUT_MS + 50L)
            val expired = pendingFocusInsert.checkExpired(SystemClock.uptimeMillis())
            if (expired != null) onPendingFocusInsertExpired(expired)
        }
    }

    private fun handlePendingFocusInsert(focused: Boolean, seq: Long) {
        when (val action = pendingFocusInsert.onFocusUpdate(focused, seq, SystemClock.uptimeMillis())) {
            PendingFocusInsert.Action.None -> Unit
            is PendingFocusInsert.Action.Expired -> {
                cancelPendingFocusInsert()
                onPendingFocusInsertExpired(action.text)
            }
            is PendingFocusInsert.Action.Insert -> {
                cancelPendingFocusInsert()
                scope.launch {
                    delay(150L)
                    val ok = DictateAccessibilityService.injectText(action.text, verify = true)
                    if (ok) {
                        holdVisual(SUCCESS_HOLD_MS, BubbleFlashKind.SUCCESS)
                        Toast.makeText(context, R.string.dictate__overlay_insert_next_done, Toast.LENGTH_SHORT).show()
                    } else {
                        insertFailureDialog.show(
                            context.getString(R.string.dictate__overlay_insert_next_failed),
                            action.text,
                        )
                    }
                }
            }
        }
    }

    private fun onPendingFocusInsertExpired(text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard != null) {
            val copied = runCatching { clipboard.setPrimaryClip(ClipData.newPlainText("Dictate", text)) }
            if (copied.isSuccess) DictateAccessibilityService.lastClipText = text
        }
        Toast.makeText(context, R.string.dictate__overlay_insert_next_expired, Toast.LENGTH_LONG).show()
    }

    private fun cancelPendingFocusInsert() {
        pendingFocusTimeoutJob?.cancel()
        pendingFocusTimeoutJob = null
        pendingFocusInsert.cancel()
    }

    // --- State → visuals -------------------------------------------------------------------------

    private fun applyState(state: DictateController.UiState) {
        if (state !is DictateController.UiState.Idle) {
            val visual = skin?.root
            val needsRestore = dimmed || (visual != null && (visual.scaleX != 1f || visual.scaleY != 1f || visual.alpha != 1f))
            if (needsRestore) resetDimVisualsImmediate()
        }
        if (holding) return // a transient error/success flash is currently shown
        if (state == lastAppliedState) return // combine re-emits on focus/window churn; ignore no-op repeats
        val active = state is DictateController.UiState.Recording ||
            state is DictateController.UiState.Transcribing ||
            state is DictateController.UiState.Rewording
        if (!active && overlayMinimized) {
            overlayMinimized = false
            skin?.onMinimizedChanged(false)
        }
        skin?.applyState(state)
        syncShapeSize()
        lastAppliedState = state
    }

    /**
     * Reacts to a finished bubble dictation. On [DictateController.UiState.Error] it flashes the error
     * indicator on the button and shows the message as a toast (there is no inline text), then clears the
     * error — unless it offers an action — so the keyboard's own chip does not also fire. A clean finish
     * (a busy state returning to idle) flashes a brief success check; a plain cancel just resets the flag.
     * A dictation the keyboard started and the user left for another app is reported too (#437); the rule
     * is [BubbleVisibility.reportsEnd].
     */
    private fun reportTerminalState(state: DictateController.UiState, wasShown: Boolean, keyboardShown: Boolean) {
        when (state) {
            is DictateController.UiState.Error -> if (state.rescuedText != null) {
                weStartedDictation = false
                insertFailureDialog.show(state.message, state.rescuedText, takeStartScreenshot())
                if (!state.neutral) holdVisual(ERROR_HOLD_MS, BubbleFlashKind.ERROR)
                DictateController.clearError()
            } else if (
                BubbleVisibility.reportsEnd(state, prevState, weStartedDictation, wasShown, keyboardShown)
            ) {
                weStartedDictation = false
                // When the recording was kept (#160), tell the user a tap re-sends it.
                val msg = if (state.action == DictateController.ErrorAction.RESEND) {
                    context.getString(R.string.dictate__floating_button_retry_hint, state.message)
                } else {
                    state.message
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                // Not for a notice: a stop the user chose (#437) or no speech found is no failure, and the
                // keyboard shows both untinted as well.
                if (!state.neutral) holdVisual(ERROR_HOLD_MS, BubbleFlashKind.ERROR)
                // Nothing to react to → don't leave the state machine parked in Error. The four-second
                // auto-clear lives in the Smartbar, which is not on screen when the floating button is
                // used with another keyboard, so the state would sit there until the next dictation — and
                // the next tap, seeing something other than Idle, would skip promoting the microphone
                // foreground service. Since #284 this also covers the notice after a *successful*
                // dictation whose rewording failed. The RESEND error stays: a tap re-sends it (#160).
                if (state.action == DictateController.ErrorAction.NONE) DictateController.clearError()
            }
            is DictateController.UiState.Idle -> {
                val finishedWork = prevState is DictateController.UiState.Transcribing ||
                    prevState is DictateController.UiState.Rewording
                if (weStartedDictation && finishedWork) holdVisual(SUCCESS_HOLD_MS, BubbleFlashKind.SUCCESS)
                clearStartScreenshot()
                weStartedDictation = false
            }
            else -> Unit // recording / transcribing / rewording still in flight
        }
    }

    /** Applies a transient flash for [durationMs], suppressing live-state updates, then restores them. */
    private fun holdVisual(durationMs: Long, kind: BubbleFlashKind) {
        stopTicker()
        skin?.showFlash(kind)
        syncShapeSize()
        lastAppliedState = null // the flash overwrote the visuals; force a re-apply when it ends
        holding = true
        holdJob?.cancel()
        holdJob = scope.launch {
            delay(durationMs)
            holding = false
            // The ticker too, not only the visuals: the hold kept it off ([manageTicker]), and nothing
            // else turns it back on while the state stays where it is (#502).
            val current = DictateController.state.value
            applyState(current)
            manageTicker(current)
        }
    }

    /** Ends a flash early; the caller applies the new state, which the flash had marked to repaint. */
    private fun endHold() {
        holdJob?.cancel()
        holdJob = null
        holding = false
    }

    // --- Recording level ticker ------------------------------------------------------------------

    private fun manageTicker(state: DictateController.UiState) {
        if (!holding && state is DictateController.UiState.Recording) startTicker() else stopTicker()
    }

    /**
     * Keep the screen awake while dictating from the floating button (issue #231): without physical touch,
     * Android's screen timeout would otherwise fire and tear down the recording. Honors the same
     * "keep screen awake" preference the keyboard/legacy recording views use, and only while actually
     * recording, so the bubble doesn't hold the screen on once dictation finishes.
     */
    private fun manageKeepScreenOn(state: DictateController.UiState) {
        // The shared rule (#512): also while the dictation is transcribed and reworded, as on the keyboard.
        // This copy held the screen only while recording, so it could go dark before the text came back.
        rootView?.keepScreenOn = DictateScreenAwake.shouldKeepScreenOn(prefs.dictate.keepScreenAwake.get(), state)
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                val rec = recordingState
                val level = if (rec?.paused == true) {
                    0f
                } else {
                    DictateController.audioLevel.value
                }
                val elapsed = rec?.let { elapsedOf(it) } ?: 0L
                skin?.onRecordingTick(level, elapsed)
                delay(TICK_MS)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun elapsedOf(rec: DictateController.UiState.Recording): Long =
        rec.accumulatedMs + if (rec.paused) 0L else SystemClock.elapsedRealtime() - rec.startedAtMs

    private fun manageForeground(state: DictateController.UiState) {
        when (state) {
            is DictateController.UiState.Recording,
            is DictateController.UiState.Transcribing,
            is DictateController.UiState.Rewording,
            -> Unit // keep the microphone foreground service running
            else -> if (!DictateController.isStartingRecording()) service.stopMicForeground()
        }
    }

    // --- Shared drawing helpers ------------------------------------------------------------------

    private fun circle(colorRes: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color(colorRes))
    }

    /** The cancel/undo glyph, on whichever disc the current skin wants beside it. */
    private fun sideButtonIcon(resId: Int, pad: Int): ImageView = ImageView(context).apply {
        setImageResource(resId)
        setPadding(pad, pad, pad, pad)
        background = skin?.sideButtonBackground() ?: circle(R.color.dictate_overlay_cancel)
        imageTintList = ColorStateList.valueOf(skin?.sideButtonForeground ?: Color.WHITE)
        elevation = sdpf(6f)
    }

    /**
     * The window root a [sideButtonIcon] hangs in.
     *
     * The disc fills its own window exactly, so its round shadow had nowhere to fall: the host clipped
     * it to the disc's bounds, and the window's surface was that same square again, which left the ×
     * standing in a hard-edged rectangle of shadow instead of wearing a round one. Every design was
     * affected, because every skin puts its disc through here.
     *
     * The answer is the pill canvas's: stop clipping, and give the host a Z so the surface is padded
     * for what falls outside it — ViewRootImpl reads the root's Z when the window is added and sizes
     * the surface insets from it. The host keeps no background and therefore no outline, so it casts
     * nothing itself, and the window frame that [positionCancel] and [positionUndo] place is unchanged.
     */
    private fun sideButtonHost(icon: ImageView, size: Int): FrameLayout = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
        elevation = sdpf(6f)
        addView(icon, FrameLayout.LayoutParams(size, size))
    }

    /**
     * Resolves a color resource — except the accent, which is overridden by the user's chosen button color
     * so every skin's idle/accent visuals follow the preference without each call site needing to change.
     */
    private fun color(colorRes: Int): Int =
        if (colorRes == R.color.dictate_overlay_accent) accentColor
        else ContextCompat.getColor(context, colorRes)

    /** Mixes [color] towards white by [amount] (0..1) — the light inside the aurora orb (#253). */
    private fun lighten(color: Int, amount: Float): Int = Color.rgb(
        (Color.red(color) + (255 - Color.red(color)) * amount).toInt().coerceIn(0, 255),
        (Color.green(color) + (255 - Color.green(color)) * amount).toInt().coerceIn(0, 255),
        (Color.blue(color) + (255 - Color.blue(color)) * amount).toInt().coerceIn(0, 255),
    )

    /** Mixes [color] towards black by [amount] (0..1) — the shaded body behind that light. */
    private fun darken(color: Int, amount: Float): Int = Color.rgb(
        (Color.red(color) * (1f - amount)).toInt().coerceIn(0, 255),
        (Color.green(color) * (1f - amount)).toInt().coerceIn(0, 255),
        (Color.blue(color) * (1f - amount)).toInt().coerceIn(0, 255),
    )

    /**
     * White by default, switching to black only for *very light* button colors, so the glyph stays legible
     * on a near-white accent without flipping on ordinary colors like the default light-blue. Threshold is
     * intentionally high (not the WCAG contrast crossover).
     */
    private fun contrastForeground(bg: Int): Int {
        val opaque = bg or 0xFF000000.toInt()
        return if (ColorUtils.calculateLuminance(opaque) > 0.7) Color.BLACK else Color.WHITE
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun dpf(value: Float): Float = value * context.resources.displayMetrics.density

    /** Like [dp]/[dpf] but scaled by the user's chosen button size; used for the skin dimensions. */
    private fun sdp(value: Int): Int = (value * sizeScale * context.resources.displayMetrics.density).toInt()

    private fun sdpf(value: Float): Float = value * sizeScale * context.resources.displayMetrics.density

    private companion object {
        private const val ERROR_HOLD_MS = 1800L
        private const val SUCCESS_HOLD_MS = 1700L
        private const val TICK_MS = 50L
        private const val AUTO_DIM_DELAY_MS = 3500L

        /**
         * How far the bubble's visible shape parks from the screen edge, in dp. The wider of the two gaps
         * the code used to produce by accident: pressed right up against the edge it read as something the
         * system had shoved aside rather than something placed there.
         */
        private const val EDGE_MARGIN_DP = 16

        /** How much of the screen the hold menu may take before its rows wrap / it scrolls (#408). */
        private const val MENU_MAX_WIDTH = 0.8f
        private const val MENU_MAX_HEIGHT = 0.6f

        /** The card's own padding, subtracted from the caps so the shares above measure the card. */
        private const val MENU_PADDING_DP = 8

        /** How long the cancel button waits before its window is added; see [manageCancel]. */
        private const val CANCEL_SHOW_DELAY_MS = 40L

        /** The live caption's widest, as a share of the screen (#453), and how many lines of the tail it shows. */
        private const val PREVIEW_MAX_WIDTH = 0.72f
        private const val PREVIEW_MAX_LINES = 3

    }
}
