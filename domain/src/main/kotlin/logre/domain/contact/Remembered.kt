package logre.domain.contact

/** What the phone has stored about the last contact, by dog. */
data class Remembered(
    val contacts: Map<String, Moment> = emptyMap(),
    /** Something was stored that can't be read. A dog without a time may then have had one. */
    val isIncomplete: Boolean = false,
)
