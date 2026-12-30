package logre.app

import java.io.Serializable

/** What the bar at the bottom shows, in its order. */
internal enum class Part { TODAY, DOG, HOUSEHOLD }

internal enum class Page { TODAY, DOG, WEIGHT, BODY, FOOD, HOUSEHOLD }

/** Where the person is. [inDog] is the page that is open in the dog, and [foodFrom] the part that food was opened from. */
internal data class Place(
    val part: Part = Part.TODAY,
    val inDog: Page = Page.DOG,
    val foodFrom: Part = Part.DOG,
) : Serializable {
    val page: Page
        get() =
            when (part) {
                Part.TODAY -> Page.TODAY
                Part.DOG -> inDog
                Part.HOUSEHOLD -> Page.HOUSEHOLD
            }

    /** A tap in the bar. The part is as it was left, but a tap on the one that is shown goes to its first page. */
    fun choose(chosen: Part) =
        if (chosen != part) {
            Place(chosen, inDog)
        } else if (part == Part.DOG) {
            Place(part)
        } else {
            this
        }

    fun openWeight() = Place(Part.DOG, Page.WEIGHT)

    fun openBody() = Place(Part.DOG, Page.BODY)

    fun openFood() = Place(Part.DOG, Page.FOOD, foodFrom = part)

    fun closeInDog() = Place(part)

    fun back() =
        when (page) {
            Page.WEIGHT, Page.BODY -> Place(Part.DOG)
            Page.FOOD -> Place(foodFrom)
            else -> copy(part = Part.TODAY)
        }
}
