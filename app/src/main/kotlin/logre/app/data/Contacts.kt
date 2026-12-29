package logre.app.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.takeWhile
import logre.domain.contact.Contact
import logre.domain.contact.ContactWatch
import logre.domain.contact.LastContact
import logre.domain.contact.Moment
import logre.domain.contact.Remembered
import kotlin.time.Duration.Companion.seconds

/** What decides whether a page is up to date. */
data class PageRead(
    val dogId: String?,
    /** The server has answered every read that the page is built from. */
    val isAnswered: Boolean,
)

data class Followed<out T>(
    val page: T,
    val contact: Contact,
)

/** What a page says about itself until [Contacts] has added the time. */
fun contact(isAnswered: Boolean): Contact = if (isAnswered) Contact.UpToDate else Contact.Checking(LastContact.Unknown)

/** Tells whether a page is up to date, and keeps the time of the last contact while it is. */
class Contacts(
    private val saved: SavedContacts,
    private val now: () -> Moment,
) {
    private sealed interface Event<out T> {
        data class Page<T>(
            val page: T,
        ) : Event<T>

        data class Stored(
            val contacts: Remembered,
        ) : Event<Nothing>

        data object Beat : Event<Nothing>
    }

    private class Following<T : Any>(
        var page: T?,
        var watch: ContactWatch,
        val keeps: Boolean,
        var stored: Remembered = Remembered(isIncomplete = true),
    )

    /** For a page that [follow] is a part of. */
    fun whileWatched(): SharingStarted = WhileWatched { now().sinceStart }

    /** Opens a page, maybe again. What was shown [before] comes first, because opening may wait for the server. */
    fun <T : Any> open(
        sessions: Sessions,
        before: T?,
        session: (T) -> Session,
        read: (T) -> PageRead,
        keeps: Boolean,
        pages: (Session) -> Flow<T>,
    ): Flow<Followed<T>> =
        flow {
            val opened = before?.let(session) ?: sessions.open()
            val all = if (before == null) pages(opened) else flow { emitAll(pages(sessions.open())) }
            emitAll(follow(opened, before, all, keeps, read))
        }

    /**
     * Starts with what was shown [before], which the server hasn't answered for this time. Reads the [pages] anew when
     * the phone has slept, because the old answers say nothing about what happened meanwhile. Only a page that reads
     * everything Today is built from [keeps] its time. From any other, the time would be too new for Today.
     */
    fun <T : Any> follow(
        session: Session,
        before: T?,
        pages: Flow<T>,
        keeps: Boolean = true,
        read: (T) -> PageRead,
    ): Flow<Followed<T>> =
        flow {
            val start = ContactWatch(before?.let(read)?.dogId.orEmpty(), now())
            val following = Following(before, start, keeps)
            while (true) {
                try {
                    followWhileAwake(following, session, pages, read)
                } finally {
                    following.save(session, following.watch.unsaved())
                }
                following.watch = following.watch.startedAgain(now())
            }
        }.distinctUntilChanged()

    private suspend fun <T : Any> FlowCollector<Followed<T>>.followWhileAwake(
        following: Following<T>,
        session: Session,
        pages: Flow<T>,
        read: (T) -> PageRead,
    ) = with(following) {
        page?.let { emit(Followed(it, watch.contact(stored, now()))) }
        merge(saved.observe(session.householdId).map { Event.Stored(it) }, pages.map { Event.Page(it) }, beats())
            .takeWhile { !watch.hasSlept(now()) }
            .collect { event ->
                val now = now()
                when (event) {
                    is Event.Page -> {
                        page = event.page
                        val shown = read(event.page)
                        watch = watch.shows(shown.dogId.orEmpty(), shown.isAnswered, now)
                    }
                    is Event.Stored -> stored = event.contacts
                    is Event.Beat -> watch = watch.beat(now)
                }
                watch = watch.putRight(stored, now)
                save(session, watch.toSave())
                page?.let { emit(Followed(it, watch.contact(stored, now))) }
            }
    }

    private fun Following<*>.save(
        session: Session,
        contacts: Map<String, Moment>,
    ) {
        if (keeps) saved.save(session.householdId, contacts)
        watch = watch.handedOver(contacts)
    }

    private fun beats(): Flow<Event<Nothing>> =
        flow {
            while (true) {
                delay(BEAT)
                emit(Event.Beat)
            }
        }

    private companion object {
        val BEAT = 1.seconds
    }
}
