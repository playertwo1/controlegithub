package com.playertwo.controlegithub

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

internal const val MENTION_CACHE_MILLIS = 120_000L
internal const val DRAFT_DEBOUNCE_MILLIS = 300L

internal enum class MarkdownShortcut { BOLD, ITALIC, CODE, LINK, LIST, QUOTE }

internal data class MarkdownEdit(
    val text: String,
    val selection: IntRange,
)

internal sealed interface CollaboratorLookup {
    data class Found(
        val logins: List<String>,
    ) : CollaboratorLookup

    data object Unavailable : CollaboratorLookup

    data object Unauthorized : CollaboratorLookup
}

internal data class MentionSuggestions(
    val logins: List<String>,
    val loading: Boolean,
)

internal interface MarkdownDraftStore {
    suspend fun load(key: String): String?

    suspend fun save(
        key: String,
        text: String,
    )

    suspend fun delete(key: String)

    suspend fun clearAccount(account: String)
}

internal val LocalMarkdownDraftStore = staticCompositionLocalOf<MarkdownDraftStore?> { null }

internal fun markdownDraftKey(
    account: String,
    repository: String,
    item: String,
): String = "${account.lowercase(Locale.ROOT)}|${repository.lowercase(Locale.ROOT)}|$item"

internal fun applyMarkdownShortcut(
    text: String,
    start: Int,
    end: Int,
    shortcut: MarkdownShortcut,
): MarkdownEdit {
    val safeStart = start.coerceIn(0, text.length)
    val safeEnd = end.coerceIn(safeStart, text.length)
    return when (shortcut) {
        MarkdownShortcut.BOLD -> wrap(text, safeStart, safeEnd, "**")
        MarkdownShortcut.ITALIC -> wrap(text, safeStart, safeEnd, "*")
        MarkdownShortcut.CODE -> wrap(text, safeStart, safeEnd, "`")
        MarkdownShortcut.LINK -> link(text, safeStart, safeEnd)
        MarkdownShortcut.LIST -> prefixLines(text, safeStart, safeEnd, "- ")
        MarkdownShortcut.QUOTE -> prefixLines(text, safeStart, safeEnd, "> ")
    }
}

internal fun mentionQuery(
    text: String,
    cursor: Int,
): String? {
    if (cursor !in 0..text.length) return null
    val head = text.substring(0, cursor)
    val at = head.lastIndexOf('@')
    if (at < 0) return null
    if (at > 0 && (head[at - 1].isLetterOrDigit() || head[at - 1] == '-')) return null
    val query = head.substring(at + 1)
    if (query.any { !it.isLetterOrDigit() && it != '-' }) return null
    return query
}

internal fun insertMention(
    text: String,
    cursor: Int,
    login: String,
): MarkdownEdit {
    val safeCursor = cursor.coerceIn(0, text.length)
    val at = text.substring(0, safeCursor).lastIndexOf('@')
    if (at < 0) return MarkdownEdit(text, safeCursor..safeCursor)
    val next = text.substring(0, at) + "@$login " + text.substring(safeCursor)
    val caret = at + login.length + 2
    return MarkdownEdit(next, caret..caret)
}

internal fun filterMentionLogins(
    logins: List<String>,
    query: String,
): List<String> {
    val seen = linkedSetOf<String>()
    return logins
        .filter { login ->
            login.isNotBlank() && login.startsWith(query, ignoreCase = true) && seen.add(login.lowercase(Locale.ROOT))
        }.take(8)
}

internal fun parseCollaboratorLogins(json: String): List<String> {
    val array = JSONArray(json)
    return mergeMentionLogins(
        buildList {
            for (index in 0 until array.length()) {
                add(array.optJSONObject(index)?.optString("login").orEmpty())
            }
        },
        emptyList(),
    )
}

internal fun mergeMentionLogins(
    collaborators: List<String>?,
    participants: List<String>,
): List<String> {
    val combined = if (collaborators == null) participants else collaborators + participants
    val seen = linkedSetOf<String>()
    return combined.map { it.trim() }.filter { login ->
        login.isNotEmpty() && seen.add(login.lowercase(Locale.ROOT))
    }
}

internal fun githubCollaboratorsPath(repository: String): String {
    val parts = repository.split('/')
    require(parts.size == 2 && parts.all(String::isNotBlank))
    return "/repos/${encodeSegment(parts[0])}/${encodeSegment(parts[1])}/collaborators?per_page=100"
}

