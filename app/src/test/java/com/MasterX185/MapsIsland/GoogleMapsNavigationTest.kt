package com.MasterX185.MapsIsland

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleMapsNavigationTest {
    @Test
    fun navigationDeepLinkIncludesDestinationAndTravelMode() {
        val destination = MapPlace("Central Station", 52.5251, 13.3694)

        assertEquals(
            "google.navigation:q=52.5251,13.3694&mode=w",
            googleMapsNavigationUri(destination, TravelMode.WALKING),
        )
    }

    @Test
    fun webFallbackRequestsTurnByTurnNavigationWithMatchingTravelMode() {
        val destination = MapPlace("Central Station", 52.5251, 13.3694)

        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=52.5251,13.3694&travelmode=bicycling&dir_action=navigate",
            googleMapsWebNavigationUri(destination, TravelMode.CYCLING),
        )
    }
}