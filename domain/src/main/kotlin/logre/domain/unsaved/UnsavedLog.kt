package logre.domain.unsaved

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** From the outermost field and in. */
typealias FieldPath = List<String>

/** One document in a write, in plain values: text, whole numbers, yes or no, [Instant], lists and maps. */
data class NotedWrite(
    val path: String,
    val kind: Kind,
    /** Null removes the field. */
    val fields: Map<FieldPath, Any?>,
    /** The document as this phone knew it. Null when it knew none. */
    val before: Map<String, Any?>? = null,
    /**
     * What the document was before this phone's own changes that weren't confirmed yet. If those were refused, the
     * server is still at one of these, and never was at [before].
     */
    val earlier: List<Map<String, Any?>?> = emptyList(),
    /** When each of the documents that this one was judged together with was last changed, by path. */
    val beside: Map<String, Instant>? = null,
    /** They have the value that this phone gave them later, so they say nothing about whether this write arrived. */
    val replaced: Set<FieldPath> = emptySet(),
) {
    enum class Kind {
        /** A new document with a random ID. */
        NEW,

        /** One person's part of a document that others may have made. */
        PART,

        /** Some fields of a document that is there. */
        CHANGE,
    }

    /** A part is compared field by field, because others may correct one field in it. */
    private val leaves: Map<FieldPath, Any?>
        get() =
            if (kind != Kind.PART) {
                fields
            } else {
                fields.entries
                    .flatMap { (path, value) ->
                        (value as? Map<*, *>)?.map { (key, inner) -> path + key as String to inner }
                            ?: listOf(path to value)
                    }.toMap()
            }

    private val stamp get() = STAMP.map { fields[listOf(it)] }

    /** Where the server may be if this write didn't arrive and nobody else has changed anything. */
    internal val bases get() = earlier + listOf(before)

    /** Food depends on the weight, so these are only right for the weights they were chosen with. */
    val isJudgedWithWeights: Boolean get() = isIn("weights") || (settingKind in FOLLOW_THE_WEIGHT)

    /** A setting replaces the last one of its kind. */
    val settingKind: String? get() = if (isIn("settings")) after["kind"] as? String else null

    /** Meals, events and body checks are logged one by one, and never worked out from what is on its way. */
    internal val isLog: Boolean get() = isIn("meals") || isIn("events") || isIn("bodyChecks")

    private fun isIn(collection: String) = path.split("/").dropLast(1).last() == collection

    /** Nothing but this write can have led to what is [stored]. */
    fun isProvenBy(stored: Map<String, Any?>?): Boolean =
        stored != null && (kind == Kind.NEW || STAMP.map { stored[it] } == stamp)

    /**
     * Whether the server has it, or had it until somebody wrote something newer. When that can't be told, the answer
     * is no, because a log that is lost in silence is worse than one that is asked about once too often.
     */
    fun isIn(stored: Map<String, Any?>?): Boolean {
        if (stored == null) return false
        if (isProvenBy(stored)) return true
        if (!hasRoomIn(stored)) return false
        val changed = leaves.filter { (path, value) -> isTelling(path) && value != before.at(path) }
        val others = changed.filter { (path, value) -> stored.at(path) != value }
        if (others.keys.any { path -> bases.any { it.at(path) == stored.at(path) } }) return false
        return others.size < changed.size || changed.isEmpty() || !stored.isOlderThanThis()
    }

    /** Nobody can remove an entry from a meal, so when it isn't there, nothing in it has arrived. */
    private fun hasRoomIn(stored: Map<String, Any?>): Boolean =
        leaves.keys.all { it.size == 1 || stored.at(it.dropLast(1)) != null }

    /** What was in use before is only for the notice, and phones that differ may put back an older list of it. */
    private fun isTelling(path: FieldPath) = isAValue(path) && path !in replaced

    private fun isAValue(path: FieldPath) = path.singleOrNull() !in STAMP && path != USED_BEFORE

    private fun Map<String, Any?>.isOlderThanThis(): Boolean {
        val theirs = this[UPDATED_AT] as? Instant ?: return true
        return theirs < (fields[listOf(UPDATED_AT)] as? Instant ?: return false)
    }

    /**
     * Whether it can be written once more without replacing what somebody else has written. The stamp alone doesn't
     * tell, because fields are stored one by one, so theirs can be under an own stamp.
     */
    fun canBeWrittenOver(stored: Map<String, Any?>?): Boolean =
        when (kind) {
            Kind.NEW -> stored == null
            Kind.PART -> {
                val parts = fields.filterValues { it is Map<*, *> }.keys
                bases.any { base -> parts.all { stored.at(it) == base.at(it) } }
            }
            Kind.CHANGE ->
                stored != null &&
                    hasRoomIn(stored) &&
                    bases.any { base ->
                        base != null &&
                            STAMP.all { stored[it] == base[it] } &&
                            fields.keys.all { it.first() in STAMP || stored.at(it) == base.at(it) }
                    }
        }

    /** What it says itself. A new document or part also takes over later values, which are left to the [newer] writes. */
    private fun ownValues(newer: List<NotedWrite>): Map<FieldPath, Any?> =
        leaves.filterKeys { leaf ->
            val isLeftToNewer =
                leaf in replaced && newer.any { write -> write.path == path && write.fields.keys.any(leaf::isWithin) }
            isAValue(leaf) && !isLeftToNewer
        }

    /** Whether writing it would change nothing, so that what the person did is there, whoever stored it. */
    internal fun isThere(
        stored: Map<String, Any?>?,
        newer: List<NotedWrite>,
    ): Boolean {
        val values = ownValues(newer)
        return stored != null &&
            hasRoomIn(stored) &&
            values.isNotEmpty() &&
            values.all { (path, value) -> stored.at(path) == value }
    }

    /** Whether the list describes it with a later value that is neither [stored] nor in one of the [newer] writes. */
    internal fun hasMoreThan(
        stored: Map<String, Any?>?,
        newer: List<NotedWrite>,
    ): Boolean = ownValues(newer).any { (path, value) -> path in replaced && stored.at(path) != value }

    /**
     * [older] was [stored] after all. If somebody else has something under its stamp that this phone didn't know, this
     * was judged with another weight or setting than the one that is there, and the stamp must not say otherwise.
     */
    internal fun besideStored(
        older: NotedWrite,
        stored: Map<String, Any?>?,
    ): NotedWrite {
        val wasBeside = beside?.get(older.path) == older.fields[listOf(UPDATED_AT)]
        return if (wasBeside && !older.isAllOf(stored)) copy(beside = beside.orEmpty() - older.path) else this
    }

    private fun isAllOf(stored: Map<String, Any?>?): Boolean {
        val others = replaced.map { it.first() }.toSet() + STAMP + USED_BEFORE
        return after - others == stored.orEmpty() - others
    }

    internal val times: List<Any?> get() = listOf(fields[listOf(UPDATED_AT)]) + bases.map { it?.get(UPDATED_AT) }

    /** The documents that must be as they were for this to be written once more. */
    internal val buildsOn: Set<String> get() = beside.orEmpty().keys + path

    /**
     * Leaves out what [newer] has written again, so that trying again can't bring it back. A new document or part has
     * to be whole, and takes the newer values instead. What was in use before belongs to each change, so it stays.
     */
    internal fun replacedBy(newer: NotedWrite): NotedWrite {
        if (newer.path != path) return this
        val news = newer.fields.filterKeys { it.singleOrNull() !in STAMP && it != USED_BEFORE }
        if (kind == Kind.CHANGE) return copy(fields = fields.filterKeys { own -> news.keys.none { own.isWithin(it) } })
        val mine = news.filterKeys { new -> kind == Kind.NEW || fields.keys.any { new.isWithin(it) } }
        val document = mine.entries.fold(copy(before = null).after) { all, (path, value) -> all.with(path, value) }
        val whole =
            if (kind == Kind.NEW) document.mapKeys { listOf(it.key) } else fields.mapValues { document.at(it.key) }
        val new = copy(fields = whole)
        return new.copy(
            replaced = replaced + new.leaves.keys.filter { leaf -> mine.keys.any { leaf.isWithin(it) } },
        )
    }

    /** [older] was sent before this, and may still be refused. */
    internal fun following(older: NotedWrite): NotedWrite =
        if (older.path != path) this else copy(earlier = (earlier + older.bases).distinct())

    internal val isReplaced: Boolean
        get() = kind != Kind.NEW && leaves.keys.none(::isTelling)

    /** Takes over what [older] noted about the weight in use, when this was built on it and replaces all of it. */
    internal fun noting(older: NotedWrite): NotedWrite {
        val noted = older.fields[USED_BEFORE]
        val isBuiltOnIt = older.path == path && noted != null && before?.at(USED_BEFORE) == noted
        val takesOver = isBuiltOnIt && USED_BEFORE !in fields && older.replacedBy(this).isReplaced
        return if (takesOver) copy(fields = fields + (USED_BEFORE to noted)) else this
    }

    /** What the document became, or would have become. */
    val after: Map<String, Any?>
        get() = fields.entries.fold(before.orEmpty()) { document, (path, value) -> document.with(path, value) }

    /** When its own entry in the list of what was in use before was noted. One it took over is older than itself. */
    private val notedAt: Any?
        get() {
            val own = fields[listOf(UPDATED_AT)]
            val times = (fields[USED_BEFORE] as? List<*>).orEmpty().map { (it as? Map<*, *>)?.get("at") }
            return if (kind != Kind.CHANGE || times.isEmpty() || own in times) own else times.last()
        }

    internal fun stampedAnew(now: Instant): NotedWrite {
        val old = fields[listOf(UPDATED_AT)]
        return copy(
            fields =
                fields.mapValues { (path, value) ->
                    when {
                        path.first() in STAMPED && value == old -> now
                        path == DECISION && value is Map<*, *> && value["at"] == old -> value + ("at" to now)
                        path == USED_BEFORE -> value.movedTo(notedAt, now)
                        else -> value
                    }
                },
        )
    }

    /** Follows an earlier write that is sent again, with a new stamp and without what was written after it. */
    internal fun builtOn(
        old: NotedWrite,
        new: NotedWrite,
    ): NotedWrite {
        val at = new.fields[listOf(UPDATED_AT)] as Instant
        val wasBeside = beside?.get(old.path) == old.fields[listOf(UPDATED_AT)]

        fun Map<String, Any?>?.moved() =
            if (this != null && path == old.path && STAMP.map { this[it] } == old.stamp) new.after else this
        return copy(
            fields =
                if (path != old.path || USED_BEFORE !in fields) {
                    fields
                } else {
                    fields + (USED_BEFORE to fields[USED_BEFORE].movedTo(old.notedAt, at))
                },
            before = before.moved(),
            earlier = earlier.map { it.moved() },
            beside = if (wasBeside) beside.orEmpty() + (old.path to at) else beside,
        )
    }

    private companion object {
        const val UPDATED_AT = "updatedAt"
        val STAMP = listOf("updatedBy", UPDATED_AT)
        val STAMPED = setOf(UPDATED_AT, "createdAt", "effectiveFrom", "deletedAt")
        val DECISION = listOf("decision")
        val USED_BEFORE = listOf("usedBefore")
        val FOLLOW_THE_WEIGHT = setOf("amount", "lifeStage", "adultWeight")
    }
}

