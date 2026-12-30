package logre.app.today

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.CannotSaveYet
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Choice
import logre.app.ui.Form
import logre.app.ui.MayStopSaving
import logre.app.ui.Typed
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.shortDay
import logre.domain.event.Event
import logre.domain.event.changedBy
import logre.domain.event.isReplacedBy
import logre.domain.event.saysTheSameAs
import java.time.LocalDate

/** What the page for one type of event is called, and says about an event that is undone. */
internal class EventWords(
    @param:StringRes val new: Int,
    @param:StringRes val change: Int,
    @param:StringRes val staysUndone: Int,
)

/**
 * For what the sheet doesn't ask about, and for a correction. [corrected] is the event as typed, or null while something
 * is wrong with it. [decidesSave] is what else than the form decides what is stored. [content] gets today's date.
 */
@Composable
internal fun EventPage(
    form: EventForm,
    state: TodayPage?,
    words: EventWords,
    typed: Typed<*>,
    corrected: () -> Event?,
    onSave: () -> Unit,
    actions: EventActions,
    onTryAgain: () -> Unit,
    decidesSave: Any? = null,
    content: @Composable ColumnScope.(LocalDate) -> Unit,
) {
    val event = form.event
    val day = state.dayFor(form)
    val today = day?.date ?: actions.now().atZone(event.householdZone).toLocalDate()
    val now = event.before?.let { day.eventWith(it.id) }
    val isOther = now != null && event.before?.let(now::saysTheSameAs) == false
    val news: @Composable ColumnScope.() -> Unit = {
        if (state != null && day != null && now != null && isOther) {
            EventNews(form, state, day, now, corrected(), words.staysUndone)
        }
    }
    val obstacle: @Composable ColumnScope.() -> Unit = { CannotSaveYet(onTryAgain) }
    Form(
        stringResource(if (event.before == null) words.new else words.change, form.dogName),
        actions::close,
        save = stringResource(if (form.isWarned) R.string.save_anyway else R.string.save),
        onSave = onSave,
        decidesSave = Triple(form, now, decidesSave),
        isChanged = typed::isChanged,
        obstacle = obstacle.takeIf { day == null },
        question = { Modifier.ignoresTapsForOthers(now) },
        meanwhile = news,
    ) {
        if (isOther) MayStopSaving(form.isWarned && corrected() != null) { news() }
        content(today)
    }
}

/** What somebody else has made of the event since the form was opened. */
@Composable
internal fun ColumnScope.EventNews(
    form: EventForm,
    state: TodayPage,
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
    @StringRes label: Int = R.string.trip_day,
    onChoose: (LocalDate) -> Unit,
) {
    val days = (0 until EVENT_DAYS).map { today.minusDays(it) } + before + chosen
    Choice(
        stringResource(label),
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
    state: TodayPage?,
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
