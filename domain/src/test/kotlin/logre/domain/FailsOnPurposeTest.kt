package logre.domain

import kotlin.test.Test
import kotlin.test.fail

class FailsOnPurposeTest {
    @Test
    fun `fails on purpose`() {
        fail("This test fails to prove that main is protected")
    }
}
