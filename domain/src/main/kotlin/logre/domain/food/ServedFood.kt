package logre.domain.food

import logre.domain.dog.DogRecord
import java.io.Serializable

/** An amount of a food, with the food's name and energy as they were at that moment. */
data class ServedFood(
    val foodId: String,
    val name: String,
    val grams: Int,
    val kcalPerKg: Int,
) : Serializable

/** The amounts with their foods' names, leaving out a food that this meal gets none of. */
fun DogRecord.served(amounts: List<FoodAmount>): List<ServedFood> =
    amounts.filter { it.grams > 0 }.map { amount ->
        val food = foods.first { it.id == amount.foodId }
        ServedFood(food.id, food.name, amount.grams, food.kcalPerKg)
    }
