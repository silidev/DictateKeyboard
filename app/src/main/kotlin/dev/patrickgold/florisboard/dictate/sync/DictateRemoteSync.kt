package dev.patrickgold.florisboard.dictate.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.dictate.data.mappings.DictateMappings
import dev.patrickgold.florisboard.dictate.data.prompts.PromptModel
import dev.patrickgold.florisboard.dictate.data.prompts.PromptsDatabaseHelper
import dev.patrickgold.florisboard.dictate.data.prompts.snippetBodyOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates automatic 3-way sync of Word Replacements and Prompts between DIK and HandyASR
 * via the private GitHub repo (`dictate-handy-sync/state.json`) + `ntfy` wake-up pings.
 */
object DictateRemoteSync {
    private const val TAG = "DictateRemoteSync"
    private const val BASE_FILE_NAME = "dik_remote_sync_base.json"
    private const val CLEANUP_PREFS = "dictate_fork_cleanup"
    private const val KEY_DEFAULT_SEEDS_DELETED = "deleted_default_seeds_v1"
    private const val KEY_APPLIED_COMMANDS = "applied_remote_commands_v1"
    private const val COMMANDS_SYNC_PATH = "dictate-handy-sync/commands.json"
    private const val NOTIF_CHANNEL_ID = "dik_remote_sync"
    private const val NOTIF_ID_CONFLICT = 9417

    private val syncMutex = Mutex()
    private val applyingRemote = AtomicBoolean(false)
    private var debounceJob: Job? = null
    private var ntfyListener: RemoteSyncNtfyListener? = null
    private var initialized = false

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun isConfigured(): Boolean =
        BuildConfig.MTL_REPO.isNotBlank() && BuildConfig.MTL_TOKEN.isNotBlank()

