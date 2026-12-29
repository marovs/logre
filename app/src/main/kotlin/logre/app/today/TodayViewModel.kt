package logre.app.today

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.app.data.AccessLostException
import logre.app.data.ClosedNotices
import logre.app.data.Contacts
import logre.app.data.DogRepository
import logre.app.data.MealRepository
import logre.app.data.MemberRepository
import logre.app.data.NoConnectionException
import logre.app.data.NotNotedException
import logre.app.data.Observed
import logre.app.data.PageRead
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.StorageException
import logre.app.data.contact
import logre.app.data.days
import logre.app.data.nights
import logre.app.data.shown
import logre.app.data.ticks
import logre.app.data.today
import logre.app.ui.savedValue
import logre.domain.dog.AdultDraft
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.WeightQuestion
import logre.domain.dog.adultWeightQuestions
import logre.domain.dog.answer
import logre.domain.dog.check
import logre.domain.dog.isAnswered
import logre.domain.food.PlanChange
import logre.domain.food.foodsBefore
import logre.domain.food.isUndone
import logre.domain.food.recentChanges
import logre.domain.food.undo
import logre.domain.meal.APPETITE_DAYS
import logre.domain.meal.Meal
import logre.domain.meal.MealDraft
import logre.domain.meal.MealEntry
import logre.domain.meal.MealStatus
import logre.domain.meal.NeedsAnswer
import logre.domain.meal.PoorAppetite
import logre.domain.meal.Resolution
import logre.domain.meal.ShownMeal
import logre.domain.meal.answered
import logre.domain.meal.answeredBefore
import logre.domain.meal.check
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mayBeYesterday
import logre.domain.meal.mealToLog
import logre.domain.meal.mealsOn
import logre.domain.meal.needsAnswer
import logre.domain.meal.poorAppetite
import logre.domain.meal.unansweredBefore
import logre.domain.meal.yesterdaysMeals
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val meals: MealRepository,
    private val members: MemberRepository,
    private val closedNotices: ClosedNotices,
    private val contacts: Contacts,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    TodayActions {
    private val attempts = MutableStateFlow(0)
    private val selected = saved.getMutableStateFlow<String?>("dog", null)
    private val lastChangeRefused = MutableStateFlow(false)

    private val openMeal = saved.savedValue<MealForm>("meal")
    private val openQuestion = saved.savedValue<DayQuestion>("question")
    private val openAdult = saved.savedValue<AdultForm>("adult")

    val refused: StateFlow<Boolean> = lastChangeRefused.asStateFlow()
    val mealForm: StateFlow<MealForm?> = openMeal.flow
    val question: StateFlow<DayQuestion?> = openQuestion.flow
    val adultForm: StateFlow<AdultForm?> = openAdult.flow

    val state: StateFlow<TodayState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, contacts.whileWatched(), TodayState.Loading)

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
        forgetNotSaved()
        storeMeal { meals.log(ready.session, dogId, shown.meal.key, entry) }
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
        forgetNotSaved()
        storeMeal { meals.correct(ready.session, dogId, shown.meal.key, before, after) }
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
        forgetNotSaved()
        storeMeal { meals.answer(ready.session, dogId, shown.meal.key, resolution) }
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
                storeMeal { meals.correct(form.session, form.dogId, key, shown, entry) }
            }
            !form.seen.containsAll(logged) -> {
                openMeal.value = form.copy(seen = form.seen + logged)
                return
            }
            else -> storeMeal { meals.log(form.session, form.dogId, key, entry) }
        }
        closeMeal()
    }

    override fun undo(
        dogId: String,
        change: PlanChange,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        val record = ready.shown?.expected?.takeIf { it.dog.id == dogId } ?: return tellNotSaved()
        if (record.isUndone(change)) return
        forgetNotSaved()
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
        val day = ready.shown?.takeIf { it.record.dog.id == dogId } ?: return tellNotSaved()
        val record = day.expected
        val amount = if (accept) appetite.proposed ?: return else appetite.amount
        val isAnswered = record != day.record && record.poorAppetite(day.logged, day.date) == null
        if (isAnswered && record.amount == amount) return
        if (isAnswered || record.amount != appetite.amount) return tellNotSaved()
        forgetNotSaved()
        store { dogs.addSetting(ready.session, dogId, amount) }
    }

    override fun answer(
        dogId: String,
        question: WeightQuestion,
        use: Boolean,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        forgetNotSaved()
        val day = ready.shown?.takeIf { it.record.dog.id == dogId } ?: return tellNotSaved()
        if (day.expected.isAnswered(question, use, ready.session.uid)) return
        val change = day.expected.answer(question, use, stored = day.record) ?: return tellNotSaved()
        store { dogs.change(ready.session, dogId, change) }
    }

    override fun openAdultForm(dogId: String) {
        val ready = state.value as? TodayState.Ready ?: return
        val day = ready.shown?.takeIf { it.record.dog.id == dogId } ?: return
        openAdult.value = AdultForm(ready.session, day.expected, under = day.under)
    }

    fun closeAdult() {
        openAdult.value = null
    }

    /** Stays open when somebody else has confirmed another target in the meantime. Saving once more replaces it. */
    fun save(draft: AdultDraft) {
        val form = openAdult.value ?: return
        val dogId = form.before.dog.id
        val latest = (state.value as? TodayState.Ready)?.shown?.expected?.takeIf { it.dog.id == dogId } ?: return
        val adult = draft.check(latest.adultWeight) ?: return
        if (latest.lifeStage != form.seen) {
            openAdult.value = form.copy(seen = latest.lifeStage)
            return
        }
        if (adult != latest.lifeStage) store { dogs.addSetting(form.session, dogId, adult) }
        closeAdult()
    }

    private fun tellNotSaved() {
        lastChangeRefused.value = true
    }

    /** Only for taps on Today itself. A change may have failed while a form hid the message. */
    private fun forgetNotSaved() {
        lastChangeRefused.value = false
    }

    /** Never waits for the server, which may be out of reach. What was stored shows in [state] at once. */
    private fun store(write: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                write()
            } catch (_: NotNotedException) {
                tellNotSaved()
            } catch (_: RefusedException) {
            }
        }
    }

    /** The list of unsaved logs tells about a meal that failed, however it failed. */
    private fun storeMeal(write: suspend () -> Unit) =
        store {
            try {
                write()
            } catch (_: NotNotedException) {
            }
        }

    private fun observe(): Flow<TodayState> =
        flow {
            val before = state.value as? TodayState.Ready
            if (before == null) emit(TodayState.Loading)
            val read = { page: TodayState.Ready -> PageRead(page.shown?.run { record.dog.id }, page.current) }
            emitAll(
                contacts
                    .open(sessions, before, TodayState.Ready::session, read, keeps = true, ::observe)
                    .map { (page, contact) -> page.copy(contact = contact) },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(TodayState.CannotStart)
                is AccessLostException -> emit(TodayState.AccessLost)
                is StorageException -> emit(TodayState.NoStorage)
                else -> throw it
            }
        }

    private fun observe(session: Session): Flow<TodayState.Ready> {
        val list = dogs.observeDogs(session)
        val day =
            combine(list.shown(selected), clock.days(session), ::Pair).flatMapLatest { (dog, date) ->
                if (dog == null) flowOf(null) else observeDay(session, dog, date)
            }
        val waiting = observeWaiting(session, list.map { it.value }.distinctUntilChanged())
        return combine(list, day, members.observe(session), waiting) { read, shown, everyone, needsAnswer ->
            TodayState.Ready(
                session = session,
                dogs = read.value,
                shown = shown?.value,
                names = everyone.value.associate { it.uid to it.name },
                active = everyone.value.filter { it.isActive }.map { it.uid },
                sent = read.sent && shown?.sent != false,
                contact = contact(read.current && everyone.current && (shown?.current ?: read.value.isEmpty())),
                incomplete = read.incomplete || shown?.incomplete == true,
                needsAnswer = needsAnswer,
            )
        }
    }

    /**
     * What waits for an answer, for each of several dogs. Starts with what was shown, so that Today never waits for it.
     * Also reads the dog that is shown, which Firestore does once, so that another choice of dog reads nothing anew.
     */
    private fun observeWaiting(
        session: Session,
        dogs: Flow<List<Dog>>,
    ): Flow<Map<String, Set<NeedsAnswer>>> =
        combine(dogs, clock.days(session), ::Pair).flatMapLatest { (all, date) ->
            if (all.size < 2) {
                flowOf(emptyMap())
            } else {
                combine(all.map { observeWaiting(session, it, date) }) { it.toMap() }
            }
        }

    private fun observeWaiting(
        session: Session,
        dog: Dog,
        date: LocalDate,
    ): Flow<Pair<String, Set<NeedsAnswer>>> =
        combine(
            dogs.observeRecord(session, dog),
            meals.observe(session, dog.id, date.minusDays(DAYS_BACK)),
        ) { record, logged -> record.value.needsAnswer(date, logged.value) }
            .onStart { emit((state.value as? TodayState.Ready)?.needsAnswer?.get(dog.id).orEmpty()) }
            .distinctUntilChanged()
            .map { dog.id to it }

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
                value =
                    shownDay(
                        record.value,
                        date,
                        logged.value,
                        isNight,
                        closed,
                    ).copy(expected = record.expected, under = record.under),
                sent = record.sent && logged.sent,
                current = record.current && logged.current,
                incomplete = record.incomplete || logged.incomplete,
            )
        }.flatMapLatest { day ->
            clock.ticks().map { now -> day.copy(value = day.value.at(now)) }.distinctUntilChanged()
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
    }
}

private fun List<MealEntry>.covered() = map { it.covered }.toSet()
