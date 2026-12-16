package com.MasterX185.MapsIsland

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private const val NOMINATIM_MIN_INTERVAL_MILLIS = 1_100L
private val nominatimRequestMutex = Mutex()
private var lastNominatimRequestAtNanos = 0L

enum class TravelMode(
    val osrmProfile: String,
    val label: String,
    val googleMapsMode: String,
) {
    DRIVING("driving", "Auto", "d"),
    WALKING("foot", "Zu Fuß", "w"),
    CYCLING("bicycle", "Fahrrad", "b");

    companion object {
        fun fromName(name: String?): TravelMode =
            entries.firstOrNull { it.name == name } ?: DRIVING
    }
}

data class MapPlace(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val subtitle: String? = null,
) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
    }

    val coordinates: String
        get() = "%.5f, %.5f".format(Locale.US, latitude, longitude)
}

internal fun parseCoordinateQuery(query: String): MapPlace? {
    val match = COORDINATE_QUERY.matchEntire(query.trim()) ?: return null
    val latitude = match.groupValues[1].toDoubleOrNull() ?: return null
    val longitude = match.groupValues[2].toDoubleOrNull() ?: return null
    return runCatching { MapPlace("Koordinatenziel", latitude, longitude) }.getOrNull()
}

private val COORDINATE_QUERY = Regex("^([+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+))\\s*(?:[,;]|\\s)\\s*([+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+))$")

data class SavedPlaceEntry(
    val place: MapPlace,
    val isFavorite: Boolean = false,
)

data class MapRoute(
    val origin: MapPlace,
    val destination: MapPlace,
    val coordinates: List<MapPlace>,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val mode: TravelMode = TravelMode.DRIVING,
) {
    init {
        require(coordinates.size >= 2)
        require(distanceMeters.isFinite() && distanceMeters >= 0.0)
        require(durationSeconds.isFinite() && durationSeconds >= 0.0)
    }

    val summary: String
        get() = "${formatDistance(distanceMeters)} · ${formatDuration(durationSeconds)}"

    val detailedSummary: String
        get() = "${mode.label} · $summary"
}

internal fun formatDistance(meters: Double): String =
    if (meters >= 1_000) "%.1f km".format(Locale.US, meters / 1_000) else "${meters.toInt()} m"

internal fun formatDuration(seconds: Double): String {
    val minutes = (seconds / 60).toInt().coerceAtLeast(1)
    val hours = minutes / 60
    val remainingMinutes = minutes % 60
    return if (hours > 0) "${hours}h ${remainingMinutes}m" else "$minutes min"
}

object MapPlaceStore {
    private const val PREFERENCES = "maps_island"
    private const val KEY_NAME = "name"
    private const val KEY_LATITUDE = "latitude"
    private const val KEY_LONGITUDE = "longitude"
    private const val KEY_SUBTITLE = "subtitle"

    fun load(context: Context): MapPlace? {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val name = preferences.getString(KEY_NAME, null) ?: return null
        val latitude = preferences.getString(KEY_LATITUDE, null)?.toDoubleOrNull() ?: return null
        val longitude = preferences.getString(KEY_LONGITUDE, null)?.toDoubleOrNull() ?: return null
        val subtitle = preferences.getString(KEY_SUBTITLE, null)
        return runCatching { MapPlace(name, latitude, longitude, subtitle) }.getOrNull()
    }

    fun save(context: Context, place: MapPlace) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_NAME, place.name)
            .putString(KEY_LATITUDE, place.latitude.toString())
            .putString(KEY_LONGITUDE, place.longitude.toString())
            .putString(KEY_SUBTITLE, place.subtitle)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

object SavedPlacesStore {
    private const val PREFERENCES = "maps_island_saved_places"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 12

