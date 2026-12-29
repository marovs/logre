package logre.app.today

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import logre.app.ui.CannotSaveYet
import logre.app.ui.ChangedMeanwhile
import logre.app.ui.Choice
import logre.app.ui.Field
import logre.app.ui.Form
import logre.app.ui.FormProblem
import logre.app.ui.Small
import logre.app.ui.TimeField
import logre.app.ui.day
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.mealName
import logre.app.ui.rememberTyped
import logre.domain.meal.MealDraft
import logre.domain.meal.MealEntry
import logre.domain.meal.MealField
import logre.domain.meal.changesFoods
import logre.domain.meal.problems
import logre.domain.meal.toDraft
import java.time.Instant

@Composable
fun MealFormScreen(
    form: MealForm,
    state: TodayState.Ready?,
    viewModel: TodayViewModel,
) = MealFields(
    form = form,
    state = state,
    now = viewModel::now,
    onSave = viewModel::save,
    onUndo = {
        viewModel.undo(form.dogId, form.meal.shown, it)
        viewModel.closeMeal()
    },
    onTryAgain = viewModel::tryAgain,
    onClose = viewModel::closeMeal,
)

/** Nothing can be saved before [state] is there, because somebody else may have logged the meal. */
@Composable
internal fun MealFields(
    form: MealForm,
    state: TodayState.Ready?,
    now: () -> Instant,
    onSave: (MealDraft) -> Unit,
    onUndo: (MealEntry) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val meal = form.meal
    val key = meal.shown.meal.key
    val typed = rememberTyped { meal.toDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = if (isChecked) meal.problems(draft, now()) else emptySet()
    val latest = state?.latest(form.dogId, key)
    val logged = if (meal.entry == null) latest?.current.orEmpty() else emptyList()
    val stored = latest?.entries?.find { it.key == meal.entry?.key }
    val isOther = stored != null && !stored.looksLike(meal.entry)
    val meanwhile: @Composable ColumnScope.() -> Unit = {
        if (state != null && logged.isNotEmpty()) {
            Text(stringResource(R.string.already_logged), color = MaterialTheme.colorScheme.error)
            for (entry in logged) key(entry.key) { Text(whatHappened(state, entry)) }
        }
        if (state != null && stored != null && isOther) ChangedMeanwhile(asLogged(state, stored))
    }
    Form(
        stringResource(R.string.name_and_time, mealName(meal.shown.name), day(key.date)),
        onClose,
        Modifier.ignoresTapsForOthers(form to latest),
        isChanged = typed::isChanged,
        question = { Modifier.ignoresTapsForOthers(latest) },
        meanwhile = meanwhile,
    ) {
        meanwhile()
        if (isOther) {
            Text(stringResource(if (meal.changesFoods(draft)) R.string.amounts_replaced else R.string.only_yours_saved))
        }
        Choice(
            label = stringResource(R.string.was_it_given),
            options =
                listOf(
                    MealEntry.State.GIVEN to stringResource(R.string.mark_given),
                    MealEntry.State.SKIPPED to stringResource(R.string.mark_skipped),
                ),
            chosen = draft.state,
            onChoose = { draft = draft.copy(state = it) },
        )
        TimeField(stringResource(R.string.time), draft.time) { draft = draft.copy(time = it) }
        FormProblem(if (MealField.TIME in problems) stringResource(R.string.time_problem) else null)
        if (draft.state == MealEntry.State.GIVEN) {
            WhoFed(state, meal.by, draft.doneBy) { draft = draft.copy(doneBy = it) }
            if (meal.foods.isNotEmpty()) {
                Text(stringResource(R.string.grams_given), style = MaterialTheme.typography.titleMedium)
                Small(stringResource(R.string.grams_given_help))
            }
            for (food in meal.foods) {
                key(food.foodId) {
                    Field(
                        label = stringResource(R.string.grams_of_food, food.name),
                        value = draft.grams[food.foodId].orEmpty(),
                        onChange = { draft = draft.copy(grams = draft.grams + (food.foodId to it)) },
                        keyboard = KeyboardType.Number,
                    )
                }
            }
            FormProblem(if (MealField.GRAMS in problems) stringResource(R.string.grams_given_problem) else null)
        }
        if (latest == null) CannotSaveYet(onTryAgain)
        Button(
            enabled = latest != null,
            onClick = {
                isChecked = true
                onSave(draft)
            },
        ) {
            val isAlreadyLogged = logged.isNotEmpty() && form.seen.containsAll(logged.map { it.covered })
            val text =
                when {
                    isAlreadyLogged -> R.string.log_anyway
                    form.isWarned -> R.string.save_anyway
                    else -> R.string.save
                }
            Text(stringResource(text))
        }
        val entry = meal.entry
        if (entry != null) TextButton(onClick = { onUndo(entry) }) { Text(stringResource(R.string.undo_log)) }
    }
}

@Composable
private fun WhoFed(
    state: TodayState.Ready?,
    me: String,
    chosen: String,
    onChoose: (String) -> Unit,
) {
    val people = (listOf(me) + state?.active.orEmpty() + chosen).distinct()
    if (state == null || people.size < 2) return
    Choice(
        label = stringResource(R.string.who_fed),
        options =
            people.map { uid ->
                uid to if (uid == me) stringResource(R.string.me) else person(state, uid)
            },
        chosen = chosen,
        onChoose = onChoose,
    )
}
