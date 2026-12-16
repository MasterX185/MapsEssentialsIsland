package com.MasterX185.MapsIsland

import android.content.Context

enum class AccentOption(val label: String, val color: Int) {
    INDIGO("Indigo", 0xFF7685FF.toInt()),
    MINT("Mint", 0xFF2DD4BF.toInt()),
    SUNSET("Sunset", 0xFFFFB86B.toInt()),
    ROSE("Rose", 0xFFFF7AA2.toInt()),
    VIOLET("Violett", 0xFFC084FC.toInt());

    companion object {
        fun fromName(name: String?): AccentOption = entries.firstOrNull { it.name == name } ?: INDIGO
    }
}

enum class CornerStyle(val label: String, val radiusDp: Int) {
    SOFT("Sanft", 14),
    ROUND("Rund", 22),
    EXTRA_ROUND("Extra rund", 30);

    companion object {
        fun fromName(name: String?): CornerStyle = entries.firstOrNull { it.name == name } ?: ROUND
    }
}

data class MapsIslandPreferences(
    val accent: AccentOption = AccentOption.INDIGO,
    val cornerStyle: CornerStyle = CornerStyle.ROUND,
    val compactLayout: Boolean = false,
    val showIslandMap: Boolean = true,
    val autoPeekOnSelect: Boolean = false,
    val preferredTravelMode: TravelMode = TravelMode.DRIVING,
)

object MapsIslandPreferencesStore {
    private const val PREFERENCES = "maps_island_preferences"
    private const val KEY_ACCENT = "accent"
    private const val KEY_CORNER_STYLE = "corner_style"
    private const val KEY_COMPACT_LAYOUT = "compact_layout"
    private const val KEY_SHOW_ISLAND_MAP = "show_island_map"
    private const val KEY_AUTO_PEEK = "auto_peek"
    private const val KEY_TRAVEL_MODE = "travel_mode"

    fun load(context: Context): MapsIslandPreferences {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return MapsIslandPreferences(
            accent = AccentOption.fromName(preferences.getString(KEY_ACCENT, null)),
            cornerStyle = CornerStyle.fromName(preferences.getString(KEY_CORNER_STYLE, null)),
            compactLayout = preferences.getBoolean(KEY_COMPACT_LAYOUT, false),
            showIslandMap = preferences.getBoolean(KEY_SHOW_ISLAND_MAP, true),
            autoPeekOnSelect = preferences.getBoolean(KEY_AUTO_PEEK, false),
            preferredTravelMode = TravelMode.fromName(preferences.getString(KEY_TRAVEL_MODE, null)),
        )
    }

    fun save(context: Context, settings: MapsIslandPreferences) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY_ACCENT, settings.accent.name)
            .putString(KEY_CORNER_STYLE, settings.cornerStyle.name)
            .putBoolean(KEY_COMPACT_LAYOUT, settings.compactLayout)
            .putBoolean(KEY_SHOW_ISLAND_MAP, settings.showIslandMap)
            .putBoolean(KEY_AUTO_PEEK, settings.autoPeekOnSelect)
            .putString(KEY_TRAVEL_MODE, settings.preferredTravelMode.name)
            .apply()
    }
}