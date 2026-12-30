package logre.app.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.onDay
import logre.domain.event.Event
import logre.domain.event.TimedEvent

private const val HOUR = 60
private const val DAY = 24 * HOUR

internal fun String.asStart() = replaceFirstChar { it.uppercase() }

internal fun String.inside() = replaceFirstChar { it.lowercase() }

/** Such as "2 h 10 min ago: pee". Only as certain as what the phone has read. */
@Composable
internal fun tripStatus(
    state: TodayPage,
    shown: ShownDay,
): String {
    val (last, withResult, ahead) = shown.events.lastTrip
    val before = withResult?.let { agoAndWhat(state, shown, it) }
    val ago = last?.let { agoAndWhat(state, shown, it) }
    val text = if (ago == null || before == null) ago else stringResource(R.string.trip_and_before, ago, before)
    return asKnown(state, shown, text, ahead?.startedAt, tripWords)
}

private val tripWords =
    KnownWords(
        R.string.trips_refused,
        R.string.trips_not_read,
        R.string.trip_ahead,
        R.string.others_may_have_been_out,
        none = R.string.no_trips to R.string.no_trips_known,
    )

@Composable
internal fun agoAndWhat(
    state: TodayPage,
    shown: ShownDay,
    trip: TimedEvent,
): String {
    val minutes = trip.minutesAgo.toInt()
    val ago =
        when {
            minutes < 1 -> stringResource(R.string.trip_now)
            minutes < HOUR -> stringResource(R.string.trip_minutes_ago, minutes)
            minutes >= DAY -> onDay(trip.event.lastMoment, shown.date, state.session.timeZone)
            minutes % HOUR == 0 -> stringResource(R.string.trip_hours_ago, minutes / HOUR)
            else -> stringResource(R.string.trip_hours_and_minutes_ago, minutes / HOUR, minutes % HOUR)
        }
    return stringResource(R.string.label_and_value, ago, what(trip.event).inside())
}

@Composable
internal fun onDay(
    state: TodayPage,
    shown: ShownDay,
    trip: Event,
) = onDay(trip.startedAt, shown.date, state.session.timeZone)
