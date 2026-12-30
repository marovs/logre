package logre.app.food

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import logre.app.R
import logre.app.ui.Choice
import logre.app.ui.DateField
import logre.app.ui.Field
import logre.app.ui.FoodDayByDay
import logre.app.ui.FormMistake
import logre.app.ui.FormProblem
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.Small
import logre.app.ui.rememberTyped
import logre.app.ui.step
import logre.app.ui.title
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.food.ChangeDaysDraft
import logre.domain.food.FEWEST_CHANGE_DAYS
import logre.domain.food.Food
import logre.domain.food.FoodChangeDraft
import logre.domain.food.FoodChangeProblem
import logre.domain.food.MOST_CHANGE_DAYS
import logre.domain.food.OngoingChange
import logre.domain.food.StopAt
import logre.domain.food.StopChangeDraft
import logre.domain.food.canStopAt
import logre.domain.food.changeOn
import logre.domain.food.check
import logre.domain.food.problem
import logre.domain.food.problems
import logre.domain.food.replaceable
import logre.domain.food.replacementsFor
import logre.domain.food.settledOn
import logre.domain.food.startOfChange
import logre.domain.food.toChangeDaysDraft
import logre.domain.food.toFoodChangeDraft
import logre.domain.food.with
import java.time.LocalDate

