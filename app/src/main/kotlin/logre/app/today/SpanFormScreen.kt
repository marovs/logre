package logre.app.today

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
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.FormMistake
import logre.app.ui.LogreButton
import logre.app.ui.Small
import logre.app.ui.TimeField
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.label
import logre.app.ui.lengthText
import logre.app.ui.onDay
import logre.app.ui.rememberSaved
import logre.app.ui.rememberTyped
import logre.domain.event.Exercise
import logre.domain.event.ExerciseKind
import logre.domain.event.Sleep
import logre.domain.event.SpanDraft
import logre.domain.event.SpanField
import logre.domain.event.check
import logre.domain.event.length
import logre.domain.event.problems
import logre.domain.event.sleepNow
import logre.domain.event.suggestedEndDate
import logre.domain.event.toSpanDraft

/**
 * One tap starts a nap or ends one. Each open nap has a button of its own, because nothing tells whether two are the
 * same. For one that may have ended long ago it opens the page, where the person says when. One that somebody else ends
 * meanwhile keeps its place, so that no other button comes under the finger.
 */
@Composable
internal fun NapSheet(
    form: EventForm,
    state: TodayPage,
    shown: ShownDay,
    actions: NapActions,
) = key(form.event.id) {
    val events = shown.events.expected
    val sleep = events.sleepNow(actions.now())
    val toEnd = sleep.open.map { it.id }
    val asleep = sleep.asleep.map { it.event.id }
    val offered by rememberSaved { ArrayList(toEnd) }
    val naps = (offered + (toEnd - offered.toSet())).mapNotNull { id -> events.find { it.id == id } }
    BottomSheet(
        stringResource(R.string.sleep_for, form.dogName),
        actions::close,
        Modifier.ignoresTapsForOthers(form.event.id to naps.map { Triple(it.id, it.id in toEnd, it.id in asleep) }),
    ) {
        for (nap in naps) {
            val from = onDay(nap.startedAt, shown.date, state.session.timeZone)
            LogreButton(
                when (nap.id) {
                    !in toEnd -> wholeEvent(state, shown, nap)
                    in asleep -> stringResource(R.string.end_nap, from)
                    else -> stringResource(R.string.say_when_nap_ended, from)
                },
                { actions.end(nap) },
                Modifier.fillMaxWidth(),
                ButtonKind.TONAL,
                isEnabled = nap.id in toEnd,
            )
        }
        LogreButton(stringResource(R.string.start_nap), actions::start, Modifier.fillMaxWidth(), ButtonKind.TONAL)
        LogreButton(stringResource(R.string.trip_more), actions::openPage, kind = ButtonKind.TEXT)
    }
}

@Composable
internal fun ExerciseSheet(
    form: EventForm,
    actions: ExerciseActions,
) = key(form.event.id) {
    BottomSheet(
        stringResource(R.string.activity_for, form.dogName),
        actions::close,
        Modifier.ignoresTapsForOthers(form.event.id),
    ) {
        Small(stringResource(R.string.starts_now))
        for (kind in ExerciseKind.entries) {
            LogreButton(
                stringResource(kind.label()),
                { actions.log(kind) },
                Modifier.fillMaxWidth(),
                ButtonKind.TONAL,
            )
        }
        LogreButton(stringResource(R.string.activity_more), actions::openPage, kind = ButtonKind.TEXT)
    }
}

private val napPage = EventWords(R.string.sleep_for, R.string.change_nap_for, R.string.nap_stays_undone)
private val exercisePage =
    EventWords(R.string.activity_for, R.string.change_activity_for, R.string.activity_stays_undone)

@Composable
internal fun NapFormScreen(
    form: EventForm,
    state: TodayPage?,
    actions: NapActions,
    onTryAgain: () -> Unit,
) = SpanFormScreen(form, state, isNap = true, actions, actions::save, onTryAgain)

@Composable
internal fun ExerciseFormScreen(
    form: EventForm,
    state: TodayPage?,
    actions: ExerciseActions,
    onTryAgain: () -> Unit,
) = SpanFormScreen(form, state, isNap = false, actions, actions::save, onTryAgain)

/** For a nap or an activity that is logged afterwards, and for a correction. */
@Composable
private fun SpanFormScreen(
    form: EventForm,
    state: TodayPage?,
    isNap: Boolean,
    actions: EventActions,
    onSave: (SpanDraft) -> Unit,
    onTryAgain: () -> Unit,
) {
    val event = form.event
    val typed = rememberTyped { event.toSpanDraft(Sleep.takeIf { isNap }) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val shown = event.problems(draft, actions.now()).takeIf { isChecked }.orEmpty()

    @Composable
    fun problem(
        field: SpanField,
        text: Int,
    ) = if (field in shown) stringResource(text) else null

    EventPage(
        form,
        state,
        if (isNap) napPage else exercisePage,
        typed,
        corrected = { event.check(draft, actions.now()) },
        onSave = {
            isChecked = true
            onSave(draft)
        },
        actions,
        onTryAgain,
    ) { today ->
        if (!isNap) {
            Choice(
                stringResource(R.string.which_activity),
                ExerciseKind.entries.map { it to stringResource(it.label()) },
                (draft.details as? Exercise)?.kind,
                { draft = draft.copy(details = Exercise(it)) },
                problem = problem(SpanField.KIND, R.string.which_activity_problem),
            )
        }
        DayChoice(draft.date, event.suggestedDate, today, R.string.start_day) { draft = draft.startingOn(it) }
        TimeField(stringResource(R.string.start_time), draft.time) { draft = draft.copy(time = it) }
        FormMistake(problem(SpanField.TIME, R.string.time_problem))
        Choice(
            stringResource(if (isNap) R.string.is_nap_over else R.string.has_end),
            listOf(
                true to stringResource(if (isNap) R.string.nap_over else R.string.with_end),
                false to stringResource(if (isNap) R.string.still_asleep else R.string.without_end),
            ),
            draft.hasEnd,
            { draft = draft.copy(hasEnd = it) },
        )
        if (draft.hasEnd) {
            DayChoice(draft.endDate, event.suggestedEndDate, today, R.string.end_day) {
                draft = draft.copy(endDate = it)
            }
            TimeField(stringResource(R.string.end_time), draft.endTime) { draft = draft.copy(endTime = it) }
            FormMistake(
                problem(SpanField.END, R.string.end_problem) ?: problem(SpanField.END_AHEAD, R.string.time_problem),
            )
            event.length(draft)?.let { Small(stringResource(R.string.lasted, lengthText(it.toMinutes()))) }
        }
        WhoDidIt(R.string.who_was_out, state, event.by, draft.doneBy) { draft = draft.copy(doneBy = it) }
        Field(
            stringResource(R.string.note),
            draft.note,
            { draft = draft.copy(note = it) },
            problem = problem(SpanField.NOTE, R.string.note_problem),
        )
    }
}
