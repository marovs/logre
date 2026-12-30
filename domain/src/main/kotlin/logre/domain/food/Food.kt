package logre.domain.food

import logre.domain.dog.DogRecord
import logre.domain.dog.Draft
import logre.domain.dog.LifeStage
import logre.domain.dog.Version
import logre.domain.dog.Versioned
import logre.domain.dog.kilosText
import logre.domain.dog.parseWeight
import logre.domain.dog.settingsInForce
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

const val LONGEST_FOOD_NAME = 80

enum class FoodKind { DRY, WET }

/** What the bag says a dog of this weight gets in a day, if it gets nothing else. */
data class BagReading(
    val gramsPerDay: Int,
    val dogGrams: Int,
    val readOn: LocalDate,
) : Serializable {
    init {
        require(gramsPerDay in 1..5_000 && dogGrams in 50..120_000) { "Invalid bag reading: $this" }
    }
}

data class Food(
    val id: String,
    val name: String,
    val kind: FoodKind,
    val kcalPerKg: Int,
    val bag: BagReading? = null,
    val deleted: Boolean = false,
    val createdAt: Instant = Instant.EPOCH,
    val updatedAt: Instant = createdAt,
    val updatedBy: String? = null,
) : Versioned {
    init {
        require(kcalPerKg in 100..9_000) { "Invalid energy: $kcalPerKg kcal/kg" }
    }

    override val version get() = Version(id, updatedAt, updatedBy)
}

enum class EnergyUnit(
    private val factor: Double,
) {
    KCAL_PER_KG(1.0),
    KCAL_PER_100_G(10.0),
    KJ_PER_KG(1 / KJ_PER_KCAL),
    KJ_PER_100_G(10 / KJ_PER_KCAL),
    ;

    fun toKcalPerKg(value: Int): Int = (value * factor).roundToInt()
}

private const val KJ_PER_KCAL = 4.184

/** The energy that food of this kind has. */
private val FoodKind.range: IntRange
    get() =
        when (this) {
            FoodKind.DRY -> 2_500..5_000
            FoodKind.WET -> 600..1_600
        }

private const val LOWEST_CERTAIN_WET = 670

/** Whether the number can only be kcal per kg. For wet food, 600 to 669 may as well be kJ per 100 g. */
private fun FoodKind.isCertain(kcalPerKg: Int) =
    kcalPerKg in range && (this != FoodKind.WET || kcalPerKg >= LOWEST_CERTAIN_WET)

private val WHOLE_NUMBER = Regex("""\d{1,3}(\s\d{3})+|\d{1,6}""")

/** Accepts "3800" and "3 800". Points and commas are refused, because they mean different things in each language. */
fun parseWhole(text: String): Int? {
    val plain = text.trim().replace('\u00a0', ' ').replace('\u202f', ' ')
    return if (plain.matches(WHOLE_NUMBER)) plain.replace(" ", "").toInt() else null
}

/** What a person has typed about a food, before any of it is checked. */
data class FoodDraft(
    val name: String = "",
    val kind: FoodKind? = null,
    val energy: String = "",
    /** What a number turned out to mean, when the app had to ask. */
    val unit: EnergyUnit? = null,
    val bagGrams: String = "",
    val bagKilos: String = "",
) : Draft {
    override val entered get() =
        copy(
            name = name.trim(),
            energy = energy.trim(),
            unit = unit ?: EnergyUnit.KCAL_PER_KG,
            bagGrams = bagGrams.trim(),
            bagKilos = bagKilos.trim(),
        )
}

enum class FoodField { NAME, KIND, ENERGY, ENERGY_UNIT, BAG_GRAMS, BAG_KILOS }

/** What the typed number could mean, when it may not be kcal per kg. Empty when there is nothing to ask about. */
fun FoodDraft.energyQuestion(): List<EnergyUnit> {
    val typed = parseWhole(energy) ?: return emptyList()
    if (kind == null || kind.isCertain(typed)) return emptyList()
    return EnergyUnit.entries.filter {
        val kcalPerKg = it.toKcalPerKg(typed)
        if (it == EnergyUnit.KCAL_PER_KG) kcalPerKg in 100..9_000 else kcalPerKg in kind.range
    }
}

private fun FoodDraft.kcalPerKg(): Int? {
    val typed = parseWhole(energy) ?: return null
    if (kind == null) return null
    if (kind.isCertain(typed)) return typed
    return unit?.takeIf { it in energyQuestion() }?.toKcalPerKg(typed)
}

fun FoodDraft.problems(): Set<FoodField> =
    buildSet {
        if (name.isBlank() || name.trim().length > LONGEST_FOOD_NAME) add(FoodField.NAME)
        if (kind == null) add(FoodField.KIND)
        if (kind != null && kcalPerKg() == null) {
            add(if (energyQuestion().isEmpty()) FoodField.ENERGY else FoodField.ENERGY_UNIT)
        }
        if (parseWhole(energy) == null) add(FoodField.ENERGY)
        if (bagGrams.isNotBlank() || bagKilos.isNotBlank()) {
            if (parseWhole(bagGrams) !in 1..5_000) add(FoodField.BAG_GRAMS)
            if (parseWeight(bagKilos) == null) add(FoodField.BAG_KILOS)
        }
    }

