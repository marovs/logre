package logre.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.TreatShare
import logre.domain.food.DayPlan
import logre.domain.food.Estimate
import logre.domain.food.NotCalculatedReason
import logre.domain.food.OngoingChange
import logre.domain.food.changeEndedBy
import logre.domain.food.changeOn
import logre.domain.food.served
import java.time.LocalDate

/** What this phone hasn't read may be on the server, so nobody is told to enter it again. */
private val mayBeOnTheServer =
    setOf(
        NotCalculatedReason.ADULT_WEIGHT_MISSING,
        NotCalculatedReason.LIFE_STAGE_MISSING,
        NotCalculatedReason.FOOD_MIX_MISSING,
        NotCalculatedReason.MEAL_SLOTS_MISSING,
        NotCalculatedReason.WEIGHT_MISSING,
        NotCalculatedReason.FOOD_MISSING,
    )

@Composable
internal fun NotCalculated(
    reasons: Set<NotCalculatedReason>,
    isCurrent: Boolean,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.no_amounts), style = MaterialTheme.typography.titleMedium)
    WhyNoAmounts(reasons, isCurrent)
}

@Composable
internal fun WhyNoAmounts(
    reasons: Set<NotCalculatedReason>,
    isCurrent: Boolean,
) {
    val certain = if (isCurrent) reasons else reasons - mayBeOnTheServer
    if (certain.size < reasons.size) Text(stringResource(R.string.dog_not_here))
    for (reason in certain) Text(stringResource(reason.text()))
}

@StringRes
private fun NotCalculatedReason.text(): Int =
    when (this) {
        NotCalculatedReason.UNDER_EIGHT_WEEKS -> R.string.stopped_too_young
        NotCalculatedReason.ADULT_WEIGHT_MISSING -> R.string.settings_missing
        NotCalculatedReason.LIFE_STAGE_MISSING -> R.string.stopped_no_stage
        NotCalculatedReason.FOOD_MIX_MISSING -> R.string.stopped_no_food
        NotCalculatedReason.MEAL_SLOTS_MISSING -> R.string.stopped_no_meals
        NotCalculatedReason.WEIGHT_MISSING -> R.string.stopped_no_weight
        NotCalculatedReason.WEIGHT_NEEDS_DECISION -> R.string.stopped_weight_question
        NotCalculatedReason.ABOVE_ADULT_WEIGHT -> R.string.stopped_above_adult_weight
        NotCalculatedReason.ADULT_RANGE_TOO_WIDE -> R.string.stopped_range_too_wide
        NotCalculatedReason.FOOD_MIX_INVALID -> R.string.stopped_shares
        NotCalculatedReason.FOOD_MISSING -> R.string.stopped_food_deleted
        NotCalculatedReason.MEAL_SLOTS_INVALID -> R.string.stopped_meals
        NotCalculatedReason.TOO_LITTLE_FOOD -> R.string.stopped_too_little
        NotCalculatedReason.UNREADABLE -> R.string.dog_incomplete
    }

/** The day's food, such as "92 g A, 166 g B (497 kcal)". Null when nothing is calculated. */
@Composable
internal fun perDay(
    record: DogRecord,
    date: LocalDate,
): String? {
    val plan = record.plan(date) as? DayPlan.Calculated ?: return null
    val foods = record.served(plan.foods).map { grams(it) }
    val inMeals = kcal(plan.dailyKcal - plan.treatKcal)
    if (plan.treatKcal == 0.0) return stringResource(R.string.foods_and_kcal, foods.joinToString(), inMeals)
    return stringResource(R.string.foods_kcal_and_treats, foods.joinToString(), inMeals, kcal(plan.treatKcal))
}

@Composable
internal fun treatShare(share: TreatShare): String =
    if (share.percent == 0) {
        stringResource(R.string.nothing_set_aside)
    } else {
        stringResource(R.string.change_treats, share.percent)
    }

@Composable
internal fun amount(amount: Amount): String =
    when (amount) {
        is Amount.Pinned -> stringResource(R.string.amount_pinned_at, amount.dailyKcal)
        is Amount.Calculated ->
            when {
                amount.percent == 0 -> stringResource(R.string.amount_as_calculated)
                amount.percent < 0 -> stringResource(R.string.amount_percent_less, -amount.percent)
                else -> stringResource(R.string.amount_percent_more, amount.percent)
            }
    }