internal fun lookupCollaborators(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
): CollaboratorLookup {
    val result =
        try {
            client.get(githubCollaboratorsPath(repository), accessToken).execute()
        } catch (_: IllegalArgumentException) {
            return CollaboratorLookup.Unavailable
        }
    return when (result) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == 200) {
                runCatching { CollaboratorLookup.Found(parseCollaboratorLogins(result.body)) }
                    .getOrDefault(CollaboratorLookup.Unavailable)
            } else {
                CollaboratorLookup.Unavailable
            }
        }

        is GitHubHttpResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                CollaboratorLookup.Unauthorized
            } else {
                CollaboratorLookup.Unavailable
            }
        }
    }
}

internal class MentionLoginCache(
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val values = HashMap<String, Pair<Long, List<String>>>()

    fun get(key: String): List<String>? {
        val entry = values[key] ?: return null
        if (now() - entry.first >= MENTION_CACHE_MILLIS) {
            values.remove(key)
            return null
        }
        return entry.second
    }

    fun put(
        key: String,
        logins: List<String>,
    ) {
        values[key] = now() to logins
    }
}

internal val mentionLoginCache = MentionLoginCache()

internal class MemoryMarkdownDraftStore : MarkdownDraftStore {
    private val values = mutableMapOf<String, String>()

    override suspend fun load(key: String): String? = values[key]

    override suspend fun save(
        key: String,
        text: String,
    ) {
        values[key] = text
    }

    override suspend fun delete(key: String) {
        values.remove(key)
    }

    override suspend fun clearAccount(account: String) {
        val prefix = "${account.lowercase(Locale.ROOT)}|"
        values.keys
            .filter { it.startsWith(prefix) }
            .toList()
            .forEach(values::remove)
    }
}

