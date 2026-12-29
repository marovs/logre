package logre.domain.dog

import java.time.LocalDate

const val LONGEST_NAME = 40
const val LONGEST_BREED = 60

private val KILOS = Regex("""\d{1,3}([.,]\d{1,3})?""")

/** Accepts "4,2" and "4.2". Null for anything else than kilos with at most three decimals. */
fun parseKilos(text: String): Int? =
    text
        .trim()
        .takeIf { it.matches(KILOS) }
        ?.replace(',', '.')
        ?.toBigDecimal()
        ?.movePointRight(3)
        ?.toInt()

/** The exact weight as text that [parseKilos] reads back unchanged. */
fun kilosText(
    grams: Int,
    decimalSeparator: Char,
): String =
    grams
        .toBigDecimal()
        .movePointLeft(3)
        .stripTrailingZeros()
        .toPlainString()
        .replace('.', decimalSeparator)

fun parseWeight(text: String): Int? = parseKilos(text)?.takeIf { it in 50..120_000 }

/** One number is allowed, in either field. */
fun parseAdultWeight(
    low: String,
    high: String,
): AdultWeight? {
    val lowGrams = parseAdultGrams(low.ifBlank { high }) ?: return null
    val highGrams = parseAdultGrams(high.ifBlank { low }) ?: return null
    return if (lowGrams <= highGrams) AdultWeight(lowGrams, highGrams) else null
}

internal fun parseAdultGrams(text: String) = parseKilos(text)?.takeIf { it in 500..120_000 }

/** What a person has typed about a dog, before any of it is checked. */
data class DogDraft(
    val name: String = "",
    val birthDate: LocalDate? = null,
    val sex: Sex? = null,
    val breed: String = "",
    val low: String = "",
    val high: String = "",
    val target: String = "",
    val activity: Activity? = null,
    val confirmed: TargetConfirmation? = null,
) : Draft {
    override val entered get() =
        copy(
            name = name.trim(),
            breed = breed.trim(),
            low = low.trim(),
            high = high.trim(),
            target = target.trim(),
            confirmed = null,
        )
}

/** Without the target and activity when the form doesn't show them, because the dog is fed as a puppy. */
fun DogDraft.asShown(
    today: LocalDate,
    before: DogRecord?,
): DogDraft = if (needsAdultFields(today, before)) this else copy(target = "", activity = null)

data class CheckedDog(
    val name: String,
    val birthDate: LocalDate,
    val sex: Sex,
    val breed: String?,
    val adultWeight: AdultWeight,
    val lifeStage: LifeStage,
)

enum class DogField { NAME, BIRTH_DATE, SEX, BREED, ADULT_WEIGHT, TARGET, TARGET_UNEXPECTED, ACTIVITY }

/** An adult's food follows a target weight and activity, so those have to be entered. */
fun DogDraft.needsAdultFields(
    today: LocalDate,
    before: DogRecord? = null,
): Boolean =
    if (before?.lifeStage != null && birthDate == before.dog.birthDate) {
        before.lifeStage is LifeStage.Adult
    } else {
        birthDate != null && !isUnderOneYear(birthDate, today)
    }

fun DogDraft.problems(
    today: LocalDate,
    before: DogRecord? = null,
): Set<DogField> =
    buildSet {
        if (name.isBlank() || name.trim().length > LONGEST_NAME) add(DogField.NAME)
        if (birthDate == null || birthDate > today) add(DogField.BIRTH_DATE)
        if (sex == null) add(DogField.SEX)
        if (breed.trim().length > LONGEST_BREED) add(DogField.BREED)
        if (parseAdultWeight(low, high) == null) add(DogField.ADULT_WEIGHT)
        if (needsAdultFields(today, before)) {
            if (parseAdultGrams(target) == null) add(DogField.TARGET)
            val toConfirm = targetToConfirm(before)
            if (toConfirm != null && confirmed != toConfirm) add(DogField.TARGET_UNEXPECTED)
            if (activity == null) add(DogField.ACTIVITY)
        }
    }

/** Null for figures that were there already. */
fun DogDraft.targetToConfirm(before: DogRecord?): TargetConfirmation? {
    val new = targetToConfirm(target, parseAdultWeight(low, high)) ?: return null
    val isStored = before != null && before.adultWeight == new.expected && before.targetGrams == new.targetGrams
    return new.takeUnless { isStored }
}

