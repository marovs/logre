package logre.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import logre.app.data.AccessLostException
import logre.app.data.BodyCheckRepository
import logre.app.data.ClosedNotices
import logre.app.data.Contacts
import logre.app.data.DogRepository
import logre.app.data.EventRepository
import logre.app.data.MealRepository
import logre.app.data.Member
import logre.app.data.MemberRepository
import logre.app.data.NewInvite
import logre.app.data.NotNotedException
import logre.app.data.Observed
import logre.app.data.Reading
import logre.app.data.RefusedException
import logre.app.data.SavedContacts
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.Unsettled
import logre.app.data.changesTo
import logre.app.data.documentForFirestore
import logre.app.data.eventFrom
import logre.app.data.eventsFrom
import logre.app.data.fields
import logre.app.data.plain
import logre.app.data.unreadAtFirst
import logre.app.data.unreadIfItFails
import logre.app.data.withLate
import logre.domain.contact.Moment
import logre.domain.contact.Remembered
import logre.domain.dog.AdultWeight
import logre.domain.dog.BodyCheck
import logre.domain.dog.Dog
import logre.domain.dog.DogChange
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealName
import logre.domain.dog.MealSlot
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.Sex
import logre.domain.dog.UsualMeal
import logre.domain.dog.Versioned
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.event.Event
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.food.withChanges
import logre.domain.household.InviteCode
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.Resolution
import logre.domain.unsaved.FieldPath
import logre.domain.unsaved.NotedWrite
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

class TestClock(
    var now: Instant,
) : Clock() {
    override fun instant() = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId) = this
}

class FakeSessions(
    private val session: Session,
) : Sessions {
    var fails: Exception? = null

    /** Held, it waits, like when the server has to be asked first. */
    var opens = CompletableDeferred(Unit)

    override suspend fun open(): Session {
        opens.await()
        return fails?.let { throw it } ?: session
    }
}