internal class DataStoreMarkdownDraftStore(
    context: Context,
) : MarkdownDraftStore {
    private val dataStore = context.applicationContext.preferencesDataStore

    override suspend fun load(key: String): String? = dataStore.data.first()[stringPreferencesKey(preferenceName(key))]

    override suspend fun save(
        key: String,
        text: String,
    ) {
        dataStore.edit { preferences ->
            val name = preferenceName(key)
            preferences[stringPreferencesKey(name)] = text
            val index = indexKey(accountOf(key))
            preferences[index] = preferences[index].orEmpty() + name
        }
    }

    override suspend fun delete(key: String) {
        dataStore.edit { preferences ->
            val name = preferenceName(key)
            preferences.remove(stringPreferencesKey(name))
            val index = indexKey(accountOf(key))
            preferences[index] = preferences[index].orEmpty() - name
        }
    }

    override suspend fun clearAccount(account: String) {
        dataStore.edit { preferences ->
            val index = indexKey(account)
            preferences[index].orEmpty().forEach { preferences.remove(stringPreferencesKey(it)) }
            preferences.remove(index)
        }
    }

    private fun accountOf(key: String) = key.substringBefore('|')

    private fun preferenceName(key: String) = "mdraft_" + URLEncoder.encode(key, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun indexKey(account: String) = stringSetPreferencesKey("mdraft_index_${account.lowercase(Locale.ROOT)}")
}

internal enum class DraftLoadOutcome { NONE, AUTO_RESTORE, OFFER_RECOVERY }

internal fun resolveDraftLoad(
    currentValue: String,
    savedDraft: String?,
): DraftLoadOutcome {
    if (savedDraft.isNullOrEmpty() || savedDraft == currentValue) return DraftLoadOutcome.NONE
    return if (currentValue.isEmpty()) DraftLoadOutcome.AUTO_RESTORE else DraftLoadOutcome.OFFER_RECOVERY
}

internal class MarkdownDraftWriter(
    private val debounceMillis: Long = DRAFT_DEBOUNCE_MILLIS,
) {
    private sealed interface PendingOp {
        val store: MarkdownDraftStore
        val generation: Long

        data class Save(
            override val store: MarkdownDraftStore,
            val text: String,
            override val generation: Long,
        ) : PendingOp

        data class Delete(
            override val store: MarkdownDraftStore,
            override val generation: Long,
        ) : PendingOp
    }

    private sealed interface DrainStep {
        data object Done : DrainStep

        data object Skip : DrainStep

        data class WaitForClear(
            val clearDone: CompletableDeferred<Unit>,
        ) : DrainStep

        data class Execute(
            val op: PendingOp,
            val waiters: List<CompletableDeferred<Unit>>,
            val opDone: CompletableDeferred<Unit>,
        ) : DrainStep
    }

    private class KeyState(
        val account: String,
    ) {
        var draining: Boolean = false
        var drainDone: CompletableDeferred<Unit>? = null
        var pending: PendingOp? = null
        var readyToDrain: Boolean = false
        var debounceJob: Job? = null
        var debounceGeneration: Long = 0L
        val pendingWaiters = mutableListOf<CompletableDeferred<Unit>>()
        var inFlightGeneration: Long = -1L
        var inFlightDone: CompletableDeferred<Unit>? = null
    }

    private val stateLock = Any()
    private val keyStates = HashMap<String, KeyState>()
    private val accountGenerations = HashMap<String, Long>()
    private val activeAccountClears = HashMap<String, CompletableDeferred<Unit>>()
    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun persist(
        scope: CoroutineScope,
        store: MarkdownDraftStore,
        key: String,
        text: String,
    ): Job {
        if (text.isEmpty()) return delete(scope, store, key)
        val account = draftAccountOf(key)
        val previousDebounce: Job?
        val debounceGen: Long
        val state: KeyState
        synchronized(stateLock) {
            state = keyStates.getOrPut(key) { KeyState(account) }
            val generation = accountGenerations[account] ?: 0L
            state.pending = PendingOp.Save(store, text, generation)
            state.readyToDrain = debounceMillis <= 0L
            previousDebounce = state.debounceJob
            debounceGen = ++state.debounceGeneration
            state.debounceJob = null
        }
        previousDebounce?.cancel()

        return if (debounceMillis <= 0L) {
            ensureDraining(scope, key, state)
        } else {
            scheduleDebouncedDrain(scope, key, state, debounceGen)
        }
    }

    private fun scheduleDebouncedDrain(
        scope: CoroutineScope,
        key: String,
        state: KeyState,
        debounceGen: Long,
    ): Job {
        fun markReady(): Boolean =
            synchronized(stateLock) {
                if (state.debounceGeneration == debounceGen && state.pending != null) {
                    state.debounceJob = null
                    state.readyToDrain = true
                    true
                } else {
                    false
                }
            }

        val targetScope = if (scope.isActive) scope else fallbackScope
        val job =
            targetScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val shouldDrain =
                    try {
                        delay(debounceMillis)
                        markReady()
                    } catch (e: CancellationException) {
                        markReady().also { if (!it) throw e }
                    }
                if (shouldDrain) {
                    withContext(NonCancellable) {
                        var existingDone: CompletableDeferred<Unit>? = null
                        var newDone: CompletableDeferred<Unit>? = null
                        synchronized(stateLock) {
                            if (state.draining) {
                                existingDone = state.drainDone
                            } else {
                                val done = CompletableDeferred<Unit>()
                                state.draining = true
                                state.drainDone = done
                                newDone = done
                            }
                        }
                        val done = newDone
                        if (done != null) {
                            drainKey(key, state, done)
                        } else {
                            existingDone?.await()
                        }
                    }
                }
            }
        val cancelObsolete =
            synchronized(stateLock) {
                if (state.debounceGeneration == debounceGen) {
                    if (job.isActive) state.debounceJob = job
                    false
                } else {
                    true
                }
            }
        if (cancelObsolete) job.cancel()
        return job
    }

    fun delete(
        scope: CoroutineScope,
        store: MarkdownDraftStore,
        key: String,
    ): Job {
        val account = draftAccountOf(key)
        val previousDebounce: Job?
        val state: KeyState
        synchronized(stateLock) {
            state = keyStates.getOrPut(key) { KeyState(account) }
            val generation = accountGenerations[account] ?: 0L
            state.pending = PendingOp.Delete(store, generation)
            state.readyToDrain = true
            previousDebounce = state.debounceJob
            state.debounceGeneration++
            state.debounceJob = null
        }
        previousDebounce?.cancel()
        return ensureDraining(scope, key, state)
    }

    suspend fun delete(
        store: MarkdownDraftStore,
        key: String,
    ) {
        val account = draftAccountOf(key)
        val waiter = CompletableDeferred<Unit>()
        var stateToDrain: KeyState? = null
        var drainDone: CompletableDeferred<Unit>? = null
        val previousDebounce: Job?
        synchronized(stateLock) {
            val state = keyStates.getOrPut(key) { KeyState(account) }
            val generation = accountGenerations[account] ?: 0L
            state.pending = PendingOp.Delete(store, generation)
            state.readyToDrain = true
            previousDebounce = state.debounceJob
            state.debounceGeneration++
            state.debounceJob = null
            state.pendingWaiters.add(waiter)
            if (!state.draining) {
                val done = CompletableDeferred<Unit>()
                state.draining = true
                state.drainDone = done
                stateToDrain = state
                drainDone = done
            }
        }
        previousDebounce?.cancel()
        withContext(NonCancellable) {
            val state = stateToDrain
            val done = drainDone
            if (state != null && done != null) {
                drainKey(key, state, done)
            }
            waiter.await()
        }
    }

    fun flush(
        scope: CoroutineScope,
        @Suppress("UNUSED_PARAMETER") store: MarkdownDraftStore,
        key: String,
    ): Job {
        var previousDebounce: Job? = null
        var stateToFlush: KeyState? = null
        var hasPending = false
        var existingDone: CompletableDeferred<Unit>? = null
        synchronized(stateLock) {
            val state = keyStates[key]
            if (state != null) {
                stateToFlush = state
                previousDebounce = state.debounceJob
                state.debounceGeneration++
                state.debounceJob = null
                hasPending = state.pending != null
                if (hasPending) {
                    state.readyToDrain = true
                }
                existingDone = state.drainDone
            }
        }
        previousDebounce?.cancel()
        val state = stateToFlush
        return if (state != null && hasPending) {
            ensureDraining(scope, key, state)
        } else {
            existingDone ?: CompletableDeferred(Unit)
        }
    }

    suspend fun clearAccount(
        store: MarkdownDraftStore,
        account: String,
    ) {
        val normalizedAccount = normalizeDraftAccount(account)
        withContext(NonCancellable) {
            while (true) {
                val previousClear = synchronized(stateLock) { activeAccountClears[normalizedAccount] }
                if (previousClear != null) {
                    previousClear.await()
                    continue
                }
                val clearDone = CompletableDeferred<Unit>()
                var activeKeyDones: List<CompletableDeferred<Unit>>? = null
                var supersededWaiters: List<CompletableDeferred<Unit>> = emptyList()
                var cancelledDebounces: List<Job> = emptyList()
                synchronized(stateLock) {
                    if (activeAccountClears[normalizedAccount] == null) {
                        activeAccountClears[normalizedAccount] = clearDone
                        val nextGen = (accountGenerations[normalizedAccount] ?: 0L) + 1L
                        accountGenerations[normalizedAccount] = nextGen
                        val dones = mutableListOf<CompletableDeferred<Unit>>()
                        val waiters = mutableListOf<CompletableDeferred<Unit>>()
                        val debounces = mutableListOf<Job>()
                        val keysToRemove = mutableListOf<String>()
                        keyStates.forEach { (key, state) ->
                            if (state.account == normalizedAccount) {
                                val pending = state.pending
                                if (pending != null && pending.generation < nextGen) {
                                    state.pending = null
                                    state.readyToDrain = false
                                    state.debounceJob?.let(debounces::add)
                                    state.debounceJob = null
                                    state.debounceGeneration++
                                    waiters.addAll(state.pendingWaiters)
                                    state.pendingWaiters.clear()
                                    if (!state.draining) {
                                        keysToRemove.add(key)
                                    }
                                }
                                val inFlight = state.inFlightDone
                                if (inFlight != null && state.inFlightGeneration < nextGen) {
                                    dones.add(inFlight)
                                }
                            }
                        }
                        keysToRemove.forEach(keyStates::remove)
                        activeKeyDones = dones
                        supersededWaiters = waiters
                        cancelledDebounces = debounces
                    }
                }
                val dones = activeKeyDones ?: continue
                cancelledDebounces.forEach(Job::cancel)
                var failure: Throwable? = null
                try {
                    dones.forEach { it.await() }
                    store.clearAccount(account)
                } catch (t: Throwable) {
                    failure = t
                    throw t
                } finally {
                    synchronized(stateLock) {
                        if (activeAccountClears[normalizedAccount] === clearDone) {
                            activeAccountClears.remove(normalizedAccount)
                        }
                    }
                    clearDone.complete(Unit)
                    if (failure != null) {
                        supersededWaiters.forEach { it.completeExceptionally(failure) }
                    } else {
                        supersededWaiters.forEach { it.complete(Unit) }
                    }
                }
                return@withContext
            }
        }
    }

    internal fun activeKeyCountForTest(): Int = synchronized(stateLock) { keyStates.size }

    private fun ensureDraining(
        scope: CoroutineScope,
        key: String,
        state: KeyState,
    ): Job {
        val drainDone: CompletableDeferred<Unit>
        synchronized(stateLock) {
            if (state.draining) {
                return state.drainDone!!
            }
            drainDone = CompletableDeferred()
            state.draining = true
            state.drainDone = drainDone
        }
        var entered = false
        val targetScope = if (scope.isActive) scope else fallbackScope
        targetScope.launch(start = CoroutineStart.UNDISPATCHED) {
            entered = true
            withContext(NonCancellable) {
                drainKey(key, state, drainDone)
            }
        }
        if (!entered && targetScope !== fallbackScope) {
            fallbackScope.launch(start = CoroutineStart.UNDISPATCHED) {
                entered = true
                withContext(NonCancellable) {
                    drainKey(key, state, drainDone)
                }
            }
        }
        if (!entered) {
            cleanupCancelledStart(key, state, drainDone)
        }
        return drainDone
    }

    private suspend fun drainKey(
        key: String,
        state: KeyState,
        done: CompletableDeferred<Unit>,
    ) {
        try {
            while (true) {
                val step: DrainStep =
                    synchronized(stateLock) {
                        val op = state.pending
                        if (op == null || !state.readyToDrain) {
                            state.draining = false
                            state.drainDone = null
                            if (op == null && state.debounceJob == null && keyStates[key] === state) {
                                keyStates.remove(key)
                            }
                            DrainStep.Done
                        } else {
                            val currentGen = accountGenerations[state.account] ?: 0L
                            if (op.generation < currentGen) {
                                state.pending = null
                                state.readyToDrain = false
                                val staleWaiters = state.pendingWaiters.toList()
                                state.pendingWaiters.clear()
                                staleWaiters.forEach { it.complete(Unit) }
                                DrainStep.Skip
                            } else {
                                val activeClear = activeAccountClears[state.account]
                                if (activeClear != null) {
                                    DrainStep.WaitForClear(activeClear)
                                } else {
                                    state.pending = null
                                    state.readyToDrain = false
                                    val waiters = state.pendingWaiters.toList()
                                    state.pendingWaiters.clear()
                                    val opDone = CompletableDeferred<Unit>()
                                    state.inFlightGeneration = op.generation
                                    state.inFlightDone = opDone
                                    DrainStep.Execute(op, waiters, opDone)
                                }
                            }
                        }
                    }
                when (step) {
                    DrainStep.Done -> {
                        return
                    }

                    DrainStep.Skip -> {
                        continue
                    }

                    is DrainStep.WaitForClear -> {
                        step.clearDone.await()
                        continue
                    }

                    is DrainStep.Execute -> {
                        var failure: Throwable? = null
                        try {
                            when (val op = step.op) {
                                is PendingOp.Save -> op.store.save(key, op.text)
                                is PendingOp.Delete -> op.store.delete(key)
                            }
                        } catch (t: Throwable) {
                            failure = t
                        } finally {
                            synchronized(stateLock) {
                                if (state.inFlightDone === step.opDone) {
                                    state.inFlightDone = null
                                    state.inFlightGeneration = -1L
                                }
                            }
                            step.opDone.complete(Unit)
                            if (failure != null) {
                                step.waiters.forEach { it.completeExceptionally(failure) }
                            } else {
                                step.waiters.forEach { it.complete(Unit) }
                            }
                        }
                    }
                }
            }
        } finally {
            synchronized(stateLock) {
                if (state.drainDone === done) {
                    state.draining = false
                    state.drainDone = null
                    if (state.pending == null && state.debounceJob == null && keyStates[key] === state) {
                        keyStates.remove(key)
                    }
                }
            }
            done.complete(Unit)
        }
    }

    private fun cleanupCancelledStart(
        key: String,
        state: KeyState,
        done: CompletableDeferred<Unit>,
    ) {
        val waiters: List<CompletableDeferred<Unit>>
        synchronized(stateLock) {
            waiters = state.pendingWaiters.toList()
            state.pendingWaiters.clear()
            if (state.drainDone === done) {
                state.draining = false
                state.drainDone = null
                state.pending = null
                state.readyToDrain = false
                if (state.debounceJob == null && keyStates[key] === state) {
                    keyStates.remove(key)
                }
            }
        }
        waiters.forEach { it.complete(Unit) }
        done.complete(Unit)
    }
}

