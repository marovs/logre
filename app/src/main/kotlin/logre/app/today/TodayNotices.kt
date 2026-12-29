package logre.app.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.food.Now
import logre.app.food.Preview
import logre.app.ui.amount
import logre.app.ui.day
import logre.app.ui.grams
import logre.app.ui.kilos
import logre.app.ui.mealName
import logre.app.ui.time
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.Dog
import logre.domain.dog.FoodMix
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.TreatShare
import logre.domain.dog.expectedOn
import logre.domain.dog.newestWeight
import logre.domain.dog.question
import logre.domain.food.DayPlan
import logre.domain.food.NotCalculatedReason
import logre.domain.food.PlanChange
import logre.domain.food.WeightEvent
import logre.domain.food.undo
import logre.domain.food.with
import logre.domain.meal.NoLessFood
import logre.domain.meal.PoorAppetite
import logre.domain.meal.ServedFood
import logre.domain.meal.served

@Composable
private fun Notice(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = OutlinedCard(Modifier.fillMaxWidth().ignoresTapsForOthers()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
internal fun Changes(
    state: TodayState.Ready,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Change(
    state: TodayState.Ready,
    shown: ShownDay,
    change: PlanChange,
    actions: TodayActions,
    onDogs: (String?) -> Unit,
) {
    val dog = shown.record.dog
    val title =
        when (change) {
            is PlanChange.MealsTomorrow -> R.string.meals_changed
            is PlanChange.WeightChanged -> R.string.a_weight_changed
            is PlanChange.SettingChanged -> R.string.a_setting_changed
            is PlanChange.BySetting -> if (change.isFoodChanged) R.string.food_changed else R.string.a_setting_changed
            else -> R.string.food_changed
        }
    Notice(stringResource(title)) {
        val isUndone: Boolean
        var canUndo = true
        when (change) {
            is PlanChange.BySetting -> {
                isUndone = change.setting.deletedAt != null
                canUndo = shown.record.undo(change, shown.date, change.at) != null
                Text(described(change.setting))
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
            is PlanChange.ByWeight -> {
                isUndone = change.event == WeightEvent.DELETED
                canUndo = shown.record.undo(change) != null
                Text(stringResource(change.event.text(), kilos(change.weight.grams)))
                BeforeAndAfter(withUsedBefore(change), change.after)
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
                Text(described(change.setting))
                Text(stringResource(R.string.food_before_unknown))
                if (shown.plan is DayPlan.Calculated) Text(stringResource(R.string.check_amounts))
            }
            is PlanChange.FoodCorrected -> {
                isUndone = false
                canUndo = false
                Text(stringResource(R.string.food_corrected, change.food.name))
            }
        }
        change.by?.let { Small(stringResource(R.string.changed_by, person(state, it))) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canUndo) {
                OutlinedButton(onClick = { actions.undo(dog.id, change) }) {
                    Text(stringResource(if (isUndone) R.string.restore else R.string.undo))
                }
            } else if (change !is PlanChange.FoodCorrected) {
                OpenDog(dog, onDogs)
            }
            TextButton(onClick = { actions.close(change) }) { Text(stringResource(R.string.close)) }
        }
    }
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
internal fun described(setting: Setting): String {
    val text =
        when (val value = setting.value) {
            is Amount -> amount(value)
            is FoodMix -> stringResource(R.string.change_shares_of)
            LifeStage.Puppy -> stringResource(R.string.change_puppy)
            is LifeStage.Adult -> stringResource(R.string.change_adult, kilos(value.targetGrams))
            is AdultWeight -> stringResource(R.string.change_adult_weight, kilos(value))
            is TreatShare -> stringResource(R.string.change_treats, value.percent)
            is MealSlots -> stringResource(R.string.meals)
        }
    return if (setting.deletedAt == null) text else stringResource(R.string.undone_change, text)
}

@Composable
internal fun TurnedOne(
    dog: Dog,
    onOpen: () -> Unit,
) = Notice(stringResource(R.string.has_turned_one, dog.name)) {
    Text(stringResource(R.string.can_be_adult))
    Button(onClick = onOpen) { Text(stringResource(R.string.see_adult)) }
}

/** The weight and the growth are shown beside the suggestion, because a dog that eats less may be ill. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EatsLess(
    shown: ShownDay,
    appetite: PoorAppetite,
    actions: TodayActions,
) = Notice(stringResource(R.string.eats_less)) {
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
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (proposed != null) {
            OutlinedButton(onClick = { actions.answer(record.dog.id, appetite, accept = true) }) {
                Text(stringResource(R.string.use_proposal))
            }
        }
        TextButton(onClick = { actions.answer(record.dog.id, appetite, accept = false) }) {
            Text(stringResource(R.string.keep_amount))
        }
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
    }

/** What somebody has to answer, also when the plan still holds. The [reasons] have already been shown. */
@Composable
internal fun Questions(
    shown: ShownDay,
    reasons: Set<NotCalculatedReason>,
    onDogs: (String?) -> Unit,
) {
    val asksAboutWeight = shown.record.review?.question != null
    if (asksAboutWeight && NotCalculatedReason.WEIGHT_NEEDS_DECISION !in reasons) {
        Text(stringResource(R.string.stopped_weight_question), color = MaterialTheme.colorScheme.error)
    }
    if (shown.asksAboutAdultWeight) Text(stringResource(R.string.check_adult_weight))
    if (reasons.isNotEmpty() || asksAboutWeight || shown.asksAboutAdultWeight) OpenDog(shown.record.dog, onDogs)
}
