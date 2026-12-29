package logre.domain.meal

import logre.domain.dog.DogRecord
import java.io.Serializable

/** What the logs say about when the dog last got a meal. */
data class LastFed(
    /** Empty when no log tells, and several while nobody has answered whether it was the same meal. Earliest first. */
    val possible: List<MealEntry>,
    /** A meal that can't be read may have been given after these. */
    val mayBeLater: Boolean,
) : Serializable {
    /** The log that counts. Null when the logs don't say which one it is. */
    val entry: MealEntry? get() = possible.singleOrNull()
}

private val latest = compareBy<MealEntry>({ it.at }, { it.loggedAt }, { it.key })

fun DogRecord.lastFed(logged: List<Meal>): LastFed {
    val statuses = logged.map { it.status }
    val certain = statuses.mapNotNull { it.lastGiven() }.maxWithOrNull(latest)
    val ifFedTwice =
        statuses
            .filterIsInstance<MealStatus.LoggedBySeveral>()
            .map { it.entries.last() }
            .filter { certain == null || it.at >= certain.at }
    return LastFed(
        possible = (listOfNotNull(certain) + ifFedTwice).sortedWith(latest),
        mayBeLater =
            logged.any {
                it.status == MealStatus.Unreadable &&
                    (certain == null || nightAfter(it.key.date, householdZone) > certain.at)
            },
    )
}

/** Without an answer it is the earliest log, which counts whatever the answer turns out to be. */
private fun MealStatus.lastGiven(): MealEntry? =
    when (this) {
        MealStatus.NotLogged, MealStatus.Unreadable -> null
        is MealStatus.Logged -> entry.takeIf { it.state == MealEntry.State.GIVEN }
        is MealStatus.LoggedBySeveral -> entries.first()
        is MealStatus.GivenTwice -> entries.last()
    }