    fun load(context: Context): List<SavedPlaceEntry> = runCatching {
        val raw = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_ENTRIES, null) ?: return emptyList()
        val array = JSONArray(raw)
        List(array.length()) { index ->
            val obj = array.getJSONObject(index)
            val place = MapPlace(
                name = obj.getString("name"),
                latitude = obj.getDouble("latitude"),
                longitude = obj.getDouble("longitude"),
                subtitle = obj.optString("subtitle").takeIf { it.isNotBlank() },
            )
            SavedPlaceEntry(place = place, isFavorite = obj.optBoolean("favorite", false))
        }
    }.getOrDefault(emptyList())

    fun addRecent(context: Context, place: MapPlace): List<SavedPlaceEntry> {
        val current = load(context).toMutableList()
        val existingIndex = current.indexOfFirst { samePlace(it.place, place) }
        val wasFavorite = if (existingIndex >= 0) current.removeAt(existingIndex).isFavorite else false
        current.add(0, SavedPlaceEntry(place, isFavorite = wasFavorite))
        val trimmed = current.sortedByDescending { it.isFavorite }.take(MAX_ENTRIES)
        saveAll(context, trimmed)
        return trimmed
    }

    fun toggleFavorite(context: Context, place: MapPlace): List<SavedPlaceEntry> {
        val current = load(context).toMutableList()
        val existingIndex = current.indexOfFirst { samePlace(it.place, place) }
        if (existingIndex >= 0) {
            val existing = current.removeAt(existingIndex)
            current.add(0, existing.copy(isFavorite = !existing.isFavorite))
        } else {
            current.add(0, SavedPlaceEntry(place, isFavorite = true))
        }
        val sorted = current.sortedByDescending { it.isFavorite }.take(MAX_ENTRIES)
        saveAll(context, sorted)
        return sorted
    }

    fun clearNonFavorites(context: Context): List<SavedPlaceEntry> {
        val favorites = load(context).filter { it.isFavorite }
        saveAll(context, favorites)
        return favorites
    }

    fun remove(context: Context, place: MapPlace): List<SavedPlaceEntry> {
        val remaining = load(context).filterNot { samePlace(it.place, place) }
        saveAll(context, remaining)
        return remaining
    }

    private fun samePlace(a: MapPlace, b: MapPlace): Boolean =
        kotlin.math.abs(a.latitude - b.latitude) < 0.0002 &&
            kotlin.math.abs(a.longitude - b.longitude) < 0.0002

    private fun saveAll(context: Context, entries: List<SavedPlaceEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("name", entry.place.name)
                    put("latitude", entry.place.latitude)
                    put("longitude", entry.place.longitude)
                    put("subtitle", entry.place.subtitle ?: "")
                    put("favorite", entry.isFavorite)
                },
            )
        }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENTRIES, array.toString())
            .apply()
    }
}

object MapRouteStore {
    private const val PREFERENCES = "maps_island_route"
    private const val KEY_ROUTE = "route"

    fun load(context: Context): MapRoute? = runCatching {
        val encoded = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_ROUTE, null) ?: return null
        val json = JSONObject(encoded)
        val origin = json.getJSONObject("origin").toMapPlace()
        val destination = json.getJSONObject("destination").toMapPlace()
        val coordinates = json.getJSONArray("coordinates").let { array ->
            List(array.length()) { index ->
                val point = array.getJSONArray(index)
                MapPlace("Route", point.getDouble(0), point.getDouble(1))
            }
        }
        val mode = TravelMode.fromName(json.optString("mode", TravelMode.DRIVING.name))
        MapRoute(origin, destination, coordinates, json.getDouble("distance"), json.getDouble("duration"), mode)
    }.getOrNull()

    fun save(context: Context, route: MapRoute) {
        val json = JSONObject().apply {
            put("origin", route.origin.toJson())
            put("destination", route.destination.toJson())
            put("coordinates", JSONArray().also { points ->
                route.coordinates.forEach { point ->
                    points.put(JSONArray().put(point.longitude).put(point.latitude))
                }
            })
            put("distance", route.distanceMeters)
            put("duration", route.durationSeconds)
            put("mode", route.mode.name)
        }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_ROUTE, json.toString())
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .remove(KEY_ROUTE)
            .apply()
    }

    private fun JSONObject.toMapPlace() = MapPlace(
        getString("name"),
        getDouble("latitude"),
        getDouble("longitude"),
    )

    private fun MapPlace.toJson() = JSONObject().apply {
        put("name", name)
        put("latitude", latitude)
        put("longitude", longitude)
    }
}

private suspend fun throttleNominatim() {
    nominatimRequestMutex.withLock {
        val now = System.nanoTime()
        val elapsedMillis = (now - lastNominatimRequestAtNanos) / 1_000_000
        if (lastNominatimRequestAtNanos != 0L && elapsedMillis < NOMINATIM_MIN_INTERVAL_MILLIS) {
            delay(NOMINATIM_MIN_INTERVAL_MILLIS - elapsedMillis)
        }
        lastNominatimRequestAtNanos = System.nanoTime()
    }
}

internal suspend fun findPlace(query: String): MapPlace? = findPlaces(query, limit = 1).firstOrNull()

