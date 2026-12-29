package logre.app.today

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.app.LogreApplication
import logre.app.data.AccessLostException
import logre.app.data.ClosedNotices
import logre.app.data.DogRepository
import logre.app.data.MealRepository
import logre.app.data.MemberRepository
import logre.app.data.NoConnectionException
import logre.app.data.NotNotedException
import logre.app.data.Observed
import logre.app.data.RefusedException
import logre.app.data.STOP_AFTER_MILLIS
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.StorageException
import logre.app.data.days
import logre.app.data.nights
import logre.app.data.shown
import logre.app.data.today
import logre.app.ui.savedValue
import logre.domain.dog.AdultDraft
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.adultWeightQuestions
import logre.domain.dog.check
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.foodsBefore
import logre.domain.food.recentChanges
import logre.domain.food.undo
import logre.domain.meal.APPETITE_DAYS
import logre.domain.meal.Meal
import logre.domain.meal.MealDraft
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.MealToLog
import logre.domain.meal.PoorAppetite
import logre.domain.meal.Resolution
import logre.domain.meal.ServedFood
import logre.domain.meal.ShownMeal
import logre.domain.meal.answered
import logre.domain.meal.answeredBefore
import logre.domain.meal.check
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mayBeYesterday
import logre.domain.meal.mealToLog
import logre.domain.meal.mealsOn
import logre.domain.meal.poorAppetite
import logre.domain.meal.unansweredBefore
import logre.domain.meal.yesterdaysMeals
import java.io.Serializable
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One dog's day. */
data class ShownDay(
    val record: DogRecord,
    val date: LocalDate,
    val plan: DayPlan,
    val meals: List<ShownMeal>,
    /** Everything logged in the last days. */
    val logged: List<Meal> = emptyList(),
    val yesterday: List<ShownMeal> = emptyList(),
    /** Meals from earlier days where nobody has said whether the dog was fed twice. */
    val unanswered: List<ShownMeal> = emptyList(),
    /** Double logs from before yesterday that somebody has answered. */
    val answered: List<ShownMeal> = emptyList(),
    /** Yesterday's meals can still be given. */
    val isNight: Boolean = false,
    val changes: List<PlanChange> = emptyList(),
    /** What the dog got before the first of several [changes], when that is known. */
    val foodsBefore: List<ServedFood>? = null,
    val appetite: PoorAppetite? = null,
    val asksAboutAdultWeight: Boolean = false,
)

/** A log that somebody writes or corrects. */
data class MealForm(
    val session: Session,
    val dogId: String,
    val meal: MealToLog,
    /** What others had logged, as far as this person has been told. */
    val seen: Set<Resolution.Covered>,
    /** The log being corrected, as far as this person has been told. */
    val seenEntry: MealEntry? = meal.entry,
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    /** The person has pressed save once, and been told what somebody else has made of the log being corrected. */
    val isWarned: Boolean get() = !seenEntry.looksLike(meal.entry)
}

/** How much was eaten isn't in the form, so a note about it is no reason to ask. */
internal fun MealEntry?.looksLike(other: MealEntry?) =
    this?.copy(eatenPercent = null) == other?.copy(eatenPercent = null)

/** The meal is missing both yesterday and today, and it is night. */
data class DayQuestion(
    val dogId: String,
    val today: ShownMeal,
    val yesterday: ShownMeal,
    /** When the person tapped, which may be long before they answer. */
    val at: Instant,
) : Serializable {
    val date get() = today.meal.key.date
}

data class AdultForm(
    val session: Session,
    /** What the person was shown when they opened the form. */
    val before: DogRecord,
    /** The newest that the person has been told about. */
    val seen: LifeStage? = before.lifeStage,
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    /** The person has pressed save once, and been told what somebody else has changed. */
    val isWarned: Boolean get() = seen != before.lifeStage
}

sealed interface TodayState {
    data object Loading : TodayState

    data object CannotStart : TodayState

    data object AccessLost : TodayState

    data object NoStorage : TodayState