/** The list of what was in use before, with what was noted at [old] noted [now] instead. */
private fun Any?.movedTo(
    old: Any?,
    now: Instant,
): Any? = (this as? List<*>)?.map { if (it is Map<*, *> && it["at"] == old) it + ("at" to now) else it } ?: this

private fun FieldPath.isWithin(outer: FieldPath) = take(outer.size) == outer

private fun Map<String, Any?>?.at(path: FieldPath): Any? =
    path.fold(this as Any?) { value, key -> (value as? Map<*, *>)?.get(key) }

private fun Map<String, Any?>.with(
    path: FieldPath,
    value: Any?,
): Map<String, Any?> {
    val key = path.first()
    if (path.size == 1) return if (value == null) this - key else this + (key to value)
    val inner = (this[key] as? Map<*, *>).orEmpty().entries.associate { (name, old) -> name as String to old }
    return this + (key to inner.with(path.drop(1), value))
}

/** The dog that forms read and build on. */
private val NotedWrite.dog: String?
    get() {
        val parts = path.split("/")
        return parts.take(4).joinToString("/").takeIf { parts[2] == "dogs" && !isLog }
    }

/** Whether these may have been worked out from [earlier] ones, which must then be stored too. */
fun List<NotedWrite>.mayBuildOn(earlier: List<NotedWrite>): Boolean {
    val dogs = mapNotNull { it.dog }.toSet()
    return earlier.any { it.dog in dogs }
}

