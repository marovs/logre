package logre.app.data

import com.google.firebase.Timestamp
import logre.domain.event.Event
import logre.domain.event.EventDetails
import logre.domain.event.Exercise
import logre.domain.event.ExerciseKind
import logre.domain.event.Sleep
import logre.domain.event.Stool
import logre.domain.event.Toilet
import logre.domain.event.Treat
import logre.domain.event.TreatFood
import logre.domain.event.isAnsweredAnew
import logre.domain.event.possible
import logre.domain.unsaved.FieldPath

/** The events this version of the app uses. */
internal val readTypes = setOf("toilet", "extra", "sleep", "activity")

internal fun eventFrom(
    id: String,
    stored: Map<String, Any?>,
): Event? =
    readable {
        Event(
            id = id,
            startedAt = stored.time("startedAt"),
            doneBy = stored["doneBy"] as String,
            details = detailsFrom(stored["type"], stored["details"] as Map<*, *>),
            updatedAt = stored.time("updatedAt"),
            updatedBy = stored["updatedBy"] as String?,
            note = stored["note"] as String?,
            deletedAt = (stored["deletedAt"] as Timestamp?)?.toInstant(),
            endedAt = (stored["endedAt"] as Timestamp?)?.toInstant(),
        )
    }

private fun detailsFrom(
    type: Any?,
    details: Map<*, *>,
): EventDetails =
    when (type) {
        "toilet" ->
            Toilet(
                pee = details["pee"] as Boolean,
                poop = details["poop"] as Boolean,
                accident = details["accident"] as Boolean,
                stool = details["stool"]?.let { stool -> stools.entries.first { it.value == stool }.key },
            ).possible()
        "extra" -> {
            val foodId = details["foodId"] as String?
            Treat(
                name = details["name"] as String,
                kcal = details.whole("kcal"),
                food = foodId?.let { TreatFood(it, details.whole("grams")) },
            )
        }
        "sleep" -> Sleep
        "activity" -> Exercise(exerciseKinds.entries.first { it.value == details["kind"] }.key)
        else -> error("Unknown type")
    }

internal fun Event.fields(): Map<String, Any> =
    listOfNotNull(
        "type" to
            when (details) {
                is Toilet -> "toilet"
                is Treat -> "extra"
                is Sleep -> "sleep"
                is Exercise -> "activity"
            },
        "startedAt" to Timestamp(startedAt),
        endedAt?.let { "endedAt" to Timestamp(it) },
        "doneBy" to doneBy,
        note?.let { "note" to it },
        "details" to details.fields().filterValues { it != null },
        deletedAt?.let { "deletedAt" to Timestamp(it) },
    ).toMap()

private fun EventDetails.fields(): Map<String, Any?> =
    when (this) {
        is Toilet ->
            mapOf("pee" to pee, "poop" to poop, "accident" to accident, "stool" to stool?.let(stools::getValue))
        is Treat -> mapOf("name" to name, "kcal" to kcal, "foodId" to food?.foodId, "grams" to food?.grams)
        is Sleep -> emptyMap()
        is Exercise -> mapOf("kind" to exerciseKinds.getValue(kind))
    }

/** What differs. Null removes a field. */
internal fun Event.changesTo(after: Event): Map<FieldPath, Any?> {
    val (old, new) = listOf(this, after).map { it.fields() - "details" }
    val changed = (old.keys + new.keys).filter { old[it] != new[it] }.associate { listOf(it) to new[it] }
    return changed + details.changesTo(after.details).mapKeys { (field, _) -> listOf("details", field) }
}

private fun EventDetails.changesTo(after: EventDetails): Map<String, Any?> {
    val old = fields()
    return after.fields().filter { (field, value) -> value != old[field] || isAnsweredAnew(after) }
}

private val stools = mapOf(Stool.FIRM to "firm", Stool.SOFT to "soft", Stool.LOOSE to "loose")

private val exerciseKinds =
    mapOf(
        ExerciseKind.WALK to "walk",
        ExerciseKind.PLAY to "play",
        ExerciseKind.TRAINING to "training",
        ExerciseKind.OTHER to "other",
    )
