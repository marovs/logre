package logre.app

import java.io.Serializable

/** What the bar at the bottom shows, in its order. */
internal enum class Part { TODAY, DOG, HOUSEHOLD }

internal enum class Page { TODAY, DOG, FOOD, HOUSEHOLD }

/** Where the person is. [foodFrom] is the part that food and meals was opened from, and null while it is closed. */
internal data class Place(
    val part: Part = Part.TODAY,
    val foodFrom: Part? = null,
) : Serializable {
    val page: Page
        get() =
            when (part) {
                Part.TODAY -> Page.TODAY
                Part.DOG -> if (foodFrom == null) Page.DOG else Page.FOOD
                Part.HOUSEHOLD -> Page.HOUSEHOLD
            }

    /** A tap in the bar. The part is as it was left, but a tap on the one that is shown goes to its first page. */
    fun choose(chosen: Part) = Place(chosen, foodFrom?.takeIf { chosen != part || part != Part.DOG }?.let { Part.DOG })

    fun openFood() = Place(Part.DOG, foodFrom = part)

    fun closeFood() = copy(foodFrom = null)

    fun back() = if (page == Page.FOOD) Place(foodFrom ?: Part.DOG) else copy(part = Part.TODAY)
}
