package logre.app.today

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.BottomSheet
import logre.app.ui.ButtonKind
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.FormMistake
import logre.app.ui.LogreButton
import logre.app.ui.SectionHeading
import logre.app.ui.Small
import logre.app.ui.TimeField
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.kcal
import logre.app.ui.rememberSaved
import logre.app.ui.rememberTyped
import logre.app.ui.treatText
import logre.domain.event.EventToLog
import logre.domain.event.Treat
import logre.domain.event.TreatField
import logre.domain.event.check
import logre.domain.event.problems
import logre.domain.event.toTreatDraft
import logre.domain.event.treat
import logre.domain.event.treatsToRepeat
import logre.domain.food.Food

/** One tap gives the same as before. What is offered stays the same while the sheet is open. */
@Composable
internal fun TreatSheet(
    form: EventForm,
    shown: ShownDay,
    actions: TreatActions,
) = key(form.event.id) {
    val treats by rememberSaved { ArrayList(shown.events.stored.treatsToRepeat(shown.expected.foods)) }
    BottomSheet(
        stringResource(R.string.treats_for, form.dogName),
        actions::close,
        Modifier.ignoresTapsForOthers(form.event.id),
    ) {
        SectionHeading(stringResource(R.string.treat_again))
        for (treat in treats) {
            LogreButton(treatText(treat), { actions.give(treat) }, Modifier.fillMaxWidth(), ButtonKind.TONAL)
        }
        LogreButton(stringResource(R.string.treat_more), actions::openPage, kind = ButtonKind.TEXT)
    }
}

/** For something new, and for a correction. */
@Composable
internal fun TreatFormScreen(
    form: EventForm,
    state: TodayPage?,
    actions: TreatActions,
    onTryAgain: () -> Unit,
) {
    val event = form.event
    val foods = state.foodsFor(form)
    val typed = rememberTyped { event.toTreatDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = event.problems(draft, foods, actions.now())
    val shown = problems.takeIf { isChecked }.orEmpty()

    @Composable
    fun problem(
        field: TreatField,
        text: Int,
    ) = if (field in shown) stringResource(text) else null

    EventPage(
        form,
        state,
        EventWords(R.string.treats_for, R.string.change_treat_for, R.string.treat_stays_undone),
        typed,
        corrected = { event.check(draft, foods, actions.now()) },
        onSave = {
            isChecked = true
            actions.save(draft)
        },
        actions,
        onTryAgain,
        decidesSave = foods,
    ) { today ->
        Choice(
            stringResource(R.string.treat_what),
            event.choices(foods) + (null to stringResource(R.string.something_else)),
            draft.foodId,
            { draft = draft.copy(foodId = it) },
        )
        if (draft.foodId == null) {
            Field(
                stringResource(R.string.name),
                draft.name,
                { draft = draft.copy(name = it) },
                problem = problem(TreatField.NAME, R.string.treat_name_problem),
            )
            Field(
                stringResource(R.string.treat_kcal),
                draft.kcal,
                { draft = draft.copy(kcal = it) },
                problem = problem(TreatField.KCAL, R.string.treat_kcal_problem),
                keyboard = KeyboardType.Number,
            )
            Small(stringResource(R.string.treat_kcal_help))
        } else {
            Field(
                stringResource(R.string.treat_grams),
                draft.grams,
                { draft = draft.copy(grams = it) },
                problem = problem(TreatField.GRAMS, R.string.treat_grams_problem),
                keyboard = KeyboardType.Number,
            )
            event.treat(draft, foods)?.let { Small(stringResource(R.string.treat_energy, kcal(it.kcal.toDouble()))) }
        }
        Text(stringResource(R.string.treat_changes_nothing))
        DayChoice(draft.date, event.suggestedDate, today) { draft = draft.copy(date = it) }
        TimeField(stringResource(R.string.time), draft.time) { draft = draft.copy(time = it) }
        FormMistake(problem(TreatField.TIME, R.string.time_problem))
        WhoDidIt(R.string.who_gave_it, state, event.by, draft.doneBy) { draft = draft.copy(doneBy = it) }
        Field(
            stringResource(R.string.note),
            draft.note,
            { draft = draft.copy(note = it) },
            problem = problem(TreatField.NOTE, R.string.note_problem),
        )
    }
}

/** The dog's foods, and the one that was given although it has been removed since. */
private fun EventToLog.choices(foods: List<Food>): List<Pair<String?, String>> {
    val given = before?.details as? Treat
    val id = given?.food?.foodId
    val known = foods.filter { !it.deleted || it.id == id }.map { it.id to it.name }
    return if (given == null || id == null || known.any { it.first == id }) known else known + (id to given.name)
}
