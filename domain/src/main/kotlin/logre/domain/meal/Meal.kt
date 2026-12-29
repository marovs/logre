package logre.domain.meal

import logre.domain.dog.MealName
import logre.domain.dog.SettingValue
import logre.domain.food.CALCULATOR_VERSION
import java.io.Serializable
import java.time.Instant

/** An amount of a food, with the food's name and energy as they were at that moment. */
data class ServedFood(
    val foodId: String,
    val name: String,
    val grams: Int,
    val kcalPerKg: Int,
) : Serializable

/** What the plan said when the meal was logged, and what it was worked out from. */
data class PlannedServing(
    val foods: List<ServedFood>,
    val slotName: MealName?,
    val dailyKcal: Int,
    val weightGrams: Int?,
    val settings: List<SettingValue>,
    val calculator: Int = CALCULATOR_VERSION,
) : Serializable

data class MealEntry(
    val by: String,
    val doneBy: String,
    val state: State,
    val at: Instant,
    val deleted: Boolean = false,
    val loggedAt: Instant = at,
    /** Empty when nobody knows how much, as in entries from before the app had amounts. */
    val foods: List<ServedFood> = emptyList(),
    val planned: PlannedServing? = null,
    /** Where the entry is stored. Use [by] to find out who wrote it. */
    val key: String = by,
    /** How much of the food the dog ate. Null when nobody noted it, and then all of it counts as eaten. */
    val eatenPercent: Int? = null,
) : Serializable {
    enum class State { GIVEN, SKIPPED }

    init {
        require(eatenPercent == null || eatenPercent in 0..100) { "Invalid part eaten: $eatenPercent%" }
    }

    val covered: Resolution.Covered get() = Resolution.Covered(key, loggedAt)
}

/** Somebody's answer to whether a meal logged by several was one meal. It counts only for the logs it [covers]. */
data class Resolution(
    val answer: Answer,
    val covers: Set<Covered>,
    val by: String,
    val at: Instant,
) : Serializable {
    enum class Answer { SAME, TWICE }

    /** Logging again gives a new time, so that the question comes back. A correction keeps it. */
    data class Covered(
        val key: String,
        val loggedAt: Instant,
    ) : Serializable
}

data class Meal(
    val key: MealKey,
    val entries: List<MealEntry> = emptyList(),
    val hasUnreadable: Boolean = false,
    val resolution: Resolution? = null,
) : Serializable {
    val current: List<MealEntry> get() = entries.filterNot { it.deleted }.sortedWith(compareBy({ it.at }, { it.by }))

    val status: MealStatus
        get() {
            if (hasUnreadable) return MealStatus.Unreadable
            val (given, skipped) = current.partition { it.state == MealEntry.State.GIVEN }
            val answer = resolution?.takeIf { it.covers == given.covered() }?.answer
            return when {
                given.isEmpty() && skipped.isEmpty() -> MealStatus.NotLogged
                given.isEmpty() -> MealStatus.Logged(skipped.first(), skipped.drop(1))
                given.size == 1 || answer == Resolution.Answer.SAME ->
                    MealStatus.Logged(given.first(), given.drop(1) + skipped)
                answer == Resolution.Answer.TWICE -> MealStatus.GivenTwice(given, skipped)
                else -> MealStatus.LoggedBySeveral(given, skipped)
            }
        }
}

private fun List<MealEntry>.covered() = map { it.covered }.toSet()

/** The answer covers the logs the person was shown, not one that arrives while they answer. */
fun MealStatus.LoggedBySeveral.answered(
    answer: Resolution.Answer,
    by: String,
    now: Instant,
): Resolution = Resolution(answer, entries.covered(), by, now)

sealed interface MealStatus {
    data object NotLogged : MealStatus

    data object Unreadable : MealStatus

    /** The meal counts once, as in [entry]. */
    data class Logged(
        val entry: MealEntry,
        val others: List<MealEntry> = emptyList(),
    ) : MealStatus {
        /** The highest when several have noted it. Null when nobody has. */
        val eatenPercent: Int? get() = (others + entry).mapNotNull { it.eatenPercent }.maxOrNull()
    }

    /** Given by several, and nobody has said yet whether it was the same meal. */
    data class LoggedBySeveral(
        val entries: List<MealEntry>,
        val skipped: List<MealEntry> = emptyList(),
    ) : MealStatus

    data class GivenTwice(
        val entries: List<MealEntry>,
        val skipped: List<MealEntry> = emptyList(),
    ) : MealStatus
}