private fun List<NotedWrite>.byId(collection: String) =
    filter { it.path.substringBeforeLast('/') == collection }.groupBy { it.path.substringAfterLast('/') }

/** What is [stored], and then after each of these writes. Those that show already change nothing. */
private fun List<NotedWrite>.layersOn(stored: Map<String, Any?>?): List<Map<String, Any?>?> =
    drop(indexOfLast { it.isProvenBy(stored) } + 1).runningFold(stored) { document, write ->
        if (document == null && write.kind == NotedWrite.Kind.CHANGE) {
            null
        } else {
            write.copy(before = document).after
        }
    }

/** The documents in [collection] by ID, once these writes have been stored. They are in the order they were made. */
fun List<NotedWrite>.onTopOf(
    collection: String,
    stored: Map<String, Map<String, Any?>>,
): Map<String, Map<String, Any?>> =
    stored + byId(collection).mapNotNull { (id, writes) -> writes.layersOn(stored[id]).last()?.let { id to it } }

/**
 * What the documents in [collection] may go back to, by ID, if these writes are never stored. The [noted] ones are in
 * Firestore's hands, and the server may still refuse them.
 */
fun List<NotedWrite>.under(
    collection: String,
    stored: Map<String, Map<String, Any?>>,
    noted: List<NotedWrite>,
): Map<String, List<Map<String, Any?>>> {
    val coming = byId(collection).mapValues { (id, writes) -> writes.layersOn(stored[id]).dropLast(1) }
    val sent = noted.byId(collection).mapValues { (_, writes) -> writes.flatMap { it.bases } }
    return (coming.keys + sent.keys).associateWith { (coming[it].orEmpty() + sent[it].orEmpty()).filterNotNull() }
}