/** Shows every change once it is noted and only then waits for the server, like Firestore does. */
class FakeDogs(
    private val clock: TestClock,
) : DogRepository {
    val records = MutableStateFlow(emptyList<DogRecord>())
    val isCurrent = MutableStateFlow(true)
    val isListCurrent = MutableStateFlow(true)
    val changes = mutableListOf<WeightChange>()
    val edits = mutableListOf<DogChange>()
    var server = CompletableDeferred(Unit)

    /** Held, the phone has not noted what is written. If it fails, nothing is stored. */
    var note = CompletableDeferred(Unit)
    private val coming = MutableStateFlow(emptyList<Pair<String, (DogRecord) -> DogRecord>>())
    private val under = MutableStateFlow(emptyList<Set<Versioned>>())
    private val added = MutableStateFlow(emptyList<Dog>())
    var observeFails: Exception? = null
    private var ids = 0

    override fun observeDogs(session: Session) =
        combine(records, added, isListCurrent) { all, added, isCurrent ->
            val stored = all.map { it.dog }
            Observed(
                value = stored,
                sent = added.isEmpty(),
                current = isCurrent,
                incomplete = false,
                expected = stored + added.filter { new -> stored.none { it.id == new.id } },
            )
        }

    /** Give it to another view model to start the app again, and not to have a new phone. */
    var kept = KeptChanges()

    override fun observeRecord(
        session: Session,
        dog: Dog,
        tells: Boolean,
    ): Flow<Observed<DogRecord>> = read(dog).withLate(kept, session, dog.id, clock, tells)

    private fun read(dog: Dog): Flow<Observed<DogRecord>> =
        observeFails?.let { flow { throw it } } ?: combine(
            records.filter { all -> all.any { it.dog.id == dog.id } },
            isCurrent,
            coming,
            under,
        ) { all, isCurrent, coming, under ->
            val record = all.first { it.dog.id == dog.id }
            Observed(
                value = record,
                sent = coming.isEmpty(),
                current = isCurrent,
                incomplete = record.hasUnreadable,
                expected = record.with(coming),
                under = under.flatten().toSet() + if (coming.isEmpty()) emptySet() else record.documents(),
            )
        }

    private fun DogRecord.with(coming: List<Pair<String, (DogRecord) -> DogRecord>>) =
        coming.filter { it.first == dog.id }.fold(this) { expected, (_, change) -> change(expected) }

    private fun DogRecord.documents(): Set<Versioned> = (weights + settings + foods + dog).toSet()

    override fun newId() = "id${ids++}"

    override suspend fun add(
        session: Session,
        dog: Dog,
        settings: List<SettingValue>,
        weight: Weight,
    ) {
        val new = DogRecord(dog, listOf(weight), settings.map { it.stored(session) }, session.timeZone)
        added.value += dog
        try {
            note.await()
            if (records.value.any { it.dog.id == dog.id }) throw RefusedException()
            records.value += new
        } finally {
            added.value -= dog
        }
        server.await()
    }

    private fun SettingValue.stored(session: Session) =
        Setting(newId(), this, clock.now, clock.now, updatedBy = session.uid)

    private suspend fun write(
        dogId: String,
        change: (DogRecord) -> DogRecord,
    ) {
        val made = dogId to change
        val before =
            records.value
                .first { it.dog.id == dogId }
                .with(coming.value)
                .documents()
        under.value = under.value.plusElement(before)
        coming.value += made
        try {
            note.await()
            edit(dogId, change)
        } catch (e: NotNotedException) {
            under.value = under.value.minusElement(before)
            throw e
        } finally {
            coming.value -= made
        }
        server.await()
        under.value = under.value.minusElement(before)
    }

    override suspend fun change(
        session: Session,
        change: DogChange,
    ) {
        edits += change
        val settings = change.settings.map { it.stored(session) }
        val now = clock.now
        val (before, after) = change.before to change.after
        write(after.id) { record ->
            val dog =
                record.dog.copy(
                    name = if (after.name == before.name) record.dog.name else after.name,
                    birthDate = if (after.birthDate == before.birthDate) record.dog.birthDate else after.birthDate,
                    sex = if (after.sex == before.sex) record.dog.sex else after.sex,
                    breed = if (after.breed == before.breed) record.dog.breed else after.breed,
                    changedAt = now,
                    changedBy = session.uid,
                )
            record.copy(dog = if (before == after) record.dog else dog, settings = record.settings + settings)
        }
    }

    override suspend fun change(
        session: Session,
        dogId: String,
        change: WeightChange,
    ) {
        changes += change
        if (change.changesNothing) return
        val stored = change.stored(session.uid, clock.now)
        write(dogId) { record ->
            fun latest(
                before: Weight?,
                after: Weight,
            ) = record.weights.find { it.id == after.id }?.withChanges(before ?: after, after) ?: after
            val confirm = stored.confirm?.let { latest(change.confirm, it) }
            record.with(stored.copy(after = latest(change.before, stored.after), confirm = confirm))
        }
    }

    private fun Weight.withChanges(
        before: Weight,
        after: Weight,
    ) = after.copy(
        grams = if (after.grams == before.grams) grams else after.grams,
        measuredAt = if (after.measuredAt == before.measuredAt) measuredAt else after.measuredAt,
        deleted = if (after.deleted == before.deleted) deleted else after.deleted,
        decision = if (after.decision == before.decision) decision else after.decision,
        decidedAt = if (after.decision == before.decision) decidedAt else after.decidedAt,
        usedBefore = if (after.usedBefore == before.usedBefore) usedBefore else after.usedBefore,
    )

    override suspend fun addSetting(
        session: Session,
        dogId: String,
        value: SettingValue,
    ) {
        val setting = value.stored(session)
        write(dogId) { it.copy(settings = it.settings + setting) }
    }

    override suspend fun change(
        session: Session,
        dogId: String,
        before: Setting,
        after: Setting,
    ) {
        val changed = after.copy(updatedAt = clock.now, updatedBy = session.uid)
        write(dogId) { record ->
            record.copy(settings = record.settings.map { if (it.id == before.id) changed else it })
        }
    }

    override suspend fun saveFood(
        session: Session,
        dogId: String,
        before: Food?,
        after: Food,
        mix: FoodMix?,
    ) {
        val now = clock.now
        val setting = mix?.stored(session)
        write(dogId) { record ->
            val stored = record.foods.find { it.id == after.id }
            val new = if (stored == null || before == null) after else stored.withChanges(before, after)
            val stamped = new.copy(deleted = after.deleted, updatedAt = now, updatedBy = session.uid)
            record.copy(
                foods = record.foods.filter { it.id != after.id } + stamped,
                settings = record.settings + listOfNotNull(setting),
            )
        }
    }

    fun edit(
        dogId: String,
        change: (DogRecord) -> DogRecord,
    ) {
        records.value = records.value.map { if (it.dog.id == dogId) change(it) else it }
    }
}

