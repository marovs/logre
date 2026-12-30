package logre.domain.food

import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.Setting
import logre.domain.dog.newestFoodMix
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A change from one food to another that isn't over, as it is on one day. */
data class OngoingChange(
    val fromId: String,
    val toId: String,
    /** How much the new food gives of what the old one gave before. */
    val percent: Double,
    val step: Step,
) {
    sealed interface Step {
        /** The dog gets only the old food until then. */
        data class Starts(
            val on: LocalDate,
            val days: Int,
        ) : Step

        data class Day(
            val day: Int,
            val of: Int,
        ) : Step

        /** Continued after a pause, or with another number of days. */
        data class DaysLeft(
            val days: Int,
        ) : Step

        data object Paused : Step
    }
}

private fun FoodChange.stepOn(date: LocalDate): OngoingChange.Step? =
    when (this) {
        is FoodChange.Paused -> OngoingChange.Step.Paused.takeUnless { isDoneOn(date) }
        is FoodChange.Running ->
            when {
                date > lastDay || fromPercent == 100 -> null
                fromPercent > 0 ->
                    OngoingChange.Step.DaysLeft(
                        ChronoUnit.DAYS
                            .between(date, lastDay)
                            .toInt()
                            .coerceAtMost(days),
                    )
                date < startsOn -> OngoingChange.Step.Starts(startsOn, days)
                else -> OngoingChange.Step.Day(ChronoUnit.DAYS.between(startsOn, date).toInt() + 1, days)
            }
    }

fun FoodMix.changeOn(date: LocalDate): OngoingChange? =
    parts.firstNotNullOfOrNull { part ->
        val change = part.change
        change?.stepOn(date)?.let { OngoingChange(part.foodId, change.toFoodId, change.percentOn(date), it) }
    }

/** The same food from [date] on, without the changes that are done by then. */
fun FoodMix.settledOn(date: LocalDate): FoodMix =
    replacing({ it.change?.isDoneOn(date) == true }) { FoodPart(checkNotNull(it.change).toFoodId, it.percent) }

private fun FoodMix.replacing(
    isMeant: (FoodPart) -> Boolean,
    by: (FoodPart) -> FoodPart,
): FoodMix {
    val replaced = parts.map { if (isMeant(it)) by(it) else it }
    return FoodMix(
        replaced.groupBy { it.foodId to it.change }.map { (_, same) ->
            same.first().copy(percent = same.sumOf { it.percent })
        },
    )
}

/** What a change of plan today is built on. A share that would be rounded up to the whole is done. */
private fun FoodMix.toChange(today: LocalDate): FoodMix =
    settledOn(today).replacing({ it.change?.wholePercentOn(today) == 100 }) {
        FoodPart(checkNotNull(it.change).toFoodId, it.percent)
    }

/** Whether the change is so near its end that nothing is left to pause or to spread over other days. */
fun DogRecord.isChangeNearlyDone(today: LocalDate): Boolean =
    foodMix?.changeOn(today) != null && foodMix.toChange(today).changeOn(today) == null

/**
 * Holds today's shares, in whole percent. Null when there is nothing to hold, because the dog gets only one of the
 * foods, or almost only the new one.
 */
fun DogRecord.pausedChange(today: LocalDate): FoodMix? {
    val mix = foodMix?.takeUnless { isChangeNearlyDone(today) }?.settledOn(today) ?: return null
    val paused =
        mix.replacing({ it.change is FoodChange.Running && it.change.percentOn(today) > 0 }) { part ->
            val change = checkNotNull(part.change)
            part.copy(change = FoodChange.Paused(change.toFoodId, change.wholePercentOn(today)))
        }
    return paused.takeIf { it != mix }
}

/** The same change over another number of [days]. Today's share is held in whole percent, and tomorrow is a new step. */
internal fun FoodMix.continued(
    days: Int,
    today: LocalDate,
): FoodMix =
    toChange(today).replacing({ it.change != null }) { part ->
        val change = checkNotNull(part.change)
        val tomorrow = today.plusDays(1)
        val startsOn = (change as? FoodChange.Running)?.startsOn?.coerceAtLeast(tomorrow) ?: tomorrow
        part.copy(change = FoodChange.Running(change.toFoodId, startsOn, days, change.wholePercentOn(today)))
    }

enum class StopAt { OLD_FOOD, NEW_FOOD }

