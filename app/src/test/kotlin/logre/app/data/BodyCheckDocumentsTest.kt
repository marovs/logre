package logre.app.data

import com.google.firebase.Timestamp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import logre.domain.dog.BodyCheck
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BodyCheckDocumentsTest {
    private val at = Instant.parse("2026-12-28T12:00:00Z")
    private val stamps =
        mapOf("createdAt" to Timestamp(at), "updatedAt" to Timestamp(at.plusSeconds(60)), "updatedBy" to "bo")
    private val check = BodyCheck("a", 4, at, "Test", at, changedAt = at.plusSeconds(60), changedBy = "bo")
    private val stored = check.fields().mapValues { (_, value) -> if (value is Int) value.toLong() else value } + stamps

    @Test
    fun `a body check comes back as it was stored`() {
        assertEquals(check, bodyCheckFrom("a", stored))
        assertEquals(check.copy(note = null), bodyCheckFrom("a", stored - "note"))
        assertEquals(check.copy(deleted = true), bodyCheckFrom("a", stored + ("deletedAt" to Timestamp(at))))
    }

    @Test
    fun `one that this version can't read is left out`() {
        for (change in listOf("score" to 10L, "score" to "4", "checkedAt" to null, "note" to 1L)) {
            assertNull(bodyCheckFrom("a", stored + change), "$change")
        }
    }

    @Test
    fun `nothing is said about body checks until they are read, and the page isn't held back`() =
        runTest {
            val first = flow<Observed<List<BodyCheck>>> { awaitCancellation() }.orUnread().first()
            assertEquals(Observed(null, sent = true, current = false, incomplete = false), first)
        }

    @Test
    fun `body checks that the server refuses say nothing about the household`() =
        runTest {
            val last = flow<Observed<List<BodyCheck>>> { throw AccessLostException() }.orUnread().toList().last()
            assertNull(last.value)
            assertEquals(true, last.incomplete)
            assertFailsWith<IllegalStateException> {
                flow<Observed<List<BodyCheck>>> { error("Test") }.orUnread().toList()
            }
        }
}
