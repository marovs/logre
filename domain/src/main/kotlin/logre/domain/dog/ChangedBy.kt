package logre.domain.dog

import logre.domain.food.Food
import java.io.Serializable
import java.time.Instant

/** Who has made something another than it was when a form was opened. */
enum class ChangedBy {
    SOMEBODY_ELSE,
    MYSELF,

    /** It is as it was before, because this person's own change was never saved. */
    NOBODY,
}

/**
 * Which version of a document it is. An older time says nothing about it, because a change that was made offline
 * arrives with the time when it was made.
 */
data class Version(
    val id: String,
    val at: Instant,
    val by: String?,
) : Serializable

/** Something that is stored as one document. */
interface Versioned : Serializable {
    val version: Version
}

/**
 * Compares every setting that [isAbout] it, because one that is taken back leaves an older one in force. [under] is
 * what this person's own changes were built on when the form was opened.
 */
fun DogRecord.settingChangedBy(
    before: DogRecord,
    under: Set<Versioned>,
    me: String,
    isAbout: (SettingValue) -> Boolean,
): ChangedBy {
    fun DogRecord.versions() = settings.filter { isAbout(it.value) }.map { it.version }.toSet()
    val changed = versions() - under.map { it.version }.toSet() - before.versions()
    return when {
        changed.any { it.by != me } -> ChangedBy.SOMEBODY_ELSE
        changed.isNotEmpty() -> ChangedBy.MYSELF
        else -> ChangedBy.NOBODY
    }
}

/** Only for a food that is no longer as it was in [before]. */
fun DogRecord.foodChangedBy(
    before: DogRecord,
    under: Set<Versioned>,
    me: String,
    foodId: String,
): ChangedBy {
    fun DogRecord.food() = foods.find { it.id == foodId }
    val fields = listOf<(Food) -> Any?>({ it.name }, { it.kind }, { it.kcalPerKg }, { it.bag }, { it.deleted })
    return changedBy(before.food(), food(), under.filterIsInstance<Food>(), me, fields)
}

/** Only for a birth date that is no longer as it was in [before]. */
fun DogRecord.birthDateChangedBy(
    before: DogRecord,
    under: Set<Versioned>,
    me: String,
): ChangedBy = changedBy(before.dog, dog, under.filterIsInstance<Dog>(), me, listOf { it.birthDate })

/** Only for a weight that no longer says the same as when it was [shown]. */
fun DogRecord.weightChangedBy(
    shown: Weight,
    under: Set<Versioned>,
    me: String,
): ChangedBy {
    val now = weights.find { it.id == shown.id }
    return changedBy(shown, now, under.filterIsInstance<Weight>(), me, shownParts(householdZone))
}

/**
 * Looks only at the [fields] that differ from what was [shown]. Fields are stored one by one, so what somebody else
 * changed can have this person's stamp, and so can what is left when an earlier own change was refused.
 */
internal fun <T : Versioned> changedBy(
    shown: T?,
    now: T?,
    under: List<T>,
    me: String,
    fields: List<(T) -> Any?>,
): ChangedBy {
    if (now == null) return ChangedBy.SOMEBODY_ELSE
    val isKnown = now.version == shown?.version || under.any { it.version == now.version }
    if (!isKnown) return if (now.version.by == me) ChangedBy.MYSELF else ChangedBy.SOMEBODY_ELSE
    val old = under.filter { it.version.id == now.version.id }
    val changed = fields.filter { shown == null || it(shown) != it(now) }
    val isOwnLoss = changed.all { field -> old.any { field(it) == field(now) } }
    return if (isOwnLoss) ChangedBy.NOBODY else ChangedBy.SOMEBODY_ELSE
}

/**
 * This person's own change of a [field], as they were [shown] it, was never saved: the document is at a version that it
 * was built on, and the field is as it was there. The version alone doesn't tell, because somebody else's change of one
 * field can be under an own stamp.
 */
internal inline fun <reified T : Versioned> T.isBackFrom(
    shown: T,
    under: Set<Versioned>,
    field: (T) -> Any?,
): Boolean {
    val known = under.filterIsInstance<T>().filter { it.version == version }
    return version != shown.version && known.isNotEmpty() && known.all { field(it) == field(this) }
}

/**
 * What the typed values are compared with, so that a change that only the form still has is stored with the rest. When
 * it can't be told whether it was lost, what is stored now is kept. Each field is judged by itself.
 */
fun Food.asItCame(
    now: Food,
    under: Set<Versioned>,
): Food {
    fun <V> came(field: (Food) -> V) = field(if (now.isBackFrom(this, under, field)) now else this)
    return copy(
        name = came { it.name },
        kind = came { it.kind },
        kcalPerKg = came { it.kcalPerKg },
        bag = came { it.bag },
        deleted = came { it.deleted },
    )
}

private fun Dog.asItCame(
    now: Dog,
    under: Set<Versioned>,
): Dog {
    fun <V> came(field: (Dog) -> V) = field(if (now.isBackFrom(this, under, field)) now else this)
    return copy(
        name = came { it.name },
        birthDate = came { it.birthDate },
        sex = came { it.sex },
        breed = came { it.breed },
    )
}

/** The same for the dog, its adult weight and its life stage. */
fun DogRecord.asItCame(
    now: DogRecord,
    under: Set<Versioned>,
    me: String,
): DogRecord {
    fun isLost(value: SettingValue) =
        when (value) {
            is AdultWeight -> now.settingChangedBy(this, under, me) { it is AdultWeight } == ChangedBy.NOBODY
            is LifeStage -> now.settingChangedBy(this, under, me) { it is LifeStage } == ChangedBy.NOBODY
            else -> false
        }
    return copy(
        dog = dog.asItCame(now.dog, under),
        settings = settings.filterNot { isLost(it.value) } + now.settings.filter { isLost(it.value) },
    )
}