@Composable
internal fun StartChangeForm(
    form: FoodForm,
    now: Now?,
    onSave: (FoodChangeDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { form.before.toFoodChangeDraft(form.openedOn) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problems = now?.let { draft.problems(it.record, it.today) }.orEmpty()

    @Composable
    fun problem(
        problem: FoodChangeProblem,
        text: Int,
    ) = if (isChecked && problem in problems) stringResource(text) else null

    val record = now?.record ?: form.before
    val today = now?.today ?: form.openedOn
    FoodPage(
        stringResource(R.string.start_food_change),
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problems.isEmpty()) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { mixText(it, today) },
        isWrong = isChecked && problems.isNotEmpty(),
    ) {
        Text(stringResource(R.string.food_change_help))
        if (FoodChangeProblem.ALREADY_CHANGING in problems) FormMistake(stringResource(R.string.already_changing))
        val replaceable = record.replaceable(today)
        if (replaceable.size > 1 || draft.fromId != replaceable.singleOrNull()?.id) {
            Choice(
                label = stringResource(R.string.food_to_replace),
                options = replaceable.names(),
                chosen = draft.fromId,
                onChoose = { draft = draft.copy(fromId = it, toId = draft.toId.takeIf { to -> to != it }) },
                problem = problem(FoodChangeProblem.FROM, R.string.food_to_replace_problem),
            )
        }
        Choice(
            label = stringResource(R.string.new_food),
            options = record.replacementsFor(draft.fromId).names(),
            chosen = draft.toId,
            onChoose = { draft = draft.copy(toId = it) },
            problem = problem(FoodChangeProblem.TO, R.string.new_food_problem),
        )
        DateField(
            label = stringResource(R.string.first_day),
            date = draft.startsOn,
            today = today,
            onChange = { draft = draft.copy(startsOn = it) },
            problem = problem(FoodChangeProblem.START, R.string.first_day_problem),
            days = startOfChange(today),
        )
        Field(
            label = stringResource(R.string.number_of_days),
            value = draft.days,
            onChange = { draft = draft.copy(days = it) },
            problem =
                if (isChecked && FoodChangeProblem.DAYS in problems) {
                    stringResource(R.string.number_of_days_problem, FEWEST_CHANGE_DAYS, MOST_CHANGE_DAYS)
                } else {
                    null
                },
            keyboard = KeyboardType.Number,
        )
        Small(stringResource(R.string.number_of_days_help))
        Coming(now, draft.takeIf { problems.isEmpty() }?.run { now?.let { check(it.record, it.today) } })
        if (FoodChangeProblem.NO_AMOUNTS in problems) FormMistake(stringResource(R.string.change_no_amounts))
    }
}

private fun List<Food>.names() = map { it.id to it.name }

/** The grams of every day, which must be seen before anything is saved. */
@Composable
private fun Coming(
    now: Now?,
    mix: FoodMix?,
) {
    if (now != null && mix != null) FoodDayByDay(now.record.with(mix), now.today)
}

/** For going on after a pause, and for another pace. */
@Composable
internal fun ChangeDaysForm(
    form: FoodForm,
    now: Now?,
    onSave: (ChangeDaysDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { form.before.toChangeDaysDraft(form.openedOn) }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = now?.let { draft.problem(it.record, it.today) }
    val step =
        form.before.foodMix
            ?.changeOn(form.openedOn)
            ?.step
    val isPaused = step == OngoingChange.Step.Paused
    val isWaiting = step is OngoingChange.Step.Starts
    FoodPage(
        stringResource(if (isPaused) R.string.resume_food_change else R.string.change_days),
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problem == null) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { mixText(it, now?.today ?: form.openedOn) },
        isWrong = isChecked && problem != null,
    ) {
        if (problem == FoodChangeProblem.NOT_CHANGING) FormMistake(stringResource(R.string.not_changing))
        if (!isWaiting) Text(stringResource(R.string.next_step_tomorrow))
        val fewest = if (isWaiting) FEWEST_CHANGE_DAYS else 1
        Field(
            label = stringResource(if (isWaiting) R.string.number_of_days else R.string.days_left),
            value = draft.days,
            onChange = { draft = draft.copy(days = it) },
            problem =
                if (isChecked && problem == FoodChangeProblem.DAYS) {
                    stringResource(R.string.number_of_days_problem, fewest, MOST_CHANGE_DAYS)
                } else {
                    null
                },
            keyboard = KeyboardType.Number,
        )
        Small(stringResource(R.string.number_of_days_help))
        Coming(now, draft.takeIf { problem == null }?.run { now?.let { check(it.record, it.today) } })
        if (problem == FoodChangeProblem.NO_AMOUNTS) FormMistake(stringResource(R.string.change_no_amounts))
    }
}

@Composable
internal fun StopChangeForm(
    form: FoodForm,
    now: Now?,
    onSave: (StopChangeDraft) -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val typed = rememberTyped { StopChangeDraft() }
    var draft by typed
    var isChecked by rememberSaveable { mutableStateOf(false) }
    val problem = now?.let { draft.problem(it.record, it.today) }
    val record = now?.record ?: form.before
    val today = now?.today ?: form.openedOn
    val change = record.foodMix?.changeOn(today)
    FoodPage(
        stringResource(R.string.stop_food_change),
        form,
        now,
        typed,
        onSave = {
            isChecked = true
            if (problem == null) onSave(draft)
        },
        onTryAgain,
        onClose,
        value = { mixText(it, today) },
        isWrong = isChecked && problem != null,
    ) {
        if (problem == FoodChangeProblem.NOT_CHANGING) FormMistake(stringResource(R.string.not_changing))
        if (change != null) {
            val foods = StopAt.entries.associateWith { at -> record.foodWhenStoppedAt(at, change) }
            val (possible, gone) = foods.entries.partition { record.canStopAt(it.key, today) }
            for ((_, food) in gone) {
                FormProblem(stringResource(R.string.change_food_gone, food?.name ?: stringResource(R.string.a_food)))
            }
            Choice(
                label = stringResource(R.string.stop_question),
                options =
                    possible.map { (at, food) ->
                        val text = if (at == StopAt.OLD_FOOD) R.string.stop_at_old else R.string.stop_at_new
                        at to stringResource(text, food?.name.orEmpty())
                    },
                chosen = draft.at,
                onChoose = { draft = StopChangeDraft(it) },
                problem =
                    stringResource(R.string.stop_problem).takeIf {
                        isChecked && (problem == FoodChangeProblem.CHOICE || problem == FoodChangeProblem.FOOD_DELETED)
                    },
            )
        }
        Preview(now) { dog -> now?.let { draft.check(dog, it.today) }?.let { dog.with(it) } }
        Text(stringResource(R.string.stop_help))
    }
}

private fun DogRecord.foodWhenStoppedAt(
    at: StopAt,
    change: OngoingChange,
) = foods.find { it.id == if (at == StopAt.OLD_FOOD) change.fromId else change.toId }

/** The share of each food, and the change that is on its way. */
@Composable
internal fun mixText(
    record: DogRecord,
    today: LocalDate,
): String {
    val mix = record.foodMix?.settledOn(today)
    val shares =
        mix?.parts.orEmpty().map { part ->
            val name = record.foods.find { it.id == part.foodId }?.name ?: stringResource(R.string.weight_is_deleted)
            stringResource(R.string.name_and_share, name, part.percent)
        }
    val change = mix?.changeOn(today)
    val text = change?.let { stringResource(R.string.label_and_value, title(it, record.foods), step(it.step)) }
    return (shares + listOfNotNull(text)).joinToString()
}