    data class Ready(
        val session: Session,
        val dogs: List<Dog>,
        /** Null without dogs, and for a moment while one is being read. */
        val shown: ShownDay?,
        /** By user ID. Also those who were removed, because the history mentions them. */
        val names: Map<String, String>,
        /** By user ID. Those who can feed the dog now. */
        val active: List<String>,
        val sent: Boolean,
        /** Everything was read from the server. Otherwise something may be missing or out of date. */
        val current: Boolean,
        val incomplete: Boolean,
    ) : TodayState
}

/** A log names the dog and the meal it was made for, also if the screen has moved on by then. */
interface TodayActions {
    fun tryAgain()

    fun select(dogId: String)

    fun given(
        dogId: String,
        shown: ShownMeal,
    )

    fun undo(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    )

    fun restore(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    )

    /** Without an [entry] it is a new log. */
    fun open(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry? = null,
    )

    /** The answer to a [DayQuestion]. Null closes it. */
    fun chooseDay(meal: ShownMeal?)

    /** Null means that all of it was eaten. */
    fun eaten(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
        percent: Int?,
    )

    /** Null takes the answer back. */
    fun answer(
        dogId: String,
        shown: ShownMeal,
        answer: Resolution.Answer?,
    )

    fun undo(
        dogId: String,
        change: PlanChange,
    )

    fun close(change: PlanChange)

    /** Feeds the dog the proposed amount, or keeps the one it gets if [accept] is false. */
    fun answer(
        dogId: String,
        appetite: PoorAppetite,
        accept: Boolean,
    )

