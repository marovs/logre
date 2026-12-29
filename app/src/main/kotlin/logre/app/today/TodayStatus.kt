package logre.app.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.Status
import logre.app.ui.StatusKind
import logre.app.ui.shortDay
import logre.app.ui.time
import logre.domain.meal.MealEntry
import java.time.LocalDate
import java.time.LocalTime

/** As long as a time gets, also where the clock has twelve hours. */
internal val LONG_TIME: LocalTime = LocalTime.of(22, 48)

private const val LONGEST_NAME = 16

/** When the dog was last fed, and whether the phone knows. Only as certain as what the phone has read. */
@Composable
internal fun status(
    state: TodayState.Ready,
    shown: ShownDay,
): Status {
    val isCertain = state.current && !state.incomplete && !shown.lastFed.mayBeLater
    return Status(
        statusKind(state.sent, state.current),
        lastFed(state, shown, isCertain),
        help(state.sent, state.current),
    )
}

/** Everything the status can say, for its height. */
@Composable
internal fun allStatuses(
    state: TodayState.Ready,
    shown: ShownDay,
): List<Status> {
    val times = listOf(stringResource(R.string.yesterday_at, time(LONG_TIME)), onDay(shown.date, LONG_TIME))
    val either = stringResource(R.string.yesterday_at, eitherOf(listOf(time(LONG_TIME), time(LONG_TIME))))
    val titles =
        listOf(true, false).flatMap { isCertain ->
            val byName = peopleToName(state).flatMap { name -> times.map { fedAt(it, name, isCertain) } }
            byName + fedAt(either, null, isCertain) + stringResource(noMeals(isCertain))
        }
    val kinds = listOf(true, false).flatMap { sent -> listOf(true, false).map { sent to it } }
    return titles.map { Status(StatusKind.UP_TO_DATE, it, help(sent = true, current = true)) } +
        kinds.map { (sent, current) -> Status(statusKind(sent, current), titles.first(), help(sent, current)) }
}

/** The names that a log can have, also before the phone has read who somebody is. */
@Composable
internal fun peopleToName(state: TodayState.Ready): List<String> =
    (state.names.values.map(::shortened) + stringResource(R.string.you) + stringResource(R.string.someone_else))
        .distinct()

/** For where a long name would take room from the meals. */
internal fun shortened(name: String) =
    if (name.length <= LONGEST_NAME) name else name.take(LONGEST_NAME - 1).trimEnd() + "…"

internal fun statusKind(
    sent: Boolean,
    current: Boolean,
) = when {
    !current -> StatusKind.CHECKING
    !sent -> StatusKind.NOT_SENT
    else -> StatusKind.UP_TO_DATE
}

@Composable
private fun help(
    sent: Boolean,
    current: Boolean,
): String {
    val old = if (current) null else stringResource(R.string.not_current)
    val waiting = if (sent) null else stringResource(R.string.not_synced)
    return listOfNotNull(old, waiting).joinToString(" ").ifEmpty { stringResource(R.string.up_to_date) }
}

private fun noMeals(isCertain: Boolean) = if (isCertain) R.string.no_meals_logged else R.string.no_meals_known

/** Names nobody when several logs could be the last one. */
@Composable
private fun lastFed(
    state: TodayState.Ready,
    shown: ShownDay,
    isCertain: Boolean,
): String {
    val times =
        shown.lastFed.possible
            .map { whenFed(state, shown.date, it) }
            .distinct()
    val name = shown.lastFed.entry?.let { shortened(person(state, it.doneBy)) }
    return if (times.isEmpty()) stringResource(noMeals(isCertain)) else fedAt(eitherOf(times), name, isCertain)
}

@Composable
private fun eitherOf(times: List<String>): String =
    times.drop(1).fold(times.first()) { text, time -> stringResource(R.string.one_or_other, text, time) }

@Composable
private fun fedAt(
    time: String,
    name: String?,
    isCertain: Boolean,
): String =
    if (name == null) {
        stringResource(if (isCertain) R.string.last_fed_at else R.string.last_known_at, time)
    } else {
        stringResource(if (isCertain) R.string.last_fed else R.string.last_known, time, name)
    }

@Composable
private fun whenFed(
    state: TodayState.Ready,
    today: LocalDate,
    entry: MealEntry,
): String {
    val at = entry.at.atZone(state.session.timeZone)
    return when (at.toLocalDate()) {
        today -> time(at.toLocalTime())
        today.minusDays(1) -> stringResource(R.string.yesterday_at, time(at.toLocalTime()))
        else -> onDay(at.toLocalDate(), at.toLocalTime())
    }
}

@Composable
private fun onDay(
    date: LocalDate,
    time: LocalTime,
) = stringResource(R.string.name_and_day, shortDay(date), time(time))
