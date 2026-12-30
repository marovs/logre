package logre.app.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.onDay
import logre.app.ui.toiletText
import logre.app.ui.treatText
import logre.domain.contact.Contact
import logre.domain.event.Event
import logre.domain.event.Toilet
import logre.domain.event.Treat
import logre.domain.event.treatsOf

/** Such as "45 of 96 kcal today". Only as certain as what the phone has read, and never a judgement. */
@Composable
internal fun treatStatus(
    state: TodayState.Ready,
    shown: ShownDay,
): String {
    val events = shown.events
    val treats = events.stored.treatsOf(shown.date, state.session.timeZone, shown.plan)
    val (given, setAside) = treats
    val ahead = events.treatAhead
    val isCertain = state.current && events.isRead && !events.incomplete && ahead == null
    val known =
        when {
            !events.isRead && given == 0 ->
                stringResource(if (events.incomplete) R.string.treats_refused else R.string.treats_not_read)
            else -> {
                val text =
                    when {
                        setAside != null && treats.isMoreThanSetAside ->
                            stringResource(R.string.treats_over, given, given - setAside)
                        setAside != null -> stringResource(R.string.treats_of_share, given, setAside)
                        given == 0 -> stringResource(R.string.no_treats)
                        else -> stringResource(R.string.treats_today, given)
                    }
                if (isCertain) text else stringResource(R.string.trip_known, text.inside())
            }
        }
    val warning =
        when {
            ahead != null -> stringResource(R.string.treat_ahead, onDay(state, shown, ahead))
            events.incomplete && events.isRead -> stringResource(R.string.event_unreadable)
            state.contact is Contact.NotUpToDate -> stringResource(R.string.others_may_have_given)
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
    }

/** Such as "Yesterday 22:10 by Bo". */
@Composable
internal fun whenAndWho(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
): String = stringResource(R.string.time_and_person, onDay(state, shown, trip), person(state, trip.doneBy)).asStart()

/** Everything about an event, such as "Undone: Poo, soft, 14:02 by you. By the gate". */
@Composable
internal fun wholeEvent(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
): String {
    val text = listOf(what(trip), whenAndWho(state, shown, trip).inside()).joinToString()
    val all = listOfNotNull(text, trip.note).joinToString(". ")
    return if (trip.deleted) stringResource(R.string.undone_log, all) else all
}