    fun cleanupLegacyDefaultSeedsOnce(context: Context) {
        val prefs = context.getSharedPreferences(CLEANUP_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DEFAULT_SEEDS_DELETED, false)) return
        val deleted = runCatching {
            PromptsDatabaseHelper.getInstance(context).deleteDefaultSeeds()
        }.getOrElse { e ->
            Log.w(TAG, "Failed to delete legacy default prompt seeds: ${e.message}")
            return
        }
        prefs.edit().putBoolean(KEY_DEFAULT_SEEDS_DELETED, true).apply()
        Log.i(TAG, "Legacy default prompt seeds removed: $deleted")
    }

    fun init(context: Context, scope: CoroutineScope) {
        if (initialized) return
        initialized = true
        val appContext = context.applicationContext
        if (!isConfigured()) {
            Log.i(TAG, "Remote sync disabled (no GitHub repo/token in BuildConfig)")
            return
        }

        // Initial pull/merge on app startup.
        scope.launch(Dispatchers.IO) {
            syncNow(appContext, "startup")
        }

        // Observe local prompt changes (debounced).
        scope.launch(Dispatchers.IO) {
            PromptsDatabaseHelper.getInstance(appContext).revision.drop(1).collect {
                if (!applyingRemote.get()) scheduleDebouncedSync(appContext, scope, "prompts-changed")
            }
        }

        // Observe local word-replacement changes (debounced).
        scope.launch(Dispatchers.IO) {
            val prefs by FlorisPreferenceStore
            prefs.dictate.customMappings.asFlow().drop(1).collect {
                if (!applyingRemote.get()) scheduleDebouncedSync(appContext, scope, "mappings-changed")
            }
        }

        // Observe ntfy wake-up pings from HandyASR.
        if (BuildConfig.DIK_NTFY_SERVER.isNotBlank() && BuildConfig.DIK_NTFY_TOPIC.isNotBlank()) {
            ntfyListener = RemoteSyncNtfyListener(
                server = BuildConfig.DIK_NTFY_SERVER,
                topic = BuildConfig.DIK_NTFY_TOPIC,
                onSyncPing = { scope.launch(Dispatchers.IO) { syncNow(appContext, "ntfy-ping") } },
            ).also { it.start(scope) }
        }
    }

    private fun scheduleDebouncedSync(context: Context, scope: CoroutineScope, reason: String) {
        debounceJob?.cancel()
        debounceJob = scope.launch(Dispatchers.IO) {
            delay(3_000L)
            syncNow(context, reason)
        }
    }

    suspend fun syncNow(context: Context, reason: String): Result<String> = syncMutex.withLock {
        if (!isConfigured()) return@withLock Result.success("skipped:unconfigured")
        val cmdCount = processRemoteCommands(context)
        val client = GitHubSyncClient(BuildConfig.MTL_REPO, BuildConfig.MTL_TOKEN)
        val base = loadBase(context)
        val localState = readLocalState(context)

        val remoteSnap = client.fetchFile().getOrElse { e ->
            Log.w(TAG, "Sync ($reason) fetch failed (cmds=$cmdCount): ${e.message}")
            return@withLock Result.failure(e)
        }
        val remoteState = remoteSnap?.let {
            runCatching { json.decodeFromString<SyncState>(it.contentUtf8) }.getOrNull()
        } ?: SyncState()

        val result = RemoteSyncMerge.merge(base, localState, remoteState)
        if (result.localChanged) {
            applyLocalState(context, result.merged)
        }

        if (remoteSnap == null || result.remoteChanged) {
            val upload = RemoteSyncMerge.buildRemoteUploadState(
                base = base,
                local = localState,
                remote = remoteState,
                updatedAt = Instant.now().toString(),
                updatedBy = "DIK",
            )
            val putRes = client.putFile(
                contentUtf8 = json.encodeToString(upload),
                sha = remoteSnap?.sha,
                message = "sync(dik): ${reason} (${result.changes.size} changes)",
            )
            if (putRes.isFailure) {
                val err = putRes.exceptionOrNull()!!
                Log.w(TAG, "Sync ($reason) upload failed (cmds=$cmdCount): ${err.message}")
                return@withLock Result.failure(err)
            }
            sendNtfyPing()
        }

        saveBase(context, result.nextBase)
        if (result.conflicts.isNotEmpty()) {
            notifyConflicts(context, result.conflicts)
        }
        val msg = "OK:changes=${result.changes.size}:conflicts=${result.conflicts.size}:cmds=$cmdCount"
        Log.i(TAG, "Sync ($reason) finished: $msg")
        Result.success(msg)
    }

    private suspend fun processRemoteCommands(context: Context): Int {
        val cmdClient = GitHubSyncClient(BuildConfig.MTL_REPO, BuildConfig.MTL_TOKEN, path = COMMANDS_SYNC_PATH)
        val snap = cmdClient.fetchFile().getOrElse { e ->
            Log.w(TAG, "Remote commands fetch failed: ${e.message}")
            return 0
        } ?: return 0
        val commands = runCatching {
            json.decodeFromString<List<RemotePrefCommand>>(snap.contentUtf8)
        }.getOrElse { e ->
            Log.w(TAG, "Remote commands decode failed: ${e.message}")
            return 0
        }
        if (commands.isEmpty()) return 0

        val sp = context.getSharedPreferences(CLEANUP_PREFS, Context.MODE_PRIVATE)
        val applied = sp.getStringSet(KEY_APPLIED_COMMANDS, emptySet()).orEmpty().toMutableSet()
        val prefs by FlorisPreferenceStore
        var count = 0
        for (cmd in commands) {
            if (cmd.id.isBlank() || cmd.id in applied) continue
            val res = when (cmd.op.lowercase()) {
                "reset" -> DictatePrefBridge.resetValue(prefs, cmd.key)
                "set_prompt_id_by_name" -> {
                    val target = PromptsDatabaseHelper.getInstance(context).getAll()
                        .firstOrNull { it.name.equals(cmd.value, ignoreCase = true) }
                    if (target == null) {
                        Result.failure(NoSuchElementException("Prompt not found: '${cmd.value}'"))
                    } else {
                        DictatePrefBridge.setValue(prefs, cmd.key, target.id.toString())
                    }
                }
                "upsert_snippet" -> {
                    val name = cmd.key.trim()
                    if (name.isEmpty()) {
                        Result.failure(IllegalArgumentException("Snippet name is blank"))
                    } else {
                        val rawPrompt = if (snippetBodyOf(cmd.value) != null) cmd.value else "[${cmd.value}]"
                        val db = PromptsDatabaseHelper.getInstance(context)
                        val all = db.getAll()
                        val existing = all.firstOrNull {
                            it.name.equals(name, ignoreCase = true) && snippetBodyOf(it.prompt) != null
                        }
                        if (existing != null) {
                            db.update(existing.copy(name = name, prompt = rawPrompt, requiresSelection = false))
                            Result.success("OK:updated_snippet:$name")
                        } else {
                            val nextPos = (all.maxOfOrNull { it.pos } ?: -1) + 1
                            db.add(
                                PromptModel(
                                    id = 0,
                                    pos = nextPos,
                                    name = name,
                                    prompt = rawPrompt,
                                    requiresSelection = false,
                                    autoApply = false,
                                ),
                            )
                            Result.success("OK:added_snippet:$name")
                        }
                    }
                }
                else -> DictatePrefBridge.setValue(prefs, cmd.key, cmd.value)
            }
            res.onSuccess {
                Log.i(TAG, "Applied remote pref command '${cmd.id}': $it")
                applied.add(cmd.id)
                count++
            }.onFailure { e ->
                Log.w(TAG, "Failed remote pref command '${cmd.id}' (${cmd.key}): ${e.message}")
            }
        }
        if (count > 0) {
            sp.edit().putStringSet(KEY_APPLIED_COMMANDS, applied).apply()
        }
        return count
    }

    /**
     * Runs a manual sync from UI screens on [Dispatchers.IO], displays a short Toast summary on Main,
     * and invokes [onFinished] afterwards (e.g. to refresh the prompts list).
     */
    fun triggerManualSync(context: Context, scope: CoroutineScope, onFinished: () -> Unit = {}) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val res = syncNow(appContext, "manual")
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                val toastText = res.fold(
                    onSuccess = { summary ->
                        val changes = Regex("changes=(\\d+)").find(summary)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val conflicts = Regex("conflicts=(\\d+)").find(summary)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        appContext.getString(dev.patrickgold.florisboard.R.string.dictate__sync_done, changes, conflicts)
                    },
                    onFailure = { err ->
                        appContext.getString(
                            dev.patrickgold.florisboard.R.string.dictate__sync_failed,
                            err.message ?: err.javaClass.simpleName,
                        )
                    },
                )
                android.widget.Toast.makeText(appContext, toastText, android.widget.Toast.LENGTH_LONG).show()
                onFinished()
            }
        }
    }

    private suspend fun readLocalState(context: Context): SyncState {
        val prefs by FlorisPreferenceStore
        val mappings = prefs.dictate.customMappings.get().items.map {
            SyncReplacement(it.from, it.to, it.wholeWord, it.matchCase)
        }
        val prompts = PromptsDatabaseHelper.getInstance(context).getAll()
            .filter { p -> !p.name.isNullOrBlank() && !p.prompt.isNullOrBlank() && !isSnippet(p.prompt!!) }
            .map { p -> SyncPrompt(p.name!!.trim(), p.prompt!!.trim()) }
        return SyncState(version = 1, replacements = mappings, prompts = prompts)
    }

    private suspend fun applyLocalState(context: Context, state: SyncState) {
        applyingRemote.set(true)
        try {
            val prefs by FlorisPreferenceStore
            val mapped = state.replacements.map {
                DictateMappings.Mapping(
                    from = it.from,
                    to = it.to,
                    matchCase = it.caseSensitive,
                    wholeWord = it.wholeWord,
                )
            }
            prefs.dictate.customMappings.set(DictateMappings(mapped))

            val db = PromptsDatabaseHelper.getInstance(context)
            val existing = db.getAll()
            val existingByKey = existing.filter { !it.name.isNullOrBlank() && !isSnippet(it.prompt.orEmpty()) }
                .associateBy { it.name!!.trim().lowercase() }
            val snippets = existing.filter { isSnippet(it.prompt.orEmpty()) }

            val rebuilt = mutableListOf<PromptModel>()
            state.prompts.forEachIndexed { idx, sp ->
                val meta = existingByKey[sp.key()]
                rebuilt.add(
                    PromptModel(
                        id = meta?.id ?: 0,
                        pos = idx,
                        name = sp.name,
                        prompt = sp.prompt,
                        requiresSelection = meta?.requiresSelection ?: true,
                        autoApply = meta?.autoApply ?: false,
                        reasoningEffort = meta?.reasoningEffort,
                        reasoningEffortCustom = meta?.reasoningEffortCustom,
                        trigger = meta?.trigger,
                        libraryId = meta?.libraryId,
                    ),
                )
            }
            snippets.forEachIndexed { idx, snip ->
                rebuilt.add(snip.copy(pos = state.prompts.size + idx))
            }
            db.replaceAll(rebuilt)
        } finally {
            applyingRemote.set(false)
        }
    }

    private fun isSnippet(prompt: String): Boolean =
        snippetBodyOf(prompt) != null

    private fun loadBase(context: Context): SyncState {
        val f = File(context.filesDir, BASE_FILE_NAME)
        if (!f.isFile) return SyncState()
        return runCatching { json.decodeFromString<SyncState>(f.readText(Charsets.UTF_8)) }.getOrDefault(SyncState())
    }

    private fun saveBase(context: Context, state: SyncState) {
        val f = File(context.filesDir, BASE_FILE_NAME)
        runCatching { f.writeText(json.encodeToString(state), Charsets.UTF_8) }
    }

    private fun sendNtfyPing() {
        val server = BuildConfig.DIK_NTFY_SERVER.trimEnd('/')
        val topic = BuildConfig.DIK_NTFY_TOPIC.trim()
        if (server.isBlank() || topic.isBlank()) return
        runCatching {
            val conn = (URL("$server/$topic").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setRequestProperty("Title", RemoteSyncNtfyListener.SYNC_TAG)
                setRequestProperty("Tags", RemoteSyncNtfyListener.SYNC_TAG)
                setRequestProperty("Priority", "min")
                outputStream.use { it.write("from=DIK".toByteArray(Charsets.UTF_8)) }
            }
            conn.responseCode
            conn.disconnect()
        }
    }

    private fun notifyConflicts(context: Context, conflicts: List<SyncConflict>) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(NOTIF_CHANNEL_ID, "HDA/DIK Sync", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val names = conflicts.take(5).joinToString(", ") { it.key }
        val text = "Konflikt bei ${conflicts.size} Eintrag/Einträgen ($names). Beide Seiten unverändert."
        val notif = NotificationCompat.Builder(context, NOTIF_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("DIK ↔ HDA Sync-Konflikt")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID_CONFLICT, notif)
    }
}