    fun openAdultForm(dogId: String)
}

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val meals: MealRepository,
    private val members: MemberRepository,
    private val closedNotices: ClosedNotices,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    TodayActions {
    private val attempts = MutableStateFlow(0)
    private val selected = saved.getMutableStateFlow<String?>("dog", null)
    private val lastLogRefused = MutableStateFlow(false)

    private val openMeal = saved.savedValue<MealForm>("meal")
    private val openQuestion = saved.savedValue<DayQuestion>("question")
    private val openAdult = saved.savedValue<AdultForm>("adult")

    val refused: StateFlow<Boolean> = lastLogRefused.asStateFlow()
    val mealForm: StateFlow<MealForm?> = openMeal.flow
    val question: StateFlow<DayQuestion?> = openQuestion.flow
    val adultForm: StateFlow<AdultForm?> = openAdult.flow

    val state: StateFlow<TodayState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), TodayState.Loading)

    override fun tryAgain() {
        attempts.value++
    }

    override fun select(dogId: String) {
        selected.value = dogId
    }

    override fun given(
        dogId: String,
        shown: ShownMeal,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        val now = clock.instant()
        val day = ready.shown?.takeIf { it.record.dog.id == dogId }
        val yesterday = day?.run { record.mayBeYesterday(shown, now, record.yesterdaysMeals(now, logged)) }
        if (yesterday == null) {
            log(ready, dogId, shown, now)
        } else {
            openQuestion.value = DayQuestion(dogId, shown, yesterday, now)
        }
    }

    override fun chooseDay(meal: ShownMeal?) {
        val question = openQuestion.value ?: return
        val ready = state.value as? TodayState.Ready ?: return
        openQuestion.value = null
        if (question.date != clock.today(ready.session)) return
        if (meal != null) log(ready, question.dogId, meal, question.at)
    }

    /** Somebody may have logged the meal since it was shown. Then the person is told before anything is stored. */
    private fun log(
        ready: TodayState.Ready,
        dogId: String,
        shown: ShownMeal,
        at: Instant,
    ) {
        val latest = ready.latest(dogId, shown.meal.key) ?: shown.meal
        if (latest.current.any { it.by == ready.session.uid }) return
        if (latest.status != MealStatus.NotLogged) return open(ready, dogId, shown.copy(meal = latest), null, at)
        val entry = shown.givenAsPlanned(ready.session.uid, at).copy(loggedAt = clock.instant())
        store { meals.log(ready.session, dogId, shown.meal.key, entry) }
    }

    override fun undo(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    ) = correct(dogId, shown, entry, entry.copy(deleted = true))

    override fun restore(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    ) = correct(dogId, shown, entry, entry.copy(deleted = false))

    override fun eaten(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
        percent: Int?,
    ) = correct(dogId, shown, entry, entry.copy(eatenPercent = percent))

    private fun correct(
        dogId: String,
        shown: ShownMeal,
        before: MealEntry,
        after: MealEntry,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        store { meals.correct(ready.session, dogId, shown.meal.key, before, after) }
    }

    override fun answer(
        dogId: String,
        shown: ShownMeal,
        answer: Resolution.Answer?,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        val question = shown.meal.status as? MealStatus.LoggedBySeveral
        if (answer != null && question == null) return
        val resolution = answer?.let { question?.answered(it, ready.session.uid, clock.instant()) }
        store { meals.answer(ready.session, dogId, shown.meal.key, resolution) }
    }

    override fun open(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry?,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        open(ready, dogId, shown, entry, clock.instant())
    }

    private fun open(
        ready: TodayState.Ready,
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry?,
        at: Instant,
    ) {
        val record = ready.shown?.record?.takeIf { it.dog.id == dogId } ?: return
        val meal = record.mealToLog(shown, entry, ready.session.uid, at)
        openMeal.value = MealForm(ready.session, dogId, meal, shown.meal.current.covered())
    }

    fun now(): Instant = clock.instant()

    fun closeMeal() {
        openMeal.value = null
    }

    /** Stays open when somebody else has logged the meal, or changed the log, meanwhile. Saving once more stores it. */
    fun save(draft: MealDraft) {
        val form = openMeal.value ?: return
        val ready = state.value as? TodayState.Ready ?: return
        val key = form.meal.shown.meal.key
        val latest = ready.latest(form.dogId, key) ?: return
        val entry = form.meal.check(draft, clock.instant()) ?: return
        val before = form.meal.entry
        val now = latest.entries.find { it.key == before?.key }
        val logged = latest.current.covered()
        when {
            before != null && now == null -> tellNotSaved()
            before != null && !now.looksLike(form.seenEntry) -> {
                openMeal.value = form.copy(seenEntry = now)
                return
            }
            before != null -> {
                val shown = before.copy(deleted = now?.deleted == true)
                store { meals.correct(form.session, form.dogId, key, shown, entry) }
            }
            !form.seen.containsAll(logged) -> {
                openMeal.value = form.copy(seen = form.seen + logged)
                return
            }
            else -> store { meals.log(form.session, form.dogId, key, entry) }
        }
        closeMeal()
    }

    override fun undo(
        dogId: String,
        change: PlanChange,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        val record = ready.shown?.record?.takeIf { it.dog.id == dogId } ?: return tellNotSaved()
        when (change) {
            is PlanChange.BySetting -> {
                val undone = record.undo(change, ready.shown.date, clock.instant()) ?: return tellNotSaved()
                store { dogs.change(ready.session, dogId, change.setting, undone) }
            }
            is PlanChange.MealsTomorrow -> {
                val undone = record.undo(change, clock.instant()) ?: return tellNotSaved()
                store { dogs.change(ready.session, dogId, change.setting, undone) }
            }
            is PlanChange.ByWeight -> {
                val undone = record.undo(change) ?: return tellNotSaved()
                store { dogs.change(ready.session, dogId, undone) }
            }
            is PlanChange.WeightChanged, is PlanChange.SettingChanged, is PlanChange.FoodCorrected -> Unit
        }
    }

    override fun close(change: PlanChange) {
        viewModelScope.launch { closedNotices.close(change.id) }
    }

    /** Storing the same amount again starts a new count, so that nobody is asked about the same days twice. */
    override fun answer(
        dogId: String,
        appetite: PoorAppetite,
        accept: Boolean,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        val record = ready.shown?.record?.takeIf { it.dog.id == dogId } ?: return tellNotSaved()
        val amount = if (accept) appetite.proposed ?: return else appetite.amount
        if (record.amount != appetite.amount) return tellNotSaved()
        store { dogs.addSetting(ready.session, dogId, amount) }
    }

    override fun openAdultForm(dogId: String) {
        val ready = state.value as? TodayState.Ready ?: return
        val day = ready.shown?.takeIf { it.record.dog.id == dogId } ?: return
        openAdult.value = AdultForm(ready.session, day.record)
    }

    fun closeAdult() {
        openAdult.value = null
    }

    /** Stays open when somebody else has confirmed another target in the meantime. Saving once more replaces it. */
    fun save(draft: AdultDraft) {
        val form = openAdult.value ?: return
        val dogId = form.before.dog.id
        val latest = (state.value as? TodayState.Ready)?.shown?.record?.takeIf { it.dog.id == dogId } ?: return
        val adult = draft.check(latest.adultWeight) ?: return
        if (latest.lifeStage != form.seen) {
            openAdult.value = form.copy(seen = latest.lifeStage)
            return
        }
        if (adult != latest.lifeStage) store { dogs.addSetting(form.session, dogId, adult) }
        closeAdult()
    }

    private fun tellNotSaved() {
        lastLogRefused.value = true
    }

    /** Never waits for the server, which may be out of reach. What was stored shows in [state] at once. */
    private fun store(write: suspend () -> Unit) {
        lastLogRefused.value = false
        viewModelScope.launch {
            try {
                write()
            } catch (_: NotNotedException) {
                tellNotSaved()
            } catch (_: RefusedException) {
            }
        }
    }

    private fun observe(): Flow<TodayState> =
        flow {
            if (state.value !is TodayState.Ready) emit(TodayState.Loading)
            val session = sessions.open()
            val list = dogs.observeDogs(session)
            val day =
                combine(list.shown(selected), clock.days(session), ::Pair).flatMapLatest { (dog, date) ->
                    if (dog == null) flowOf(null) else observeDay(session, dog, date)
                }
            emitAll(
                combine(list, day, members.observe(session)) { read, shown, everyone ->
                    TodayState.Ready(
                        session = session,
                        dogs = read.value,
                        shown = shown?.value,
                        names = everyone.value.associate { it.uid to it.name },
                        active = everyone.value.filter { it.isActive }.map { it.uid },
                        sent = read.sent && shown?.sent != false,
                        current = read.current && shown?.current != false,
                        incomplete = read.incomplete || shown?.incomplete == true,
                    )
                },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(TodayState.CannotStart)
                is AccessLostException -> emit(TodayState.AccessLost)
                is StorageException -> emit(TodayState.NoStorage)
                else -> throw it
            }
        }

    private fun observeDay(
        session: Session,
        dog: Dog,
        date: LocalDate,
    ): Flow<Observed<ShownDay>> =
        combine(
            dogs.observeRecord(session, dog),
            meals.observe(session, dog.id, date.minusDays(DAYS_BACK)),
            clock.nights(session),
            closedNotices.observe(),
        ) { record, logged, isNight, closed ->
            Observed(
                value = shownDay(record.value, date, logged.value, isNight, closed),
                sent = record.sent && logged.sent,
                current = record.current && logged.current,
                incomplete = record.incomplete || logged.incomplete,
            )
        }

    private fun shownDay(
        record: DogRecord,
        date: LocalDate,
        logged: List<Meal>,
        isNight: Boolean,
        closed: Set<String>,
    ): ShownDay {
        val plan = record.plan(date)
        val now = clock.instant()
        val changes = record.recentChanges(date, now).filter { it.id !in closed }
        return ShownDay(
            record = record,
            date = date,
            plan = plan,
            meals = record.mealsOn(date, logged, plan),
            logged = logged,
            yesterday = record.yesterdaysMeals(now, logged),
            isNight = isNight,
            unanswered = record.unansweredBefore(date, logged),
            answered = record.answeredBefore(date.minusDays(1), logged),
            changes = changes,
            foodsBefore = record.foodsBefore(changes, date, now),
            appetite = record.poorAppetite(logged, date),
            asksAboutAdultWeight = record.adultWeightQuestions(clock).isNotEmpty(),
        )
    }

    companion object {
        /** As many as [poorAppetite] looks at. */
        private const val DAYS_BACK = APPETITE_DAYS

        val Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as LogreApplication
                    TodayViewModel(
                        app.sessions,
                        app.dogs,
                        app.meals,
                        app.members,
                        app.closedNotices,
                        app.clock,
                        createSavedStateHandle(),
                    )
                }
            }
    }
}

/** The meal as it is now. Null if another dog is shown, or while the dog is being read. */
internal fun TodayState.Ready.latest(
    dogId: String,
    key: MealKey,
): Meal? = shown?.takeIf { it.record.dog.id == dogId }?.run { logged.find { it.key == key } ?: Meal(key) }

private fun List<MealEntry>.covered() = map { it.covered }.toSet()