/** The food as typed, or null if something has to be corrected first. The bag was read today if its figures changed. */
fun FoodDraft.check(
    before: Food?,
    id: String,
    today: LocalDate,
): Food? {
    if (problems().isNotEmpty()) return null
    val gramsPerDay = parseWhole(bagGrams)
    val dogGrams = parseWeight(bagKilos)
    val same = before?.bag?.takeIf { it.gramsPerDay == gramsPerDay && it.dogGrams == dogGrams }
    val bag = same ?: if (gramsPerDay == null || dogGrams == null) null else BagReading(gramsPerDay, dogGrams, today)
    val name = name.trim()
    val kind = kind ?: return null
    val kcalPerKg = kcalPerKg() ?: return null
    return before?.copy(name = name, kind = kind, kcalPerKg = kcalPerKg, bag = bag)
        ?: Food(id, name, kind, kcalPerKg, bag)
}

/** The figures from the bag are stored together, so a change of either replaces both. */
fun FoodDraft.changesBag(before: Food): Boolean =
    parseWhole(bagGrams) != before.bag?.gramsPerDay || parseWeight(bagKilos) != before.bag?.dogGrams

fun Food.toDraft(decimalSeparator: Char): FoodDraft =
    FoodDraft(
        name = name,
        kind = kind,
        energy = kcalPerKg.toString(),
        unit = EnergyUnit.KCAL_PER_KG,
        bagGrams = bag?.gramsPerDay?.toString().orEmpty(),
        bagKilos = bag?.let { kilosText(it.dogGrams, decimalSeparator) }.orEmpty(),
    )

/** This food with what a person changed from [before] to [after], and nothing else. */
fun Food.withChanges(
    before: Food,
    after: Food,
): Food =
    copy(
        name = if (after.name == before.name) name else after.name,
        kind = if (after.kind == before.kind) kind else after.kind,
        kcalPerKg = if (after.kcalPerKg == before.kcalPerKg) kcalPerKg else after.kcalPerKg,
        bag = if (after.bag == before.bag) bag else after.bag,
    )

/** Deleting a food that is in use would stop the plan. Yesterday's meals can still be given until the night is over. */
fun DogRecord.uses(
    foodId: String,
    today: LocalDate,
): Boolean =
    foodMix?.parts.orEmpty().any { part ->
        val isReplaced = part.change?.isDoneOn(today.minusDays(1)) == true
        (part.foodId == foodId && !isReplaced) || part.change?.toFoodId == foodId
    }

/** Whether it is in the plan, or in the food of a meal from yesterday that may still be given. */
fun DogRecord.needs(
    foodId: String,
    today: LocalDate,
): Boolean {
    val yesterday = today.minusDays(1)
    val mix = settingsInForce(settings, yesterday, householdZone).foodMix
    return uses(foodId, today) || mix?.percentPerFood(yesterday)?.containsKey(foodId) == true
}

data class BagCheck(
    val food: Food,
    val bag: BagReading,
    /** The whole day's energy, if the dog got only this food and as much as the bag says. */
    val bagKcal: Double,
    val planKcal: Double,
    val estimateKcal: Double?,
    /** The dog's weight is another than the bag was read for. */
    val isForAnotherWeight: Boolean,
    /** So long since that somebody should look at the bag again. The same figures may still be right. */
    val isOld: Boolean,
) {
    val isOutdated: Boolean get() = isForAnotherWeight || isOld
    val differs: Boolean get() = !isOutdated && abs(planKcal - bagKcal) * 100 > bagKcal * BAG_DIFFERENCE_PERCENT
}

const val BAG_DIFFERENCE_PERCENT = 20
private const val BAG_WEIGHT_CHANGE_PERCENT = 10
private const val BAG_WEEKS_FOR_A_PUPPY = 4L

fun DogRecord.bagChecks(
    plan: DayPlan.Calculated,
    today: LocalDate,
): List<BagCheck> =
    plan.foods.mapNotNull { amount ->
        val food = foods.first { it.id == amount.foodId }
        val bag = food.bag ?: return@mapNotNull null
        val weight = review?.inUse?.grams
        val isForAnotherWeight =
            weight != null && abs(weight - bag.dogGrams) * 100L > bag.dogGrams.toLong() * BAG_WEIGHT_CHANGE_PERCENT
        BagCheck(
            food = food,
            bag = bag,
            bagKcal = bag.gramsPerDay * food.kcalPerKg / 1000.0,
            planKcal = plan.dailyKcal,
            estimateKcal = (plan.estimate as? Estimate.Calculated)?.kcal,
            isForAnotherWeight = isForAnotherWeight,
            isOld = isOldForAPuppy(bag, today),
        )
    }

private fun DogRecord.isOldForAPuppy(
    bag: BagReading,
    today: LocalDate,
) = lifeStage == LifeStage.Puppy && ChronoUnit.WEEKS.between(bag.readOn, today) >= BAG_WEEKS_FOR_A_PUPPY
