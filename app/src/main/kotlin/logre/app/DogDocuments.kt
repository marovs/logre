package logre.app

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import logre.domain.Activity
import logre.domain.AdultWeight
import logre.domain.Dog
import logre.domain.LifeStage
import logre.domain.Setting
import logre.domain.SettingValue
import logre.domain.Sex
import logre.domain.Weight
import logre.domain.WeightDecision
import java.time.Instant
import java.time.LocalDate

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
        )
    }

/** The settings this version of the app uses. */
internal val readKinds = setOf("adultWeight", "lifeStage")

internal fun settingFrom(
    id: String,
    stored: Map<String, Any?>,
): Setting? =
    readable {
        val value = stored["value"] as Map<*, *>
        Setting(
            id = id,
            value =
                when (stored["kind"]) {
                    "adultWeight" -> AdultWeight(value.whole("lowGrams"), value.whole("highGrams"))
                    "lifeStage" -> lifeStageFrom(value)
                    else -> error("Unknown kind")
                },
            effectiveFrom = stored.time("effectiveFrom"),
            createdAt = stored.time("createdAt"),
            deletedAt = (stored["deletedAt"] as Timestamp?)?.toInstant(),
        )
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
        else -> error("Not stored yet: $this")
    }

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
        "deletedAt" to if (deleted) now else null,
    )

internal fun WeightDecision.fields(
    uid: String,
    now: Timestamp,
) = mapOf("use" to use, "grams" to grams, "by" to uid, "at" to now)

/** Only what differs, so that another person's change of something else survives. */
internal fun changedFields(
    before: Map<String, Any?>,
    after: Map<String, Any?>,
): Map<String, Any> =
    after
        .filter { (key, value) ->
            value != before[key]
        }.mapValues { it.value ?: FieldValue.delete() }

private val sexes = mapOf(Sex.FEMALE to "female", Sex.MALE to "male")
private val activities =
    mapOf(Activity.LOW to "low", Activity.MODERATE to "moderate", Activity.HIGH_IMPACT to "highImpact")

private fun Map<*, *>.whole(key: String): Int = Math.toIntExact(get(key) as Long)

private fun Map<*, *>.time(key: String): Instant = (get(key) as Timestamp).toInstant()

/** Null for anything stored by a newer version, or wrongly, so that one bad document can't stop the app. */
private fun <T> readable(read: () -> T): T? = runCatching(read).getOrNull()