/** Shows what is stored once it is noted, like [FakeDogs]. */
class FakeBodyChecks(
    private val clock: TestClock,
) : BodyCheckRepository {
    val stored = MutableStateFlow<Map<String, List<BodyCheck>>?>(emptyMap())
    val isCurrent = MutableStateFlow(true)
    val isIncomplete = MutableStateFlow(false)
    private val coming = MutableStateFlow(emptyList<Pair<String, BodyCheck>>())
    var note = CompletableDeferred(Unit)
    var server = CompletableDeferred(Unit)
    var observeFails: Exception? = null
    var writes = 0
    private var ids = 0

    override fun observe(
        session: Session,
        dogId: String,
    ): Flow<Observed<List<BodyCheck>?>> =
        observeFails?.let { flow<Observed<List<BodyCheck>>> { throw it }.unreadAtFirst().unreadIfItFails() }
            ?: combine(stored, isCurrent, isIncomplete, coming) { all, isCurrent, isIncomplete, coming ->
                val checks = all?.let { it[dogId].orEmpty() }
                Observed(
                    value = checks,
                    sent = coming.isEmpty(),
                    current = isCurrent,
                    incomplete = isIncomplete,
                    expected = checks?.with(coming.filter { it.first == dogId }.map { it.second }),
                )
            }

    private fun List<BodyCheck>.with(new: List<BodyCheck>) = filter { old -> new.none { it.id == old.id } } + new

    override fun newId() = "check${ids++}"

    override suspend fun add(
        session: Session,
        dogId: String,
        check: BodyCheck,
    ) = put(dogId, check.copy(changedBy = session.uid))

    override suspend fun setDeleted(
        session: Session,
        dogId: String,
        check: BodyCheck,
        deleted: Boolean,
    ) = put(dogId, check.copy(deleted = deleted, changedAt = clock.now, changedBy = session.uid))

    private suspend fun put(
        dogId: String,
        check: BodyCheck,
    ) {
        writes++
        val made = dogId to check
        coming.value += made
        try {
            note.await()
            val all = stored.value.orEmpty()
            stored.value = all + (dogId to all[dogId].orEmpty().with(listOf(check)))
        } finally {
            coming.value -= made
        }
        server.await()
    }
}

class FakeMeals : MealRepository {
    val stored = MutableStateFlow(emptyMap<Pair<String, MealKey>, Meal>())
    val isCurrent = MutableStateFlow(true)
    var server = CompletableDeferred(Unit)
    var observeFails: Exception? = null

    /** Like Firestore while it neither has a copy nor knows whether there is a connection. */
    var neverAnswers = false
    var neverAnswersAbout: String? = null

    /** The dog of every read that was started. */
    val observed = mutableListOf<String>()
    var writeFails: Exception? = null

    override fun observe(
        session: Session,
        dogId: String,
        from: LocalDate,
    ): Flow<Observed<List<Meal>>> {
        observed += dogId
        return when {
            neverAnswers || dogId == neverAnswersAbout -> flow { awaitCancellation() }
            else ->
                observeFails?.let { flow { throw it } } ?: combine(stored, isCurrent) { all, isCurrent ->
                    val meals = all.filterKeys { (dog, key) -> dog == dogId && key.date >= from }.values.toList()
                    Observed(meals, sent = true, current = isCurrent, incomplete = false)
                }
        }
    }

    override suspend fun log(
        session: Session,
        dogId: String,
        key: MealKey,
        entry: MealEntry,
    ) {
        put(dogId, key, entry)
        server.await()
    }

    override suspend fun correct(
        session: Session,
        dogId: String,
        key: MealKey,
        before: MealEntry,
        after: MealEntry,
    ) {
        val now =
            stored.value
                .getValue(dogId to key)
                .entries
                .single { it.key == before.key }
        val merged =
            now.copy(
                state = if (after.state == before.state) now.state else after.state,
                at = if (after.at == before.at) now.at else after.at,
                doneBy = if (after.doneBy == before.doneBy) now.doneBy else after.doneBy,
                foods = if (after.foods == before.foods) now.foods else after.foods,
                eatenPercent = if (after.eatenPercent == before.eatenPercent) now.eatenPercent else after.eatenPercent,
                deleted = if (after.deleted == before.deleted) now.deleted else after.deleted,
            )
        put(dogId, key, merged)
        server.await()
    }

