package logre.app.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.LONG_TIME
import logre.app.ui.Others
import logre.app.ui.Status
import logre.app.ui.allContactTexts
import logre.app.ui.contactText
import logre.app.ui.longTimes
import logre.app.ui.onDay
import logre.app.ui.statusKind
import logre.app.ui.time

private const val LONGEST_NAME = 16

/** When the dog was last fed, and whether the phone knows. Only as certain as what the phone has read. */
@Composable
internal fun status(
    state: TodayState.Ready,
    shown: ShownDay,
): Status {
    val isCertain = state.current && !state.incomplete && !shown.lastFed.mayBeLater
    return Status(
        statusKind(state.contact, state.sent),
        lastFed(state, shown, isCertain),
        contactText(state.contact, state.sent, Others.FED, shown.date, state.session.timeZone),
    )
}

/** Everything the status can say, for its height. */
@Composable
internal fun allStatuses(state: TodayState.Ready): List<Status> {
    val times = longTimes()
    val either = stringResource(R.string.yesterday_at, eitherOf(listOf(time(LONG_TIME), time(LONG_TIME))))
    val titles =
        listOf(true, false).flatMap { isCertain ->
            val byName = peopleToName(state).flatMap { name -> times.map { fedAt(it, name, isCertain) } }
            byName + fedAt(either, null, isCertain) + stringResource(noMeals(isCertain))
        }
    val texts = allContactTexts(Others.FED)
    return titles.map { Status(texts.first().first, it, texts.first().second) } +
        texts.map { (kind, text) -> Status(kind, titles.first(), text) }
}

/** The names that a log can have, also before the phone has read who somebody is. */
@Composable
internal fun peopleToName(state: TodayState.Ready): List<String> =
    (state.names.values.map(::shortened) + stringResource(R.string.you) + stringResource(R.string.someone_else))
        .distinct()

/** For where a long name would take room from the meals. */
internal fun shortened(name: String) =
    if (name.length <= LONGEST_NAME) name else name.take(LONGEST_NAME - 1).trimEnd() + "…"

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
            .map { onDay(it.at, shown.date, state.session.timeZone) }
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
