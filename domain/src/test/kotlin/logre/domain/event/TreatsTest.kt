package logre.domain.event

import logre.domain.born
import logre.domain.dog.TreatShare
import logre.domain.dog.Versioned
import logre.domain.fedPuppy
import logre.domain.food.DayPlan
import logre.domain.food.Food
import logre.domain.food.FoodKind
import logre.domain.food.with
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TreatsTest {
    private val zone = ZoneId.of("Europe/Oslo")
    private val today = born.plusDays(85)
    private val chew = Treat("Chew", 45)
    private val biscuit = Treat("Biscuit", 12)

    private fun at(time: String) = today.atTime(LocalTime.parse(time)).atZone(zone).toInstant()

    private fun treat(
        id: String,
        startedAt: Instant = at("10:00"),
        details: EventDetails = chew,
        deleted: Boolean = false,
    ) = Event(id, startedAt, "ann", details, startedAt, "ann", deletedAt = startedAt.takeIf { deleted })

    private fun List<Event>.today(plan: DayPlan = fedPuppy().plan(today)) = treatsOf(today, zone, plan)

    @Test
    fun `only what the dog got on the household's day counts`() {
        val all =
            listOf(
                treat("yesterday", at("00:00").minusSeconds(1)),
                treat("first", at("00:00")),
                treat("last", at("23:59"), biscuit),
                treat("tomorrow", at("00:00").plusSeconds(86_400)),
                treat("undone", deleted = true),
                treat("trip", details = Toilet(pee = true, poop = false)),
            )
        assertEquals(57, all.today().kcal)
        assertEquals(0, emptyList<Event>().today().kcal)
    }

    @Test
    fun `it is compared with what is set aside, without a judgement when nothing is`() {
        assertNull(listOf(treat("a")).today().setAsideKcal)
        assertFalse(listOf(treat("a")).today().isMoreThanSetAside)
        val plan = assertIs<DayPlan.Calculated>(fedPuppy().with(TreatShare(10)).plan(today))
        val limit = plan.treatKcal.roundToInt()
        val exactly = listOf(treat("a", details = Treat("Chew", limit))).today(plan)
        assertEquals(TreatsOfDay(limit, limit), exactly)
        assertFalse(exactly.isMoreThanSetAside)
        assertTrue(listOf(treat("a", details = Treat("Chew", limit + 1))).today(plan).isMoreThanSetAside)
    }

    @Test
    fun `the newest four different ones can be given again`() {
        val names = listOf("e", "d", "c", "b", "a")
        val all =
            names.mapIndexed { index, name ->
                treat(name, at("10:00").minusSeconds(index * 60L), Treat(name, 10))
            }
        val again = treat("again", at("09:00"), Treat("e", 10))
        val undone = treat("undone", at("11:00"), biscuit, deleted = true)
        assertEquals(names.take(4), (all + again + undone).treatsToRepeat(emptyList()).map { it.name })
    }

    @Test
    fun `some of the dog's own food is given again with the energy the food has now`() {
        val own = TreatFood("dry", 12)
        val given =
            listOf(treat("a", at("10:00"), Treat("Dry", 46, own)), treat("b", at("09:00"), Treat("Dry", 40, own)))
        val food = Food("dry", "Dry II", FoodKind.DRY, 4_000, createdAt = at("08:00"))
        assertEquals(listOf(Treat("Dry II", 48, own)), given.treatsToRepeat(listOf(food)))
        assertEquals(listOf(46, 40), given.treatsToRepeat(emptyList()).map { it.kcal })
    }

    @Test
    fun `two corrections of what was given are never mixed`() {
        val before = treat("a")
        val mine = before.copy(details = Treat("Chew", 90))
        val theirs = before.copy(details = Treat("Biscuit", 45))
        assertTrue(before.isReplacedBy(mine, theirs))
        assertEquals(theirs.details, before.comparedWith(mine, theirs, emptySet<Versioned>()).details)
        assertFalse(before.isReplacedBy(before.copy(note = "Mine"), theirs))
    }

    @Test
    fun `a treat is no trip, and a trip is no treat`() {
        val both = listOf(treat("a"), treat("b", details = Toilet(pee = true, poop = false)))
        assertEquals("a", both.treats().single().id)
        assertEquals("b", both.trips().single().id)
    }

    @Test
    fun `a treat for a time that hasn't come is told about, whatever day it is for`() {
        val now = at("23:30")
        val tomorrow = treat("tomorrow", now.plusSeconds(3_600))
        val later = treat("later", now.plusSeconds(301))
        val almost = treat("almost", now.plusSeconds(300))
        assertEquals("tomorrow", listOf(later, tomorrow, almost).ahead(now)?.id)
        assertEquals("later", listOf(later, almost).ahead(now)?.id)
        assertNull(listOf(almost, treat("undone", now.plusSeconds(3_600), deleted = true)).ahead(now))
        assertNull(listOf(tomorrow).ahead(tomorrow.startedAt))
    }
}
