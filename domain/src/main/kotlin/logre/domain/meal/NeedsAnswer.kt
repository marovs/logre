package logre.domain.meal

import logre.domain.dog.DogRecord
import logre.domain.dog.weightQuestion
import java.time.LocalDate

/** What somebody has to answer about a dog, the most urgent first. */
enum class NeedsAnswer { FED_TWICE, WEIGHT }

/** [logged] is everything from the last days. An empty answer only says that nothing is known, not that all is well. */
fun DogRecord.needsAnswer(
    today: LocalDate,
    logged: List<Meal>,
): Set<NeedsAnswer> =
    buildSet {
        if (logged.any { it.key.date <= today && it.status is MealStatus.LoggedBySeveral }) add(NeedsAnswer.FED_TWICE)
        if (weightQuestion != null) add(NeedsAnswer.WEIGHT)
    }
