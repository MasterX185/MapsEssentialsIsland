package com.MasterX185.MapsIsland

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

data class GoogleMapsNavigationRequest(
    val destination: MapPlace,
    val mode: TravelMode,
)

object GoogleMapsNavigationRequestStore {
    private const val PREFERENCES = "google_maps_navigation_request"
    private const val KEY_NAME = "name"
    private const val KEY_LATITUDE = "latitude"
    private const val KEY_LONGITUDE = "longitude"
    private const val KEY_SUBTITLE = "subtitle"
    private const val KEY_MODE = "mode"

    fun save(context: Context, destination: MapPlace, mode: TravelMode) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_NAME, destination.name)
            .putString(KEY_LATITUDE, destination.latitude.toString())
            .putString(KEY_LONGITUDE, destination.longitude.toString())
            .putString(KEY_SUBTITLE, destination.subtitle)
            .putString(KEY_MODE, mode.name)
            .apply()
    }

    fun consume(context: Context): GoogleMapsNavigationRequest? {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val name = preferences.getString(KEY_NAME, null)
        val latitude = preferences.getString(KEY_LATITUDE, null)?.toDoubleOrNull()
        val longitude = preferences.getString(KEY_LONGITUDE, null)?.toDoubleOrNull()
        val subtitle = preferences.getString(KEY_SUBTITLE, null)
        val mode = TravelMode.fromName(preferences.getString(KEY_MODE, null))
        preferences.edit().clear().apply()

        if (name == null || latitude == null || longitude == null) return null
        val destination = runCatching { MapPlace(name, latitude, longitude, subtitle) }.getOrNull() ?: return null
        return GoogleMapsNavigationRequest(destination, mode)
    }
}

internal fun googleMapsNavigationUri(destination: MapPlace, mode: TravelMode): String =
    "google.navigation:q=${destination.latitude},${destination.longitude}&mode=${mode.googleMapsMode}"

internal fun googleMapsWebNavigationUri(destination: MapPlace, mode: TravelMode): String {
    val webMode = when (mode) {
        TravelMode.DRIVING -> "driving"
        TravelMode.WALKING -> "walking"
        TravelMode.CYCLING -> "bicycling"
    }
    return "https://www.google.com/maps/dir/?api=1&destination=${destination.latitude},${destination.longitude}" +
        "&travelmode=$webMode&dir_action=navigate"
}

data class GoogleMapsNavigation(
    val direction: String,
    val detail: String?,
)

object GoogleMapsNavigationStore {
    const val ACTION_UPDATED = "com.MasterX185.MapsIsland.action.NAVIGATION_UPDATED"

    private const val PREFERENCES = "google_maps_navigation"
    private const val KEY_DIRECTION = "direction"
    private const val KEY_DETAIL = "detail"

    fun load(context: Context): GoogleMapsNavigation? {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val direction = preferences.getString(KEY_DIRECTION, null) ?: return null
        return GoogleMapsNavigation(direction, preferences.getString(KEY_DETAIL, null))
    }

    fun save(context: Context, navigation: GoogleMapsNavigation?) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().apply {
            if (navigation == null) {
                clear()
            } else {
                putString(KEY_DIRECTION, navigation.direction)
                putString(KEY_DETAIL, navigation.detail)
            }
        }.apply()
    }
}

class GoogleMapsNavigationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        refreshNavigation()
    }

    override fun onListenerDisconnected() {
        if (GoogleMapsNavigationStore.load(this) != null) {
            GoogleMapsNavigationStore.save(this, null)
            sendBroadcast(Intent(GoogleMapsNavigationStore.ACTION_UPDATED).setPackage(packageName))
            runCatching {
                startService(
                    Intent(this, MapsIslandProviderService::class.java)
                        .setAction(MapsIslandProviderService.ACTION_REFRESH),
                )
            }
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == GOOGLE_MAPS_PACKAGE) refreshNavigation()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == GOOGLE_MAPS_PACKAGE) refreshNavigation()
    }

    private fun refreshNavigation() {
        val status = runCatching {
            activeNotifications
                .asSequence()
                .filter { it.packageName == GOOGLE_MAPS_PACKAGE }
                .mapNotNull { notification ->
                    notification.toNavigation()?.let { notification.postTime to it }
                }
                .maxByOrNull { it.first }
                ?.second
        }.getOrNull()
        if (GoogleMapsNavigationStore.load(this) == status) return

        GoogleMapsNavigationStore.save(this, status)
        sendBroadcast(Intent(GoogleMapsNavigationStore.ACTION_UPDATED).setPackage(packageName))
        runCatching {
            startService(
                Intent(this, MapsIslandProviderService::class.java)
                    .setAction(MapsIslandProviderService.ACTION_REFRESH)
                    .putExtra(MapsIslandProviderService.EXTRA_PEEK, status != null),
            )
        }
    }

    private fun StatusBarNotification.toNavigation(): GoogleMapsNavigation? {
        val notification = notification
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty().trim()
        val lines = listOf(text, bigText, subText, title).filter(String::isNotBlank).distinct()
        val ongoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0
        val isNavigation = notification.category == Notification.CATEGORY_NAVIGATION ||
            (ongoing && lines.any(NAVIGATION_TEXT::containsMatchIn))
        if (!isNavigation) return null

        val direction = lines.firstOrNull(NAVIGATION_TEXT::containsMatchIn)
            ?: text.takeIf(String::isNotBlank)
            ?: bigText.takeIf(String::isNotBlank)
            ?: title.takeIf(String::isNotBlank)
            ?: "Google Maps navigation is active"
        val detail = lines.firstOrNull { it != direction }?.take(140)
        return GoogleMapsNavigation(direction.take(140), detail)
    }

    companion object {
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
        private val NAVIGATION_TEXT = Regex(
            "\\b(turn|continue|head|toward|onto|exit|roundabout|keep|u-turn|arrive|follow|" +
                "biegen|abbiegen|geradeaus|ausfahrt|kreisverkehr|folgen|wenden)\\b",
            RegexOption.IGNORE_CASE,
        )
    }
}