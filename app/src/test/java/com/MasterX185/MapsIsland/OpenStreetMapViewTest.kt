package com.MasterX185.MapsIsland

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenStreetMapViewTest {
    @Test
    fun mapHtmlDisplaysTheSelectedPlaceAndOpenStreetMapAttribution() {
        val html = mapHtml()
        val placeScript = mapDataScript(MapPlace("Central Station", 52.5251, 13.3694), null, null)

        assertTrue(html.contains("L.marker([destination.latitude, destination.longitude])"))
        assertTrue(placeScript.contains("name:\"Central Station\""))
        assertTrue(placeScript.contains("latitude:52.525100,longitude:13.369400"))
        assertTrue(html.contains("OpenStreetMap</a> contributors"))
    }

    @Test
    fun mapHtmlEscapesMarkupInPlaceNamesBeforeEmbeddingItInJavaScript() {
        val script = mapDataScript(MapPlace("</script><script>alert(1)</script>", 52.0, 13.0), null, null)

        assertFalse(script.contains("</script><script>alert(1)"))
        assertTrue(script.contains("\\u003c/script\\u003e"))
    }

    @Test
    fun mapDataScriptIncludesCurrentLocationAndPlannedRoute() {
        val origin = MapPlace("Current location", 52.0, 13.0)
        val destination = MapPlace("Central Station", 52.5, 13.4)
        val route = MapRoute(
            origin,
            destination,
            listOf(origin, destination),
            distanceMeters = 3_200.0,
            durationSeconds = 600.0,
        )

        val script = mapDataScript(destination, origin, route)

        assertTrue(script.contains("name:\"Current location\""))
        assertTrue(script.contains("[[52.000000,13.000000], [52.500000,13.400000]]"))
        assertEquals("3.2 km · 10 min", route.summary)
    }

    @Test
    fun parsesOsrmRouteGeometryAndEstimate() {
        val origin = MapPlace("Start", 52.0, 13.0)
        val destination = MapPlace("Finish", 52.1, 13.1)
        val response = """
            {"code":"Ok","routes":[{"distance":3200,"duration":600,
            "geometry":{"coordinates":[[13.0,52.0],[13.1,52.1]]}}]}
        """.trimIndent()

        val route = parseOsrmRoute(response, origin, destination)

        assertEquals(listOf(52.0, 52.1), route?.coordinates?.map { it.latitude })
        assertEquals(listOf(13.0, 13.1), route?.coordinates?.map { it.longitude })
        assertEquals(3_200.0, route?.distanceMeters)
        assertEquals(600.0, route?.durationSeconds)
    }

    @Test
    fun rejectsOsrmResponsesWithoutARoute() {
        assertEquals(null, parseOsrmRoute("{\"code\":\"NoRoute\",\"routes\":[]}", MapPlace("Start", 0.0, 0.0), MapPlace("End", 1.0, 1.0)))
    }

    @Test
    fun mapHtmlIncludesResizeObserverAndViewportSizing() {
        val html = mapHtml()
        assertTrue(html.contains("min-height: 100vh"))
        assertTrue(html.contains("ResizeObserver"))
        assertTrue(html.contains("refreshMapSize"))
    }

    @Test
    fun parsesOsrmRouteWithTravelMode() {
        val origin = MapPlace("Start", 52.0, 13.0)
        val destination = MapPlace("Finish", 52.1, 13.1)
        val response = """
            {"code":"Ok","routes":[{"distance":1200,"duration":900,
            "geometry":{"coordinates":[[13.0,52.0],[13.1,52.1]]}}]}
        """.trimIndent()

        val route = parseOsrmRoute(response, origin, destination, TravelMode.WALKING)

        assertEquals(TravelMode.WALKING, route?.mode)
        assertEquals("Zu Fuß · 1.2 km · 15 min", route?.detailedSummary)
    }
}