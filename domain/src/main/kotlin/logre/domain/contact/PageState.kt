package logre.domain.contact

/** Everything but [Ready] is the same for all pages. */
sealed interface PageState<out T : Any> {
    data object Loading : PageState<Nothing>

    /** There is nothing on the phone to show, and no connection to read it with. */
    data object CannotStart : PageState<Nothing>

    data object AccessLost : PageState<Nothing>

    /** The phone can't read or save its own files. */
    data object NoStorage : PageState<Nothing>

    data class Ready<out T : Any>(
        val page: T,
    ) : PageState<T>

    /** Null until the page can be shown. */
    val ready: T? get() = (this as? Ready<T>)?.page
}
