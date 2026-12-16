package com.MasterX185.MapsIsland

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun OpenStreetMapView(
    place: MapPlace?,
    modifier: Modifier = Modifier,
    currentLocation: MapPlace? = null,
    route: MapRoute? = null,
    onMapClick: ((Double, Double) -> Unit)? = null,
) {
    val latestOnMapClick = rememberUpdatedState(onMapClick)
    AndroidView(
        factory = { context ->
            MapWebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onMapTapped(latitude: Double, longitude: Double) {
                            post { latestOnMapClick.value?.invoke(latitude, longitude) }
                        }
                    },
                    "MapsBridge",
                )
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        (view as? MapWebView)?.onPageLoaded()
                    }
                }
                setBackgroundColor(Color.rgb(15, 23, 42))
                loadDataWithBaseURL(
                    "https://www.openstreetmap.org/",
                    mapHtml(),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        update = { it.renderMap(place, currentLocation, route) },
        modifier = modifier,
    )
}

private class MapWebView(context: android.content.Context) : WebView(context) {
    private var mapReady = false
    private var hasPendingData = false
    private var pendingPlace: MapPlace? = null
    private var pendingLocation: MapPlace? = null
    private var pendingRoute: MapRoute? = null

    fun renderMap(place: MapPlace?, currentLocation: MapPlace?, route: MapRoute?) {
        val key = listOf(place, currentLocation, route?.coordinates?.hashCode(), route?.summary).joinToString("|")
        if (tag == key) return
        tag = key
        hasPendingData = true
        pendingPlace = place
        pendingLocation = currentLocation
        pendingRoute = route
        renderPendingData()
    }

    fun onPageLoaded() {
        mapReady = true
        evaluateJavascript("if (window.refreshMapSize) { window.refreshMapSize(); }", null)
        renderPendingData()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && mapReady) {
            post {
                evaluateJavascript("if (window.refreshMapSize) { window.refreshMapSize(); }", null)
            }
        }
    }

    fun renderPendingData() {
        if (mapReady && hasPendingData) {
            evaluateJavascript(mapDataScript(pendingPlace, pendingLocation, pendingRoute), null)
        }
    }
}

internal fun mapHtml(): String {
    return """
        <!doctype html>
        <html>
        <head>
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
            <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css">
            <style>
                html, body, #map {
                    height: 100%;
                    width: 100%;
                    min-height: 100vh;
                    min-width: 100vw;
                    margin: 0;
                    padding: 0;
                    background: #0f172a;
                    overflow: hidden;
                }
                .leaflet-container { font-family: sans-serif; background: #0f172a; }
                .map-fallback {
                    color: #cbd5e1;
                    font-family: sans-serif;
                    font-size: 13px;
                    display: flex;
                    align-items: center;
                    justify-content: center;
                    height: 100%;
                    text-align: center;
                    padding: 16px;
                    box-sizing: border-box;
                }
            </style>
        </head>
        <body>
            <div id="map"></div>
            <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
            <script>
                let map = null;
                let destinationMarker = null;
                let currentMarker = null;
                let routeLine = null;
                let lastBounds = null;

                function refreshMapSize() {
                    if (!map) return;
                    map.invalidateSize({ animate: false });
                    if (lastBounds && lastBounds.length > 1) {
                        map.fitBounds(lastBounds, { padding: [24, 24] });
                    }
                }
                window.refreshMapSize = refreshMapSize;

                if (typeof L === 'undefined') {
                    document.getElementById('map').innerHTML =
                        '<div class="map-fallback">OpenStreetMap konnte nicht geladen werden. Bitte Internetverbindung prüfen.</div>';
                } else {
                    map = L.map('map', { zoomControl: false }).setView([51.1657, 10.4515], 5);
                    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
                        maxZoom: 19,
                        attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
                    }).addTo(map);

                    map.on('click', function(e) {
                        if (window.MapsBridge && window.MapsBridge.onMapTapped) {
                            window.MapsBridge.onMapTapped(e.latlng.lat, e.latlng.lng);
                        }
                    });

                    if (typeof ResizeObserver !== 'undefined') {
                        new ResizeObserver(function() { refreshMapSize(); }).observe(document.getElementById('map'));
                    }
                    window.addEventListener('resize', refreshMapSize);
                    requestAnimationFrame(refreshMapSize);
                    setTimeout(refreshMapSize, 150);
                    setTimeout(refreshMapSize, 500);
                }

                function updateMap(destination, current, routePoints) {
                    if (!map) return;
                    if (destinationMarker) map.removeLayer(destinationMarker);
                    if (currentMarker) map.removeLayer(currentMarker);
                    if (routeLine) map.removeLayer(routeLine);
                    const bounds = [];
                    if (destination) {
                        destinationMarker = L.marker([destination.latitude, destination.longitude])
                            .addTo(map).bindPopup(destination.name);
                        bounds.push([destination.latitude, destination.longitude]);
                    }
                    if (current) {
                        currentMarker = L.circleMarker([current.latitude, current.longitude], {
                            radius: 8, color: '#ffffff', weight: 3, fillColor: '#4f8cff', fillOpacity: 1
                        }).addTo(map).bindPopup(current.name);
                        bounds.push([current.latitude, current.longitude]);
                    }
                    if (routePoints && routePoints.length > 1) {
                        routeLine = L.polyline(routePoints, { color: '#9b9fff', weight: 5, opacity: 0.9 }).addTo(map);
                        bounds.push(...routePoints);
                    }
                    lastBounds = bounds;
                    map.invalidateSize({ animate: false });
                    if (bounds.length > 1) map.fitBounds(bounds, { padding: [24, 24] });
                    else if (bounds.length === 1) map.setView(bounds[0], 15);
                    else map.setView([51.1657, 10.4515], 5);
                }
            </script>
        </body>
        </html>
    """.trimIndent()
}

internal fun mapDataScript(place: MapPlace?, currentLocation: MapPlace?, route: MapRoute?): String {
    val routePoints = route?.coordinates?.joinToString(prefix = "[", postfix = "]") {
        "[${coordinate(it.latitude)},${coordinate(it.longitude)}]"
    } ?: "[]"
    return "updateMap(${place.toJavaScript()}, ${currentLocation.toJavaScript()}, $routePoints);"
}

private fun MapPlace?.toJavaScript(): String = this?.let {
    "{name:${javascriptString(it.name)},latitude:${coordinate(it.latitude)},longitude:${coordinate(it.longitude)}}"
} ?: "null"

private fun coordinate(value: Double) = String.format(Locale.US, "%.6f", value)

private fun javascriptString(value: String): String = buildString {
    append('"')
    value.forEach { character ->
        when (character) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000c' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '<' -> append("\\u003c")
            '>' -> append("\\u003e")
            '&' -> append("\\u0026")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> if (character.code < 0x20) {
                append("\\u%04x".format(Locale.US, character.code))
            } else {
                append(character)
            }
        }
    }
    append('"')
}