private fun draftAccountOf(key: String): String = normalizeDraftAccount(key.substringBefore('|'))

private fun normalizeDraftAccount(account: String): String = account.lowercase(Locale.ROOT)

internal val markdownDraftWriter = MarkdownDraftWriter()

internal fun hasEditorTextChanged(
    currentText: String,
    nextText: String,
): Boolean = nextText != currentText

internal fun applyEditorFieldChange(
    current: TextFieldValue,
    next: TextFieldValue,
    onTextChanged: (String) -> Unit,
): TextFieldValue {
    if (hasEditorTextChanged(current.text, next.text)) {
        onTextChanged(next.text)
    }
    return next
}

internal fun persistMarkdownDraft(
    scope: CoroutineScope,
    store: MarkdownDraftStore?,
    key: String?,
    text: String,
) {
    if (store == null || key == null) return
    markdownDraftWriter.persist(scope, store, key, text)
}

internal fun flushMarkdownDraft(
    scope: CoroutineScope,
    store: MarkdownDraftStore?,
    key: String?,
) {
    if (store == null || key == null) return
    markdownDraftWriter.flush(scope, store, key)
}

internal suspend fun deleteMarkdownDraft(
    store: MarkdownDraftStore?,
    key: String?,
) {
    if (store == null || key == null) return
    markdownDraftWriter.delete(store, key)
}

