package logre.app.today

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Choice
import logre.app.ui.shortDay
import logre.domain.event.Event
import logre.domain.event.changedBy
import logre.domain.event.isReplacedBy
import java.time.LocalDate

/** What somebody else has made of the event since the form was opened. */
@Composable
internal fun ColumnScope.EventNews(
    form: EventForm,
    state: TodayState.Ready,
    day: ShownDay,
    now: Event,
    corrected: Event?,
    @StringRes staysUndone: Int,
) {
    val before = form.event.before ?: return
    ChangedMeanwhile(wholeEvent(state, day, now), now.changedBy(before, form.under, form.session.uid))
    if (now.deleted) Text(stringResource(staysUndone))
    val isReplaced = corrected != null && before.isReplacedBy(corrected, now)
    Text(stringResource(if (isReplaced) R.string.save_again else R.string.only_yours_saved))
}

/** The days that Today shows, the one that the event already has, and the chosen one, also after midnight. */
@Composable
internal fun DayChoice(
    chosen: LocalDate,
    before: LocalDate,
    today: LocalDate,
    onChoose: (LocalDate) -> Unit,
) {
    val days = (0 until EVENT_DAYS).map { today.minusDays(it) } + before + chosen
    Choice(
        stringResource(R.string.trip_day),
        days.distinct().map { date ->
            date to
                when (date) {
                    today -> stringResource(R.string.today)
                    today.minusDays(1) -> stringResource(R.string.yesterday)
                    else -> shortDay(date)
                }
        },
        chosen,
        onChoose,
    )
}

@Composable
internal fun WhoDidIt(
    @StringRes question: Int,
    state: TodayState.Ready?,
    me: String,
    chosen: String,
    onChoose: (String) -> Unit,
) {
    val people = (listOf(me) + state?.active.orEmpty() + chosen).distinct()
    if (state == null || people.size < 2) return
    Choice(
        stringResource(question),
        people.map { uid -> uid to if (uid == me) stringResource(R.string.me) else person(state, uid) },
        chosen,
        onChoose,
    )
}

/** Closes one that was already saved when the app was ended. */
@Composable
internal fun ClosesWhenStored(
    form: EventForm,
    actions: EventActions,
) = LaunchedEffect(form.event.id) { actions.close() }
