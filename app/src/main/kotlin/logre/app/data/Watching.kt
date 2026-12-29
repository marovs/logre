package logre.app.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import logre.domain.dog.Dog
import logre.domain.meal.isNight
import java.time.Clock
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

internal const val STOP_AFTER_MILLIS = 5_000L
private val DAY_CHECK = 30.seconds

internal fun Clock.today(session: Session): LocalDate = instant().atZone(session.timeZone).toLocalDate()

/** The household's day, which changes while the screen is open. */
internal fun Clock.days(session: Session): Flow<LocalDate> =
    flow {
        while (true) {
            emit(today(session))
            delay(DAY_CHECK)
        }
    }.distinctUntilChanged()

/** Whether yesterday's meals can still be given, which changes while the screen is open. */
internal fun Clock.nights(session: Session): Flow<Boolean> =
    flow {
        while (true) {
            emit(isNight(instant(), session.timeZone))
            delay(DAY_CHECK)
        }
    }.distinctUntilChanged()

/** The selected dog, or the oldest one. That one stays selected if an older dog arrives. */
internal fun Flow<Observed<List<Dog>>>.shown(selected: MutableStateFlow<String?>): Flow<Dog?> =
    combine(this, selected) { read, id -> read.value.find { it.id == id } ?: read.value.firstOrNull() }
        .onEach { shown -> if (shown != null) selected.compareAndSet(null, shown.id) }
        .distinctUntilChanged()