@Composable
internal fun WhyThisMuch(
    record: DogRecord,
    plan: DayPlan.Calculated,
    today: LocalDate,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.why_this_much)
    val close = { isOpen = false }
    CardTextButton(title, { isOpen = true })
    if (isOpen) {
        LogreDialog(title, close, confirm = { DialogButton(stringResource(R.string.close), close) }) {
            for (line in reasons(record, plan, today)) Text(line)
        }
    }
}

@Composable
private fun reasons(
    record: DogRecord,
    plan: DayPlan.Calculated,
    today: LocalDate,
): List<String> =
    buildList {
        val stage = plan.settings.lifeStage
        val weight = plan.weights?.inUse
        val adultWeight = plan.settings.adultWeight
        if (stage is LifeStage.Adult) {
            add(stringResource(R.string.why_adult, kilos(stage.targetGrams), stringResource(stage.activity.label())))
        } else if (weight != null && adultWeight != null) {
            val weighedOn = weight.measuredAt.atZone(record.householdZone).toLocalDate()
            add(stringResource(R.string.why_puppy, kilos(weight.grams), day(weighedOn), kilos(adultWeight)))
        }
        when (val estimate = plan.estimate) {
            is Estimate.NotCalculated -> add(stringResource(R.string.why_no_estimate))
            is Estimate.Calculated -> {
                add(stringResource(R.string.why_estimate, kcal(estimate.kcal)))
                val (low, high) = estimate.range.start to estimate.range.endInclusive
                if (low < high) add(stringResource(R.string.why_range, kcal(low), kcal(high)))
            }
        }
        when (val amount = plan.settings.amount) {
            Amount.Calculated(0) -> Unit
            is Amount.Calculated -> add(stringResource(R.string.why_amount, amount(amount), kcal(plan.dailyKcal)))
            is Amount.Pinned -> add(stringResource(R.string.why_pinned, amount.dailyKcal))
        }
        if (plan.treatKcal > 0) {
            add(stringResource(R.string.why_treats, plan.settings.treatShare.percent, kcal(plan.treatKcal)))
        }
        plan.settings.foodMix?.changeOn(today)?.let { change ->
            add(stringResource(R.string.label_and_value, title(change, record.foods), step(change.step)))
            if (change.percent > 0) add(takenOver(change, record.foods))
        }
        for (food in record.served(plan.foods)) {
            add(stringResource(R.string.why_food, food.name, food.kcalPerKg, food.grams))
        }
        for (slot in plan.settings.mealSlots
            ?.slots
            .orEmpty()) {
            add(stringResource(R.string.why_meal, mealName(slot.name), slot.percent))
        }
        add(stringResource(R.string.why_source))
    }

@Composable
internal fun stage(stage: LifeStage?): String =
    when (stage) {
        null -> stringResource(R.string.not_set)
        LifeStage.Puppy -> stringResource(R.string.fed_as_puppy)
        is LifeStage.Adult ->
            stringResource(R.string.fed_as_adult, kilos(stage.targetGrams), stringResource(stage.activity.label()))
    }

@Composable
internal fun described(
    setting: Setting,
    record: DogRecord,
): String = described(setting, { id -> record.foods.find { it.id == id }?.name }, record.changeEndedBy(setting))

/** [ended] is the food change that the setting put an end to, when that is known. */
@Composable
internal fun described(
    setting: Setting,
    nameOf: (String) -> String?,
    ended: OngoingChange? = null,
): String {
    val text =
        when (val value = setting.value) {
            is Amount -> amount(value)
            is FoodMix -> described(value, nameOf, ended)
            LifeStage.Puppy -> stringResource(R.string.change_puppy)
            is LifeStage.Adult -> stringResource(R.string.change_adult, kilos(value.targetGrams))
            is AdultWeight -> stringResource(R.string.change_adult_weight, kilos(value))
            is TreatShare -> treatShare(value)
            is MealSlots -> stringResource(R.string.meals)
        }
    return if (setting.deletedAt == null) text else stringResource(R.string.undone_change, text)
}