@Composable
internal fun rememberMentionLogins(
    client: GitHubHttpClient,
    accessToken: String,
    accountLogin: String,
    repository: String,
    participants: List<String>,
    enabled: Boolean,
    onUnauthorized: () -> Unit,
): MentionSuggestions {
    var collaborators by remember(accountLogin, repository, accessToken) { mutableStateOf<List<String>?>(null) }
    var resolved by remember(accountLogin, repository, accessToken) { mutableStateOf(false) }
    LaunchedEffect(accountLogin, repository, accessToken, enabled) {
        if (!enabled || resolved || repository.isBlank()) return@LaunchedEffect
        val cacheKey = "$accountLogin|${repository.lowercase(Locale.ROOT)}"
        mentionLoginCache.get(cacheKey)?.let { cached ->
            collaborators = cached
            resolved = true
            return@LaunchedEffect
        }
        when (val lookup = withContext(Dispatchers.IO) { lookupCollaborators(client, accessToken, repository) }) {
            is CollaboratorLookup.Found -> {
                collaborators = lookup.logins
                mentionLoginCache.put(cacheKey, lookup.logins)
            }

            CollaboratorLookup.Unavailable -> {
                collaborators = null
            }

            CollaboratorLookup.Unauthorized -> {
                onUnauthorized()
            }
        }
        resolved = true
    }
    return MentionSuggestions(mergeMentionLogins(if (resolved) collaborators else null, participants), !resolved && enabled)
}

