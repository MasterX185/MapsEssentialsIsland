package com.MasterX185.MapsIsland

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingNavigationRequest by mutableStateOf<GoogleMapsNavigationRequest?>(null)
    private var preferences by mutableStateOf(MapsIslandPreferences())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = MapsIslandPreferencesStore.load(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(preferences.accent.color))) {
                MapsHomeScreen(
                    pendingNavigationRequest = pendingNavigationRequest,
                    preferences = preferences,
                    onPreferencesChanged = { preferences = it },
                    onNavigationRequestHandled = { pendingNavigationRequest = null },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        preferences = MapsIslandPreferencesStore.load(this)
        pendingNavigationRequest = GoogleMapsNavigationRequestStore.consume(this)
    }
}

@Composable
private fun MapsHomeScreen(
    pendingNavigationRequest: GoogleMapsNavigationRequest?,
    preferences: MapsIslandPreferences,
    onPreferencesChanged: (MapsIslandPreferences) -> Unit,
    onNavigationRequestHandled: () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var place by remember { mutableStateOf(MapPlaceStore.load(context)) }
    var currentLocation by remember { mutableStateOf<MapPlace?>(null) }
    var route by remember { mutableStateOf(MapRouteStore.load(context)) }
    var travelMode by remember { mutableStateOf(route?.mode ?: preferences.preferredTravelMode) }
    var navigation by remember { mutableStateOf(GoogleMapsNavigationStore.load(context)) }
    var savedPlaces by remember { mutableStateOf(SavedPlacesStore.load(context)) }
    var searchResults by remember { mutableStateOf<List<MapPlace>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var planningRoute by remember { mutableStateOf(false) }
    var loadingLocation by remember { mutableStateOf(false) }
    var notificationAccessEnabled by remember { mutableStateOf(hasNotificationListenerAccess(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    var favoritesOnly by remember { mutableStateOf(false) }
    val cardShape = RoundedCornerShape(preferences.cornerStyle.radiusDp.dp)
    val savePreferences: (MapsIslandPreferences) -> Unit = { updated ->
        MapsIslandPreferencesStore.save(context, updated)
        onPreferencesChanged(updated)
        refreshIsland(context)
    }

    val selectDestination: (MapPlace) -> Unit = { selected ->
        place = selected
        route = null
        searchResults = emptyList()
        MapPlaceStore.save(context, selected)
        MapRouteStore.clear(context)
        savedPlaces = SavedPlacesStore.addRecent(context, selected)
        refreshIsland(context, peek = preferences.autoPeekOnSelect)
    }

    val requestLocation: (Boolean) -> Unit = { silent ->
        loadingLocation = true
        val requested = requestCurrentLocation(context) { location ->
            loadingLocation = false
            if (location == null) {
                if (!silent) {
                    message = "Standort nicht verfügbar. Bitte Standortdienste aktivieren."
                }
            } else {
                currentLocation = MapPlace("Aktueller Standort", location.latitude, location.longitude)
                if (route != null) {
                    route = null
                    MapRouteStore.clear(context)
                    refreshIsland(context)
                }
                if (!silent) {
                    message = "Aktueller Standort aktualisiert."
                }
            }
        }
        if (!requested) {
            loadingLocation = false
            if (!silent) {
                message = "Kein Standortanbieter verfügbar. Bitte Standortdienste aktivieren."
            }
        }
    }

    LaunchedEffect(Unit) {
        if (hasLocationPermission(context) && currentLocation == null) {
            requestLocation(true)
        }
    }

    LaunchedEffect(pendingNavigationRequest) {
        val request = pendingNavigationRequest ?: return@LaunchedEffect
        startGoogleMapsNavigation(context, request.destination, request.mode) { message = it }
        onNavigationRequestHandled()
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissions ->
        if (permissions.values.any { it }) requestLocation(false)
        else message = "Standortberechtigung wird für Position und Routenplanung benötigt."
    }
    val notificationSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        notificationAccessEnabled = hasNotificationListenerAccess(context)
        navigation = GoogleMapsNavigationStore.load(context)
    }

    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == GoogleMapsNavigationStore.ACTION_UPDATED) {
                    navigation = GoogleMapsNavigationStore.load(context)
                }
            }
        }
        val filter = android.content.IntentFilter(GoogleMapsNavigationStore.ACTION_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { context.unregisterReceiver(receiver) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1020))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (preferences.compactLayout) 14.dp else 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(if (preferences.compactLayout) 9.dp else 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(
                painter = painterResource(R.mipmap.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("Maps Island", fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text("OpenStreetMap & Navigation für Essentials Island", color = Color(0xFFA8B0C7), fontSize = 13.sp)
            }
        }

        Surface(color = Color(0xFF141B2D), shape = cardShape) {
            Box(Modifier.fillMaxWidth().height(if (preferences.compactLayout) 240.dp else 300.dp)) {
                OpenStreetMapView(
                    place = place,
                    modifier = Modifier.fillMaxSize(),
                    currentLocation = currentLocation ?: route?.origin,
                    route = route,
                    onMapClick = { lat, lon ->
                        coroutineScope.launch {
                            message = "Lade Kartenpunkt…"
                            val tappedPlace = reverseGeocode(lat, lon)
                            selectDestination(tappedPlace)
                            message = "Ziel gesetzt: ${tappedPlace.name}"
                        }
                    },
                )
                if (place == null && currentLocation == null && route == null) {
                    Text(
                        "Ziel suchen, Standort abrufen oder auf die Karte tippen",
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0xCC0B1020))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    if (hasLocationPermission(context)) requestLocation(false)
                    else locationPermissionLauncher.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                },
                enabled = !loadingLocation,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                if (loadingLocation) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(if (currentLocation == null) "Mein Standort" else "Standort aktualisieren", maxLines = 1)
                }
            }
            if (place != null || route != null) {
                OutlinedButton(
                    onClick = {
                        place = null
                        route = null
                        MapPlaceStore.clear(context)
                        MapRouteStore.clear(context)
                        refreshIsland(context)
                        message = "Ziel und Route gelöscht."
                    },
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("Zurücksetzen")
                }
            }
        }

        currentLocation?.let { location ->
            OutlinedButton(
                onClick = {
                    selectDestination(location)
                    message = "Aktueller Standort als Ziel gesetzt."
                },
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
            ) {
                Text("Aktuellen Standort als Ziel verwenden")
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(120); message = null },
                modifier = Modifier.weight(1f),
                label = { Text("Ziel oder Adresse") },
                singleLine = true,
                shape = cardShape,
            )
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clipboardText = clipboard?.primaryClip
                        ?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                    if (clipboardText.isNullOrBlank()) {
                        message = "Keine Koordinaten oder Adresse in der Zwischenablage."
                    } else {
                        query = clipboardText.take(120)
                        message = "In die Suche eingefügt."
                    }
                },
            ) {
                Text("Einfügen")
            }
            Button(
                onClick = {
                    coroutineScope.launch {
                        searching = true
                        message = null
                        try {
                            val coordinates = parseCoordinateQuery(query)
                            if (coordinates != null) {
                                searchResults = emptyList()
                                selectDestination(coordinates)
                                message = "Koordinatenziel gewählt: ${coordinates.coordinates}"
                            } else {
                                val results = findPlaces(query, limit = 5)
                                if (results.isEmpty()) {
                                    searchResults = emptyList()
                                    message = "Kein Ort gefunden. Suche oder Verbindung prüfen."
                                } else if (results.size == 1) {
                                    selectDestination(results.first())
                                    message = "Ziel gewählt: ${results.first().name}"
                                } else {
                                    searchResults = results
                                    selectDestination(results.first())
                                    message = "${results.size} Treffer gefunden – wähle bei Bedarf einen anderen aus."
                                }
                            }
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (_: Exception) {
                            message = "Suche momentan nicht verfügbar."
                        } finally {
                            searching = false
                        }
                    }
                },
                enabled = query.isNotBlank() && !searching,
                modifier = Modifier.height(56.dp),
                shape = cardShape,
            ) {
                if (searching) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text("Suchen")
                }
            }
        }

        if (searchResults.size > 1) {
            Surface(color = Color(0xFF141B2D), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Suchergebnisse", color = Color(0xFFA8B0C7), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    searchResults.forEach { candidate ->
                        val selected = place == candidate
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Color(0xFF232E4D) else Color(0xFF0F1526))
                                .clickable {
                                    selectDestination(candidate)
                                    message = "Ziel gewählt: ${candidate.name}"
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(candidate.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                candidate.subtitle ?: candidate.coordinates,
                                color = Color(0xFFA8B0C7),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (savedPlaces.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Gespeicherte & letzte Orte", color = Color(0xFFA8B0C7), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (savedPlaces.any { !it.isFavorite }) {
                        TextButton(onClick = { savedPlaces = SavedPlacesStore.clearNonFavorites(context) }) {
                            Text("Verlauf leeren", fontSize = 12.sp)
                        }
                    }
                }
                FilterChip(
                    selected = favoritesOnly,
                    onClick = { favoritesOnly = !favoritesOnly },
                    label = { Text(if (favoritesOnly) "Nur Favoriten ✓" else "Nur Favoriten") },
                )
                val visiblePlaces = savedPlaces.filter { !favoritesOnly || it.isFavorite }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    visiblePlaces.forEach { entry ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = place?.coordinates == entry.place.coordinates,
                                onClick = {
                                    selectDestination(entry.place)
                                    message = "Ziel gewählt: ${entry.place.name}"
                                },
                                label = {
                                    Text(
                                        (if (entry.isFavorite) "★ " else "") + entry.place.name.take(22),
                                        maxLines = 1,
                                    )
                                },
                            )
                            TextButton(onClick = { savedPlaces = SavedPlacesStore.remove(context, entry.place) }) {
                                Text("×")
                            }
                        }
                    }
                }
                if (visiblePlaces.isEmpty()) {
                    Text("Noch keine Favoriten gespeichert.", color = Color(0xFFA8B0C7), fontSize = 12.sp)
                }
            }
        }

        place?.let { selected ->
            val isFavorite = savedPlaces.any {
                it.isFavorite && kotlin.math.abs(it.place.latitude - selected.latitude) < 0.0002 &&
                    kotlin.math.abs(it.place.longitude - selected.longitude) < 0.0002
            }
            Surface(color = Color(0xFF141B2D), shape = cardShape) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(selected.name, color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text(selected.subtitle ?: selected.coordinates, color = Color(0xFFA8B0C7), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { savedPlaces = SavedPlacesStore.toggleFavorite(context, selected) }) {
                        Text(if (isFavorite) "★ Favorit" else "☆ Merken")
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Koordinaten", selected.coordinates))
                        message = "Koordinaten kopiert: ${selected.coordinates}"
                    },
                    modifier = Modifier.weight(1f),
                    shape = cardShape,
                ) {
                    Text("Koordinaten kopieren")
                }
                OutlinedButton(
                    onClick = {
                        val shareText = "${selected.name}\n${selected.coordinates}\n" +
                            "https://www.google.com/maps/search/?api=1&query=${selected.latitude},${selected.longitude}"
                        context.startActivity(
                            Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText),
                                "Ziel teilen",
                            ),
                        )
                    },
                    modifier = Modifier.weight(1f),
                    shape = cardShape,
                ) {
                    Text("Teilen")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TravelMode.entries.forEach { mode ->
                    FilterChip(
                        selected = travelMode == mode,
                        onClick = {
                            travelMode = mode
                            savePreferences(preferences.copy(preferredTravelMode = mode))
                        },
                        label = { Text(mode.label) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Button(
                onClick = {
                    val origin = currentLocation
                    if (origin == null) {
                        message = "Bitte zuerst 'Mein Standort' abrufen, bevor eine Route geplant wird."
                    } else {
                        coroutineScope.launch {
                            planningRoute = true
                            message = null
                            route = null
                            MapRouteStore.clear(context)
                            refreshIsland(context)
                            try {
                                val plannedRoute = findRoute(origin, selected, travelMode)
                                route = plannedRoute
                                if (plannedRoute == null) {
                                    message = "Keine Route gefunden. Verbindung prüfen."
                                } else {
                                    MapPlaceStore.save(context, selected)
                                    MapRouteStore.save(context, plannedRoute)
                                    refreshIsland(context, peek = true)
                                    message = "Route geplant: ${plannedRoute.detailedSummary}."
                                }
                            } catch (exception: CancellationException) {
                                throw exception
                            } catch (_: Exception) {
                                message = "Routenplanung momentan nicht verfügbar."
                            } finally {
                                planningRoute = false
                            }
                        }
                    }
                },
                enabled = !planningRoute,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = cardShape,
            ) {
                if (planningRoute) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Text("Route planen (${travelMode.label})")
                }
            }

            route?.let { plannedRoute ->
                Surface(color = Color(0xFF141B2D), shape = cardShape) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Route nach ${plannedRoute.destination.name}", color = Color.White, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        Text(plannedRoute.detailedSummary, color = Color(0xFFA8B0C7), fontSize = 13.sp)
                    }
                }
            }

            Button(
                onClick = {
                    MapPlaceStore.save(context, selected)
                    refreshIsland(context, peek = true)
                    startGoogleMapsNavigation(context, selected, travelMode) { message = it }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = cardShape,
            ) {
                Text("Navigation in Google Maps starten")
            }
        }

        Surface(color = Color(0xFF141B2D), shape = cardShape) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Essentials Island Steuerung", color = Color.White, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            triggerIslandAction(context, MapsIslandProviderService.ACTION_PEEK)
                            message = "Peek an Island gesendet (wenn Provider in Essentials aktiv ist)."
                        },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("Peek senden", maxLines = 1)
                    }
                    Button(
                        onClick = {
                            triggerIslandAction(context, MapsIslandProviderService.ACTION_EXPAND)
                            message = "Extended Island angefordert."
                        },
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF263254), contentColor = Color.White),
                    ) {
                        Text("Extended öffnen", maxLines = 1)
                    }
                }
            }
        }

        Surface(color = Color(0xFF141B2D), shape = cardShape) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(if (preferences.compactLayout) 6.dp else 10.dp),
            ) {
                Text("Design & Island", color = Color.White, fontWeight = FontWeight.Medium)
                Text("Akzentfarbe", color = Color(0xFFA8B0C7), fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AccentOption.entries.forEach { option ->
                        FilterChip(
                            selected = preferences.accent == option,
                            onClick = { savePreferences(preferences.copy(accent = option)) },
                            label = { Text(option.label) },
                        )
                    }
                }
                Text("Ecken", color = Color(0xFFA8B0C7), fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CornerStyle.entries.forEach { style ->
                        FilterChip(
                            selected = preferences.cornerStyle == style,
                            onClick = { savePreferences(preferences.copy(cornerStyle = style)) },
                            label = { Text(style.label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = preferences.compactLayout,
                        onClick = { savePreferences(preferences.copy(compactLayout = true)) },
                        label = { Text("Kompakt") },
                    )
                    FilterChip(
                        selected = !preferences.compactLayout,
                        onClick = { savePreferences(preferences.copy(compactLayout = false)) },
                        label = { Text("Komfortabel") },
                    )
                    FilterChip(
                        selected = preferences.showIslandMap,
                        onClick = { savePreferences(preferences.copy(showIslandMap = !preferences.showIslandMap)) },
                        label = { Text("Island-Karte") },
                    )
                    FilterChip(
                        selected = preferences.autoPeekOnSelect,
                        onClick = { savePreferences(preferences.copy(autoPeekOnSelect = !preferences.autoPeekOnSelect)) },
                        label = { Text("Peek bei Zielwahl") },
                    )
                }
                Text(
                    "Diese Optionen gelten auch für den Provider in Essentials.",
                    color = Color(0xFF8C96AF),
                    fontSize = 12.sp,
                )
            }
        }

        Surface(color = Color(0xFF141B2D), shape = cardShape) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Google Maps Navigation", color = Color.White, fontWeight = FontWeight.Medium)
                if (notificationAccessEnabled && navigation != null) {
                    Text(navigation!!.direction, color = Color(0xFFA8B0C7))
                    navigation!!.detail?.let { Text(it, color = Color(0xFFA8B0C7), fontSize = 13.sp) }
                } else if (notificationAccessEnabled) {
                    Text("Keine aktive Google Maps Navigation", color = Color(0xFFA8B0C7), fontSize = 13.sp)
                } else {
                    Text(
                        "Erlaube Benachrichtigungszugriff, um aktive Google Maps Abbiegehinweise im Island (Peek & Extended) anzuzeigen.",
                        color = Color(0xFFA8B0C7),
                        fontSize = 13.sp,
                    )
                    Button(
                        onClick = {
                            notificationSettingsLauncher.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text("Navigations-Freigabe aktivieren")
                    }
                }
            }
        }

        message?.let { Text(it, color = Color(0xFFC7CCDA), fontSize = 13.sp) }

        Text(
            "Ortssuche und Routenplanung nutzen OpenStreetMap-Dienste. Kartendaten © OpenStreetMap contributors.",
            color = Color(0xFF8C96AF),
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Text(
            "Aktiviere diesen Provider in Essentials unter Island → Provider, um Karte, Peek und Extended Island anzuzeigen.",
            color = Color(0xFF8C96AF),
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }
}

private fun hasLocationPermission(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun hasNotificationListenerAccess(context: Context): Boolean {
    val enabledListeners = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    val listener = ComponentName(context, GoogleMapsNavigationListenerService::class.java).flattenToString()
    return enabledListeners.split(':').contains(listener)
}

private fun requestCurrentLocation(context: Context, onLocation: (Location?) -> Unit): Boolean {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
    if (providers.isEmpty()) return false

    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val provider = providers.firstOrNull { it == LocationManager.GPS_PROVIDER }
                ?: providers.first()
            manager.getCurrentLocation(provider, CancellationSignal(), context.mainExecutor) { location ->
                onLocation(location)
            }
        } else {
            @Suppress("DEPRECATION")
            val lastKnown = providers.mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
            if (lastKnown != null) {
                onLocation(lastKnown)
            } else {
                @Suppress("DEPRECATION")
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        manager.removeUpdates(this)
                        onLocation(location)
                    }

                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                @Suppress("DEPRECATION")
                manager.requestSingleUpdate(
                    providers.firstOrNull { it == LocationManager.NETWORK_PROVIDER } ?: providers.first(),
                    listener,
                    Looper.getMainLooper(),
                )
            }
        }
        true
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

private fun startGoogleMapsNavigation(
    context: Context,
    destination: MapPlace,
    mode: TravelMode,
    showMessage: (String) -> Unit,
) {
    val navigationIntent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse(googleMapsNavigationUri(destination, mode)),
    ).setPackage("com.google.android.apps.maps")
    try {
        context.startActivity(navigationIntent)
    } catch (_: ActivityNotFoundException) {
        val webIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse(googleMapsWebNavigationUri(destination, mode)),
        )
        try {
            context.startActivity(webIntent)
        } catch (_: ActivityNotFoundException) {
            showMessage("Google Maps ist auf diesem Gerät nicht verfügbar.")
        }
    }
}

private fun refreshIsland(context: Context, peek: Boolean = false) {
    runCatching {
        context.startService(
            Intent(context, MapsIslandProviderService::class.java)
                .setAction(MapsIslandProviderService.ACTION_REFRESH)
                .putExtra(MapsIslandProviderService.EXTRA_PEEK, peek),
        )
    }
}

private fun triggerIslandAction(context: Context, action: String) {
    runCatching {
        context.startService(
            Intent(context, MapsIslandProviderService::class.java).setAction(action),
        )
    }
}
