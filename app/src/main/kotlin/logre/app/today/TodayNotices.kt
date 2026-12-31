package logre.app.today

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.ui.ButtonKind
import logre.app.ui.ButtonRow
import logre.app.ui.FormProblem
import logre.app.ui.LogreButton
import logre.app.ui.Message
import logre.app.ui.MessageKind
import logre.app.ui.Now
import logre.app.ui.Preview
import logre.app.ui.Small
import logre.app.ui.WeightQuestionMessage
import logre.app.ui.WhyNoAmounts
import logre.app.ui.amount
import logre.app.ui.day
import logre.app.ui.described
import logre.app.ui.grams
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.kilos
import logre.app.ui.mealName
import logre.app.ui.time
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.WeightOutcome
import logre.domain.dog.WeightQuestion
import logre.domain.dog.expectedOn
import logre.domain.dog.newestWeight
import logre.domain.dog.questionWithoutAnswer
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.ServedFood
import logre.domain.food.WeightEvent
import logre.domain.food.cameLateAt
import logre.domain.food.served
import logre.domain.food.undo
import logre.domain.food.with
import logre.domain.meal.NoLessFood
import logre.domain.meal.PoorAppetite

@Composable
private fun Notice(
    title: String,
    kind: MessageKind = MessageKind.NEWS,
    content: @Composable ColumnScope.() -> Unit,
) = Message(kind, title, Modifier.ignoresTapsForOthers(), content)

@Composable
internal fun Changes(
    state: TodayPage,
    shown: ShownDay,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
) {
    val before = shown.foodsBefore
    val now = shown.plan as? DayPlan.Calculated
    if (before != null && now != null) {
        Text(stringResource(R.string.food_before_all, foods(before), foods(shown.record.served(now.foods))))
    }
    for (change in shown.changes) key(change.id, shown.record) { Change(state, shown, change, actions, onDogs) }
}

@Composable
private fun Change(
    state: TodayPage,
    shown: ShownDay,
    change: PlanChange,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
) {
    val dog = shown.record.dog
    val title =
        when (change) {
            is PlanChange.MealsTomorrow -> R.string.meals_changed
            is PlanChange.SharesAhead -> R.string.coming_food_changed
            is PlanChange.WeightNotUsed -> R.string.a_weight_not_used
            is PlanChange.WeightChanged -> R.string.a_weight_changed
            is PlanChange.SettingChanged -> R.string.a_setting_changed
            is PlanChange.BySetting -> if (change.isFoodChanged) R.string.food_changed else R.string.a_setting_changed
            else -> R.string.food_changed
        }
    Notice(stringResource(title)) {
        CameLate(shown.record, change)
        val isUndone: Boolean
        var canUndo = true
        when (change) {
            is PlanChange.BySetting -> {
                isUndone = change.setting.deletedAt != null
                canUndo = shown.record.undo(change, shown.date, change.at) != null
                Text(described(change.setting, shown.record))
                BeforeAndAfter(beforeSetting(change), change.after)
            }
            is PlanChange.MealsTomorrow -> {
                isUndone = change.setting.deletedAt != null
                canUndo = shown.record.undo(change, change.at) != null
                for (slot in change.meals.slots) {
                    Text(
                        stringResource(
                            R.string.name_and_time,
                            stringResource(R.string.name_and_share, mealName(slot.name), slot.percent),
                            time(slot.time),
                        ),
                    )
                }
            }
            is PlanChange.SharesAhead -> {
                isUndone = change.setting.deletedAt != null
                canUndo = shown.record.undo(change, shown.date, change.at) != null
                Text(described(change.setting, shown.record))
                Text(stringResource(R.string.food_today_same))
            }
            is PlanChange.ByWeight -> {
                isUndone = change.event == WeightEvent.DELETED
                canUndo = shown.record.undo(change) != null
                Text(stringResource(change.event.text(), kilos(change.weight.grams)))
                BeforeAndAfter(withUsedBefore(change), change.after)
                if (change.event == WeightEvent.REFUSED) WeighAgain(shown.record.questionWithoutAnswer(change.weight))
            }
            is PlanChange.WeightNotUsed -> {
                isUndone = false
                canUndo = shown.record.undo(change) != null
                val grams = kilos(change.weight.grams)
                val inUse = change.inUseGrams?.let { kilos(it) }
                Text(
                    if (inUse == null) {
                        stringResource(R.string.weight_not_used_none, grams)
                    } else {
                        stringResource(R.string.weight_not_used, grams, inUse)
                    },
                )
                WeighAgain(change.question)
            }
            is PlanChange.WeightChanged -> {
                isUndone = false
                canUndo = false
                Text(stringResource(R.string.weight_changed, kilos(change.weight.grams)))
                Text(stringResource(R.string.used_before_unknown))
            }
            is PlanChange.SettingChanged -> {
                isUndone = false
                canUndo = false
                Text(described(change.setting, shown.record))
                Text(stringResource(R.string.food_before_unknown))
                if (shown.plan is DayPlan.Calculated) Text(stringResource(R.string.check_amounts))
            }
            is PlanChange.FoodCorrected -> {
                isUndone = false
                canUndo = false
                Text(stringResource(R.string.one_food_changed, change.food.name))
            }
        }
        Small(changedBy(state, shown.record, change))
        ButtonRow {
            if (canUndo) {
                val text = stringResource(if (isUndone) R.string.restore else R.string.undo)
                LogreButton(text, { actions.undo(dog.id, change) })
            } else if (change !is PlanChange.FoodCorrected) {
                OpenDog(dog, onDogs)
            }
            LogreButton(stringResource(R.string.close), { actions.close(change) }, kind = ButtonKind.TEXT)
        }
    }
}

