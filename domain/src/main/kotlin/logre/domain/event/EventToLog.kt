package logre.domain.event

import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private const val LONGEST_NOTE = 500

/** An event that somebody logs or corrects, with what they were shown when they started. */
data class EventToLog(
    /** Chosen when it is opened, so that it can't be stored twice. */
    val id: String,
    /** Null for a new one. */
    val before: Event?,
    /** The time that is suggested, or that was logged. */
    val at: Instant,
    val by: String,
    val householdZone: ZoneId,
    /** The end that is suggested, or that was logged. Only for what can have one. */
    val end: Instant = before?.endedAt ?: at,
    /** It is opened to say when a nap ended, so the end is there although nobody has given one. */
    val asksForEnd: Boolean = false,
) : Serializable {
    val suggestedDate: LocalDate get() = at.atZone(householdZone).toLocalDate()
    val suggestedTime: LocalTime get() = at.atZone(householdZone).toLocalTime().truncatedTo(ChronoUnit.MINUTES)
}

/** What every form for an event asks about. */
interface EventDraft {
    val date: LocalDate
    val time: LocalTime
    val doneBy: String
    val note: String
}

internal val EventDraft.isNoteTooLong: Boolean get() = note.trim().length > LONGEST_NOTE

internal fun EventToLog.isAhead(
    draft: EventDraft,
    now: Instant,
): Boolean = timeOf(draft) > now && !isAtTheSameTime(draft)

private fun EventToLog.isAtTheSameTime(draft: EventDraft) = draft.date == suggestedDate && draft.time == suggestedTime

/** A time that nobody changed is kept to the second. */
internal fun EventToLog.timeOf(draft: EventDraft): Instant =
    if (isAtTheSameTime(draft)) {
        at
    } else {
        draft.date
            .atTime(draft.time)
            .atZone(householdZone)
            .toInstant()
    }

/** Only for a draft without problems. */
internal fun EventToLog.event(
    draft: EventDraft,
    details: EventDetails,
    now: Instant,
    endedAt: Instant? = null,
) = Event(
    id = id,
    startedAt = timeOf(draft),
    doneBy = draft.doneBy,
    details = details,
    updatedAt = before?.updatedAt ?: now,
    updatedBy = before?.updatedBy ?: by,
    note = draft.note.trim().ifEmpty { null },
    deletedAt = before?.deletedAt,
    endedAt = endedAt,
)