internal suspend fun findPlaces(query: String, limit: Int = 5): List<MapPlace> {
    val trimmedQuery = query.trim().take(120)
    if (trimmedQuery.isEmpty()) return emptyList()

    throttleNominatim()
    return withContext(Dispatchers.IO) {
        val requestUri = Uri.Builder()
            .scheme("https")
            .authority("nominatim.openstreetmap.org")
            .appendPath("search")
            .appendQueryParameter("q", trimmedQuery)
            .appendQueryParameter("format", "jsonv2")
            .appendQueryParameter("limit", limit.coerceIn(1, 8).toString())
            .build()
        val connection = URL(requestUri.toString()).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("User-Agent", "MapsEssentialsIsland/1.0 (Android)")
            if (connection.responseCode !in 200..299) return@withContext emptyList()

            val results = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            buildList {
                for (index in 0 until results.length()) {
                    val result = results.getJSONObject(index)
                    val latitude = result.optString("lat").toDoubleOrNull() ?: continue
                    val longitude = result.optString("lon").toDoubleOrNull() ?: continue
                    val displayName = result.optString("display_name")
                    val name = result.optString("name").ifBlank {
                        displayName.substringBefore(',')
                    }.ifBlank { trimmedQuery }
                    val subtitle = displayName.substringAfter(',', "").trim().takeIf { it.isNotBlank() }
                    runCatching { MapPlace(name, latitude, longitude, subtitle) }.getOrNull()?.let(::add)
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal suspend fun reverseGeocode(latitude: Double, longitude: Double): MapPlace {
    val fallback = MapPlace(
        name = "Kartenpunkt",
        latitude = latitude,
        longitude = longitude,
        subtitle = "%.5f, %.5f".format(Locale.US, latitude, longitude),
    )
    return runCatching {
        throttleNominatim()
        withContext(Dispatchers.IO) {
            val requestUri = Uri.Builder()
                .scheme("https")
                .authority("nominatim.openstreetmap.org")
                .appendPath("reverse")
                .appendQueryParameter("lat", String.format(Locale.US, "%.6f", latitude))
                .appendQueryParameter("lon", String.format(Locale.US, "%.6f", longitude))
                .appendQueryParameter("format", "jsonv2")
                .build()
            val connection = URL(requestUri.toString()).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 6_000
                connection.readTimeout = 6_000
                connection.setRequestProperty("User-Agent", "MapsEssentialsIsland/1.0 (Android)")
                if (connection.responseCode !in 200..299) return@withContext fallback
                val result = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val displayName = result.optString("display_name")
                val name = result.optString("name").ifBlank {
                    displayName.substringBefore(',')
                }.ifBlank { fallback.name }
                val subtitle = displayName.substringAfter(',', "").trim().takeIf { it.isNotBlank() }
                MapPlace(name, latitude, longitude, subtitle)
            } finally {
                connection.disconnect()
            }
        }
    }.getOrDefault(fallback)
}

internal suspend fun findRoute(
    origin: MapPlace,
    destination: MapPlace,
    mode: TravelMode = TravelMode.DRIVING,
): MapRoute? =
    withContext(Dispatchers.IO) {
        val requestUrl = buildString {
            append("https://router.project-osrm.org/route/v1/${mode.osrmProfile}/")
            append("${origin.longitude},${origin.latitude};${destination.longitude},${destination.latitude}")
            append("?overview=full&geometries=geojson&steps=false")
        }
        val connection = URL(requestUrl).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            if (connection.responseCode !in 200..299) return@withContext null
            parseOsrmRoute(connection.inputStream.bufferedReader().use { it.readText() }, origin, destination, mode)
        } finally {
            connection.disconnect()
        }
    }

internal fun parseOsrmRoute(
    json: String,
    origin: MapPlace,
    destination: MapPlace,
    mode: TravelMode = TravelMode.DRIVING,
): MapRoute? =
    runCatching {
        val response = JSONObject(json)
        if (response.optString("code") != "Ok") return null
        val route = response.getJSONArray("routes").optJSONObject(0) ?: return null
        val geometry = route.getJSONObject("geometry").getJSONArray("coordinates")
        if (geometry.length() < 2) return null

        val allPoints = List(geometry.length()) { index ->
            val point = geometry.getJSONArray(index)
            MapPlace("Route", point.getDouble(1), point.getDouble(0))
        }
        val points = if (allPoints.size <= MAX_ROUTE_POINTS) allPoints else {
            val step = (allPoints.lastIndex.toDouble() / (MAX_ROUTE_POINTS - 1)).toInt().coerceAtLeast(1)
            allPoints.filterIndexed { index, _ -> index % step == 0 }.let { sampled ->
                if (sampled.last() == allPoints.last()) sampled else sampled + allPoints.last()
            }
        }
        MapRoute(origin, destination, points, route.getDouble("distance"), route.getDouble("duration"), mode)
    }.getOrNull()

private const val MAX_ROUTE_POINTS = 500
