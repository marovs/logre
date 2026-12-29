package logre.domain.contact

import java.time.Duration

/** Follows one page from when it is opened. Has to hear about time that passes at least every [LONGEST_SILENCE]. */
data class ContactWatch(
    /** Whose page it is. Empty when there are no dogs. */
    private val dogId: String,
    private val heardAt: Moment,
    /** When the server had answered everything on the page. Null while something comes from the phone's own copy. */
    private val answeredAt: Moment? = null,
    private val unansweredFrom: Moment = heardAt,
    /** The last contact for each dog that has been shown. */
    private val confirmed: Map<String, Moment> = emptyMap(),
    private val saved: Map<String, Moment> = emptyMap(),
) {
    /** A dead connection takes a while to notice, so the last contact may be that much older. */
    fun beat(now: Moment): ContactWatch {
        if (answeredAt == null) return copy(heardAt = now)
        val surelyBefore = now - NOTICED_WITHIN
        val contact = if (surelyBefore.sinceStart > answeredAt.sinceStart) surelyBefore else answeredAt
        return copy(heardAt = now, confirmed = confirmed + (dogId to contact))
    }

    fun shows(
        dogId: String,
        isAnswered: Boolean,
        now: Moment,
    ): ContactWatch {
        val before = beat(now)
        return when {
            !isAnswered ->
                before.copy(
                    dogId = dogId,
                    answeredAt = null,
                    unansweredFrom = if (answeredAt == null) unansweredFrom else now,
                )
            answeredAt != null && dogId == this.dogId -> before
            else -> before.copy(dogId = dogId, answeredAt = now, confirmed = before.confirmed + (dogId to now))
        }
    }

    /** The phone has slept, or the app was frozen. What was answered before that is no longer proof of anything. */
    fun hasSlept(now: Moment): Boolean = (now.sinceStart - heardAt.sinceStart).abs() > LONGEST_SILENCE

    fun startedAgain(now: Moment): ContactWatch = copy(heardAt = now, answeredAt = null, unansweredFrom = now)

    /**
     * After somebody has changed the clock, also for dogs that aren't shown. Once the phone is started again, the clock
     * is all there is to go by.
     */
    fun putRight(
        stored: Remembered,
        now: Moment,
    ): ContactWatch {
        val moved = (stored.contacts + confirmed).mapNotNull { (dog, last) -> last.putRight(now)?.let { dog to it } }
        return if (moved.isEmpty()) this else copy(confirmed = confirmed + moved)
    }

    fun contact(
        stored: Remembered,
        now: Moment,
    ): Contact {
        if (answeredAt != null) return Contact.UpToDate
        val last = confirmed[dogId] ?: stored.contacts[dogId]
        val lastContact =
            when {
                last != null -> last.seenFrom(now)?.let(LastContact::At) ?: LastContact.Unknown
                stored.isIncomplete -> LastContact.Unknown
                else -> LastContact.Never
            }
        val isPatient = now.sinceStart - unansweredFrom.sinceStart < PATIENCE
        return if (isPatient) Contact.Checking(lastContact) else Contact.NotUpToDate(lastContact)
    }

    /** At once when contact is made or lost, and otherwise now and then, because Android may end the app at any time. */
    fun toSave(): Map<String, Moment> =
        confirmed.filter { (dog, contact) ->
            val last = saved[dog] ?: return@filter true
            val mayWait = answeredAt != null && dog == dogId
            if (mayWait) contact.sinceStart - last.sinceStart >= SAVE_EVERY else contact != last
        }

    /** Whether or not it went well, so that a full phone isn't asked every second. */
    fun handedOver(contacts: Map<String, Moment>): ContactWatch = copy(saved = saved + contacts)

    /** What a page that closes has to save, however little it is. */
    fun unsaved(): Map<String, Moment> = confirmed.filter { (dog, contact) -> contact != saved[dog] }

    companion object {
        val LONGEST_SILENCE: Duration = Duration.ofSeconds(5)
        val PATIENCE: Duration = Duration.ofSeconds(5)
        val SAVE_EVERY: Duration = Duration.ofMinutes(1)

        /** Firestore asks for a sign of life after 30 s, waits 20 s, and tries again for 10 s before it says so. */
        val NOTICED_WITHIN: Duration = Duration.ofSeconds(90)
    }
}
