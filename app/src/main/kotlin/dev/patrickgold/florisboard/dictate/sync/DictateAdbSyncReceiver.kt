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

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.dictate.data.mappings.DictateMappings
import dev.patrickgold.florisboard.dictate.data.mappings.DictateMappingsText
import dev.patrickgold.florisboard.dictate.data.prompts.PromptModel
import dev.patrickgold.florisboard.dictate.data.prompts.PromptsDatabaseHelper
import dev.patrickgold.florisboard.dictate.data.prompts.promptsMissingFrom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * ADB-only sync endpoint (protected by `android.permission.DUMP` in `AndroidManifest.xml`)
 * allowing host scripts to export/import custom mappings (TSV) and prompts (JSON) from both
 * debug and release builds without `run-as`.
 */
class DictateAdbSyncReceiver : BroadcastReceiver() {

    private val prefs by FlorisPreferenceStore

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ADB_SYNC) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val op = intent.getStringExtra(EXTRA_OP).orEmpty().trim()
        val fileName = intent.getStringExtra(EXTRA_FILE)?.takeIf { it.isNotBlank() }
        val replace = intent.getBooleanExtra(EXTRA_REPLACE, false)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val syncDir = File(appContext.getExternalFilesDir(null), SYNC_DIR_NAME).apply {
                    mkdirs()
                }
                val resultData = when (op) {
                    OP_EXPORT_MAPPINGS -> {
                        val outFile = resolveFile(syncDir, fileName ?: DEFAULT_MAPPINGS_FILE)
                        val items = prefs.dictate.customMappings.get().items
                        outFile.writeText(DictateMappingsText.format(items), Charsets.UTF_8)
                        "OK:${outFile.absolutePath}:${items.size}"
                    }
                    OP_IMPORT_MAPPINGS -> {
                        val inFile = resolveFile(syncDir, fileName ?: DEFAULT_MAPPINGS_FILE)
                        val text = inFile.readText(Charsets.UTF_8)
                        val updated = if (replace) {
                            DictateMappings(DictateMappingsText.parse(text).mappings)
                        } else {
                            DictateMappingsText.plan(prefs.dictate.customMappings.get(), text).merged
                        }
                        prefs.dictate.customMappings.set(updated)
                        "OK:${updated.items.size}"
                    }
                    OP_EXPORT_PROMPTS -> {
                        val outFile = resolveFile(syncDir, fileName ?: DEFAULT_PROMPTS_FILE)
                        val prompts = PromptsDatabaseHelper.getInstance(appContext).getAll()
                        outFile.writeText(json.encodeToString(prompts), Charsets.UTF_8)
                        "OK:${outFile.absolutePath}:${prompts.size}"
                    }
                    OP_IMPORT_PROMPTS -> {
                        val inFile = resolveFile(syncDir, fileName ?: DEFAULT_PROMPTS_FILE)
                        val text = inFile.readText(Charsets.UTF_8).removePrefix("\uFEFF")
                        val incoming = json.decodeFromString<List<PromptModel>>(text)
                        val db = PromptsDatabaseHelper.getInstance(appContext)
                        val count = if (replace) {
                            val normalized = incoming.mapIndexed { idx, p -> p.copy(pos = idx) }
                            db.replaceAll(normalized)
                            normalized.size
                        } else {
                            val missing = promptsMissingFrom(db.getAll(), incoming)
                            db.addAll(missing)
                            missing.size
                        }
                        "OK:$count"
                    }
                    OP_DELETE_DEFAULT_PROMPTS -> {
                        val deleted = PromptsDatabaseHelper.getInstance(appContext).deleteDefaultSeeds()
                        "OK:deleted=$deleted"
                    }
                    OP_REMOTE_SYNC -> {
                        DictateRemoteSync.syncNow(appContext, "adb-trigger").getOrThrow()
                    }
                    OP_GET_PREF -> {
                        val key = intent.getStringExtra(EXTRA_KEY).orEmpty().trim()
                        val value = DictatePrefBridge.getValue(prefs, key).getOrThrow()
                        "OK:$key=$value"
                    }
                    OP_SET_PREF -> {
                        val key = intent.getStringExtra(EXTRA_KEY).orEmpty().trim()
                        val value = intent.getStringExtra(EXTRA_VALUE)
                            ?: error("Missing extra '$EXTRA_VALUE'")
                        DictatePrefBridge.setValue(prefs, key, value).getOrThrow()
                    }
                    OP_RESET_PREF -> {
                        val key = intent.getStringExtra(EXTRA_KEY).orEmpty().trim()
                        DictatePrefBridge.resetValue(prefs, key).getOrThrow()
                    }
                    OP_LIST_PREFS -> {
                        val prefix = intent.getStringExtra(EXTRA_PREFIX).orEmpty().trim()
                        val keys = DictatePrefBridge.listKeys(prefs, prefix)
                        "OK:${keys.joinToString(",")}"
                    }
                    else -> {
                        pendingResult.setResult(Activity.RESULT_CANCELED, "ERROR:Unknown op '$op'", null)
                        return@launch
                    }
                }
                pendingResult.setResult(Activity.RESULT_OK, resultData, null)
            } catch (e: Exception) {
                pendingResult.setResult(
                    Activity.RESULT_CANCELED,
                    "ERROR:${e.javaClass.simpleName}: ${e.message}",
                    null,
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun resolveFile(syncDir: File, pathOrName: String): File {
        val candidate = File(pathOrName)
        return if (candidate.isAbsolute) candidate else File(syncDir, pathOrName)
    }

    companion object {
        const val ACTION_ADB_SYNC = "dev.patrickgold.florisboard.dictate.ADB_SYNC"
        const val EXTRA_OP = "op"
        const val EXTRA_FILE = "file"
        const val EXTRA_REPLACE = "replace"
        const val EXTRA_KEY = "key"
        const val EXTRA_VALUE = "value"
        const val EXTRA_PREFIX = "prefix"

        const val OP_EXPORT_MAPPINGS = "export_mappings"
        const val OP_IMPORT_MAPPINGS = "import_mappings"
        const val OP_EXPORT_PROMPTS = "export_prompts"
        const val OP_IMPORT_PROMPTS = "import_prompts"
        const val OP_DELETE_DEFAULT_PROMPTS = "delete_default_prompts"
        const val OP_REMOTE_SYNC = "remote_sync"
        const val OP_GET_PREF = "get_pref"
        const val OP_SET_PREF = "set_pref"
        const val OP_RESET_PREF = "reset_pref"
        const val OP_LIST_PREFS = "list_prefs"

        private const val SYNC_DIR_NAME = "adb_sync"
        private const val DEFAULT_MAPPINGS_FILE = "mappings.tsv"
        private const val DEFAULT_PROMPTS_FILE = "prompts.json"

        private val json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
