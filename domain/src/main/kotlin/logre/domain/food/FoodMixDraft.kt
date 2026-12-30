package logre.domain.food

import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import java.time.LocalDate

private const val MOST_FOODS_IN_A_MIX = 4

/** The typed share of each food, by its ID. Blank means that it isn't given. */
data class FoodMixDraft(
    val shares: Map<String, String>,
) : Draft {
    override val entered get() = FoodMixDraft(shares.mapValues { it.value.trim() })

    /** Null when something typed isn't a whole number. */
    val sum: Int? get() = percents()?.values?.sum()

    internal fun percents(): Map<String, Int>? {
        val parsed = shares.filterValues { it.isNotBlank() }.mapValues { parseWhole(it.value) ?: return null }
        return parsed.filterValues { it > 0 }
    }
}

enum class FoodMixProblem { NUMBER, SUM, TOO_MANY }

fun FoodMixDraft.problem(): FoodMixProblem? {
    val percents = percents() ?: return FoodMixProblem.NUMBER
    return when {
        percents.values.sum() != 100 -> FoodMixProblem.SUM
        percents.size > MOST_FOODS_IN_A_MIX -> FoodMixProblem.TOO_MANY
        else -> null
    }
}

/** Keeps the food change of each part that stays, unless it is done or its new food is deleted. */
fun FoodMixDraft.check(
    before: DogRecord,
    today: LocalDate,
): FoodMix? {
    if (problem() != null) return null
    val available = before.foods.filterNot { it.deleted }.map { it.id }
    val percents = percents().orEmpty()
    val parts =
        before.foodMix
            ?.settledOn(today)
            ?.parts
            .orEmpty()
    if (!available.containsAll(percents.keys)) return null
    return FoodMix(
        (parts.map { it.foodId }.filter { it in percents } + percents.keys).distinct().map { foodId ->
            val percent = percents.getValue(foodId)
            val change = parts.find { it.foodId == foodId }?.change
            FoodPart(foodId, percent, change?.takeIf { it.toFoodId in available })
        },
    )
}

fun DogRecord.toFoodMixDraft(today: LocalDate): FoodMixDraft {
    val available = foods.filterNot { it.deleted }.sortedWith(compareBy({ it.createdAt }, { it.id }))
    val mix = foodMix?.settledOn(today)
    return FoodMixDraft(
        available.associate { food ->
            val percent =
                mix
                    ?.parts
                    .orEmpty()
                    .filter { it.foodId == food.id }
                    .sumOf { it.percent }
            food.id to if (percent > 0) percent.toString() else ""
        },
    )
}

/** The only possible mix for a dog's first food. Null when there is a choice to make, or one was made before. */
fun DogRecord.mixForFirstFood(food: Food): FoodMix? =
    FoodMix(listOf(FoodPart(food.id, 100))).takeIf { foodMix == null && foods.none { !it.deleted } }
