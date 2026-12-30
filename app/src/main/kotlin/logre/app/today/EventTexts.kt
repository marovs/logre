package logre.app.today

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.onDay
import logre.app.ui.spanText
import logre.app.ui.time
import logre.app.ui.toiletText
import logre.app.ui.treatText
import logre.domain.contact.Contact
import logre.domain.event.Event
import logre.domain.event.Exercise
import logre.domain.event.Sleep
import logre.domain.event.Toilet
import logre.domain.event.Treat
import logre.domain.event.canHaveEnd
import logre.domain.event.treatsOf
import java.time.Instant

/** Such as "45 of 96 kcal today". Only as certain as what the phone has read, and never a judgement. */
@Composable
internal fun treatStatus(
    state: TodayPage,
    shown: ShownDay,
): String {
    val events = shown.events
    val treats = events.stored.treatsOf(shown.date, state.session.timeZone, shown.plan)
    val (given, setAside) = treats
    val ahead = events.treatAhead
    val text =
        when {
            !events.isRead && given == 0 -> null
            setAside != null && treats.isMoreThanSetAside ->
                stringResource(R.string.treats_over, given, given - setAside)
            setAside != null -> stringResource(R.string.treats_of_share, given, setAside)
            given == 0 -> stringResource(R.string.no_treats)
            else -> stringResource(R.string.treats_today, given)
        }
    return asKnown(state, shown, text, ahead?.startedAt, treatWords)
}

/** What a quick button says when the logs don't, and what may be wrong with what they say. */
internal class KnownWords(
    @param:StringRes val refused: Int,
    @param:StringRes val notRead: Int,
    /** For a time that hasn't come. */
    @param:StringRes val ahead: Int,
    @param:StringRes val others: Int,
    /** Nothing is logged, for certain and as far as this phone knows. */
    val none: Pair<Int, Int>? = null,
)

private val treatWords =
    KnownWords(
        R.string.treats_refused,
        R.string.treats_not_read,
        R.string.treat_ahead,
        R.string.others_may_have_given,
    )

/** What the logs [said], only as certain as what the phone has read. Null when they said nothing. */
@Composable
internal fun asKnown(
    state: TodayPage,
    shown: ShownDay,
    said: String?,
    ahead: Instant?,
    words: KnownWords,
): String {
    val events = shown.events
    val isCertain = state.current && events.isRead && !events.incomplete && ahead == null
    val none = words.none.takeIf { events.isRead }
    val known =
        when {
            said != null -> if (isCertain) said.asStart() else stringResource(R.string.trip_known, said.inside())
            none != null -> stringResource(if (isCertain) none.first else none.second)
            else -> stringResource(if (events.incomplete) words.refused else words.notRead)
        }
    val warning =
        when {
            ahead != null -> stringResource(words.ahead, onDay(ahead, shown.date, state.session.timeZone))
            events.incomplete && events.isRead -> stringResource(R.string.event_unreadable)
            state.contact is Contact.NotUpToDate -> stringResource(words.others)
            else -> null
        }
    return if (warning == null) known else "$known. $warning"
}

/** Such as "Poo, soft". */
@Composable
internal fun what(event: Event): String =
    when (val details = event.details) {
        is Toilet -> toiletText(details)
        is Treat -> treatText(details)
        is Sleep, is Exercise -> spanText(event)
    }

/** Such as "Yesterday 22:10 by Bo" or "10:00 to 10:40 with Bo". */
@Composable
internal fun whenAndWho(
    state: TodayPage,
    shown: ShownDay,
    trip: Event,
): String {
    val text = if (trip.canHaveEnd) R.string.time_with_person else R.string.time_and_person
    return stringResource(text, fromAndTo(state, shown, trip), person(state, trip.doneBy)).asStart()
}

/** The day of the end only when it is another than that of the start. */
@Composable
private fun fromAndTo(
    state: TodayPage,
    shown: ShownDay,
    event: Event,
): String {
    val from = onDay(state, shown, event)
    val end = event.endedAt?.atZone(state.session.timeZone)
    if (end == null) return if (event.details is Sleep) stringResource(R.string.from_time, from) else from
    val isSameDay = event.startedAt.atZone(state.session.timeZone).toLocalDate() == end.toLocalDate()
    val to = if (isSameDay) time(end.toLocalTime()) else onDay(end.toInstant(), shown.date, state.session.timeZone)
    return stringResource(R.string.range, from, to)
}

/** Everything about an event, such as "Undone: Poo, soft, 14:02 by you. By the gate". */
@Composable
internal fun wholeEvent(
    state: TodayPage,
    shown: ShownDay,
    trip: Event,
): String {
    val text = listOf(what(trip), whenAndWho(state, shown, trip).inside()).joinToString()
    val all = listOfNotNull(text, trip.note).joinToString(". ")
    return if (trip.deleted) stringResource(R.string.undone_log, all) else all
}
