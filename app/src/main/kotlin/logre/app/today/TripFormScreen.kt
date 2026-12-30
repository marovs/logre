package logre.app.today

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.BottomSheet
import logre.app.ui.ButtonKind
import logre.app.ui.CannotSaveYet
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.Form
import logre.app.ui.FormMistake
import logre.app.ui.LogreButton
import logre.app.ui.MayStopSaving
import logre.app.ui.SectionHeading
import logre.app.ui.TimeField
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.label
import logre.app.ui.rememberTyped
import logre.domain.event.Happened
import logre.domain.event.Stool
import logre.domain.event.TripField
import logre.domain.event.canBe
import logre.domain.event.check
import logre.domain.event.problems
import logre.domain.event.saysTheSameAs
import logre.domain.event.toDraft

/** One tap on an answer logs it. Lies over Today, so nothing here moves the meals. */
@Composable
internal fun TripSheet(
    form: EventForm,
    actions: TripActions,
) = key(form.event.id) {
    var isAccident by rememberSaveable { mutableStateOf(form.isAccident) }
    var stoolName by rememberSaveable { mutableStateOf(form.stool?.name) }
    val stool = Stool.entries.find { it.name == stoolName }
    BottomSheet(
        stringResource(R.string.toilet_for, form.dogName),
        actions::close,
        Modifier.ignoresTapsForOthers(form.event.id),
    ) {
        for (happened in Happened.entries) {
            LogreButton(
                stringResource(happened.label()),
                { actions.log(happened, isAccident, stool) },
                Modifier.fillMaxWidth(),
                ButtonKind.TONAL,
                isEnabled = canBe(happened, isAccident, stool),
            )
        }
        SectionHeading(stringResource(R.string.trip_choose_first))
        WhereChoice(isAccident) { isAccident = it }
        StoolChoice(stool) { stoolName = it?.name }
        LogreButton(
            stringResource(R.string.trip_more),
            { actions.openPage(isAccident, stool) },
            kind = ButtonKind.TEXT,
        )
    }
}

@Composable
private fun WhereChoice(
    isAccident: Boolean,
    problem: String? = null,
    onChoose: (Boolean) -> Unit,
) = Choice(
    stringResource(R.string.trip_where),
    listOf(false to stringResource(R.string.trip_outside), true to stringResource(R.string.trip_inside)),
    isAccident,
    onChoose,
    problem = problem,
)

/** A tap on the chosen one takes it back. */
@Composable
private fun StoolChoice(
    stool: Stool?,
    onChoose: (Stool?) -> Unit,
) = Choice(
    stringResource(R.string.stool),
    Stool.entries.map { it to stringResource(it.label()) },
    stool,
    { onChoose(it.takeIf { it != stool }) },
)

/** For a new trip with more than the sheet asks about, and for a correction. */
@Composable
internal fun TripFormScreen(
    form: EventForm,
    state: TodayState.Ready?,
    actions: TripActions,
    onTryAgain: () -> Unit,
) {
    val trip = form.event
    val typed = rememberTyped { trip.toDraft().copy(isAccident = form.startsWithAccident, stool = form.startStool) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = trip.problems(draft, actions.now())
    val shown = problems.takeIf { isChecked }.orEmpty()
    val day = state.dayFor(form)
    val today = day?.date ?: actions.now().atZone(trip.householdZone).toLocalDate()

    @Composable
    fun problem(
        field: TripField,
        text: Int,
    ) = if (field in shown) stringResource(text) else null

    val now = trip.before?.let { day.eventWith(it.id) }
    val isOther = now != null && trip.before?.let(now::saysTheSameAs) == false
    val news: @Composable ColumnScope.() -> Unit = {
        if (state != null && day != null && now != null && isOther) {
            EventNews(form, state, day, now, trip.check(draft, actions.now()), R.string.trip_stays_undone)
        }
    }
    val obstacle: @Composable ColumnScope.() -> Unit = { CannotSaveYet(onTryAgain) }
    Form(
        stringResource(if (trip.before == null) R.string.toilet_for else R.string.change_trip_for, form.dogName),
        actions::close,
        save = stringResource(if (form.isWarned) R.string.save_anyway else R.string.save),
        onSave = {
            isChecked = true
            actions.save(draft)
        },
        decidesSave = form to now,
        isChanged = typed::isChanged,
        obstacle = obstacle.takeIf { day == null },
        question = { Modifier.ignoresTapsForOthers(now) },
        meanwhile = news,
    ) {
        if (isOther) MayStopSaving(form.isWarned && problems.isEmpty()) { news() }
        Choice(
            stringResource(R.string.what_happened),
            Happened.entries.map { it to stringResource(it.label()) },
            draft.happened,
            { draft = draft.copy(happened = it) },
            problem = problem(TripField.HAPPENED, R.string.what_happened_problem),
        )
        WhereChoice(draft.isAccident, problem(TripField.ACCIDENT, R.string.accident_problem)) {
            draft = draft.copy(isAccident = it)
        }
        if (draft.happened?.poop == true) StoolChoice(draft.stool) { draft = draft.copy(stool = it) }
        DayChoice(draft.date, trip.suggestedDate, today) { draft = draft.copy(date = it) }
        TimeField(stringResource(R.string.time), draft.time) { draft = draft.copy(time = it) }
        FormMistake(problem(TripField.TIME, R.string.time_problem))
        WhoDidIt(R.string.who_was_out, state, trip.by, draft.doneBy) { draft = draft.copy(doneBy = it) }
        Field(
            stringResource(R.string.note),
            draft.note,
            { draft = draft.copy(note = it) },
            problem = problem(TripField.NOTE, R.string.note_problem),
        )
    }
}

private val EventForm.startsWithAccident get() = if (event.before == null) isAccident else event.toDraft().isAccident
private val EventForm.startStool get() = if (event.before == null) stool else event.toDraft().stool
