package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AutomationConfig
import com.example.model.BuiltInProfiles
import com.example.model.DetectionStrategy
import com.example.model.PlatformProfile
import com.example.model.ScrollMode
import com.example.model.TapAnchor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "tapsweep_prefs")

class AutomationPreferencesRepository(private val context: Context) {

    private object Keys {
        val TARGET_COUNT = intPreferencesKey("target_count")
        val SCROLL_MODE = stringPreferencesKey("scroll_mode")
        val TAP_DELAY_MS = longPreferencesKey("tap_delay_ms")
        val SCROLL_SETTLE_MS = longPreferencesKey("scroll_settle_ms")
        val SHOW_TAP_INDICATORS = booleanPreferencesKey("show_tap_indicators")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val CUSTOM_PROFILES_JSON = stringPreferencesKey("custom_profiles_json")
        val LIFETIME_SELECTED = longPreferencesKey("lifetime_selected")
    }

    val configFlow: Flow<AutomationConfig> = context.dataStore.data.map { prefs ->
        val scrollModeName = prefs[Keys.SCROLL_MODE] ?: ScrollMode.AUTO_SCROLL.name
        val scrollMode = runCatching { ScrollMode.valueOf(scrollModeName) }
            .getOrDefault(ScrollMode.AUTO_SCROLL)

        AutomationConfig(
            targetCount = prefs[Keys.TARGET_COUNT] ?: 50,
            scrollMode = scrollMode,
            tapDelayMs = prefs[Keys.TAP_DELAY_MS] ?: 180L,
            scrollSettleMs = prefs[Keys.SCROLL_SETTLE_MS] ?: 520L,
            showTapIndicators = prefs[Keys.SHOW_TAP_INDICATORS] ?: true,
            activeProfileId = prefs[Keys.ACTIVE_PROFILE_ID] ?: "ig_watch_history"
        )
    }

    val profilesFlow: Flow<List<PlatformProfile>> = context.dataStore.data.map { prefs ->
        val customJson = prefs[Keys.CUSTOM_PROFILES_JSON]
        val customList = if (customJson.isNullOrBlank()) emptyList() else decodeProfiles(customJson)
        BuiltInProfiles.defaults + customList
    }

    val lifetimeSelectedFlow: Flow<Long> = context.dataStore.data.map { prefs ->
        prefs[Keys.LIFETIME_SELECTED] ?: 0L
    }

    suspend fun saveConfig(config: AutomationConfig) {
        context.dataStore.edit { prefs ->
            prefs[Keys.TARGET_COUNT] = config.targetCount
            prefs[Keys.SCROLL_MODE] = config.scrollMode.name
            prefs[Keys.TAP_DELAY_MS] = config.tapDelayMs
            prefs[Keys.SCROLL_SETTLE_MS] = config.scrollSettleMs
            prefs[Keys.SHOW_TAP_INDICATORS] = config.showTapIndicators
            prefs[Keys.ACTIVE_PROFILE_ID] = config.activeProfileId
        }
    }

    suspend fun saveCustomProfiles(allProfiles: List<PlatformProfile>) {
        val customOnly = allProfiles.filter { !it.isBuiltIn }
        context.dataStore.edit { prefs ->
            prefs[Keys.CUSTOM_PROFILES_JSON] = encodeProfiles(customOnly)
        }
    }

    suspend fun incrementLifetimeSelected(delta: Int = 1) {
        if (delta <= 0) return
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.LIFETIME_SELECTED] ?: 0L
            prefs[Keys.LIFETIME_SELECTED] = current + delta
        }
    }

    private fun encodeProfiles(profiles: List<PlatformProfile>): String {
        val arr = JSONArray()
        for (p in profiles) {
            val obj = JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("subtitle", p.subtitle)
                put("packageHint", p.packageHint)
                put("strategy", p.strategy.name)
                put("columns", p.columns)
                put("tapAnchor", p.tapAnchor.name)
                put("accentColorHex", p.accentColorHex)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeProfiles(raw: String): List<PlatformProfile> {
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val strategy = runCatching {
                        DetectionStrategy.valueOf(obj.optString("strategy", DetectionStrategy.SMART_AUTO.name))
                    }.getOrDefault(DetectionStrategy.SMART_AUTO)
                    val anchor = runCatching {
                        TapAnchor.valueOf(obj.optString("tapAnchor", TapAnchor.BOTTOM_RIGHT.name))
                    }.getOrDefault(TapAnchor.BOTTOM_RIGHT)
                    add(
                        PlatformProfile(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            subtitle = obj.optString("subtitle", "Custom profile"),
                            packageHint = obj.optString("packageHint", ""),
                            strategy = strategy,
                            columns = obj.optInt("columns", 3).coerceIn(1, 5),
                            tapAnchor = anchor,
                            isBuiltIn = false,
                            accentColorHex = obj.optLong("accentColorHex", 0xFF3B82F6)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
