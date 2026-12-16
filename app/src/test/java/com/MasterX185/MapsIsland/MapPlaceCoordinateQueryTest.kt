package com.MasterX185.MapsIsland

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapPlaceCoordinateQueryTest {
    @Test
    fun parsesCommaSeparatedCoordinates() {
        val place = parseCoordinateQuery("52.5251, 13.3694")

        assertEquals(52.5251, place?.latitude ?: 0.0, 0.000001)
        assertEquals(13.3694, place?.longitude ?: 0.0, 0.000001)
    }

    @Test
    fun parsesSemicolonAndWhitespaceSeparatedCoordinates() {
        assertEquals("-33.86000, 151.21000", parseCoordinateQuery("-33.86;151.21")?.coordinates)
        assertEquals("48.86000, 2.35000", parseCoordinateQuery("48.86 2.35")?.coordinates)
    }

    @Test
    fun rejectsInvalidCoordinateRangesAndNonCoordinateText() {
        assertNull(parseCoordinateQuery("91, 13"))
        assertNull(parseCoordinateQuery("52, 181"))
        assertNull(parseCoordinateQuery("Berlin"))
    }
}