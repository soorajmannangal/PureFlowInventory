package com.pureflow.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Rejected(val op: Op, val reason: String)

/** What survives closing the app: the last synced data, saves still to send, and saves GitHub's data ruled out. */
@Serializable
data class Stored(val snapshot: Snapshot? = null, val pending: List<Op> = emptyList(), val rejected: List<Rejected> = emptyList())

data class SyncState(
    /** The last synced data with this phone's waiting saves applied on top. */
    val db: Db,
    val loaded: Boolean,
    val pending: List<Op>,
    val rejected: List<Rejected>,
    val syncing: Boolean = false,
    val offline: Boolean = false,
    /** Set when the phone's key stopped working. */
    val accessProblem: String? = null,
    /** How long the last complete sync took. */
    val syncMs: Long? = null,
) {
    fun isPending(id: String) = pending.any { it.id == id }
}

enum class SaveResult { SAVED, WAITING }

class SyncEngine(
    private val remote: Remote,
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelay: (attempt: Int) -> Long = { 150L * it + Random.nextLong(250) },
) {
    private val syncLock = Mutex()
    private val storeLock = Any()
    private var stored: Stored = load()

    private val _state = MutableStateFlow(view(stored))
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /**
     * Saves [op]. Throws [RuleException] if it breaks a rule, including when someone else's save
     * got there first. Returns WAITING when there is no connection; it is then sent later.
     */
    suspend fun submit(op: Op): SaveResult = withContext(io) {
        op.apply(_state.value.db)
        change { it.copy(pending = it.pending + op) }
        sync()
        val now = synchronized(storeLock) { stored }
        now.rejected.firstOrNull { it.op.id == op.id }?.let { refused ->
            dismiss(op.id)
            throw RuleException(refused.reason)
        }
        if (now.pending.any { it.id == op.id }) SaveResult.WAITING else SaveResult.SAVED
    }

    fun dismiss(opId: String) = change { s -> s.copy(rejected = s.rejected.filterNot { it.op.id == opId }) }

    /** Fetches new data and sends waiting saves, oldest first. Returns false if anything is still waiting. */
    suspend fun sync(): Boolean = withContext(io) {
        syncLock.withLock {
            _state.update { it.copy(syncing = true) }
            val started = System.nanoTime()
            try {
                pull()
                while (true) {
                    val op = synchronized(storeLock) { stored.pending.firstOrNull() } ?: break
                    send(op)
                }
                _state.update { it.copy(offline = false, accessProblem = null, syncMs = (System.nanoTime() - started) / 1_000_000) }
                true
            } catch (e: IOException) {
                _state.update { it.copy(offline = true) }
                false
            } catch (e: ConflictException) {
                false // Unusually busy; the save stays queued for the next sync.
            } catch (e: AccessException) {
                _state.update { it.copy(accessProblem = e.message) }
                false
            } finally {
                _state.update { it.copy(syncing = false) }
            }
        }
    }

    private fun pull(): Snapshot {
        val known = synchronized(storeLock) { stored.snapshot }
        val fresh = remote.pull(known)
        if (fresh !== known) change { it.copy(snapshot = fresh) }
        return fresh
    }

    private suspend fun send(op: Op) {
        var base = synchronized(storeLock) { stored.snapshot }!!
        var attempt = 1
        while (true) {
            val changes = try {
                op.apply(Db(base.files))
            } catch (e: RuleException) {
                change { it.copy(pending = it.pending - op, rejected = it.rejected + Rejected(op, e.message!!)) }
                return
            }
            if (changes.isEmpty()) { // An earlier attempt reached GitHub although its reply was lost.
                change { it.copy(pending = it.pending - op) }
                return
            }
            try {
                val saved = remote.commit(base, changes, "${op.summary} (${op.by})", op.by)
                change { it.copy(snapshot = saved, pending = it.pending - op) }
                return
            } catch (e: ConflictException) {
                if (attempt == MAX_ATTEMPTS) throw e
                delay(retryDelay(attempt++))
                base = pull()
            }
        }
    }

    private fun change(edit: (Stored) -> Stored) {
        synchronized(storeLock) {
            stored = edit(stored)
            save(stored)
            val next = view(stored)
            _state.update { next.copy(syncing = it.syncing, offline = it.offline, accessProblem = it.accessProblem, syncMs = it.syncMs) }
        }
    }

    private fun view(s: Stored): SyncState {
        var db = Db(s.snapshot?.files.orEmpty())
        for (op in s.pending) {
            db = try { db.with(op.apply(db)) } catch (e: RuleException) { db }
        }
        return SyncState(db, s.snapshot != null, s.pending, s.rejected)
    }

    private fun load(): Stored =
        if (file.exists()) json.decodeFromString(Stored.serializer(), file.readText()) else Stored()

    private fun save(s: Stored) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeText(json.encodeToString(Stored.serializer(), s))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val MAX_ATTEMPTS = 8
        val json = Json { ignoreUnknownKeys = true }
    }
}
