package logre.app.data

import com.google.firebase.Timestamp
import logre.domain.event.Event
import logre.domain.event.EventDetails
import logre.domain.event.Stool
import logre.domain.event.Toilet
import logre.domain.event.happened
import logre.domain.unsaved.FieldPath

/** The events this version of the app uses. */
internal val readTypes = setOf("toilet")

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
            )
        else -> error("Unknown type")
    }

internal fun Event.fields(): Map<String, Any> =
    listOfNotNull(
        "type" to
            when (details) {
                is Toilet -> "toilet"
            },
        "startedAt" to Timestamp(startedAt),
        "doneBy" to doneBy,
        note?.let { "note" to it },
        "details" to details.fields().filterValues { it != null },
        deletedAt?.let { "deletedAt" to Timestamp(it) },
    ).toMap()

private fun EventDetails.fields(): Map<String, Any?> =
    when (this) {
        is Toilet ->
            mapOf("pee" to pee, "poop" to poop, "accident" to accident, "stool" to stool?.let(stools::getValue))
    }

/** What differs. Null removes a field. */
internal fun Event.changesTo(after: Event): Map<FieldPath, Any?> {
    val (old, new) = listOf(this, after).map { it.fields() - "details" }
    val changed = (old.keys + new.keys).filter { old[it] != new[it] }.associate { listOf(it) to new[it] }
    return changed + details.changesTo(after.details).mapKeys { (field, _) -> listOf("details", field) }
}

private fun EventDetails.changesTo(after: EventDetails): Map<String, Any?> =
    when (this) {
        is Toilet -> {
            val together = if (happened != (after as Toilet).happened) setOf("pee", "poop") else emptySet()
            val (old, new) = fields() to after.fields()
            new.filter { (field, value) -> value != old[field] || field in together }
        }
    }

private val stools = mapOf(Stool.FIRM to "firm", Stool.SOFT to "soft", Stool.LOOSE to "loose")
