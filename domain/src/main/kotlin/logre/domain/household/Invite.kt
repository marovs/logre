package logre.domain.household

import logre.domain.dog.LONGEST_NAME
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant

/** Without I, L, O and U, which are easy to misread. */
private const val CODE_LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val CODE_LENGTH = 12
private const val GROUP = 4

/** Shorter than the 24 hours the server allows, so that a phone whose clock is some hours ahead can invite too. */
val INVITE_LASTS: Duration = Duration.ofHours(12)

/** Whoever has the code gets into the household, so it hides itself from logs and error messages. */
class InviteCode private constructor(
    val secret: String,
) {
    /** As people read it: `0123-ABCD-XYZ9`. */
    val grouped: String get() = secret.chunked(GROUP).joinToString("-")

    override fun equals(other: Any?) = other is InviteCode && other.secret == secret

    override fun hashCode() = secret.hashCode()

    override fun toString() = "InviteCode(hidden)"

    companion object {
        private val random = SecureRandom()

        fun new() = InviteCode(String(CharArray(CODE_LENGTH) { CODE_LETTERS[random.nextInt(CODE_LETTERS.length)] }))

        /** Null when it can't be a code. Small letters, spaces and dashes are fine, and so is O for 0 or I and L for 1. */
        fun from(typed: String): InviteCode? {
            val code =
                typed.uppercase().filterNot { it.isWhitespace() || it in "-–—" }.map { letter ->
                    when (letter) {
                        'O' -> '0'
                        'I', 'L' -> '1'
                        else -> letter
                    }
                }
            if (code.size != CODE_LENGTH || code.any { it !in CODE_LETTERS }) return null
            return InviteCode(code.joinToString(""))
        }
    }
}

data class Invite(
    val householdId: String,
    val expiresAt: Instant,
    val isUsed: Boolean,
)

enum class JoinProblem {
    /** No invite has this code. */
    WRONG_CODE,
    USED,
    EXPIRED,

    /** The person who made the invite is no longer in the household, or this phone's clock is wrong. */
    NOT_VALID,

    /** This phone is in another household, and leaving it would hide what is there. */
    HAS_HOUSEHOLD,

    /** Joined, but a newer version of the app is needed to read the household. */
    UNREADABLE,
}

/** Why the server refused someone who tried to join. */
fun whyRefused(
    invite: Invite?,
    now: Instant,
): JoinProblem =
    when {
        invite == null -> JoinProblem.WRONG_CODE
        invite.isUsed -> JoinProblem.USED
        invite.expiresAt <= now -> JoinProblem.EXPIRED
        else -> JoinProblem.NOT_VALID
    }

/** The name of a person as it is stored. Null when it is missing or too long. */
fun personName(typed: String): String? = typed.trim().takeIf { it.isNotEmpty() && it.length <= LONGEST_NAME }