private val DogRecord.targetGrams get() = (lifeStage as? LifeStage.Adult)?.targetGrams

fun DogDraft.check(
    today: LocalDate,
    before: DogRecord? = null,
): CheckedDog? {
    if (problems(today, before).isNotEmpty()) return null
    return CheckedDog(
        name = name.trim(),
        birthDate = birthDate ?: return null,
        sex = sex ?: return null,
        breed = breed.trim().ifEmpty { null },
        adultWeight = parseAdultWeight(low, high) ?: return null,
        lifeStage = lifeStage(today, before) ?: return null,
    )
}

private fun DogDraft.lifeStage(
    today: LocalDate,
    before: DogRecord?,
): LifeStage? {
    if (!needsAdultFields(today, before)) return LifeStage.Puppy
    return LifeStage.Adult(parseAdultGrams(target) ?: return null, activity ?: return null)
}

/** Lowest and highest are one setting, so a change of either replaces both. */
fun DogDraft.changesAdultWeight(before: DogRecord): Boolean = parseAdultWeight(low, high) != before.adultWeight

/** Target weight and activity are one setting, so a change of either replaces both. */
fun DogDraft.changesLifeStage(
    today: LocalDate,
    before: DogRecord,
): Boolean = lifeStage(today, before) != before.lifeStage

data class DogChange(
    val before: Dog,
    val after: Dog,
    /** Only the settings the person changed. */
    val settings: List<SettingValue>,
    val usedBefore: Weight?,
    val usedAfter: Weight?,
)

/** What decides the food, and what a person must be told about if somebody else changes it while they edit it. */
data class DogBasis(
    val birthDate: LocalDate,
    val adultWeight: AdultWeight?,
    val lifeStage: LifeStage?,
)

val DogRecord.basis: DogBasis get() = DogBasis(dog.birthDate, adultWeight, lifeStage)

/** Whether [checked] replaces something that differs between what was [seen] and what is there [now]. */
fun DogRecord.wouldReplaceUnseen(
    checked: CheckedDog,
    confirmsAdultWeight: Boolean,
    seen: DogBasis,
    now: DogBasis,
): Boolean =
    (checked.birthDate != dog.birthDate && now.birthDate != seen.birthDate) ||
        ((checked.adultWeight != adultWeight || confirmsAdultWeight) && now.adultWeight != seen.adultWeight) ||
        (checked.lifeStage != lifeStage && now.lifeStage != seen.lifeStage)

/**
 * Compares with this record, which must be the one the person was shown when they started. What it leads to is worked
 * out from [now]. With [confirmsAdultWeight] the range is stored even if it is the same, because saving it answers
 * the questions about it. That doesn't go for a range that somebody else has replaced.
 */
fun DogRecord.changeDog(
    checked: CheckedDog,
    confirmsAdultWeight: Boolean = false,
    now: DogRecord = this,
): DogChange {
    val confirms = confirmsAdultWeight && now.adultWeight == adultWeight
    val adultWeight = checked.adultWeight.takeIf { it != adultWeight || confirms }
    val lifeStage = checked.lifeStage.takeIf { it != lifeStage }
    val birthDate = if (checked.birthDate == dog.birthDate) now.dog.birthDate else checked.birthDate
    return DogChange(
        before = dog,
        after =
            dog.copy(
                name = checked.name,
                birthDate = checked.birthDate,
                sex = checked.sex,
                breed = checked.breed,
            ),
        settings =
            listOfNotNull(
                adultWeight?.takeIf { it != now.adultWeight || confirms },
                lifeStage?.takeIf { it != now.lifeStage },
            ),
        usedBefore = now.review?.inUse,
        usedAfter =
            now.judge(now.weights, birthDate, adultWeight ?: now.adultWeight, lifeStage ?: now.lifeStage)?.inUse,
    )
}

fun DogRecord.toDraft(decimalSeparator: Char): DogDraft {
    val adult = lifeStage as? LifeStage.Adult
    return DogDraft(
        name = dog.name,
        birthDate = dog.birthDate,
        sex = dog.sex,
        breed = dog.breed.orEmpty(),
        low = adultWeight?.let { kilosText(it.lowGrams, decimalSeparator) }.orEmpty(),
        high = adultWeight?.let { kilosText(it.highGrams, decimalSeparator) }.orEmpty(),
        target = adult?.let { kilosText(it.targetGrams, decimalSeparator) }.orEmpty(),
        activity = adult?.activity,
    )
}