internal fun FoodMix.stopped(
    at: StopAt,
    today: LocalDate,
): FoodMix =
    replacing({ it.change?.stepOn(today) != null }) { part ->
        val foodId = if (at == StopAt.OLD_FOOD) part.foodId else checkNotNull(part.change).toFoodId
        FoodPart(foodId, part.percent)
    }

/** A change that hasn't begun is taken off the plan. The food stays as it is. */
fun DogRecord.cancelledChange(today: LocalDate): FoodMix? =
    foodMix?.takeIf { it.changeOn(today)?.step is OngoingChange.Step.Starts }?.stopped(StopAt.OLD_FOOD, today)

/** The food change on its way that [setting] put an end to, by a stop or by saving something else. */
fun DogRecord.changeEndedBy(setting: Setting): OngoingChange? {
    val mix = setting.value as? FoodMix ?: return null
    val date = setting.createdAt.atZone(householdZone).toLocalDate()
    val before = settings.justBefore(setting.createdAt).newestFoodMix()?.changeOn(date) ?: return null
    val after = mix.changeOn(date)
    return before.takeUnless { it.fromId == after?.fromId && it.toId == after.toId }
}

/** The days that are left. After a pause it is as many as with the pace from before it. Null when nobody knows. */
fun DogRecord.changeDaysLeft(today: LocalDate): Int? {
    val ongoing = foodMix?.changeOn(today) ?: return null
    return when (val step = ongoing.step) {
        is OngoingChange.Step.Starts -> step.days
        is OngoingChange.Step.Day -> step.of - step.day
        is OngoingChange.Step.DaysLeft -> step.days
        OngoingChange.Step.Paused -> daysAtTheOldPace(ongoing)
    }
}

private fun DogRecord.daysAtTheOldPace(ongoing: OngoingChange): Int? {
    val before =
        settings
            .sortedWith(compareByDescending<Setting> { it.effectiveFrom }.thenByDescending { it.createdAt })
            .flatMap { (it.value as? FoodMix)?.parts.orEmpty() }
            .filter { it.foodId == ongoing.fromId }
            .firstNotNullOfOrNull { part ->
                (part.change as? FoodChange.Running)?.takeIf { it.toFoodId == ongoing.toId }
            }?.takeIf { it.fromPercent < 100 } ?: return null
    return Math.ceilDiv((100 - ongoing.percent.toInt()) * before.days, 100 - before.fromPercent)
}

/** The food of one day of a change. */
data class FoodOfDay(
    val date: LocalDate,
    /** Null when nothing can be calculated. */
    val foods: List<ServedFood>?,
) : Serializable

/** From [today] until only the new food is left. With the weight as it is now. */
fun DogRecord.foodDayByDay(today: LocalDate): List<FoodOfDay> {
    val last = foodMix?.lastDay?.takeIf { it > today } ?: today
    return (0..ChronoUnit.DAYS.between(today, last)).map { today.plusDays(it) }.map { FoodOfDay(it, foodOn(it).foods) }
}

private val FoodMix.lastDay get() = parts.mapNotNull { (it.change as? FoodChange.Running)?.lastDay }.maxOrNull()

/** Whether both mixes give the same shares on every day after [today]. */
internal fun FoodMix.isAlikeAfter(
    today: LocalDate,
    other: FoodMix,
): Boolean {
    val last = listOfNotNull(lastDay, other.lastDay, today.plusDays(1)).max()
    return (1..ChronoUnit.DAYS.between(today, last)).map { today.plusDays(it) }.all {
        percentPerFood(it) == other.percentPerFood(it)
    }
}

/** Whether the dog got other shares of the foods that day than the day before. */
internal fun DogRecord.sharesChangedOn(date: LocalDate): Boolean {
    val begins = date.atStartOfDay(householdZone).toInstant()
    val ends = date.plusDays(1).atStartOfDay(householdZone).toInstant()
    val mixes = settings.filter { it.value is FoodMix }

    fun sharesBefore(
        moment: Instant,
        on: LocalDate,
    ) = mixes.justBefore(moment).newestFoodMix()?.percentPerFood(on)

    val before = sharesBefore(begins, date.minusDays(1)) ?: return false
    val changes = mixes.flatMap { listOf(it.createdAt, it.updatedAt) }.filter { it > begins && it < ends }
    return (changes + begins + ends).any { sharesBefore(it, date) != before }
}
