package logre.domain.food

import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.dog.TreatShare
import java.time.LocalDate

/** A larger share takes so much from the meals that a person has to say that it is meant. */
const val USUAL_TREAT_PERCENT = 10

private val PERCENT = 0..50

data class TreatShareDraft(
    val percent: String,
    /** The share that the person has said is meant. */
    val confirmed: Int? = null,
) : Draft {
    override val entered get() = copy(percent = percent.trim(), confirmed = null)
}

enum class TreatShareProblem { NUMBER, TOO_LITTLE_FOOD, LARGE }

fun TreatShare.toDraft() = TreatShareDraft(percent.toString())

private fun TreatShareDraft.share(): TreatShare? = parseWhole(percent)?.takeIf { it in PERCENT }?.let { TreatShare(it) }

fun TreatShareDraft.problem(
    record: DogRecord,
    today: LocalDate,
): TreatShareProblem? {
    val share = share() ?: return TreatShareProblem.NUMBER
    val plan = record.with(share).plan(today)
    return when {
        plan is DayPlan.NotCalculated && NotCalculatedReason.TOO_LITTLE_FOOD in plan.reasons ->
            TreatShareProblem.TOO_LITTLE_FOOD
        share.percent > USUAL_TREAT_PERCENT && confirmed != share.percent -> TreatShareProblem.LARGE
        else -> null
    }
}

fun TreatShareDraft.check(
    record: DogRecord,
    today: LocalDate,
): TreatShare? = if (problem(record, today) == null) share() else null

/** What the typed share would lead to, also while the app still asks about it. */
fun TreatShareDraft.preview(record: DogRecord): DogRecord? = share()?.let { record.with(it) }
