package logre.app.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class StoringTest {
    @Test
    fun `a write that wasn't noted and one that was refused are told apart`() =
        runTest {
            val told = mutableListOf<String>()
            for (failure in listOf(null, NotNotedException(), RefusedException())) {
                store({ told += "not noted" }, { told += "refused" }) { failure?.let { throw it } }
                runCurrent()
                told += "next"
            }
            assertEquals(listOf("next", "not noted", "next", "refused", "next"), told)
        }
}
