package com.MasterX185.MapsIsland

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.HostInfo
import com.sameerasw.island.sdk.IslandAction
import com.sameerasw.island.sdk.IslandActionType
import com.sameerasw.island.sdk.IslandCellPayload
import com.sameerasw.island.sdk.IslandExpandedPayload
import com.sameerasw.island.sdk.IslandHostHandle
import com.sameerasw.island.sdk.IslandInteractionsPayload
import com.sameerasw.island.sdk.IslandItemPayload
import com.sameerasw.island.sdk.IslandLinePayload
import com.sameerasw.island.sdk.IslandPayload
import com.sameerasw.island.sdk.IslandPlacement
import com.sameerasw.island.sdk.IslandSurfaceKey
import com.sameerasw.island.sdk.IslandTone
import com.sameerasw.island.sdk.compose.ComposeIslandProviderService
import com.sameerasw.island.sdk.compose.islandSnapshot

class MapsIslandProviderService : ComposeIslandProviderService() {
    private val revision = mutableIntStateOf(0)
    private val icons by lazy {
        mapOf(
            ICON_PIN to createPinBitmap(),
            ICON_NAV to createNavArrowBitmap(),
            ICON_ROUTE to createRouteBitmap(),
        )
    }

    private val navigationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == GoogleMapsNavigationStore.ACTION_UPDATED) {
                revision.intValue++
                val hasNav = GoogleMapsNavigationStore.load(this@MapsIslandProviderService) != null
                publishMap(peekAfter = hasNav)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(GoogleMapsNavigationStore.ACTION_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(navigationReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(navigationReceiver, filter)
        }
    }

    override fun onDestroy() {
        unregisterReceiver(navigationReceiver)
        super.onDestroy()
    }

    override fun onAttached(host: IslandHostHandle, info: HostInfo) {
        revision.intValue++
        publishMap()
    }

    override fun onInfoChanged(info: HostInfo) {
        publishMap()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REFRESH -> {
                revision.intValue++
                val shouldPeek = intent.getBooleanExtra(EXTRA_PEEK, false)
                publishMap(peekAfter = shouldPeek)
            }
            ACTION_PEEK -> {
                revision.intValue++
                publishMap(peekAfter = true)
            }
            ACTION_EXPAND -> {
                revision.intValue++
                publishMap(expandAfter = true)
            }
        }
        return START_NOT_STICKY
    }

    override fun onAction(itemKey: String, actionId: String) {
        if (itemKey != ITEM_KEY && itemKey != IslandSurfaceKey.brief(BRIEF_CARD_KEY)) return
        when (actionId) {
            ACTION_ID_OPEN_GMAPS -> {
                val route = MapRouteStore.load(this)
                val place = route?.destination ?: MapPlaceStore.load(this)
                if (place != null) {
                    requestGoogleMapsNavigation(itemKey, place, route?.mode ?: TravelMode.DRIVING)
                } else {
                    host?.openApp(itemKey)
                }
            }
            else -> host?.openApp(itemKey)
        }
    }

    override fun hasExpandedContent(itemKey: String): Boolean =
        itemKey == ITEM_KEY || itemKey == IslandSurfaceKey.brief(BRIEF_CARD_KEY)

    private fun publishMap(peekAfter: Boolean = false, expandAfter: Boolean = false) {
        val connectedHost = host ?: return
        val preferences = MapsIslandPreferencesStore.load(this)
        val navigation = GoogleMapsNavigationStore.load(this)
        val route = MapRouteStore.load(this)
        val place = route?.destination ?: MapPlaceStore.load(this)

        val activeIconId = when {
            navigation != null -> ICON_NAV
            route != null -> ICON_ROUTE
            else -> ICON_PIN
        }
        val compactLabel = when {
            navigation != null -> navigation.direction.take(24)
            route != null -> formatDistance(route.distanceMeters)
            place != null -> place.name.take(20)
            else -> "Maps"
        }
        val lineStart = when {
            navigation != null -> navigation.direction
            route != null -> route.destination.name
            place != null -> place.name
            else -> "Maps Island"
        }
        val lineEnd = when {
            navigation != null -> navigation.detail ?: route?.summary ?: "Navigation aktiv"
            route != null -> route.detailedSummary
            place != null -> place.subtitle ?: place.coordinates
            else -> "Ziel in App wählen"
        }
        val lineTone = if (navigation != null || route != null || place != null) {
            IslandTone.ACCENT
        } else {
            IslandTone.NONE
        }

        val payload = IslandPayload(
            items = listOf(
                IslandItemPayload(
                    key = ITEM_KEY,
                    compact = listOf(
                        IslandCellPayload(
                            key = "$ITEM_KEY.icon",
                            iconId = activeIconId,
                            tone = IslandTone.ACCENT,
                        ),
                        IslandCellPayload(
                            key = "$ITEM_KEY.label",
                            text = compactLabel,
                            tone = IslandTone.NONE,
                        ),
                    ),
                    priority = 50,
                    priorityOverride = if (navigation != null) 15 else null,
                    placement = IslandPlacement.DYNAMIC,
                    line = IslandLinePayload(
                        start = lineStart.take(120),
                        end = lineEnd.take(120),
                        iconId = activeIconId,
                        tone = lineTone,
                    ),
                    expanded = IslandExpandedPayload(heightDp = 310),
                    accent = preferences.accent.color,
                    dismissible = true,
                    interactions = IslandInteractionsPayload(
                        onLongPress = IslandAction(type = IslandActionType.OPEN_APP),
                        onOpen = IslandAction(type = IslandActionType.OPEN_APP),
                    ),
                ),
            ),
            briefCards = listOf(
                BriefCardPayload(
                    key = BRIEF_CARD_KEY,
                    title = lineStart.take(60),
                    subtitle = lineEnd.take(80),
                    iconId = activeIconId,
                    tone = IslandTone.ACCENT,
                    trailingText = route?.let { formatDuration(it.durationSeconds) },
                    trailingTone = IslandTone.ACCENT,
                    pageHeightDp = 300,
                ),
            ),
        )

        connectedHost.publish(payload, icons)
        if (peekAfter) {
            connectedHost.peek(ITEM_KEY, PEEK_DURATION_MS)
        }
        if (expandAfter) {
            connectedHost.expand(ITEM_KEY)
        }
    }

    @Composable
    override fun ExpandedContent(itemKey: String) {
        val info = hostInfoState.value
        val density = LocalDensity.current
        val cameraClearance = with(density) { (info?.cameraClearancePx ?: 0).toDp() }

        val currentRevision = revision.intValue
        val preferences = remember(itemKey, currentRevision) { MapsIslandPreferencesStore.load(this) }
        val corner = preferences.cornerStyle.radiusDp.dp
        val componentCorner = (preferences.cornerStyle.radiusDp / 2).dp
        val accentColor = Color(preferences.accent.color)
        val route = remember(itemKey, currentRevision) { MapRouteStore.load(this) }
        val place = route?.destination ?: remember(itemKey, currentRevision) { MapPlaceStore.load(this) }
        val navigation = remember(itemKey, currentRevision) { GoogleMapsNavigationStore.load(this) }

        val titleText = navigation?.direction ?: route?.destination?.name ?: place?.name ?: "Maps Island"
        val subtitleText = navigation?.detail
            ?: route?.detailedSummary
            ?: place?.subtitle
            ?: place?.coordinates
            ?: "Suche ein Ziel oder tippe auf die Karte"

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                .onSizeChanged { host?.resize(itemKey, it.height) }
                .islandSnapshot { host?.snapshot(itemKey, it) }
                .clip(RoundedCornerShape(corner))
                .background(Color(0xFF0B1020)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = if (preferences.compactLayout) 8.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if (preferences.compactLayout) 7.dp else 10.dp),
            ) {
                if (cameraClearance > 0.dp) {
                    Spacer(Modifier.height(cameraClearance))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (navigation != null) Color(0xFF4ADE80) else accentColor),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = titleText,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitleText,
                            color = Color(0xFFA8B0C7),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(componentCorner))
                            .background(Color(0xFF1A2238))
                            .clickable { host?.collapse(itemKey) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Schließen",
                            color = Color(0xFFD5DCF0),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                if (preferences.showIslandMap) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (preferences.compactLayout) 120.dp else 168.dp)
                            .clip(RoundedCornerShape(componentCorner))
                            .background(Color(0xFF141B2D)),
                    ) {
                        OpenStreetMapView(
                            place = place,
                            modifier = Modifier.fillMaxSize(),
                            currentLocation = route?.origin,
                            route = route,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(componentCorner))
                            .background(Color(0xFF141B2D))
                            .padding(14.dp),
                    ) {
                        Text(
                            text = route?.detailedSummary ?: place?.coordinates ?: "Kartenpreview deaktiviert",
                            color = Color(0xFFA8B0C7),
                            fontSize = 13.sp,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (place != null) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(componentCorner))
                                .background(accentColor)
                                .clickable {
                                    requestGoogleMapsNavigation(itemKey, place, route?.mode ?: TravelMode.DRIVING)
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Navigation starten",
                                color = Color(0xFF0B1020),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(componentCorner))
                            .background(Color(0xFF1A2238))
                            .clickable { host?.openApp(itemKey) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (place != null) "App öffnen" else "Ziel in App suchen",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    private fun requestGoogleMapsNavigation(itemKey: String, destination: MapPlace, mode: TravelMode) {
        val connectedHost = host ?: return
        GoogleMapsNavigationRequestStore.save(this, destination, mode)
        connectedHost.openApp(itemKey)
        connectedHost.collapse(itemKey)
    }

    companion object {
        const val ACTION_REFRESH = "com.MasterX185.MapsIsland.action.REFRESH"
        const val ACTION_PEEK = "com.MasterX185.MapsIsland.action.PEEK"
        const val ACTION_EXPAND = "com.MasterX185.MapsIsland.action.EXPAND"
        const val EXTRA_PEEK = "extra_peek"

        private const val ITEM_KEY = "maps-island"
        private const val BRIEF_CARD_KEY = "maps-overview"
        private const val ACTION_ID_OPEN_GMAPS = "open_gmaps"
        private const val PEEK_DURATION_MS = 5_000L

        private const val ICON_PIN = "map_pin"
        private const val ICON_NAV = "nav_arrow"
        private const val ICON_ROUTE = "route_path"
    }
}

private fun createPinBitmap(): Bitmap {
    val size = 96
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    val path = Path().apply {
        moveTo(48f, 86f)
        cubicTo(48f, 86f, 20f, 56f, 20f, 38f)
        cubicTo(20f, 22.5f, 32.5f, 10f, 48f, 10f)
        cubicTo(63.5f, 10f, 76f, 22.5f, 76f, 38f)
        cubicTo(76f, 56f, 48f, 86f, 48f, 86f)
        close()
    }
    canvas.drawPath(path, paint)
    val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.TRANSPARENT
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
    }
    canvas.drawCircle(48f, 38f, 11f, holePaint)
    return bitmap
}

private fun createNavArrowBitmap(): Bitmap {
    val size = 96
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    val path = Path().apply {
        moveTo(48f, 12f)
        lineTo(80f, 80f)
        lineTo(48f, 64f)
        lineTo(16f, 80f)
        close()
    }
    canvas.drawPath(path, paint)
    return bitmap
}

private fun createRouteBitmap(): Bitmap {
    val size = 96
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = Path().apply {
        moveTo(24f, 74f)
        cubicTo(24f, 50f, 72f, 46f, 72f, 22f)
    }
    canvas.drawPath(path, stroke)
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(24f, 74f, 9f, dot)
    canvas.drawCircle(72f, 22f, 9f, dot)
    return bitmap
}
