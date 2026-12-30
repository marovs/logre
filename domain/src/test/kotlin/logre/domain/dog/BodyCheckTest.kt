package logre.domain.dog

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BodyCheckTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 28)
    private val born = LocalDate.of(2026, 10, 1)
    private val draft = BodyCheckDraft(5, today)

    private fun check(
        id: String,
        daysAgo: Long,
        deleted: Boolean = false,
        changedAt: Instant = now - Duration.ofDays(daysAgo),
    ) = BodyCheck(id, 5, now - Duration.ofDays(daysAgo), createdAt = changedAt, deleted = deleted)

    private fun BodyChecks.ids() = listed.map { it.id } to deletedEarlier.map { it.id }

    @Test
    fun `the latest is the one that was checked last, also when an older one is entered after it`() {
        val checks = listOf(check("old", 9, changedAt = now), check("new", 2), check("middle", 5)).sorted(now)
        assertEquals("new", checks.latest?.id)
        assertEquals(listOf("new", "middle", "old") to emptyList(), checks.ids())
        assertNull(emptyList<BodyCheck>().sorted(now).latest)
    }

    @Test
    fun `of two that were checked at the same time, the one entered last counts on every phone`() {
        val first = check("a", 1, changedAt = now - Duration.ofHours(2))
        val second = check("b", 1, changedAt = now - Duration.ofHours(1))
        for (all in listOf(listOf(first, second), listOf(second, first))) assertEquals("b", all.sorted(now).latest?.id)
    }

    @Test
    fun `a deleted one never counts, but stays in its place for two days`() {
        val kept = check("kept", 3)

        fun with(sinceDeleted: Duration) =
            listOf(kept, check("deleted", 1, deleted = true, changedAt = now - sinceDeleted)).sorted(now)
        val before = with(Duration.ofHours(48) - Duration.ofSeconds(1))
        val after = with(Duration.ofHours(48))
        assertEquals(listOf("deleted", "kept") to emptyList(), before.ids())
        assertEquals(listOf("kept") to listOf("deleted"), after.ids())
        assertEquals(listOf("kept", "kept"), listOf(before, after).map { it.latest?.id })
    }

    @Test
    fun `the score must be chosen, and lie on the scale`() {
        for (score in BODY_SCORES) assertEquals(emptySet(), draft.copy(score = score).problems(born, today))
        for (score in listOf(null, 0, 10)) {
            assertEquals(setOf(BodyCheckField.SCORE), draft.copy(score = score).problems(born, today))
        }
        for (score in listOf(0, 10)) {
            assertFailsWith<IllegalArgumentException> { BodyCheck("a", score, now, createdAt = now) }
        }
    }

    @Test
    fun `the date lies in the dog's life so far`() {
        for (date in listOf(born, today)) assertEquals(emptySet(), draft.copy(date = date).problems(born, today))
        for (date in listOf(born.minusDays(1), today.plusDays(1))) {
            assertEquals(setOf(BodyCheckField.DATE), draft.copy(date = date).problems(born, today))
        }
    }

    @Test
    fun `a note has room for as much as the server takes`() {
        assertEquals(emptySet(), draft.copy(note = " ${"x".repeat(500)} ").problems(born, today))
        assertEquals(setOf(BodyCheckField.NOTE), draft.copy(note = "x".repeat(501)).problems(born, today))
    }

    @Test
    fun `spaces that are never stored are no change`() {
        assertFalse(draft.copy(note = "  ").differsFrom(draft))
        assertTrue(draft.copy(note = "a").differsFrom(draft))
        assertTrue(draft.copy(score = 4).differsFrom(draft))
    }
}