    override suspend fun answer(
        session: Session,
        dogId: String,
        key: MealKey,
        resolution: Resolution?,
    ) {
        writeFails?.let { throw it }
        stored.value += (dogId to key) to stored.value.getValue(dogId to key).copy(resolution = resolution)
        server.await()
    }

    fun put(
        dogId: String,
        key: MealKey,
        entry: MealEntry,
    ) {
        writeFails?.let { throw it }
        val meal = stored.value[dogId to key] ?: Meal(key)
        val entries = meal.entries.filter { it.key != entry.key } + entry
        stored.value += (dogId to key) to meal.copy(entries = entries)
    }
}

internal fun <T> Flow<Observed<T>>.asReadings(): Flow<Reading<T>> = map { read -> { _: Unsettled -> read } }

internal fun <T> Flow<Reading<T>>.withNothingOnItsWay(): Flow<Observed<T>> = map { it(Unsettled()) }

/** Merges corrections as Firestore does, through the documents that the app stores. */
class FakeEvents(
    private val clock: TestClock,
) : EventRepository {
    private data class Coming(
        val dogId: String,
        val change: (List<Event>) -> List<Event>,
    )

    /** By dog. */
    val stored = MutableStateFlow(emptyMap<String, List<Event>>())
    val isCurrent = MutableStateFlow(true)
    var isIncomplete = false
    var neverAnswers = false
    var neverAnswersAboutDeleted = false

    /** The dog of every read that was started. */
    val observed = mutableListOf<String>()
    var isRefused = false
    var writes = 0
        private set
    var server = CompletableDeferred(Unit)

    /** Held, the phone has not noted what is written. If it fails, nothing is stored. */
    var note = CompletableDeferred(Unit)
    private val coming = MutableStateFlow(emptyList<Coming>())
    private var ids = 0

    override fun observe(
        session: Session,
        dogId: String,
        from: Instant,
    ): Flow<Observed<List<Event>?>> {
        observed += dogId
        return eventsFrom(
            happened = observe(dogId, neverAnswers) { it.startedAt >= from }.asReadings(),
            deleted =
                observe(dogId, neverAnswers || neverAnswersAboutDeleted) { event ->
                    event.deletedAt?.let { it >= from } == true
                }.asReadings(),
            untilConfirmed = { it.withNothingOnItsWay() },
        )
    }

    private fun observe(
        dogId: String,
        isHeld: Boolean,
        isAsked: (Event) -> Boolean,
    ) = combine(stored, coming, isCurrent) { stored, coming, isCurrent ->
        if (isRefused) throw AccessLostException()
        if (isHeld) awaitCancellation()
        val read = stored[dogId].orEmpty().filter(isAsked)
        Observed(
            value = read,
            sent = coming.isEmpty(),
            current = isCurrent,
            incomplete = isIncomplete,
            expected = coming.filter { it.dogId == dogId }.fold(read) { events, made -> made.change(events) },
        )
    }

    override fun newId() = "trip${ids++}"

    override suspend fun add(
        session: Session,
        dogId: String,
        event: Event,
    ) = write(dogId) { it + event }

    override suspend fun correct(
        session: Session,
        dogId: String,
        before: Event,
        after: Event,
    ) {
        val changes = before.changesTo(after)
        if (changes.isEmpty()) return
        val now = clock.now
        write(dogId) { events ->
            events.map { if (it.id == before.id) it.with(changes, session.uid, now) else it }
        }
    }

    fun put(
        dogId: String,
        event: Event,
    ) {
        stored.value += dogId to stored.value[dogId].orEmpty().filter { it.id != event.id } + event
    }

    private suspend fun write(
        dogId: String,
        change: (List<Event>) -> List<Event>,
    ) {
        writes++
        val made = Coming(dogId, change)
        coming.value += made
        try {
            note.await()
            stored.value += dogId to change(stored.value[dogId].orEmpty())
        } finally {
            coming.value -= made
        }
        server.await()
    }
}

internal fun Event.with(
    changes: Map<FieldPath, Any?>,
    by: String,
    at: Instant,
): Event {
    val stamps = mapOf(listOf("updatedBy") to by, listOf("updatedAt") to at)
    val write =
        NotedWrite(
            "events/$id",
            NotedWrite.Kind.CHANGE,
            changes.mapValues { it.value.plain() } + stamps,
            before = stored(),
        )
    return checkNotNull(eventFrom(id, write.after.documentForFirestore()))
}

