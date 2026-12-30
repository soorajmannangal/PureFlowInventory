package com.pureflow.core

/** What goes into a backup, and what comes back out of one. */
object Backups {
    const val MESSAGE = "Nightly backup"
    const val RESTORE = "Restore backup"

    /** Without the note about a move: a backup must not send phones anywhere. */
    fun of(files: Map<String, String>): Map<String, String> = files - Folders.MOVE

    fun looksRight(files: Map<String, String>): Boolean = Db(files).users.isNotEmpty()

    /** Places that belong to today's phones and logins, not to the business records. */
    private val PEOPLE = listOf(Folders.users, Folders.profiles, Folders.idCards).map { it.dir + "/" }
    private val KEPT = listOf(Folders.devices.dir + "/", Folders.formerUsers.dir + "/", Folders.MOVE, Folders.SETTINGS, Folders.ADMIN_OWNER)

    /**
     * What to save so that [now] holds the business records of [backup]. Phones, the storage address, app
     * settings and everyone's login stay as they are now. A login is added back only if it is missing and
     * was not deleted on purpose. Invoice numbers never go back, so none is used twice.
     */
    fun changes(now: Map<String, String>, backup: Map<String, String>): Map<String, String?> {
        val current = Db(now)
        val result = mutableMapOf<String, String?>()
        for (path in now.keys + backup.keys) {
            val text = backup[path]
            when {
                path == Folders.COUNTERS || KEPT.any(path::startsWith) -> continue
                PEOPLE.any(path::startsWith) -> {
                    val username = path.substringAfterLast('/').removeSuffix(".json")
                    if (path !in now && username !in current.formerUsers) result[path] = text
                }
                now[path] != text -> result[path] = text
            }
        }
        val counter = PrettyJson.encodeToString(Counters.serializer(), Counters(maxOf(current.nextInvoiceNumber, Db(backup).nextInvoiceNumber) - 1)) + "\n"
        if (now[Folders.COUNTERS] != counter && result.isNotEmpty()) result[Folders.COUNTERS] = counter
        return result
    }
}
