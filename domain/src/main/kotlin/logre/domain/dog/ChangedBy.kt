package logre.domain.dog

import logre.domain.food.Food
import java.time.Instant

/** Who has made something another than it was when a form was opened. */
enum class ChangedBy {
    SOMEBODY_ELSE,
    MYSELF,

    /** It is as it was before, because this person's own change was never saved. */
    NOBODY,
}

private data class Version(
    val id: String,
    val at: Instant,
    val by: String?,
)

private fun Setting.version() = Version(id, updatedAt, updatedBy)

private fun Dog.version() = Version(id, changedAt, changedBy)

private fun Weight.version() = Version(id, changedAt, changedBy)

private fun Food.version() = Version(id, updatedAt, updatedBy)

/** Compares every setting that [isAbout] it, because one that is taken back leaves an older one in force. */
fun DogRecord.settingChangedBy(
    before: DogRecord,
    me: String,
    isAbout: (SettingValue) -> Boolean,
): ChangedBy {
    fun DogRecord.versions() = settings.filter { isAbout(it.value) }.map { it.version() }
    return changedBy(before.versions(), versions(), me)
}

fun DogRecord.foodChangedBy(
    before: DogRecord,
    me: String,
    foodId: String,
): ChangedBy {
    fun DogRecord.versions() = foods.filter { it.id == foodId }.map { it.version() }
    return changedBy(before.versions(), versions(), me)
}

fun DogRecord.dogChangedBy(
    before: DogRecord,
    me: String,
): ChangedBy = changedBy(listOf(before.dog.version()), listOf(dog.version()), me)

private fun changedBy(
    before: List<Version>,
    now: List<Version>,
    me: String,
): ChangedBy {
    val known = before.associateBy { it.id }
    val changed = now.filter { it != known[it.id] && !it.isBackFrom(known[it.id], me) }
    return when {
        changed.any { it.by != me } -> ChangedBy.SOMEBODY_ELSE
        changed.isNotEmpty() -> ChangedBy.MYSELF
        else -> ChangedBy.NOBODY
    }
}

private fun Version.isBackFrom(
    mine: Version?,
    me: String,
) = mine != null && mine.by == me && at < mine.at

/** What this person made of the weight, as they were [shown] it, was never saved. */
internal fun Weight.isBackFrom(
    shown: Weight,
    me: String,
): Boolean = version().isBackFrom(shown.version(), me)

/**
 * What a form showed as [shown], or [now] if it was only on its way when the form was opened and never came. [stored]
 * is what there was then.
 */
private fun <T> asItCame(
    shown: T,
    stored: T,
    now: T,
): T = if (shown != stored && now == stored) now else shown

/** What the typed values are compared with, so that a change that only the form still has is stored with the rest. */
fun Food.asItCame(
    stored: Food,
    now: Food,
    me: String,
): Food =
    if (now.version().isBackFrom(version(), me)) {
        now
    } else {
        copy(
            name = asItCame(name, stored.name, now.name),
            kind = asItCame(kind, stored.kind, now.kind),
            kcalPerKg = asItCame(kcalPerKg, stored.kcalPerKg, now.kcalPerKg),
            bag = asItCame(bag, stored.bag, now.bag),
        )
    }

/** The same for the dog, its adult weight and its life stage. */
fun DogRecord.asItCame(
    stored: DogRecord,
    now: DogRecord,
    me: String,
): DogRecord {
    val isDogLost = now.dog.version().isBackFrom(dog.version(), me)

    fun isLost(value: SettingValue) =
        when (value) {
            is AdultWeight -> now.settingChangedBy(this, me) { it is AdultWeight } == ChangedBy.NOBODY
            is LifeStage -> now.settingChangedBy(this, me) { it is LifeStage } == ChangedBy.NOBODY
            else -> false
        }
    return copy(
        dog =
            if (isDogLost) {
                now.dog
            } else {
                dog.copy(
                    name = asItCame(dog.name, stored.dog.name, now.dog.name),
                    birthDate = asItCame(dog.birthDate, stored.dog.birthDate, now.dog.birthDate),
                    sex = asItCame(dog.sex, stored.dog.sex, now.dog.sex),
                    breed = asItCame(dog.breed, stored.dog.breed, now.dog.breed),
                )
            },
        settings = settings.filterNot { isLost(it.value) } + now.settings.filter { isLost(it.value) },
    )
}
