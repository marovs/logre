package logre.domain.household

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppVersionTest {
    private fun numberIn(
        file: String,
        before: String,
    ): Long = checkNotNull(Regex(Regex.escape(before) + """(\d+)""").find(File("../$file").readText()))[1].toLong()

    private operator fun MatchResult.get(group: Int) = groupValues[group]

    @Test
    fun `only an app that is older than the household asks for is too old`() {
        assertTrue(isTooOld(version = 3, minAppVersion = 4))
        assertFalse(isTooOld(version = 4, minAppVersion = 4))
        assertFalse(isTooOld(version = 5, minAppVersion = 4))
    }

    @Test
    fun `a household asks for the version that changed the food, and never for an older one`() {
        assertEquals(4, newMinAppVersion(minAppVersion = 3, sameFoodSince = 4))
        assertNull(newMinAppVersion(minAppVersion = 4, sameFoodSince = 4))
        assertNull(newMinAppVersion(minAppVersion = 5, sameFoodSince = 4))
    }

    @Test
    fun `an app never locks itself out`() =
        assertTrue(SAME_FOOD_SINCE <= numberIn("gradle.properties", "logre.version="))

    @Test
    fun `the server accepts the number that this app asks for, and no higher one`() =
        assertEquals(SAME_FOOD_SINCE, numberIn("firebase/firestore.rules", "function sameFoodSince() { return "))
}