/** Something a person did, stored together or not at all. */
data class UnsavedLog(
    val id: String,
    val uid: String,
    val householdId: String,
    val at: Instant,
    val householdZone: ZoneId,
    val writes: List<NotedWrite>,
    val state: State = State.SENT,
    /** Null when the phone didn't know the dog. */
    val dogName: String? = null,
    /** By ID, for the foods in a food mix. Without those that the phone didn't know. */
    val foodNames: Map<String, String> = emptyMap(),
) {
    enum class State {
        /** On its way, or there without this phone knowing. */
        SENT,

        /** Somebody has asked for it to be sent once more. Until it is, its old time tells if the server has it. */
        AGAIN,

        /** It isn't on the server. */
        LOST,

        /** It isn't on the server, and somebody has changed the same thing since. */
        OVERTAKEN,
    }

    val isWaiting: Boolean get() = state == State.SENT || state == State.AGAIN

    /** Not worked out from anything else, so it can be sent later without the others. */
    val standsAlone: Boolean get() = writes.all { it.isLog }

    /** What is [stored] by path. Everything arrives together, so proof of one part is proof of all. */
    fun isIn(stored: Map<String, Map<String, Any?>?>): Boolean =
        isProvenBy(stored) || writes.all { it.isIn(stored[it.path]) }

    fun isProvenBy(stored: Map<String, Map<String, Any?>?>): Boolean = writes.any { it.isProvenBy(stored[it.path]) }

    fun canBeWrittenOver(stored: Map<String, Map<String, Any?>?>): Boolean =
        writes.all { it.canBeWrittenOver(stored[it.path]) }

    /** The same form was saved again after the app was ended, so [newer] takes its place. */
    internal fun isMadeAgainBy(newer: UnsavedLog): Boolean {
        val new = newer.writes.filter { it.kind == NotedWrite.Kind.NEW }.map { it.path }
        return writes.any { it.kind == NotedWrite.Kind.NEW && it.path in new }
    }
}