private fun Event.stored() =
    fields().mapValues { it.value.plain() } + mapOf("updatedBy" to updatedBy, "updatedAt" to updatedAt)

class FakeClosedNotices : ClosedNotices {
    private val closed = MutableStateFlow(emptySet<String>())

    override fun observe() = closed

    override suspend fun close(id: String) {
        closed.value += id
    }
}

/** What a phone remembers when the app is closed. Clocks run as the test decides. */
class FakeContacts(
    private val clock: Clock,
    private val sinceStart: () -> Long = { 0 },
) : SavedContacts {
    val stored = MutableStateFlow(Remembered())
    var saves = 0
        private set

    /** The time that the phone was asleep, which nobody in the app hears about. */
    var slept: Duration = Duration.ZERO

    fun now() = Moment(clock.instant(), Duration.ofMillis(sinceStart()) + slept, start = 1)

    fun follow() = Contacts(this, ::now)

    override fun observe(householdId: String) = stored

    override fun save(
        householdId: String,
        contacts: Map<String, Moment>,
    ) {
        if (contacts.isEmpty()) return
        saves++
        stored.value = stored.value.copy(contacts = stored.value.contacts + contacts)
    }

    override suspend fun clear() {
        stored.value = Remembered()
    }
}

class FakeMembers(
    members: List<Member> = listOf(Member("ann", "Ann", true), Member("bo", "Bo", true)),
) : MemberRepository {
    val stored = MutableStateFlow(members)
    val isCurrent = MutableStateFlow(true)
    var invites = 0
        private set
    var isIncomplete = false
    var fails: Exception? = null
    var server = CompletableDeferred(Unit)

    override fun observe(session: Session) =
        combine(stored, isCurrent) { members, isCurrent ->
            Observed(members, sent = true, current = isCurrent, incomplete = isIncomplete)
        }

    override suspend fun rename(
        session: Session,
        name: String,
    ) {
        server.await()
        fails?.let { throw it }
        change(session.uid) { it.copy(name = name) }
    }

    override suspend fun remove(
        session: Session,
        uid: String,
    ) {
        server.await()
        fails?.let { throw it }
        change(uid) { it.copy(isActive = false) }
    }

    override suspend fun invite(
        session: Session,
        replacing: String?,
    ): NewInvite {
        invites++
        server.await()
        fails?.let { throw it }
        if (replacing != null) change(replacing) { it.copy(isActive = false) }
        return NewInvite(InviteCode.new(), Instant.parse("2026-12-29T00:00:00Z"))
    }

    fun change(
        uid: String,
        change: (Member) -> Member,
    ) {
        stored.value = stored.value.map { if (it.uid == uid) change(it) else it }
    }
}

/** A made-up puppy of 14 weeks with dry and wet food and three meals. */
fun fedPuppy(
    name: String,
    today: LocalDate,
): DogRecord {
    val zone = ZoneId.of("Europe/Oslo")
    val weekAgo =
        today
            .minusWeeks(1)
            .atTime(12, 0)
            .atZone(zone)
            .toInstant()
    val foods =
        listOf(
            Food("dry", "Dry test", FoodKind.DRY, 3_800, createdAt = weekAgo),
            Food("wet", "Wet test", FoodKind.WET, 900, createdAt = weekAgo.plusSeconds(1)),
        )
    val slots =
        listOf(UsualMeal.BREAKFAST to 40, UsualMeal.LUNCH to 35, UsualMeal.DINNER to 25).mapIndexed {
            index,
            (usual, share),
            ->
            MealSlot("slot$index", share, MealName.Usual(usual), LocalTime.of(7 + 5 * index, 0))
        }
    val settings =
        listOf(
            AdultWeight(7_000, 9_000),
            LifeStage.Puppy,
            FoodMix(listOf(FoodPart("dry", 70), FoodPart("wet", 30))),
            MealSlots(slots),
        )
    return DogRecord(
        dog = Dog(name, name, today.minusWeeks(14), Sex.FEMALE, createdAt = weekAgo),
        weights = listOf(Weight("first", 3_470, weekAgo, weekAgo)),
        settings = settings.mapIndexed { index, value -> Setting("setting$index", value, weekAgo, weekAgo) },
        householdZone = zone,
        foods = foods,
    )
}
