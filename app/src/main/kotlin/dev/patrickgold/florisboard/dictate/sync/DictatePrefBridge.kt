/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.sync

import dev.patrickgold.florisboard.app.FlorisPreferenceModel
import dev.patrickgold.jetpref.datastore.model.PreferenceData
import dev.patrickgold.jetpref.datastore.model.PreferenceSerializer

/**
 * Generic key-based read/write bridge over [FlorisPreferenceModel.declaredPreferenceEntries]
 * for ADB and remote-sync preference commands. Secret keys are always rejected.
 */
object DictatePrefBridge {
    private val SECRET_KEY_PARTS = listOf(
        "api_key",
        "apikey",
        "provider_accounts",
        "token",
        "secret",
        "password",
    )

    fun isSecretKey(key: String): Boolean {
        val lower = key.lowercase()
        return SECRET_KEY_PARTS.any { lower.contains(it) }
    }

    fun listKeys(prefs: FlorisPreferenceModel, prefix: String = ""): List<String> =
        prefs.declaredPreferenceEntries.values
            .map { it.key }
            .filter { !isSecretKey(it) && (prefix.isBlank() || it.startsWith(prefix)) }
            .sorted()

    fun getValue(prefs: FlorisPreferenceModel, key: String): Result<String> {
        val pref = findPref(prefs, key).getOrElse { return Result.failure(it) }
        return runCatching { serializeValue(pref) }
    }

    suspend fun setValue(prefs: FlorisPreferenceModel, key: String, rawValue: String): Result<String> {
        val pref = findPref(prefs, key).getOrElse { return Result.failure(it) }
        return runCatching {
            val parsed = parseValue(pref, rawValue)
            setTyped(pref, parsed)
            "OK:$key=$rawValue"
        }
    }

    suspend fun resetValue(prefs: FlorisPreferenceModel, key: String): Result<String> {
        val pref = findPref(prefs, key).getOrElse { return Result.failure(it) }
        return runCatching {
            pref.reset().getOrThrow()
            "OK:reset:$key"
        }
    }

    private fun findPref(prefs: FlorisPreferenceModel, key: String): Result<PreferenceData<*>> {
        if (key.isBlank()) return Result.failure(IllegalArgumentException("Preference key is blank"))
        if (isSecretKey(key)) return Result.failure(SecurityException("Refusing access to secret key '$key'"))
        val pref = prefs.declaredPreferenceEntries.values.firstOrNull { it.key == key }
            ?: return Result.failure(NoSuchElementException("Unknown preference key '$key'"))
        return Result.success(pref)
    }

    private fun serializeValue(pref: PreferenceData<*>): String {
        val value = pref.get()
        return when {
            pref.type.isPrimitive() -> value.toString()
            pref.serializer != null -> serializeTyped(pref.serializer!!, value)
            else -> value.toString()
        }
    }

    private fun parseValue(pref: PreferenceData<*>, raw: String): Any? {
        val type = pref.type
        return when {
            pref.serializer != null -> pref.serializer!!.deserialize(raw)
            type.isBoolean() -> when (raw.trim().lowercase()) {
                "true", "1", "on", "yes" -> true
                "false", "0", "off", "no" -> false
                else -> throw IllegalArgumentException("Invalid boolean '$raw' for '${pref.key}'")
            }
            type.isInteger() -> raw.trim().toInt()
            type.isLong() -> raw.trim().toLong()
            type.isFloat() -> raw.trim().toFloat()
            type.isDouble() -> raw.trim().toDouble()
            type.isString() -> raw
            else -> throw UnsupportedOperationException("Unsupported type '${type.id}' for '${pref.key}'")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> serializeTyped(serializer: PreferenceSerializer<T>, value: Any?): String =
        serializer.serialize(value as T) ?: value.toString()

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> setTyped(pref: PreferenceData<T>, value: Any?) {
        pref.set(value as T).getOrThrow()
    }
}