/** Said first, so that nobody takes the change for one from today. */
@Composable
private fun CameLate(
    record: DogRecord,
    change: PlanChange,
) {
    val came = record.cameLateAt(change)?.atZone(record.householdZone)?.toLocalDate() ?: return
    val made = change.at.atZone(record.householdZone).toLocalDate()
    if (made != came) Text(stringResource(R.string.came_late, day(made), day(came)))
}

@Composable
private fun changedBy(
    state: TodayPage,
    record: DogRecord,
    change: PlanChange,
): String {
    val at = change.at.atZone(record.householdZone)
    val (day, time) = day(at.toLocalDate()) to time(at.toLocalTime())
    val by = change.by ?: return stringResource(R.string.changed_on, day, time)
    return stringResource(R.string.changed_by, person(state, by), day, time)
}

/** The advice from the [question], which would otherwise go away with a no. */
@Composable
private fun WeighAgain(question: WeightQuestion?) {
    if (question?.outcome != WeightOutcome.HELD_LOWER) return
    FormProblem(stringResource(R.string.weigh_again))
}

private fun WeightEvent.text() =
    when (this) {
        WeightEvent.NEW -> R.string.weight_new
        WeightEvent.DELETED -> R.string.weight_removed
        WeightEvent.APPROVED -> R.string.weight_approved
        WeightEvent.REFUSED -> R.string.weight_marked_wrong
        WeightEvent.CORRECTED_OR_RESTORED -> R.string.weight_changed
    }

@Composable
private fun beforeSetting(change: PlanChange.BySetting): String {
    val before = change.before
    return when {
        before == null && change.isKeptByLater -> stringResource(R.string.no_amounts_before_change)
        before == null -> stringResource(R.string.no_amounts_without_change)
        change.isKeptByLater -> stringResource(R.string.per_day_before_change, foods(before))
        else -> stringResource(R.string.per_day_without_change, foods(before))
    }
}

@Composable
private fun withUsedBefore(change: PlanChange.ByWeight): String {
    val used = change.usedBefore.grams ?: return stringResource(R.string.no_weight_used_before)
    val before = change.before ?: return stringResource(R.string.no_amounts_with_weight_before, kilos(used))
    return stringResource(R.string.per_day_with_weight_before, kilos(used), foods(before))
}

@Composable
private fun BeforeAndAfter(
    before: String,
    after: List<ServedFood>?,
) {
    Text(before)
    Text(
        if (after == null) {
            stringResource(R.string.no_amounts)
        } else {
            stringResource(R.string.per_day_before, foods(after))
        },
    )
}

@Composable
private fun foods(foods: List<ServedFood>): String = foods.map { grams(it) }.joinToString()

