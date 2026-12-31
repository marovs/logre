package logre.domain.food

import logre.domain.dog.DogRecord
import java.io.Serializable
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Less than [TOLD_FOR], so that a change that comes just before it is too old isn't gone within the hour. */
private val LATE_AFTER = Duration.ofHours(24)

/** A phone sends what it has waiting one by one. */
private val TOGETHER = Duration.ofMinutes(1)

internal fun changeId(
    documentId: String,
    at: Instant,
) = "$documentId@${at.toEpochMilli()}"

/** Changes that somebody else had made long before this phone got them. */
data class CameLate(
    /** When each of them came. */
    val at: Map<String, Instant> = emptyMap(),
    /** The weight that this phone used just before, for each time something came. Null when it used none. */
    val inUseBefore: Map<Instant, Int?> = emptyMap(),
) : Serializable

/** Which changes of a dog this phone has had. Only for what is told about, and never for the food. */
data class KnownChanges(
    val ids: Set<String>,
    val inUse: Int?,
    val cameLate: CameLate = CameLate(),
)

private class Change(
    documentId: String,
    val at: Instant,
    val by: String?,
) {
    val id = changeId(documentId, at)
}

/** Whoever changed a document last counts for all of it but `usedBefore`, because the others aren't stored. */
private fun DogRecord.changes(): List<Change> =
    settings.flatMap { setting ->
        listOf(setting.createdAt, setting.updatedAt).map { Change(setting.id, it, setting.updatedBy) }
    } +
        weights.flatMap { weight ->
            weight.usedBefore.orEmpty().map { Change(weight.id, it.at, it.by) } +
                listOfNotNull(weight.createdAt, weight.changedAt, weight.decidedAt).map {
                    Change(weight.id, it, weight.changedBy)
                }
        } +
        foods.flatMap { food -> listOf(food.createdAt, food.updatedAt).map { Change(food.id, it, food.updatedBy) } }

/**
 * With what is in the [record] now. Null until the server has answered once, because everything would look new on a
 * phone that has just been taken into use. What [uid] has done on this phone is never late.
 */
fun KnownChanges?.with(
    record: DogRecord,
    uid: String,
    now: Instant,
    isCurrent: Boolean,
): KnownChanges? {
    val found = record.changes().distinctBy { it.id }
    val inUseNow = record.review?.inUse?.grams
    if (this == null) return if (isCurrent) KnownChanges(found.map { it.id }.toSet(), inUseNow) else null
    val new = found.filter { it.id !in ids }
    val fromOthers = new.filter { it.by != uid }
    val still = cameLate.at.entries.filter { it.value > now - TOLD_FOR }
    val (ahead, kept) = still.partition { it.value.together() > now }
    val latest = kept.maxOfOrNull { it.value }
    val lateBefore = maxOf(now - LATE_AFTER, latest ?: Instant.MIN)
    val late = if (fromOthers.any { it.at <= lateBefore }) fromOthers else emptyList()
    val cameBefore = latest?.takeIf { it > now - TOGETHER }
    val inOrder =
        ahead.groupBy({ it.value }, { it.key }).toSortedMap().values +
            late.groupBy({ it.at }, { it.id }).toSortedMap().values
    val first = cameBefore?.plus(1, ChronoUnit.MICROS) ?: now.together()
    val last = first.together().plus(MOST_TOGETHER, ChronoUnit.MICROS)
    val placed =
        inOrder.flatMapIndexed { index, ids ->
            val at = minOf(first.plus(index.toLong(), ChronoUnit.MICROS), last)
            ids.map { it to at }
        }
    val at = kept.associate { it.key to it.value } + placed
    val before = ahead.minByOrNull { it.value }?.let { cameLate.inUseBefore[it.value.together()] } ?: inUse
    val times = at.values.map { it.together() }.toSet()
    val inUseBefore = times.associateWith { if (it in cameLate.inUseBefore) cameLate.inUseBefore[it] else before }
    return KnownChanges(ids + new.map { it.id }, inUseNow, CameLate(at, inUseBefore))
}

private const val MOST_TOGETHER = 999L

/**
 * The same for all that came late together, in the order it was made. The phone never showed the food between them, so
 * nothing may be said to have changed because of it.
 */
internal fun Instant.together(): Instant = truncatedTo(ChronoUnit.MILLIS)

/** When this phone got to know of what was done at [at]. Notices follow this, and never the food. */
internal fun DogRecord.known(
    documentId: String,
    at: Instant,
): Instant = cameLate.at[changeId(documentId, at)] ?: at

internal fun DogRecord.known(change: PlanChange): Instant = known(change.documentId, change.at)

/** Null for a change that came in time. */
fun DogRecord.cameLateAt(change: PlanChange): Instant? = cameLate.at[changeId(change.documentId, change.at)]
