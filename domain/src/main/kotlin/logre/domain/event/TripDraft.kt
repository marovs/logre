package logre.domain.event

import logre.domain.dog.Draft
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private const val LONGEST_NOTE = 500

/** Always stored together, so that two corrections can't become something that nobody said. */
enum class Happened(
    val pee: Boolean,
    val poop: Boolean,
) {
    PEE(true, false),
    POOP(false, true),
    BOTH(true, true),
    NOTHING(false, false),
}

val Toilet.happened: Happened get() = Happened.entries.first { it.pee == pee && it.poop == poop }

/** A trip that somebody logs or corrects, with what they were shown when they started. */
data class TripToLog(
    /** Chosen when it is opened, so that it can't be stored twice. */
    val id: String,
    /** Null for a new one. */
    val before: Event?,
    /** The time that is suggested, or that was logged. */
    val at: Instant,
    val by: String,
    val householdZone: ZoneId,
) : Serializable

/** What a person has chosen or typed about a trip, before any of it is checked. */
data class TripDraft(
    val happened: Happened?,
    val isAccident: Boolean,
    val stool: Stool?,
    val date: LocalDate,
    val time: LocalTime,
    val doneBy: String,
    val note: String,
) : Draft {
    /** A stool that was chosen before the answer changed isn't stored. */
    private val shownStool get() = stool.takeIf { happened?.poop == true }

    override val entered get() = copy(stool = shownStool, note = note.trim())

    internal fun details(happened: Happened) = Toilet(happened.pee, happened.poop, isAccident, shownStool)
}

fun TripToLog.toDraft(): TripDraft {
    val local = at.atZone(householdZone)
    val details = before?.details as? Toilet
    return TripDraft(
        happened = details?.happened,
        isAccident = details?.accident == true,
        stool = details?.stool,
        date = local.toLocalDate(),
        time = local.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
        doneBy = before?.doneBy ?: by,
        note = before?.note.orEmpty(),
    )
}

enum class TripField {
    /** Nobody has said what happened. */
    HAPPENED,

    /** An accident where nothing happened. */
    ACCIDENT,
    TIME,
    NOTE,
}

fun TripToLog.problems(
    draft: TripDraft,
    now: Instant,
): Set<TripField> =
    buildSet {
        if (draft.happened == null) add(TripField.HAPPENED)
        if (!canBe(draft.happened, draft.isAccident, stool = null)) add(TripField.ACCIDENT)
        if (timeOf(draft) > now && !isAtTheSameTime(draft)) add(TripField.TIME)
        if (draft.note.trim().length > LONGEST_NOTE) add(TripField.NOTE)
    }

/** Whether these can be true together. A sheet turns off the answers that can't. */
fun canBe(
    happened: Happened?,
    isAccident: Boolean,
    stool: Stool?,
): Boolean = (!isAccident || happened != Happened.NOTHING) && (stool == null || happened == null || happened.poop)

private fun TripToLog.isAtTheSameTime(draft: TripDraft) =
    toDraft().let {
        it.date == draft.date && it.time == draft.time
    }

/** A time that nobody changed is kept to the second. */
private fun TripToLog.timeOf(draft: TripDraft): Instant =
    if (isAtTheSameTime(draft)) {
        at
    } else {
        draft.date
            .atTime(draft.time)
            .atZone(householdZone)
            .toInstant()
    }

/** The trip as typed, or null if something has to be corrected first. */
fun TripToLog.check(
    draft: TripDraft,
    now: Instant,
): Event? {
    val details = draft.details(draft.happened ?: return null)
    if (problems(draft, now).isNotEmpty()) return null
    return Event(
        id = id,
        startedAt = timeOf(draft),
        doneBy = draft.doneBy,
        details = details,
        updatedAt = before?.updatedAt ?: now,
        updatedBy = before?.updatedBy ?: by,
        note = draft.note.trim().ifEmpty { null },
        deletedAt = before?.deletedAt,
    )
}

/** One tap on the answer: now, by the person who taps. */
fun TripToLog.now(
    happened: Happened,
    isAccident: Boolean,
    stool: Stool?,
    now: Instant,
): Event? {
    if (!canBe(happened, isAccident, stool)) return null
    val moved = copy(at = now)
    return moved.check(moved.toDraft().copy(happened = happened, isAccident = isAccident, stool = stool), now)
}
