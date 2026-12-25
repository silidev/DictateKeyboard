/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate

/**
 * Key combination dispatched by the overlay's multi-line Enter fallback (used when tapping the
 * compact bar level meter or auto-enter in fields without an explicit IME editor action).
 */
enum class DictateFloatingButtonMeterEnterAction {
    ENTER,
    CTRL_ENTER,
    SHIFT_ENTER,
    ALT_ENTER;
}
