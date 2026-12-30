package logre.app.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.onDay
import logre.domain.contact.Contact
import logre.domain.event.Event
import logre.domain.event.TimedTrip

private const val HOUR = 60
private const val DAY = 24 * HOUR

internal fun String.asStart() = replaceFirstChar { it.uppercase() }

internal fun String.inside() = replaceFirstChar { it.lowercase() }

/** Such as "2 h 10 min ago: pee". Only as certain as what the phone has read. */
@Composable
internal fun tripStatus(
    state: TodayState.Ready,
    shown: ShownDay,
): String {
    val trips = shown.events
    val (last, withResult, ahead) = trips.lastTrip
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
            trips.incomplete && trips.isRead -> stringResource(R.string.event_unreadable)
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
internal fun onDay(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
) = onDay(trip.startedAt, shown.date, state.session.timeZone)
