package logre.app.data

import com.google.firebase.Timestamp
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.Dog
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.Sex
import logre.domain.dog.TreatShare
import logre.domain.dog.UsedBefore
import logre.domain.dog.UsualMeal
import logre.domain.dog.Weight
import logre.domain.dog.WeightDecision
import logre.domain.food.BagReading
import logre.domain.food.Food
import logre.domain.food.FoodKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

internal fun dogFrom(
    id: String,
    stored: Map<String, Any?>,
): Dog? =
    readable {
        Dog(
            id = id,
            name = stored["name"] as String,
            birthDate = LocalDate.parse(stored["birthDate"] as String),
            sex = sexes.entries.first { it.value == stored["sex"] }.key,
            breed = stored["breed"] as String?,
            createdAt = stored.time("createdAt"),
            deleted = stored["deletedAt"] != null,
            changedAt = stored.time("updatedAt"),
            changedBy = stored["updatedBy"] as String?,
        )
    }

internal fun weightFrom(
    id: String,
    stored: Map<String, Any?>,
): Weight? =
    readable {
        Weight(
            id = id,
            grams = stored.whole("grams"),
            measuredAt = stored.time("measuredAt"),
            createdAt = stored.time("createdAt"),
            decision =
                (stored["decision"] as Map<*, *>?)?.let { WeightDecision(it["use"] as Boolean, it.whole("grams")) },
            deleted = stored["deletedAt"] != null,
            changedAt = stored.time("updatedAt"),
            changedBy = stored["updatedBy"] as String?,
            decidedAt = ((stored["decision"] as Map<*, *>?)?.get("at") as Timestamp?)?.toInstant(),
            usedBefore = usedBeforeFrom(stored["usedBefore"]),
        )
    }

/** Read by itself, because a notice that can't be read must never stop the food from being worked out. */
private fun usedBeforeFrom(stored: Any?): List<UsedBefore>? =
    readable {
        (stored as List<*>).map {
            val used = it as Map<*, *>
            UsedBefore(if (used["grams"] == null) null else used.whole("grams"), used["by"] as String, used.time("at"))
        }
    }

private fun UsedBefore.fields() = mapOf("grams" to grams, "by" to by, "at" to Timestamp(at)).filterValues { it != null }

/** The settings this version of the app uses. */
internal val readKinds = setOf("adultWeight", "lifeStage", "amount", "foodMix", "mealSlots", "treatShare")

internal fun settingFrom(
    id: String,
    stored: Map<String, Any?>,
): Setting? =
    readable {
        Setting(
            id = id,
            value = settingValueFrom(stored),
            effectiveFrom = stored.time("effectiveFrom"),
            createdAt = stored.time("createdAt"),
            deletedAt = (stored["deletedAt"] as Timestamp?)?.toInstant(),
            updatedBy = stored["updatedBy"] as String?,
            updatedAt = stored.time("updatedAt"),
        )
    }

internal fun settingValueFrom(stored: Map<*, *>): SettingValue {
    val value = stored["value"] as Map<*, *>
    return when (stored["kind"]) {
        "adultWeight" -> AdultWeight(value.whole("lowGrams"), value.whole("highGrams"))
        "lifeStage" -> lifeStageFrom(value)
        "amount" ->
            when (value["mode"]) {
                "calculated" -> Amount.Calculated(value.whole("percent"))
                "pinned" -> Amount.Pinned(value.whole("dailyKcal"))
                else -> error("Unknown amount")
            }
        "foodMix" -> FoodMix(value.maps("parts").map { foodPartFrom(it) })
        "mealSlots" -> MealSlots(value.maps("slots").map { mealSlotFrom(it) })
        "treatShare" -> TreatShare(value.whole("percent"))
        else -> error("Unknown kind")
    }
}

private fun foodPartFrom(stored: Map<*, *>): FoodPart {
    val change = stored["change"] as Map<*, *>?
    return FoodPart(
        foodId = stored["foodId"] as String,
        percent = stored.whole("percent"),
        change =
            when {
                change == null -> null
                change["holdPercent"] != null ->
                    FoodChange.Paused(change["toFoodId"] as String, change.whole("holdPercent"))
                else ->
                    FoodChange.Running(
                        toFoodId = change["toFoodId"] as String,
                        startsOn = LocalDate.parse(change["startsOn"] as String),
                        days = change.whole("days"),
                        fromPercent = change.whole("fromPercent"),
                    )
            },
    )
}

private fun mealSlotFrom(stored: Map<*, *>) =
    MealSlot(
        slotId = stored["slotId"] as String,
        percent = stored.whole("percent"),
        name = mealNameFrom(stored),
        time = LocalTime.parse(stored["time"] as String),
    )

internal fun mealNameFrom(stored: Map<*, *>): MealName {
    val usual = stored["usual"] ?: return MealName.Own(stored["name"] as String)
    return MealName.Usual(usualMeals.entries.first { it.value == usual }.key)
}

private fun lifeStageFrom(value: Map<*, *>): LifeStage =
    when (value["stage"]) {
        "puppy" -> LifeStage.Puppy
        "adult" ->
            LifeStage.Adult(
                value.whole("targetGrams"),
                activities.entries.first { it.value == value["activity"] }.key,
            )
        else -> error("Unknown stage")
    }

