package logre.domain.event

import logre.domain.dog.Draft
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** What a person has chosen or typed about something that can have an end, before any of it is checked. */
data class SpanDraft(
    /** Null until somebody has said what the dog did. */
    val details: EventDetails?,
    override val date: LocalDate,
    override val time: LocalTime,
    val hasEnd: Boolean,
    val endDate: LocalDate,
    val endTime: LocalTime,
    override val doneBy: String,
    override val note: String,
) : Draft,
    EventDraft {
    /** An end that was chosen before it was taken away isn't stored. */
    override val entered
        get() = (if (hasEnd) this else copy(endDate = date, endTime = time)).copy(note = note.trim())

    /** Moves the end along, or a nap yesterday would last until today. */
    fun startingOn(day: LocalDate) = copy(date = day, endDate = endDate.plusDays(ChronoUnit.DAYS.between(date, day)))
}

val EventToLog.suggestedEndDate: LocalDate get() = end.atZone(householdZone).toLocalDate()

private val EventToLog.suggestedEndTime: LocalTime
    get() = end.atZone(householdZone).toLocalTime().truncatedTo(ChronoUnit.MINUTES)

/** A new one has the end as soon as the page is opened, because it is logged afterwards. */
fun EventToLog.toSpanDraft(details: EventDetails?): SpanDraft =
    SpanDraft(
        details = before?.details ?: details,
        date = suggestedDate,
        time = suggestedTime,
        hasEnd = if (before == null) details is Sleep else asksForEnd || before.endedAt != null,
        endDate = suggestedEndDate,
        endTime = suggestedEndTime,
        doneBy = before?.doneBy ?: by,
        note = before?.note.orEmpty(),
    )

enum class SpanField {
    /** Nobody has said what the dog did. */
    KIND,
    TIME,

    /** Not after the start. */
    END,
    END_AHEAD,
    NOTE,
}

private fun EventToLog.isEndAsSuggested(draft: SpanDraft) =
    draft.endDate == suggestedEndDate && draft.endTime == suggestedEndTime

/**
 * An end that nobody changed is kept to the second. When the clock is set back, the same time comes twice, and the end
 * is the first of them that is after the start.
 */
private fun EventToLog.endOf(draft: SpanDraft): Instant? {
    if (!draft.hasEnd) return null
    if (isEndAsSuggested(draft)) return end
    val start = timeOf(draft)
    val local = draft.endDate.atTime(draft.endTime).atZone(householdZone)
    val end = local.toInstant().takeIf { it >= start } ?: local.withLaterOffsetAtOverlap().toInstant()
    val isSameMinute = end < start && end >= start.truncatedTo(ChronoUnit.MINUTES)
    return if (isSameMinute) start else end
}

fun EventToLog.problems(
    draft: SpanDraft,
    now: Instant,
): Set<SpanField> =
    buildSet {
        val start = timeOf(draft)
        val end = endOf(draft)
        if (draft.details == null) add(SpanField.KIND)
        if (isAhead(draft, now)) add(SpanField.TIME)
        if (end != null && (end < start || (end == start && before?.endedAt == null))) add(SpanField.END)
        if (end != null && end > now && !isEndAsSuggested(draft)) add(SpanField.END_AHEAD)
        if (draft.isNoteTooLong) add(SpanField.NOTE)
    }

/** How long it lasted as typed, so that a wrong day is seen before it is saved. Null when there is no such time. */
fun EventToLog.length(draft: SpanDraft): Duration? =
    endOf(draft)?.let { Duration.between(timeOf(draft), it) }?.takeIf { !it.isNegative && !it.isZero }

/** As typed, or null if something has to be corrected first. */
fun EventToLog.check(
    draft: SpanDraft,
    now: Instant,
): Event? {
    val details = draft.details ?: return null
    return if (problems(draft, now).isEmpty()) event(draft, details, now, endOf(draft)) else null
}

/** One tap: it begins now, by the person who taps. */
fun EventToLog.begins(
    details: EventDetails,
    now: Instant,
): Event {
    val moved = copy(at = now)
    return moved.event(moved.toSpanDraft(details), details, now)
}
