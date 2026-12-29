package logre.app.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.onDay
import logre.app.ui.toiletText
import logre.domain.contact.Contact
import logre.domain.event.Event
import logre.domain.event.TimedTrip
import logre.domain.event.Toilet

private const val HOUR = 60
private const val DAY = 24 * HOUR

private fun String.asStart() = replaceFirstChar { it.uppercase() }

private fun String.inside() = replaceFirstChar { it.lowercase() }

/** Such as "2 h 10 min ago: pee". Only as certain as what the phone has read. */
@Composable
internal fun tripStatus(
    state: TodayState.Ready,
    shown: ShownDay,
): String {
    val trips = shown.trips
    val (last, withResult, ahead) = trips.last
    val isCertain = state.current && trips.isRead && !trips.incomplete && ahead == null
    val known =
        when {
            last != null -> {
                val ago = agoAndWhat(state, shown, last)
                val before = withResult?.let { agoAndWhat(state, shown, it) }
                val text = if (before == null) ago else stringResource(R.string.trip_and_before, ago, before)
                if (isCertain) text.asStart() else stringResource(R.string.trip_known, text)
            }
            !trips.isRead -> stringResource(if (trips.incomplete) R.string.trips_refused else R.string.trips_not_read)
            else -> stringResource(if (isCertain) R.string.no_trips else R.string.no_trips_known)
        }
    val warning =
        when {
            ahead != null -> stringResource(R.string.trip_ahead, onDay(state, shown, ahead))
            trips.incomplete && trips.isRead -> stringResource(R.string.trip_unreadable)
            state.contact is Contact.NotUpToDate -> stringResource(R.string.others_may_have_been_out)
            else -> null
        }
    return if (warning == null) known else "$known. $warning"
}

@Composable
private fun agoAndWhat(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: TimedTrip,
): String {
    val minutes = trip.minutesAgo.toInt()
    val ago =
        when {
            minutes < 1 -> stringResource(R.string.trip_now)
            minutes < HOUR -> stringResource(R.string.trip_minutes_ago, minutes)
            minutes >= DAY -> onDay(state, shown, trip.event)
            minutes % HOUR == 0 -> stringResource(R.string.trip_hours_ago, minutes / HOUR)
            else -> stringResource(R.string.trip_hours_and_minutes_ago, minutes / HOUR, minutes % HOUR)
        }
    return stringResource(R.string.label_and_value, ago, what(trip.event).inside())
}

@Composable
private fun onDay(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
) = onDay(trip.startedAt, shown.date, state.session.timeZone)

/** Such as "Poo, soft". */
@Composable
internal fun what(trip: Event): String =
    when (val details = trip.details) {
        is Toilet -> toiletText(details)
    }

/** Such as "Yesterday 22:10 by Bo". */
@Composable
internal fun whenAndWho(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
): String = stringResource(R.string.time_and_person, onDay(state, shown, trip), person(state, trip.doneBy)).asStart()

/** Everything about a trip, such as "Undone: Poo, soft, 14:02 by you. By the gate". */
@Composable
internal fun wholeTrip(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
): String {
    val text = listOf(what(trip), whenAndWho(state, shown, trip).inside()).joinToString()
    val all = listOfNotNull(text, trip.note).joinToString(". ")
    return if (trip.deleted) stringResource(R.string.undone_log, all) else all
}
