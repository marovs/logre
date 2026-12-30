package logre.app.today

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.lengthText
import logre.app.ui.onDay
import logre.domain.event.SleepNow
import logre.domain.event.TimedEvent

private val napWords =
    KnownWords(
        R.string.naps_refused,
        R.string.naps_not_read,
        R.string.nap_ahead,
        R.string.others_may_have_logged_sleep,
        none = R.string.no_naps to R.string.no_naps_known,
    )

private val exerciseWords =
    KnownWords(
        R.string.exercises_refused,
        R.string.exercises_not_read,
        R.string.exercise_ahead,
        R.string.others_may_have_logged_activity,
        none = R.string.no_exercises to R.string.no_exercises_known,
    )

/** Such as "Asleep for 40 min" or "Awake for 2 h 10 min". Only as certain as what the phone has read. */
@Composable
internal fun sleepStatus(
    state: TodayPage,
    shown: ShownDay,
): String {
    val sleep = shown.events.sleep
    return asKnown(state, shown, asleepOrAwake(state, shown, sleep), sleep.ahead, napWords)
}

@Composable
private fun asleepOrAwake(
    state: TodayPage,
    shown: ShownDay,
    sleep: SleepNow,
): String? {
    val zone = state.session.timeZone
    val (asleep, doubted, woke) = sleep
    return when {
        asleep.size > 1 -> {
            val times = asleep.reversed().map { onDay(it.event.startedAt, shown.date, zone) }
            stringResource(R.string.asleep_in_several, asleep.size, times.joinToString())
        }
        asleep.size == 1 -> sinceText(asleep.single(), R.string.asleep, R.string.asleep_now)
        doubted.isNotEmpty() ->
            stringResource(R.string.nap_unsure, onDay(doubted.first().event.startedAt, shown.date, zone))
        woke == null -> null
        !sleep.isAwake -> stringResource(R.string.last_nap, onDay(woke.event.lastMoment, shown.date, zone))
        else -> sinceText(woke, R.string.awake, R.string.awake_now)
    }
}

@Composable
private fun sinceText(
    nap: TimedEvent,
    @StringRes since: Int,
    @StringRes now: Int,
): String {
    val minutes = nap.minutesAgo
    return if (minutes < 1) stringResource(now) else stringResource(since, lengthText(minutes))
}

/** Such as "1 h ago: walk, 40 min". Only as certain as what the phone has read. */
@Composable
internal fun exerciseStatus(
    state: TodayPage,
    shown: ShownDay,
): String {
    val (last, ahead) = shown.events.lastExercise
    return asKnown(state, shown, last?.let { agoAndWhat(state, shown, it) }, ahead, exerciseWords)
}