internal fun Dog.fields(): Map<String, Any?> =
    mapOf("name" to name, "birthDate" to birthDate.toString(), "sex" to sexes.getValue(sex), "breed" to breed)

internal fun SettingValue.fields(): Map<String, Any> =
    when (this) {
        is AdultWeight -> setting("adultWeight", "lowGrams" to lowGrams, "highGrams" to highGrams)
        LifeStage.Puppy -> setting("lifeStage", "stage" to "puppy")
        is LifeStage.Adult ->
            setting(
                "lifeStage",
                "stage" to "adult",
                "targetGrams" to targetGrams,
                "activity" to activities.getValue(activity),
            )
        is Amount.Calculated -> setting("amount", "mode" to "calculated", "percent" to percent)
        is Amount.Pinned -> setting("amount", "mode" to "pinned", "dailyKcal" to dailyKcal)
        is FoodMix -> setting("foodMix", "parts" to parts.map { it.fields() })
        is MealSlots -> setting("mealSlots", "slots" to slots.map { it.fields() })
        is TreatShare -> setting("treatShare", "percent" to percent)
    }

private fun FoodPart.fields(): Map<String, Any> {
    val change =
        when (val change = change) {
            null -> null
            is FoodChange.Paused -> mapOf("toFoodId" to change.toFoodId, "holdPercent" to change.holdPercent)
            is FoodChange.Running ->
                mapOf(
                    "toFoodId" to change.toFoodId,
                    "startsOn" to change.startsOn.toString(),
                    "days" to change.days,
                    "fromPercent" to change.fromPercent,
                )
        }
    return mapOf("foodId" to foodId, "percent" to percent) +
        if (change == null) emptyMap() else mapOf("change" to change)
}

private fun MealSlot.fields(): Map<String, Any> =
    mapOf("slotId" to slotId, "percent" to percent, "time" to time.toString()) + name.fields()

internal fun MealName.fields(): Map<String, Any> =
    when (this) {
        is MealName.Usual -> mapOf("usual" to usualMeals.getValue(meal))
        is MealName.Own -> mapOf("name" to text)
    }

internal fun foodFrom(
    id: String,
    stored: Map<String, Any?>,
): Food? =
    readable {
        Food(
            id = id,
            name = stored["name"] as String,
            kind = foodKinds.entries.first { it.value == stored["kind"] }.key,
            kcalPerKg = stored.whole("kcalPerKg"),
            bag =
                (stored["bag"] as Map<*, *>?)?.let {
                    BagReading(it.whole("gramsPerDay"), it.whole("dogGrams"), LocalDate.parse(it["readOn"] as String))
                },
            deleted = stored["deletedAt"] != null,
            createdAt = stored.time("createdAt"),
            updatedAt = stored.time("updatedAt"),
            updatedBy = stored["updatedBy"] as String?,
        )
    }

internal fun Food.fields(now: Timestamp): Map<String, Any?> =
    mapOf(
        "name" to name,
        "kind" to foodKinds.getValue(kind),
        "kcalPerKg" to kcalPerKg,
        "bag" to
            bag?.let {
                mapOf("gramsPerDay" to it.gramsPerDay, "dogGrams" to it.dogGrams, "readOn" to it.readOn.toString())
            },
        "deletedAt" to if (deleted) now else null,
    )

private fun setting(
    kind: String,
    vararg value: Pair<String, Any>,
) = mapOf("kind" to kind, "value" to mapOf(*value))

internal fun Weight.fields(
    uid: String,
    now: Timestamp,
): Map<String, Any?> =
    mapOf(
        "grams" to grams,
        "measuredAt" to Timestamp(measuredAt),
        "decision" to decision?.fields(uid, now),
        "usedBefore" to usedBefore?.map { it.fields() },
        "deletedAt" to if (deleted) now else null,
    )

internal fun WeightDecision.fields(
    uid: String,
    now: Timestamp,
) = mapOf("use" to use, "grams" to grams, "by" to uid, "at" to now)

/** Only what differs, so that another person's change of something else survives. Null removes a field. */
internal fun changedFields(
    before: Map<String, Any?>,
    after: Map<String, Any?>,
): Map<String, Any?> = after.filter { (key, value) -> value != before[key] }

private val sexes = mapOf(Sex.FEMALE to "female", Sex.MALE to "male")
private val activities =
    mapOf(Activity.LOW to "low", Activity.MODERATE to "moderate", Activity.HIGH_IMPACT to "highImpact")

private val foodKinds = mapOf(FoodKind.DRY to "dry", FoodKind.WET to "wet")
private val usualMeals =
    mapOf(
        UsualMeal.BREAKFAST to "breakfast",
        UsualMeal.LUNCH to "lunch",
        UsualMeal.DINNER to "dinner",
        UsualMeal.SUPPER to "supper",
    )

private fun Map<*, *>.maps(key: String): List<Map<*, *>> = (get(key) as List<*>).map { it as Map<*, *> }

internal fun Map<*, *>.whole(key: String): Int = Math.toIntExact(get(key) as Long)

internal fun Map<*, *>.time(key: String): Instant = (get(key) as Timestamp).toInstant()

/** Null for anything stored by a newer version, or wrongly, so that one bad document can't stop the app. */
internal fun <T> readable(read: () -> T): T? = runCatching(read).getOrNull()
