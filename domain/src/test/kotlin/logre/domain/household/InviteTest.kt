package logre.domain.household

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InviteTest {
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val code = assertNotNull(InviteCode.from("0123ABCDXYZ9"))

    @Test
    fun `a new code has the shape the server demands and is never the same`() {
        val codes = List(1_000) { InviteCode.new().secret }
        codes.forEach { assertTrue(it.matches(Regex("[0-9A-HJKMNP-TV-Z]{12}")), "Unexpected shape") }
        assertEquals(codes.size, codes.toSet().size)
        assertEquals(32, codes.joinToString("").toSet().size)
    }

    @Test
    fun `a code is read however it is typed`() {
        for (typed in listOf(
            "0123-ABCD-XYZ9",
            " 0123 abcd xyz9\n",
            "oi23-abcd-xyz9",
            "OI23ABCDXYZ9",
        )) {
            assertEquals(code, InviteCode.from(typed))
        }
        assertEquals(InviteCode.from("111111111111"), InviteCode.from("iIlL11111111"))
        assertEquals(code, InviteCode.from(code.grouped))
    }

    @Test
    fun `what can't be a code is not sent to the server`() {
        for (typed in listOf(
            "",
            "0123-ABCD-XYZ",
            "0123-ABCD-XYZ99",
            "U123-ABCD-XYZ9",
            "0123/ABCD/XY",
            "0123-ABCD-XYZÅ",
        )) {
            assertNull(InviteCode.from(typed))
        }
    }

    @Test
    fun `a code never shows itself in a text by accident`() {
        assertEquals("InviteCode(hidden)", "$code")
        assertFalse("0123" in listOf(code).toString())
    }

    @Test
    fun `an invite lasts less than the server allows`() = assertTrue(INVITE_LASTS < Duration.ofHours(24))

    @Test
    fun `someone who can't join is told why`() {
        val invite = Invite("home", now.plusSeconds(1), isUsed = false)
        assertEquals(JoinProblem.WRONG_CODE, whyRefused(null, now))
        assertEquals(JoinProblem.USED, whyRefused(invite.copy(isUsed = true), now))
        assertEquals(JoinProblem.USED, whyRefused(invite.copy(isUsed = true), now.plusSeconds(1)))
        assertEquals(JoinProblem.EXPIRED, whyRefused(invite, now.plusSeconds(1)))
        assertEquals(JoinProblem.NOT_VALID, whyRefused(invite, now))
    }

    @Test
    fun `a name is trimmed, and neither empty nor too long`() {
        assertEquals("Test", personName(" Test "))
        assertNull(personName("  "))
        assertNotNull(personName("x".repeat(40)))
        assertNull(personName("x".repeat(41)))
    }
}
