/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.ui

import android.content.Context
import androidx.annotation.DrawableRes
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController

/**
 * Shared presentation & action helpers for the Handy-style compact dictation bar, reused across both
 * the floating overlay (`HandyCompactBarSkin`, Android Views) and the keyboard Smartbar (`DictateSmartbarUi`,
 * Jetpack Compose) to keep icons, timer formatting, and control semantics in sync (DRY).
 */
internal object DictateCompactBarModel {

    fun formatElapsed(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return "%d:%02d".format(totalSec / 60L, totalSec % 60L)
    }

    fun formatTimerText(elapsedMs: Long, warnNoFocus: Boolean): String =
        if (warnNoFocus) "\u26A0 ${formatElapsed(elapsedMs)}" else formatElapsed(elapsedMs)

    @DrawableRes
    fun pauseIconRes(paused: Boolean): Int =
        if (paused) R.drawable.ic_dictate_overlay_resume else R.drawable.ic_dictate_overlay_pause

    @DrawableRes
    fun enterIconRes(pendingSendEnter: Boolean): Int =
        if (pendingSendEnter) R.drawable.ic_dictate_overlay_enter_off else R.drawable.ic_dictate_overlay_enter

    fun togglePause(context: Context) {
        DictateController.togglePause(context)
    }

    fun flushSegment(context: Context) {
        DictateController.flushSegment(context)
    }

    fun stopRecordingAndEnter(context: Context) {
        DictateController.stopRecordingAndEnter(context)
    }

    fun togglePendingSendEnter() {
        DictateController.togglePendingSendEnter()
    }

    fun startRecordingWhileTranscribing(context: Context, target: DictateController.OutputTarget) {
        DictateController.startRecordingWhileTranscribing(context, target)
    }

    fun abortActiveOperation(context: Context) {
        DictateController.abortActiveOperation(context)
    }
}