/** Something in the phone's list that this version can't read. It is kept as it was found, and never sent or compared. */
data class UnknownLog(
    val text: String,
    val dogName: String? = null,
    /** When it was logged, in the household's time. */
    val at: ZonedDateTime? = null,
) {
    val id: String get() = text

    internal val saysNothing: Boolean get() = dogName == null && at == null
}

/** Something a person has to be told about, and why. */
data class ToldLog(
    val log: UnsavedLog,
    val reason: Reason,
) {
    enum class Reason {
        SENT_AGAIN,
        LOST,
        OVERTAKEN,

        /** By a member who was removed from the household. */
        REMOVED,

        /** By somebody this phone is no longer signed in as, so it can neither send nor check it. */
        SIGNED_OUT,
    }
}

/** Oldest first. */
data class UnsavedLogs(
    val logs: List<UnsavedLog> = emptyList(),
    /** The households that the server has said this phone was removed from, until it is let back in. */
    val removedFrom: Set<RemovedFrom> = emptySet(),
    /** Until a person says that they can go. */
    val unknown: List<UnknownLog> = emptyList(),
) {
    /** What somebody has to be told about, when this phone is signed in as [uid]. */
    fun told(uid: String?): List<ToldLog> = logs.mapNotNull { log -> reason(log, uid)?.let { ToldLog(log, it) } }

    private fun reason(
        log: UnsavedLog,
        uid: String?,
    ): ToldLog.Reason? =
        when {
            log.state == UnsavedLog.State.SENT && log.uid == uid -> null
            RemovedFrom(log.uid, log.householdId) in removedFrom -> ToldLog.Reason.REMOVED
            log.state == UnsavedLog.State.OVERTAKEN -> ToldLog.Reason.OVERTAKEN
            log.uid != uid -> ToldLog.Reason.SIGNED_OUT
            log.state == UnsavedLog.State.AGAIN -> ToldLog.Reason.SENT_AGAIN
            else -> ToldLog.Reason.LOST
        }

    /**
     * Everything a person writes is noted, so without a waiting log there is nothing that only this phone has. One that
     * can't be read may be waiting.
     */
    val hasWaiting: Boolean get() = logs.any { it.isWaiting } || unknown.isNotEmpty()

    fun isWaitingFor(
        uid: String,
        householdId: String,
    ): Boolean = logs.any { it.isWaiting && it.uid == uid && it.householdId == householdId }

    fun noted(log: UnsavedLog): UnsavedLogs = adding(log) { true }

    /** [log] never left the phone, so what still waits for an answer isn't replaced by it. */
    fun neverSent(log: UnsavedLog): UnsavedLogs =
        if (logs.any { it.id == log.id }) this else adding(log.copy(state = UnsavedLog.State.LOST)) { !it.isWaiting }

    private fun adding(
        log: UnsavedLog,
        mayReplace: (UnsavedLog) -> Boolean,
    ): UnsavedLogs {
        val waiting = logs.filter { it.isWaiting }.flatMap { it.writes }
        val new =
            log.copy(
                writes = log.writes.map { waiting.fold(it) { write, older -> write.following(older).noting(older) } },
            )
        val older =
            logs
                .filterNot { mayReplace(it) && it.isMadeAgainBy(log) }
                .map { old ->
                    if (!mayReplace(old)) return@map old
                    val writes = log.writes.fold(old.writes) { all, new -> all.map { it.replacedBy(new) } }
                    old.copy(writes = writes.filterNot { it.isReplaced })
                }.filterNot { it.writes.isEmpty() }
        return copy(logs = older + new)
    }

    /** Those that say nothing about themselves look the same to a person, so they are kept and removed as one. */
    fun finding(log: UnknownLog): UnsavedLogs {
        val (nameless, known) = (unknown + log).distinct().partition { it.saysNothing }
        val together =
            nameless.takeIf { it.isNotEmpty() }?.let { all ->
                UnknownLog(all.joinToString("\n") { it.text })
            }
        return copy(unknown = known + listOfNotNull(together))
    }

    fun without(id: String): UnsavedLogs =
        copy(logs = logs.filterNot { it.id == id }, unknown = unknown.filterNot { it.id == id })

    fun with(
        id: String,
        state: UnsavedLog.State,
    ): UnsavedLogs = copy(logs = logs.map { if (it.id == id) it.copy(state = state) else it })

    /** Null for [state] means stored. An answer from before [log] got another state changes nothing. */
    fun answered(
        log: UnsavedLog,
        state: UnsavedLog.State?,
    ): UnsavedLogs =
        when {
            logs.none { it.id == log.id && it.state == log.state } -> this
            state == null -> without(log.id)
            else -> with(log.id, state)
        }

    /** Lost logs that it builds on are sent too, such as the meal behind a note about leftovers. */
    fun again(id: String): UnsavedLogs {
        val index = logs.indexOfFirst { it.id == id && it.state == UnsavedLog.State.LOST }
        if (index < 0) return this
        val needed = logs[index].writes.flatMap { it.buildsOn }.toSet()
        val before =
            logs.take(index).filter { log ->
                log.state == UnsavedLog.State.LOST && log.writes.any { it.path in needed }
            }
        return (before + logs[index]).fold(this) { all, log -> all.with(log.id, UnsavedLog.State.AGAIN) }
    }

    /** What to do with something that somebody has asked for once more. */
    enum class Next {
        /** It is on the server already. */
        FOUND,
        SEND,
        OVERTAKEN,
    }

    /** What to do with [log] when this is [stored]. When in doubt it is overtaken, so that a person has to look. */
    fun next(
        log: UnsavedLog,
        stored: Map<String, Map<String, Any?>?>,
    ): Next {
        val newer = logs.dropWhile { it.id != log.id }.drop(1).flatMap { it.writes }
        return when {
            log.writes.all { it.isThere(stored[it.path], newer) } -> Next.FOUND
            log.isProvenBy(stored) ->
                if (log.writes.any { it.hasMoreThan(stored[it.path], newer) }) Next.OVERTAKEN else Next.FOUND
            log.canBeWrittenOver(stored) -> Next.SEND
            else -> Next.OVERTAKEN
        }
    }

    /** [log] was [stored] before somebody asked for it once more. */
    fun found(
        log: UnsavedLog,
        stored: Map<String, Map<String, Any?>?>,
    ): UnsavedLogs {
        val rest = answered(log, null)
        if (rest == this) return this
        return rest.copy(
            logs =
                rest.logs.map { other ->
                    other.copy(
                        writes =
                            other.writes.map { write ->
                                log.writes.fold(write) { judged, older ->
                                    judged.besideStored(older, stored[older.path])
                                }
                            },
                    )
                },
        )
    }

    /** Right before it is sent once more. What was built on it follows. No two may have the same time. */
    fun stampedAnew(
        id: String,
        now: Instant,
    ): UnsavedLogs {
        val old = logs.find { it.id == id && it.state == UnsavedLog.State.AGAIN } ?: return this
        val taken = logs.flatMap { it.writes }.flatMap { it.times }.toSet()
        val free = generateSequence(now) { it.plus(1, ChronoUnit.MICROS) }.first { it !in taken }
        val new = old.copy(writes = old.writes.map { it.stampedAnew(free) })
        val pairs = old.writes.zip(new.writes)
        return copy(
            logs =
                logs.map { log ->
                    if (log.id == id) {
                        new
                    } else {
                        log.copy(
                            writes =
                                log.writes.map { write ->
                                    pairs.fold(write) { built, (before, after) -> built.builtOn(before, after) }
                                },
                        )
                    }
                },
        )
    }

    /** Nothing this person sent to the household before now will be accepted. */
    fun removed(
        from: RemovedFrom,
        ids: Set<String>,
    ): UnsavedLogs =
        copy(
            logs = logs.map { if (it.id in ids && it.isWaiting) it.copy(state = UnsavedLog.State.LOST) else it },
            removedFrom = removedFrom + from,
        )
}

data class RemovedFrom(
    val uid: String,
    val householdId: String,
)
