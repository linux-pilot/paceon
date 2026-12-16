package app.paceon.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

class SplitValueUnitTest {
    @Test
    fun splitsNumberFromUnit() {
        assertEquals("12.40" to "km", splitValueUnit("12.40 km"))
        assertEquals("5:12" to "/km", splitValueUnit("5:12 /km"))
    }

    @Test
    fun splitsAtTheLastSpaceOnly() {
        assertEquals("1 234" to "m", splitValueUnit("1 234 m"))
    }

    @Test
    fun keepsValuesWithoutAUnitWhole() {
        assertEquals("1:02:03" to null, splitValueUnit("1:02:03"))
        assertEquals("7" to null, splitValueUnit("7"))
    }
}