@Composable
internal fun TurnedOne(
    dog: Dog,
    onOpen: () -> Unit,
) = Notice(stringResource(R.string.has_turned_one, dog.name)) {
    Text(stringResource(R.string.can_be_adult))
    LogreButton(stringResource(R.string.see_adult), onOpen)
}

/** The weight and the growth are shown beside the suggestion, because a dog that eats less may be ill. */
@Composable
internal fun EatsLess(
    shown: ShownDay,
    appetite: PoorAppetite,
    actions: TodayActions,
) = Notice(stringResource(R.string.eats_less), MessageKind.YELLOW) {
    val record = shown.record
    val proposed = appetite.proposed
    Text(stringResource(R.string.eats_less_days, appetite.poorDays, appetite.countedDays, appetite.leftPercent))
    record.newestWeight?.let { weight ->
        val weighedOn = weight.measuredAt.atZone(record.householdZone).toLocalDate()
        Text(stringResource(R.string.eats_less_weight, kilos(weight.grams), day(weighedOn)))
    }
    when (val stage = record.lifeStage) {
        is LifeStage.Adult -> Text(stringResource(R.string.eats_less_target, kilos(stage.targetGrams)))
        else -> record.expectedOn(shown.date)?.let { Text(stringResource(R.string.eats_less_expected, kilos(it))) }
    }
    Text(stringResource(R.string.eats_less_ill))
    if (proposed == null) {
        Text(stringResource(R.string.eats_less_no_proposal))
        for (reason in appetite.reasons) Text(stringResource(reason.text()))
    } else {
        Text(stringResource(R.string.eats_less_proposal, amount(proposed)))
        Preview(Now(record, shown.date)) { it.with(proposed) }
    }

    fun answer(accept: Boolean) = actions.answer(record.dog.id, appetite, accept)
    ButtonRow {
        if (proposed != null) LogreButton(stringResource(R.string.use_proposal), { answer(true) }, isOnColour = true)
        LogreButton(
            stringResource(R.string.keep_amount),
            { answer(false) },
            kind = ButtonKind.TEXT,
            isOnColour = true,
        )
    }
}

private fun NoLessFood.text() =
    when (this) {
        NoLessFood.TOO_MUCH_LEFT -> R.string.no_less_too_much_left
        NoLessFood.LOST_WEIGHT -> R.string.no_less_lost_weight
        NoLessFood.BEHIND_IN_GROWTH -> R.string.no_less_behind
        NoLessFood.NO_GROWTH_CURVE -> R.string.no_less_no_curve
        NoLessFood.BELOW_TARGET -> R.string.no_less_below_target
        NoLessFood.WEIGHT_WAITS -> R.string.no_less_weight_waits
        NoLessFood.NEW_WEIGHT_NEEDED -> R.string.no_less_new_weight
        NoLessFood.NOTHING_TO_COMPARE_WITH -> R.string.no_less_nothing_to_compare
        NoLessFood.FAR_ABOVE -> R.string.no_less_far_above
        NoLessFood.AT_THE_LIMIT -> R.string.no_less_limit
        NoLessFood.FOOD_CHANGED_LATELY -> R.string.no_less_food_changed
        NoLessFood.TREATS_CHANGED_LATELY -> R.string.no_less_treats_changed
    }

/** What somebody has to answer, also when the plan still holds. */
@Composable
internal fun Questions(
    state: TodayPage,
    shown: ShownDay,
    messages: Messages,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
) {
    val dog = shown.record.dog
    messages.weightQuestion?.let { asked ->
        val help = if (messages.isWeightNeeded) stringResource(R.string.no_amounts_before_answer) else null
        WeightQuestionMessage(asked, { actions.answer(dog.id, asked, it) }, help) {
            LogreButton(stringResource(R.string.open_dog, dog.name), { onDogs(dog.id) }, kind = ButtonKind.TEXT)
        }
    }
    if (messages.reasons.isNotEmpty()) {
        Notice(stringResource(R.string.no_amounts), MessageKind.RED) {
            WhyNoAmounts(messages.reasons, state.current)
            OpenDog(dog, onDogs)
        }
    }
    if (shown.asksAboutAdultWeight) {
        Notice(stringResource(R.string.adult_weight_question), MessageKind.YELLOW) {
            Text(stringResource(R.string.check_adult_weight))
            OpenDog(dog, onDogs, isOnColour = true)
        }
    }
}
