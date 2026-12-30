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
    remote: Remote,
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelay: (attempt: Int) -> Long = { 150L * it + Random.nextLong(250) },
    /** Where this phone goes for a [Move], or null if it has already followed it or was left out. */
    private val follow: (Move) -> Follow? = { null },
    /** Photos taken on this phone that GitHub does not have yet. */
    private val outbox: File? = null,
    /** Photos already fetched. Android may empty it. */
    private val photoCache: File? = null,
) {
    @Volatile private var remote = remote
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
                    followMoves()
                    val op = synchronized(storeLock) { stored.pending.firstOrNull() } ?: break
                    send(op)
                }
                sendPhotos()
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

    /** Keeps [picture] until it is uploaded, and notes it on the job. The note tells the other phones that it is coming. */
    suspend fun addPhoto(op: AddJobPhoto, picture: String): SaveResult = withContext(io) {
        val file = File(outbox!!, "${op.id}.txt")
        outbox.mkdirs()
        file.writeText(picture)
        try { submit(op) } catch (e: RuleException) { file.delete(); throw e }
    }

    private fun sendPhotos() {
        val waiting = outbox?.listFiles()?.filter { it.extension == "txt" }.orEmpty()
        if (waiting.isEmpty()) return
        val now = synchronized(storeLock) { stored }
        val unsent = now.pending.map { it.id }.toSet()
        val known = Db(now.snapshot!!.files).jobs.values.flatMap { it.photos }.map { it.id }.toSet()
        // A photo whose job was refused belongs nowhere.
        val (ready, orphans) = waiting.filter { it.nameWithoutExtension !in unsent }.partition { it.nameWithoutExtension in known }
        for (few in ready.chunked(5)) {
            remote.savePhotos(few.associate { it.nameWithoutExtension to it.readText() })
            for (file in few) cache(file.nameWithoutExtension, file.readText()).also { file.delete() }
        }
        orphans.forEach { it.delete() }
    }

    private fun cache(id: String, picture: String) { photoCache?.let { it.mkdirs(); File(it, "$id.txt").writeText(picture) } }

    /** A photo as base64, or null if it is not uploaded yet. Throws [IOException] without a connection. */
    suspend fun photo(id: String): String? = withContext(io) {
        listOfNotNull(outbox, photoCache).map { File(it, "$id.txt") }.firstOrNull { it.exists() }?.readText()
            ?: remote.photo(id)?.also { cache(id, it) }
    }

    /** Copies everything, with its photos, to [target], which keeps every night's state in its history. */
    suspend fun backUpTo(target: GitHubRemote, by: String): Unit = withContext(io) {
        syncLock.withLock {
            if (target.repo.equals(remote.repo, ignoreCase = true)) throw RuleException("The backup must go to another repository than the data")
            copy(Backups.of(pull().files), target, by, Backups.MESSAGE)
            (remote as? GitHubRemote)?.copyPhotosTo(target)
        }
    }

    /** Puts the business data back as it is in [backup]. See [Backups.changes] for what stays. */
    suspend fun restore(backup: Map<String, String>, by: String): Unit = withContext(io) {
        syncLock.withLock {
            var attempt = 1
            while (true) {
                val base = pull()
                val db = Db(base.files)
                if (db.users[by]?.can(Action.RUN_APP) != true) throw RuleException("Only the engineering admin can do this")
                if (synchronized(storeLock) { stored.pending.isNotEmpty() }) throw RuleException("Wait until everything on this phone has synced")
                if (db.move?.isTo(remote.repo) == false) throw RuleException("The data has already moved. Sync this phone first")
                val changes = Backups.changes(base.files, backup)
                if (changes.isEmpty()) return@withLock
                try {
                    val saved = remote.commit(base, changes, "${Backups.RESTORE} ($by)", by)
                    change { it.copy(snapshot = saved) }
                    return@withLock
                } catch (e: ConflictException) {
                    if (attempt == MAX_ATTEMPTS) throw RuleException("People are saving a lot right now. Nothing was restored. Try again in a few minutes")
                    delay(retryDelay(attempt++))
                }
            }
        }
    }

    private fun pull(): Snapshot {
        val known = synchronized(storeLock) { stored.snapshot }
        val fresh = remote.pull(known)
        if (fresh !== known) change { it.copy(snapshot = fresh) }
        return fresh
    }

    /** Goes where the data has gone. Saves still waiting on this phone are kept and sent there. */
    private fun followMoves() {
        while (true) {
            val known = synchronized(storeLock) { stored.snapshot }!!
            val move = Move.of(known.files) ?: return
            val next = follow(move)
            if (next == null) {
                if (!move.isTo(remote.repo)) throw AccessException("The shop's data has moved. Ask the owner for a new setup code")
                return
            }
            // Opened first: a phone never leaves the old place for one it cannot reach.
            val fresh = next.remote.pull(known.takeIf { move.isTo(remote.repo) })
            next.adopt()
            remote = next.remote
            change { it.copy(snapshot = fresh) }
        }
    }

    /**
     * Copies all data to [target] and tells every phone in [move] to go there, or only announces a new
     * key if [target] is where the data already is. The announcement is accepted only if nobody saved
     * since the copy was made, so no save can be left behind; otherwise the difference is copied too.
     * Until then nothing changes for anyone. Call [sync] afterwards to follow the move on this phone.
     */
    suspend fun moveTo(target: GitHubRemote, move: Move): Unit = withContext(io) {
        syncLock.withLock {
            val away = !target.repo.equals(remote.repo, ignoreCase = true)
            var attempt = 1
            while (true) {
                val source = pull()
                val db = Db(source.files)
                if (db.users[move.by]?.can(Action.RUN_APP) != true) throw RuleException("Only the engineering admin can do this")
                if (synchronized(storeLock) { stored.pending.isNotEmpty() }) throw RuleException("Wait until everything on this phone has synced")
                if (db.move?.isTo(remote.repo) == false) throw RuleException("The data has already moved. Sync this phone first")
                val mark = move.file()
                if (away) {
                    copy(source.files + mark, target, move.by, Move.COPY)
                    (remote as? GitHubRemote)?.copyPhotosTo(target)
                }
                try {
                    val saved = remote.commit(source, mapOf(mark), "${if (away) Move.MOVE else Move.NEW_KEY} (${move.by})", move.by)
                    change { it.copy(snapshot = saved) }
                    // Photos do not hold up the data, so one may have arrived since the copy.
                    if (away) try { (remote as? GitHubRemote)?.copyPhotosTo(target) } catch (e: IOException) { /* The move itself is done. */ }
                    return@withLock
                } catch (e: ConflictException) {
                    if (attempt == MAX_ATTEMPTS) throw RuleException("People are saving a lot right now. Nothing has moved. Try again in a few minutes")
                    delay(retryDelay(attempt++))
                }
            }
        }
    }

    private fun copy(files: Map<String, String>, target: GitHubRemote, by: String, mark: String) {
        val there = target.pull(null)
        // A copy that was broken off may be finished, but nobody else's data is ever overwritten.
        if (there.files.isNotEmpty() && !target.messageOf(there.commit).startsWith(mark)) {
            throw RuleException("${target.repo} already holds data. Use an empty repository")
        }
        val changes = files.filter { (path, text) -> there.files[path] != text } + (there.files.keys - files.keys).associateWith { null }
        if (changes.isNotEmpty()) target.commit(there, changes, "$mark ($by)", by)
        if (target.pull(null).files != files) throw IOException("The copy does not match the original")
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
                val saved = remote.commit(base, changes, "${op.summary} (${op.by})" + op.helper?.let { "\n\n${Save.HELPER}$it" }.orEmpty(), op.by)
                change { it.copy(snapshot = saved, pending = it.pending - op) }
                return
            } catch (e: ConflictException) {
                if (attempt == MAX_ATTEMPTS) throw e
                delay(retryDelay(attempt++))
                base = pull()
                // The data moved in the meantime: this save has to go to the new place.
                if (Move.of(base.files)?.isTo(remote.repo) == false) return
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

    companion object {
        private const val MAX_ATTEMPTS = 8
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Prepares [file] for a setup code that leads to another repository. Unsent saves are kept only
         * if the data this phone knows has moved, because then the new place is the same shop.
         */
        fun changePlace(file: File) {
            val old = if (file.exists()) json.decodeFromString(Stored.serializer(), file.readText()) else return
            if (old.pending.isEmpty() || Move.of(old.snapshot?.files.orEmpty()) == null) file.delete()
            else file.writeText(json.encodeToString(Stored.serializer(), old.copy(snapshot = null)))
        }
    }
}
