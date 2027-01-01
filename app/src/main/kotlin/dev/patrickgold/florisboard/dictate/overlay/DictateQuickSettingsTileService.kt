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

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.dictate.DictateController

/**
 * Quick Settings tile to start or stop a dictation even when no text field is focused.
 * Routes output through [DictateController.OutputTarget.OVERLAY] so it works with any app or screen.
 */
class DictateQuickSettingsTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val action = {
            DictateAccessibilityService.ensureMicForeground()
            DictateController.onMicClick(this, DictateController.OutputTarget.OVERLAY)
            refreshTile()
        }
        if (isLocked) unlockAndRun(action) else action()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val state = DictateController.state.value
        val active = state is DictateController.UiState.Recording ||
            state is DictateController.UiState.Transcribing ||
            state is DictateController.UiState.Rewording
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.dictate__qs_tile_label)
        tile.updateTile()
    }
}
