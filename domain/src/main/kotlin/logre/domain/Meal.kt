package logre.domain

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
) : Serializable {
    enum class State { GIVEN, SKIPPED }
}

data class Meal(
    val key: MealKey,
    val entries: List<MealEntry> = emptyList(),
    val hasUnreadable: Boolean = false,
) : Serializable {
    val status: MealStatus
        get() {
            if (hasUnreadable) return MealStatus.Unreadable
            val current = entries.filterNot { it.deleted }.sortedWith(compareBy({ it.at }, { it.by }))
            return when (current.size) {
                0 -> MealStatus.NotLogged
                1 -> MealStatus.Logged(current.single())
                else -> MealStatus.LoggedBySeveral(current)
            }
        }
}

sealed interface MealStatus {
    data object NotLogged : MealStatus

    data object Unreadable : MealStatus

    data class Logged(
        val entry: MealEntry,
    ) : MealStatus

    data class LoggedBySeveral(
        val entries: List<MealEntry>,
    ) : MealStatus
}