@Composable
internal fun MarkdownEditor(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    fieldTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minLines: Int = 4,
    maxLines: Int = 10,
    isError: Boolean = false,
    supportingText: String? = null,
    placeholder: String? = null,
    draftKey: String? = null,
    mentionLogins: List<String> = emptyList(),
    mentionsLoading: Boolean = false,
    draftRecoveryMessage: String = "Rascunho salvo encontrado para a descrição",
    showRestoredNotice: Boolean = true,
    onDraftRestored: () -> Unit = {},
) {
    val store = LocalMarkdownDraftStore.current
    val scope = rememberCoroutineScope()
    var writing by rememberSaveable(draftKey) { mutableStateOf(true) }
    var field by rememberSaveable(draftKey, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(value)) }
    var restored by rememberSaveable(draftKey) { mutableStateOf(store == null || draftKey == null) }
    var userEdited by rememberSaveable(draftKey) { mutableStateOf(false) }
    var pendingRecoveryDraft by rememberSaveable(draftKey) { mutableStateOf<String?>(null) }
    var draftRestoredNotice by rememberSaveable(draftKey) { mutableStateOf(false) }
    var pendingAutoRestoreText by remember(draftKey) { mutableStateOf<String?>(null) }

    fun persist(text: String) {
        if (store == null || draftKey == null) return
        markdownDraftWriter.persist(scope, store, draftKey, text)
    }

    fun deleteDraft() {
        if (store == null || draftKey == null) return
        markdownDraftWriter.delete(scope, store, draftKey)
    }

    DisposableEffect(store, draftKey) {
        onDispose {
            if (store != null && draftKey != null) {
                markdownDraftWriter.flush(scope, store, draftKey)
            }
        }
    }

    LaunchedEffect(draftKey) {
        if (restored || userEdited) {
            restored = true
            return@LaunchedEffect
        }
        if (store != null && draftKey != null) {
            val saved = store.load(draftKey)
            if (!userEdited && saved != null) {
                when (resolveDraftLoad(value, saved)) {
                    DraftLoadOutcome.AUTO_RESTORE -> {
                        pendingAutoRestoreText = saved
                        field = TextFieldValue(saved, TextRange(saved.length))
                        if (saved != value) onValueChange(saved)
                        draftRestoredNotice = true
                        onDraftRestored()
                    }

                    DraftLoadOutcome.OFFER_RECOVERY -> {
                        pendingRecoveryDraft = saved
                    }

                    DraftLoadOutcome.NONE -> {
                        Unit
                    }
                }
            }
        }
        restored = true
    }
    val isRestored = restored
    LaunchedEffect(value, isRestored) {
        if (!isRestored) return@LaunchedEffect
        if (value == field.text) {
            pendingAutoRestoreText = null
            return@LaunchedEffect
        }
        if (value.isEmpty() && pendingAutoRestoreText == field.text) return@LaunchedEffect
        pendingAutoRestoreText = null
        val clearing = value.isEmpty() && field.text.isNotEmpty()
        field = TextFieldValue(value, TextRange(value.length))
        if (clearing) {
            draftRestoredNotice = false
            pendingRecoveryDraft = null
            deleteDraft()
        }
    }

    fun edit(next: TextFieldValue) {
        field =
            applyEditorFieldChange(field, next) { text ->
                userEdited = true
                pendingAutoRestoreText = null
                pendingRecoveryDraft = null
                draftRestoredNotice = false
                onValueChange(text)
                persist(text)
            }
    }

    val query = mentionQuery(field.text, field.selection.end)
    val suggestions = if (query == null) emptyList() else filterMentionLogins(mentionLogins, query)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val recoveryDraft = pendingRecoveryDraft
        if (recoveryDraft != null) {
            AccessibleStatusBanner(
                text = draftRecoveryMessage,
                modifier = Modifier.testTag("${fieldTag}_draft_recovery_banner"),
                actions = {
                    TextButton(
                        onClick = {
                            userEdited = true
                            pendingAutoRestoreText = null
                            pendingRecoveryDraft = null
                            draftRestoredNotice = false
                            field = TextFieldValue(recoveryDraft, TextRange(recoveryDraft.length))
                            onValueChange(recoveryDraft)
                        },
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier =
                            Modifier
                                .minTouchTargetHeight()
                                .testTag("${fieldTag}_draft_restore_button"),
                    ) {
                        Text("Restaurar")
                    }
                    TextButton(
                        onClick = {
                            pendingRecoveryDraft = null
                            deleteDraft()
                        },
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier =
                            Modifier
                                .minTouchTargetHeight()
                                .testTag("${fieldTag}_draft_discard_button"),
                    ) {
                        Text("Descartar", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
            )
        } else if (showRestoredNotice && draftRestoredNotice) {
            AccessibleStatusBanner(
                text = "Rascunho restaurado",
                modifier = Modifier.testTag("${fieldTag}_draft_restored_banner"),
                actions = {
                    TextButton(
                        onClick = {
                            userEdited = true
                            pendingAutoRestoreText = null
                            draftRestoredNotice = false
                            field = TextFieldValue("")
                            onValueChange("")
                            persist("")
                        },
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier =
                            Modifier
                                .minTouchTargetHeight()
                                .testTag("${fieldTag}_draft_restored_discard_button"),
                    ) {
                        Text("Descartar")
                    }
                },
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = { writing = true },
                modifier = Modifier.accessibleModeToggle(selected = writing).testTag("${fieldTag}_write"),
            ) { Text("Escrever") }
            TextButton(
                onClick = { writing = false },
                modifier = Modifier.accessibleModeToggle(selected = !writing).testTag("${fieldTag}_preview"),
            ) { Text("Prévia") }
            MarkdownShortcut.entries.forEach { shortcut ->
                TextButton(
                    onClick = {
                        val edited = applyMarkdownShortcut(field.text, field.selection.start, field.selection.end, shortcut)
                        val range =
                            if (field.selection.collapsed) {
                                TextRange(edited.selection.first)
                            } else {
                                TextRange(edited.selection.first, edited.selection.last + 1)
                            }
                        edit(TextFieldValue(edited.text, range))
                        writing = true
                    },
                    enabled = enabled && writing,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(shortcut.label) }
            }
        }
        if (writing) {
            OutlinedTextField(
                value = field,
                onValueChange = ::edit,
                label = { Text(label) },
                placeholder = placeholder?.let { { Text(it) } },
                isError = isError,
                supportingText = supportingText?.let { error -> { Text(error, color = MaterialTheme.colorScheme.error) } },
                enabled = enabled,
                minLines = minLines,
                maxLines = maxLines,
                modifier = Modifier.fillMaxWidth().testTag(fieldTag),
            )
            if (query != null) {
                if (suggestions.isEmpty() && !mentionsLoading) {
                    Text("Nenhuma sugestão de usuário.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                suggestions.forEach { login ->
                    TextButton(
                        onClick = {
                            val edited = insertMention(field.text, field.selection.end, login)
                            edit(TextFieldValue(edited.text, TextRange(edited.selection.first)))
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("markdown_mention_$login"),
                    ) { Text("@$login") }
                }
            }
        } else {
            GitHubMarkdownContent(field.text.ifBlank { "Sem texto para pré-visualizar." }, modifier = Modifier.testTag("${fieldTag}_rendered"))
        }
    }
}

private val MarkdownShortcut.label: String
    get() =
        when (this) {
            MarkdownShortcut.BOLD -> "Negrito"
            MarkdownShortcut.ITALIC -> "Itálico"
            MarkdownShortcut.CODE -> "Código"
            MarkdownShortcut.LINK -> "Link"
            MarkdownShortcut.LIST -> "Lista"
            MarkdownShortcut.QUOTE -> "Citação"
        }

private fun wrap(
    text: String,
    start: Int,
    end: Int,
    marker: String,
): MarkdownEdit {
    val selected = text.substring(start, end)
    val next = text.substring(0, start) + marker + selected + marker + text.substring(end)
    val inner = start + marker.length
    return MarkdownEdit(next, if (selected.isEmpty()) inner..inner else inner..(inner + selected.length - 1))
}

private fun link(
    text: String,
    start: Int,
    end: Int,
): MarkdownEdit {
    val label = text.substring(start, end).ifEmpty { "texto" }
    val url = "https://"
    val next = text.substring(0, start) + "[$label]($url)" + text.substring(end)
    val urlStart = start + label.length + 3
    return MarkdownEdit(next, urlStart..(urlStart + url.length - 1))
}

private fun prefixLines(
    text: String,
    start: Int,
    end: Int,
    prefix: String,
): MarkdownEdit {
    val first = lineStart(text, start.coerceIn(0, text.length))
    val endPos = end.coerceIn(start, text.length)
    val lastPos = (if (endPos > start) endPos - 1 else start).coerceIn(0, text.lastIndex.coerceAtLeast(0))
    val last = lineStart(text, lastPos)
    val out = StringBuilder()
    var index = 0
    var shiftBeforeCaret = 0
    var selectedEnd = first
    while (index <= text.length) {
        val newline = text.indexOf('\n', index).let { if (it < 0) text.length else it }
        if (index in first..last && !text.startsWith(prefix, index)) {
            out.append(prefix)
            if (index <= start) shiftBeforeCaret += prefix.length
        }
        out.append(text, index, newline)
        if (index in first..last) selectedEnd = out.length
        if (newline == text.length) break
        out.append('\n')
        index = newline + 1
    }
    val caret = (start + shiftBeforeCaret).coerceIn(0, out.length)
    val selection = if (endPos > start) first..(selectedEnd - 1).coerceAtLeast(first) else caret..caret
    return MarkdownEdit(out.toString(), selection)
}

private fun lineStart(
    text: String,
    index: Int,
): Int {
    if (index <= 0) return 0
    val found = text.lastIndexOf('\n', index - 1)
    return if (found < 0) 0 else found + 1
}

private fun encodeSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
