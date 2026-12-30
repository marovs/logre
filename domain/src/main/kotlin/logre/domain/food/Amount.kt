package logre.domain.food

import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.dog.FoodMix
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import java.io.Serializable
import java.time.LocalDate
import kotlin.math.abs

const val UNUSUAL_AMOUNT_PERCENT = 30

/** Far from the estimate, or without an estimate to compare with. Then a person has to say that it is meant. */
fun Amount.isUnusual(estimate: Estimate): Boolean =
    when (this) {
        is Amount.Calculated -> abs(percent) > UNUSUAL_AMOUNT_PERCENT
        is Amount.Pinned ->
            estimate !is Estimate.Calculated ||
                abs(dailyKcal - estimate.kcal) * 100 > estimate.kcal * UNUSUAL_AMOUNT_PERCENT
    }

enum class AmountKind { AS_CALCULATED, LESS, MORE, PINNED }

/** The estimate that a person was shown when they said that an unusual amount is meant. Null if there was none. */
data class AmountConfirmation(
    val estimateKcal: Double?,
) : Serializable

fun confirmation(estimate: Estimate) = AmountConfirmation((estimate as? Estimate.Calculated)?.kcal)

/** What a person has typed about the amount, before any of it is checked. */
data class AmountDraft(
    val kind: AmountKind,
    val number: String = "",
    /** Counts only while the estimate is the same. */
    val confirmation: AmountConfirmation? = null,
) : Draft {
    override val entered get() = copy(number = number.trim(), confirmation = null)
}

enum class AmountProblem { NUMBER, TOO_LITTLE_FOOD, UNUSUAL }

private fun AmountDraft.amount(): Amount? {
    val typed = parseWhole(number)
    return when (kind) {
        AmountKind.AS_CALCULATED -> Amount.Calculated(0)
        AmountKind.LESS -> typed?.takeIf { it in 1..90 }?.let { Amount.Calculated(-it) }
        AmountKind.MORE -> typed?.takeIf { it in 1..200 }?.let { Amount.Calculated(it) }
        AmountKind.PINNED -> typed?.takeIf { it in 1..10_000 }?.let { Amount.Pinned(it) }
    }
}

fun AmountDraft.problem(
    record: DogRecord,
    today: LocalDate,
): AmountProblem? {
    val amount = amount() ?: return AmountProblem.NUMBER
    val plan = record.with(amount).plan(today)
    return when {
        record.with(amount).hasTooLittleFood(today) -> AmountProblem.TOO_LITTLE_FOOD
        confirmation != confirmation(plan.estimate) && amount.isUnusual(plan.estimate) -> AmountProblem.UNUSUAL
        else -> null
    }
}

/** Tomorrow too, because that is when new meals begin. */
internal fun DogRecord.hasTooLittleFood(today: LocalDate): Boolean =
    listOf(today, today.plusDays(1)).any { date ->
        (plan(date) as? DayPlan.NotCalculated)?.reasons.orEmpty().contains(NotCalculatedReason.TOO_LITTLE_FOOD)
    }

fun AmountDraft.check(
    record: DogRecord,
    today: LocalDate,
): Amount? = if (problem(record, today) == null) amount() else null

/** What the typed amount would lead to, also while the app still asks about it. */
fun AmountDraft.preview(record: DogRecord): DogRecord? = amount()?.let { record.with(it) }

fun Amount.toDraft(): AmountDraft =
    when (this) {
        is Amount.Pinned -> AmountDraft(AmountKind.PINNED, dailyKcal.toString())
        is Amount.Calculated ->
            when {
                percent == 0 -> AmountDraft(AmountKind.AS_CALCULATED)
                percent < 0 -> AmountDraft(AmountKind.LESS, (-percent).toString())
                else -> AmountDraft(AmountKind.MORE, percent.toString())
            }
    }

/** The record as it would be with this setting instead of the one in force. Only for showing what a change does. */
fun DogRecord.with(value: SettingValue): DogRecord {
    val others = settings.filterNot { it.value.kind == value.kind }
    return copy(settings = others + Setting(PREVIEW_ID, value, dog.createdAt, dog.createdAt))
}

private const val PREVIEW_ID = "preview"

internal val SettingValue.kind
    get() =
        when (this) {
            is AdultWeight -> 0
            is LifeStage -> 1
            is Amount -> 2
            is FoodMix -> 3
            is MealSlots -> 4
            is TreatShare -> 5
        }
