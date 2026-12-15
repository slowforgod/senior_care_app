package carefull.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class TimeSelectTest {
    @Test
    fun minutesAreFiveMinuteStepsAndKeepAnEarlierOffStepValue() {
        assertEquals((0..55 step 5).toList(), minuteOptions(null))
        assertEquals((0..55 step 5).toList(), minuteOptions(30))
        val withOdd = minuteOptions(7)
        assertEquals(13, withOdd.size)
        assertEquals(listOf(0, 5, 7, 10), withOdd.take(4), "a saved 08:07 stays choosable, in order")
    }
}
