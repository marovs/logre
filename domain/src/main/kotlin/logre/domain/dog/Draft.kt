package logre.domain.dog

import java.io.Serializable

/** What a person has typed in a form, before any of it is checked. */
interface Draft : Serializable {
    /**
     * Only what would be lost: without spaces that are never stored, fields that the form no longer shows, and a yes
     * to something that has to be asked again anyway.
     */
    val entered: Draft
}

/** Whether a person has changed anything from what they were [shown] when the form was opened. */
fun Draft.differsFrom(shown: Draft): Boolean = entered != shown.entered
