package logre.domain

import java.time.Instant

data class MealEntry(
    val by: String,
    val doneBy: String,
    val state: State,
    val at: Instant,
    val deleted: Boolean = false,
) {
    enum class State { GIVEN, SKIPPED }
}

data class Meal(
    val key: MealKey,
    val entries: List<MealEntry> = emptyList(),
    val hasUnreadable: Boolean = false,
) {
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
