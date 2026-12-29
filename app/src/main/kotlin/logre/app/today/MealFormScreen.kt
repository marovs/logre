package logre.app.today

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
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.Small
import logre.app.ui.TargetQuestion
import logre.app.ui.TimeField
import logre.app.ui.day
import logre.app.ui.decimalSeparator
import logre.app.ui.label
import logre.app.ui.mealName
import logre.app.ui.rememberSaved
import logre.app.ui.stage
import logre.domain.dog.Activity
import logre.domain.dog.AdultDraft
import logre.domain.dog.DogField
import logre.domain.dog.adultDraft
import logre.domain.dog.check
import logre.domain.dog.problems
import logre.domain.dog.targetToConfirm
import logre.domain.food.with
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
    var draft by rememberSaved { meal.toDraft() }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = if (isChecked) meal.problems(draft, now()) else emptySet()
    val latest = state?.latest(form.dogId, key)
    Form(
        stringResource(R.string.name_and_time, mealName(meal.shown.name), day(key.date)),
        onClose,
        Modifier.ignoresTapsForOthers(
            form to latest,
        ),
    ) {
        val logged = if (meal.entry == null) latest?.current.orEmpty() else emptyList()
        if (state != null && logged.isNotEmpty()) {
            Text(stringResource(R.string.already_logged), color = MaterialTheme.colorScheme.error)
            for (entry in logged) key(entry.key) { Text(whatHappened(state, entry)) }
        }
        val now = latest?.entries?.find { it.key == meal.entry?.key }
        if (state != null && now != null && !now.looksLike(meal.entry)) {
            ChangedMeanwhile(asLogged(state, now))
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

@Composable
internal fun AdultFormScreen(
    form: AdultForm,
    state: TodayState.Ready?,
    onSave: (AdultDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    var draft by rememberSaved { form.before.adultDraft(decimalSeparator) }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val now = state?.shown?.takeIf { it.record.dog.id == form.before.dog.id }?.let { Now(it.record, it.date) }
    val expected = now?.record?.adultWeight
    val problems = draft.problems(expected)
    Form(stringResource(R.string.feed_as_adult), onClose, Modifier.ignoresTapsForOthers(form to now?.record)) {
        if (now != null && now.record.lifeStage != form.before.lifeStage) {
            ChangedMeanwhile(stage(now.record.lifeStage))
            Text(stringResource(R.string.save_again))
        }
        Text(stringResource(R.string.can_be_adult))
        Field(
            label = stringResource(R.string.target_weight),
            value = draft.target,
            onChange = { draft = draft.copy(target = it) },
            problem =
                if (isChecked && DogField.TARGET in problems) {
                    stringResource(R.string.target_weight_problem)
                } else {
                    null
                },
            keyboard = KeyboardType.Decimal,
        )
        Small(stringResource(R.string.target_help))
        TargetQuestion(draft.targetToConfirm(expected), draft.confirmed) { draft = draft.copy(confirmed = it) }
        Choice(
            label = stringResource(R.string.activity),
            options = Activity.entries.map { it to stringResource(it.label()) },
            chosen = draft.activity,
            onChoose = { draft = draft.copy(activity = it) },
            problem =
                if (isChecked && DogField.ACTIVITY in problems) stringResource(R.string.activity_problem) else null,
        )
        Preview(now) { record -> draft.check(record.adultWeight)?.let { record.with(it) } }
        if (now == null) CannotSaveYet(onTryAgain)
        Button(
            enabled = now != null,
            onClick = {
                isChecked = true
                if (problems.isEmpty()) onSave(draft)
            },
        ) { Text(stringResource(if (form.isWarned) R.string.save_anyway else R.string.save)) }
    }
}
