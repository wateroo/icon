package com.example.data.local.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.craftDataStore by preferencesDataStore(name = "craft_studio_prefs")

data class StudioPreferences(
  val activeProjectId: String = "default_craft_pack",
  val bakeShadowOnExport: Boolean = true,
  val exportIconSizePx: Int = 288,
  val themeMode: String = "system", // "system", "light", "dark"
  val preferredIconSourcePack: String = "",
  val disabledInstalledPacks: Set<String> = emptySet(),
  val packCategories: Map<String, String> = emptyMap(),
  val includeAlternateIconsOnExport: Boolean = true,
)

class SettingsDataStore(private val context: Context) {

  private val json = Json { ignoreUnknownKeys = true }

  private object Keys {
    val ACTIVE_PROJECT_ID = stringPreferencesKey("active_project_id")
    val BAKE_SHADOW_ON_EXPORT = booleanPreferencesKey("bake_shadow_on_export")
    val EXPORT_ICON_SIZE_PX = intPreferencesKey("export_icon_size_px")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val PREFERRED_ICON_SOURCE_PACK = stringPreferencesKey("preferred_icon_source_pack")
    val DISABLED_INSTALLED_PACKS = stringSetPreferencesKey("disabled_installed_packs")
    val PACK_CATEGORIES_JSON = stringPreferencesKey("pack_categories_json")
    val INCLUDE_ALTERNATE_ICONS_ON_EXPORT = booleanPreferencesKey("include_alternate_icons_on_export")
  }

  val preferencesFlow: Flow<StudioPreferences> = context.craftDataStore.data.map { prefs ->
    val categoriesRaw = prefs[Keys.PACK_CATEGORIES_JSON].orEmpty()
    val categories = if (categoriesRaw.isBlank()) {
      emptyMap()
    } else {
      runCatching { json.decodeFromString<Map<String, String>>(categoriesRaw) }.getOrDefault(emptyMap())
    }
    StudioPreferences(
      activeProjectId = prefs[Keys.ACTIVE_PROJECT_ID] ?: "default_craft_pack",
      bakeShadowOnExport = prefs[Keys.BAKE_SHADOW_ON_EXPORT] ?: true,
      exportIconSizePx = prefs[Keys.EXPORT_ICON_SIZE_PX] ?: 288,
      themeMode = prefs[Keys.THEME_MODE] ?: "system",
      preferredIconSourcePack = prefs[Keys.PREFERRED_ICON_SOURCE_PACK] ?: "",
      disabledInstalledPacks = prefs[Keys.DISABLED_INSTALLED_PACKS] ?: emptySet(),
      packCategories = categories,
      includeAlternateIconsOnExport = prefs[Keys.INCLUDE_ALTERNATE_ICONS_ON_EXPORT] ?: true,
    )
  }

  suspend fun setActiveProjectId(id: String) {
    context.craftDataStore.edit { it[Keys.ACTIVE_PROJECT_ID] = id }
  }

  suspend fun setBakeShadowOnExport(enabled: Boolean) {
    context.craftDataStore.edit { it[Keys.BAKE_SHADOW_ON_EXPORT] = enabled }
  }

  suspend fun setIncludeAlternateIconsOnExport(enabled: Boolean) {
    context.craftDataStore.edit { it[Keys.INCLUDE_ALTERNATE_ICONS_ON_EXPORT] = enabled }
  }

  suspend fun setExportIconSizePx(sizePx: Int) {
    context.craftDataStore.edit { it[Keys.EXPORT_ICON_SIZE_PX] = sizePx }
  }

  suspend fun setThemeMode(mode: String) {
    context.craftDataStore.edit { it[Keys.THEME_MODE] = mode }
  }

  suspend fun setPreferredIconSourcePack(packPackageName: String) {
    context.craftDataStore.edit { it[Keys.PREFERRED_ICON_SOURCE_PACK] = packPackageName }
  }

  suspend fun setInstalledPackDisabled(packPackageName: String, disabled: Boolean) {
    context.craftDataStore.edit { prefs ->
      val current = prefs[Keys.DISABLED_INSTALLED_PACKS]?.toMutableSet() ?: mutableSetOf()
      if (disabled) {
        current.add(packPackageName)
      } else {
        current.remove(packPackageName)
      }
      prefs[Keys.DISABLED_INSTALLED_PACKS] = current
    }
  }

  suspend fun setPackCategory(packId: String, category: String) {
    setPacksCategory(listOf(packId), category)
  }

  suspend fun setPacksCategory(packIds: List<String>, category: String) {
    if (packIds.isEmpty()) return
    val cleanCategory = category.trim()
    context.craftDataStore.edit { prefs ->
      val raw = prefs[Keys.PACK_CATEGORIES_JSON].orEmpty()
      val current = if (raw.isBlank()) {
        mutableMapOf()
      } else {
        runCatching { json.decodeFromString<Map<String, String>>(raw).toMutableMap() }
          .getOrDefault(mutableMapOf())
      }
      for (id in packIds) {
        if (cleanCategory.isEmpty() || cleanCategory == "未归类") {
          current.remove(id)
        } else {
          current[id] = cleanCategory
        }
      }
      prefs[Keys.PACK_CATEGORIES_JSON] = json.encodeToString(current)
    }
  }
}
