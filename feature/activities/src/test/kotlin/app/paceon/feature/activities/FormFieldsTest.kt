package app.paceon.feature.activities

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormFieldsTest {
    @Test
    fun durationFields_blankIsZero_partsMustBeWholeNonNegativeNumbers() {
        assertEquals(3_723L, durationSeconds("1", "2", "3"))
        assertEquals(1_800L, durationSeconds("", " 30 "))
        assertEquals(0L, durationSeconds("", ""))
        assertNull(durationSeconds("-1", "0"))
        assertNull(durationSeconds("1.5", "0"))
        assertEquals(3_723L, durationFields(3_723).let { (h, m, s) -> durationSeconds(h, m, s) })
    }

    @Test
    fun decimals_acceptEitherSeparator_kilometresBecomeMeters() {
        assertEquals(5_250.0, "5,25".kmToMetersOrNull()!!, 1e-9)
        assertEquals(5_250.0, " 5.25 ".kmToMetersOrNull()!!, 1e-9)
        assertNull("0".kmToMetersOrNull())
        assertNull("".kmToMetersOrNull())
        assertNull("abc".decimalOrNull())
        assertNull("2000000".decimalOrNull())
        assertEquals("5.25", 5_250.0.metersToKmText())
    }
}
