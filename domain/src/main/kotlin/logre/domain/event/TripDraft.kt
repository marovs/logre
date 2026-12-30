package logre.domain.event

import logre.domain.dog.Draft
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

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

/** What a person has chosen or typed about a trip, before any of it is checked. */
data class TripDraft(
    val happened: Happened?,
    val isAccident: Boolean,
    val stool: Stool?,
    override val date: LocalDate,
    override val time: LocalTime,
    override val doneBy: String,
    override val note: String,
) : Draft,
    EventDraft {
    /** A stool that was chosen before the answer changed isn't stored. */
    private val shownStool get() = stool.takeIf { happened?.poop == true }

    override val entered get() = copy(stool = shownStool, note = note.trim())

    internal fun details(happened: Happened) = Toilet(happened.pee, happened.poop, isAccident, shownStool)
}

fun EventToLog.toDraft(): TripDraft {
    val details = before?.details as? Toilet
    return TripDraft(
        happened = details?.happened,
        isAccident = details?.accident == true,
        stool = details?.stool,
        date = suggestedDate,
        time = suggestedTime,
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

fun EventToLog.problems(
    draft: TripDraft,
    now: Instant,
): Set<TripField> =
    buildSet {
        if (draft.happened == null) add(TripField.HAPPENED)
        if (!canBe(draft.happened, draft.isAccident, stool = null)) add(TripField.ACCIDENT)
        if (isAhead(draft, now)) add(TripField.TIME)
        if (draft.isNoteTooLong) add(TripField.NOTE)
    }

/** Whether these can be true together. A sheet turns off the answers that can't. */
fun canBe(
    happened: Happened?,
    isAccident: Boolean,
    stool: Stool?,
): Boolean = (!isAccident || happened != Happened.NOTHING) && (stool == null || happened == null || happened.poop)

/** The trip as typed, or null if something has to be corrected first. */
fun EventToLog.check(
    draft: TripDraft,
    now: Instant,
): Event? {
    val details = draft.details(draft.happened ?: return null)
    if (problems(draft, now).isNotEmpty()) return null
    return event(draft, details, now)
}

/** One tap on the answer: now, by the person who taps. */
fun EventToLog.now(
    happened: Happened,
    isAccident: Boolean,
    stool: Stool?,
    now: Instant,
): Event? {
    if (!canBe(happened, isAccident, stool)) return null
    val moved = copy(at = now)
    return moved.check(moved.toDraft().copy(happened = happened, isAccident = isAccident, stool = stool), now)
}
