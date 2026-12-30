package logre.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceTest {
    private val today = Place()
    private val dog = today.choose(Part.DOG)
    private val household = today.choose(Part.HOUSEHOLD)

    @Test
    fun `back from a part goes to today`() {
        assertEquals(Page.DOG, dog.page)
        assertEquals(today, dog.back())
        assertEquals(Page.HOUSEHOLD, household.page)
        assertEquals(today, household.back())
        assertEquals(today, household.choose(Part.DOG).back())
    }

    @Test
    fun `back from food goes to where it was opened`() {
        assertEquals(Page.FOOD, today.openFood().page)
        assertEquals(today, today.openFood().back())
        assertEquals(dog, dog.openFood().back())
    }

    @Test
    fun `food is still open when the person comes back, and then belongs to the dog`() {
        for (food in listOf(today.openFood(), dog.openFood())) {
            for (other in listOf(Part.TODAY, Part.HOUSEHOLD)) {
                val elsewhere = food.choose(other)
                assertEquals(other.name, elsewhere.page.name)
                val again = elsewhere.choose(Part.DOG)
                assertEquals(Page.FOOD, again.page)
                assertEquals(dog, again.back())
            }
        }
    }

    @Test
    fun `the weights are a page in the dog, also when the person comes back`() {
        val weight = dog.openWeight()
        assertEquals(Page.WEIGHT, weight.page)
        assertEquals(dog, weight.back())
        assertEquals(dog, weight.choose(Part.DOG))
        assertEquals(weight, weight.choose(Part.HOUSEHOLD).choose(Part.DOG))
        assertEquals(
            dog,
            today
                .openFood()
                .choose(Part.TODAY)
                .openWeight()
                .back(),
        )
    }

    @Test
    fun `the body check is a page in the dog`() {
        val body = dog.openBody()
        assertEquals(Page.BODY, body.page)
        assertEquals(dog, body.back())
        assertEquals(dog, body.choose(Part.DOG))
        assertEquals(body, body.choose(Part.TODAY).choose(Part.DOG))
    }

    @Test
    fun `back past the household does not close the food`() {
        val food = dog.openFood()
        assertEquals(
            Page.FOOD,
            food
                .choose(Part.HOUSEHOLD)
                .back()
                .choose(Part.DOG)
                .page,
        )
    }

    @Test
    fun `a second tap on another part does not close the food`() {
        for (other in listOf(Part.TODAY, Part.HOUSEHOLD)) {
            val twice = dog.openFood().choose(other).choose(other)
            assertEquals(Page.FOOD, twice.choose(Part.DOG).page)
        }
    }

    @Test
    fun `a tap on the part that is shown goes to its first page`() {
        assertEquals(dog, today.openFood().choose(Part.DOG))
        assertEquals(dog, dog.choose(Part.DOG))
        assertEquals(today, today.choose(Part.TODAY))
    }
}
