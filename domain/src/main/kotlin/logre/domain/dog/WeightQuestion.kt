package logre.domain.dog

import java.io.Serializable

/** What a person is asked about a weight, with every figure they are shown. An answer counts only for these. */
data class WeightQuestion(
    val weightId: String,
    val grams: Int,
    val inUseGrams: Int?,
    val outcome: WeightOutcome,
) : Serializable

val DogRecord.weightQuestion: WeightQuestion?
    get() = review?.run { question?.let { WeightQuestion(it.weight.id, it.weight.grams, inUse?.grams, it.outcome) } }

/** What the app would ask about the [weight] if the answer about it were taken back. */
fun DogRecord.questionWithoutAnswer(weight: Weight): WeightQuestion? {
    val change = changeWeight(weight.copy(decision = null)) ?: return null
    return with(change).weightQuestion?.takeIf { it.weightId == weight.id }
}

/**
 * The [question] answered, or null when it is no longer the one to ask, or its figures have changed. This is the record
 * with what is on its way from this phone, and [stored] is without. An own answer that is on its way can be replaced by
 * another. Somebody else's can't.
 */
fun DogRecord.answer(
    question: WeightQuestion,
    use: Boolean,
    stored: DogRecord,
): WeightChange? {
    val weight = weights.find { it.id == question.weightId } ?: return null
    val unanswered = copy(weights = weights.map { if (it.id == weight.id) it.copy(decision = null) else it })
    if (stored.weightQuestion != question || unanswered.weightQuestion != question) return null
    return changeWeight(weight.decided(use))
}

/** Whether [by] has just given this answer, such as with the first of two quick taps. Then there is nothing to tell. */
fun DogRecord.isAnswered(
    question: WeightQuestion,
    use: Boolean,
    by: String,
): Boolean {
    val weight = weights.find { it.id == question.weightId } ?: return false
    val isByThem = weight.changedBy == by && weight.decidedAt == weight.changedAt
    return isByThem && weight.grams == question.grams && weight.use == use
}
