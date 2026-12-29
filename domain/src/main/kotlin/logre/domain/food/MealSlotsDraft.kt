package logre.domain.food

import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.UsualMeal
import logre.domain.dog.newestMealSlots
import logre.domain.dog.settingsInForce
import java.io.Serializable
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

const val MOST_MEALS = 10
const val LONGEST_MEAL_NAME = 40

data class MealSlotDraft(
    val slotId: String = UUID.randomUUID().toString().replace("-", ""),
    /** Null when the person writes a name instead. */
    val usual: UsualMeal?,
    val own: String = "",
    val time: LocalTime,
    val percent: String = "",
) : Serializable

/** What a person has typed about the day's meals, before any of it is checked. */
data class MealSlotsDraft(
    val slots: List<MealSlotDraft>,
) : Draft {
    override val entered get() =
        MealSlotsDraft(
            slots.map { slot ->
                slot.copy(own = if (slot.usual == null) slot.own.trim() else "", percent = slot.percent.trim())
            },
        )

    /** Null when something typed isn't a whole number. */
    val sum: Int? get() = slots.map { parseWhole(it.percent) ?: return null }.sum()

    private val isShared: Boolean get() = this == sharedEqually()

    fun sharedEqually(): MealSlotsDraft {
        if (slots.isEmpty()) return this
        val left = 100 % slots.size
        return MealSlotsDraft(
            slots.mapIndexed { index, slot ->
                slot.copy(percent = (100 / slots.size + if (index < left) 1 else 0).toString())
            },
        )
    }

    /** Shares that a person has changed are left alone. */
    fun plusMeal(): MealSlotsDraft {
        val unused = UsualMeal.entries.firstOrNull { usual -> slots.none { it.usual == usual } }
        val added = MealSlotsDraft(slots + MealSlotDraft(usual = unused, time = unused.usualTime()))
        return if (isShared) added.sharedEqually() else added
    }

    fun withoutMeal(slotId: String): MealSlotsDraft {
        val left = MealSlotsDraft(slots.filterNot { it.slotId == slotId })
        return if (isShared) left.sharedEqually() else left
    }

    companion object {
        fun threeMeals() =
            MealSlotsDraft(
                listOf(UsualMeal.BREAKFAST, UsualMeal.LUNCH, UsualMeal.DINNER).map {
                    MealSlotDraft(usual = it, time = it.usualTime())
                },
            ).sharedEqually()
    }
}

private fun UsualMeal?.usualTime(): LocalTime =
    when (this) {
        UsualMeal.BREAKFAST -> LocalTime.of(7, 0)
        UsualMeal.LUNCH -> LocalTime.of(12, 0)
        UsualMeal.DINNER -> LocalTime.of(17, 0)
        UsualMeal.SUPPER, null -> LocalTime.of(21, 0)
    }

enum class MealSlotsProblem { NAME, PERCENT, SUM, NUMBER_OF_MEALS }

fun MealSlotDraft.problem(): MealSlotsProblem? =
    when {
        usual == null && (own.isBlank() || own.trim().length > LONGEST_MEAL_NAME) -> MealSlotsProblem.NAME
        parseWhole(percent)?.takeIf { it in 1..100 } == null -> MealSlotsProblem.PERCENT
        else -> null
    }

fun MealSlotsDraft.problem(): MealSlotsProblem? =
    when {
        slots.size !in 1..MOST_MEALS -> MealSlotsProblem.NUMBER_OF_MEALS
        else -> slots.firstNotNullOfOrNull { it.problem() } ?: MealSlotsProblem.SUM.takeIf { sum != 100 }
    }

/** The meals in the order of the day. */
fun MealSlotsDraft.check(): MealSlots? {
    if (problem() != null) return null
    return MealSlots(
        slots.sortedBy { it.time }.map {
            MealSlot(
                slotId = it.slotId,
                percent = parseWhole(it.percent) ?: return null,
                name = it.usual?.let(MealName::Usual) ?: MealName.Own(it.own.trim()),
                time = it.time,
            )
        },
    )
}

fun MealSlots.toDraft(): MealSlotsDraft =
    MealSlotsDraft(
        slots.map { slot ->
            val name = slot.name
            MealSlotDraft(
                slotId = slot.slotId,
                usual = (name as? MealName.Usual)?.meal,
                own = (name as? MealName.Own)?.text.orEmpty(),
                time = slot.time,
                percent = slot.percent.toString(),
            )
        },
    )

/** The newest saved meals, which may not start until tomorrow. */
val DogRecord.savedMealSlots: MealSlots? get() = settings.newestMealSlots()

/** Whether the newest saved meals wait for the next day. */
fun DogRecord.mealSlotsWaitUntilTomorrow(today: LocalDate): Boolean =
    savedMealSlots != settingsInForce(settings, today, householdZone).mealSlots
