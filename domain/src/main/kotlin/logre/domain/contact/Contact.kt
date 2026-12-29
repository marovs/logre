package logre.domain.contact

import java.time.Instant

/** Whether somebody else can have changed what a page shows without this phone knowing it. */
sealed interface Contact {
    data object UpToDate : Contact

    /** The server hasn't answered yet, but it has only been a few seconds. */
    data class Checking(
        val last: LastContact,
    ) : Contact

    data class NotUpToDate(
        val last: LastContact,
    ) : Contact
}

/** When everything on the page was last known to be the same as on the server. May be too old, but never too new. */
sealed interface LastContact {
    data class At(
        val time: Instant,
    ) : LastContact

    data object Never : LastContact

    /** The clock has been changed, or the phone can't read what it stored. */
    data object Unknown : LastContact
}
