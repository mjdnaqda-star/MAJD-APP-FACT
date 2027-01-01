package com.agon.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.agon.app.data.AppSettings
import com.agon.app.data.Role
import com.agon.app.data.SecurityManager
import com.agon.app.data.Session
import com.agon.app.data.defaultFeatures
import com.agon.app.data.defaultRoleFeatures
import com.agon.app.data.developerProtectedRoutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

val Context.waterPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(name = "water_system_v1")

/**
 * تفضيلات وإعدادات التطبيق في DataStore فقط — مفصولة تماماً عن السجلات المالية والتشغيلية في Room.
 * الجلسة النشطة تُحفظ مشفّرة عبر AES-256-GCM ولا تُخزن كنص صريح.
 */
data class AppPreferences(
    val schemaVersion: Int = 1,
    val session: Session? = null,
    val features: Map<String, Boolean> = defaultFeatures(),
    val roleFeatures: Map<String, Map<String, Boolean>> = defaultRoleFeatures(),
    val settings: AppSettings = AppSettings(),
    val isRemoteSyncConfigured: Boolean = false
)

class PreferencesRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val featuresSerializer = MapSerializer(String.serializer(), Boolean.serializer())
    private val roleFeaturesSerializer = MapSerializer(String.serializer(), featuresSerializer)

    object Keys {
        val LEGACY_APP_STATE = stringPreferencesKey("app_state")
        val SCHEMA_VERSION = intPreferencesKey("pref_schema_version")
        val SESSION = stringPreferencesKey("pref_session_json")
        val ENCRYPTED_SESSION = stringPreferencesKey("pref_encrypted_session")
        val FEATURES = stringPreferencesKey("pref_features_json")
        val ROLE_FEATURES = stringPreferencesKey("pref_role_features_json")
        val SETTINGS = stringPreferencesKey("pref_settings_json")
        val REMOTE_SYNC_CONFIGURED = booleanPreferencesKey("pref_remote_sync_configured")
        val MIGRATED_TO_ROOM_V1 = booleanPreferencesKey("pref_migrated_to_room_v1")
        val MIGRATION_VERIFIED_AT = longPreferencesKey("pref_migration_verified_at")
        val LAST_LOGIN_ID = stringPreferencesKey("pref_last_login_id")
    }

    val preferencesFlow: Flow<AppPreferences> = context.waterPreferencesDataStore.data.map { prefs ->
        decodePreferences(prefs)
    }

    suspend fun getPreferences(): AppPreferences = decodePreferences(context.waterPreferencesDataStore.data.first())

    /** Store only the last successfully used login identifier; never store a password. */
    suspend fun saveLastLoginId(loginId: String) {
        val value = loginId.trim().take(80)
        if (value.isBlank()) return
        context.waterPreferencesDataStore.edit { prefs -> prefs[Keys.LAST_LOGIN_ID] = value }
    }

    suspend fun getLastLoginId(): String =
        context.waterPreferencesDataStore.data.first()[Keys.LAST_LOGIN_ID].orEmpty()

    suspend fun isMigratedToRoom(): Boolean =
        context.waterPreferencesDataStore.data.first()[Keys.MIGRATED_TO_ROOM_V1] == true

    suspend fun readLegacyAppStateRaw(): String? =
        context.waterPreferencesDataStore.data.first()[Keys.LEGACY_APP_STATE]

    suspend fun hasLegacyAppState(): Boolean =
        !readLegacyAppStateRaw().isNullOrBlank()

    suspend fun savePreferences(appPrefs: AppPreferences) {
        val sanitizedRoleFeatures = sanitizeRoleFeatures(appPrefs.roleFeatures)
        val mergedFeatures = defaultFeatures() + appPrefs.features
        context.waterPreferencesDataStore.edit { prefs ->
            prefs[Keys.SCHEMA_VERSION] = appPrefs.schemaVersion
            prefs.remove(Keys.SESSION)
            if (appPrefs.session != null) {
                val raw = json.encodeToString(Session.serializer(), appPrefs.session)
                prefs[Keys.ENCRYPTED_SESSION] = SecurityManager.encryptSessionPayload(context, raw)
            } else {
                prefs.remove(Keys.ENCRYPTED_SESSION)
            }
            prefs[Keys.FEATURES] = json.encodeToString(featuresSerializer, mergedFeatures)
            prefs[Keys.ROLE_FEATURES] = json.encodeToString(roleFeaturesSerializer, sanitizedRoleFeatures)
            prefs[Keys.SETTINGS] = json.encodeToString(AppSettings.serializer(), appPrefs.settings)
            prefs[Keys.REMOTE_SYNC_CONFIGURED] = appPrefs.isRemoteSyncConfigured
        }
    }

    /**
     * لا يُستدعى إلا بعد التحقق الكامل من نجاح الترحيل إلى Room وتطابق أعداد السجلات.
     */
    suspend fun markMigratedAndClearLegacy(verifiedAt: Long, appPrefs: AppPreferences) {
        val sanitizedRoleFeatures = sanitizeRoleFeatures(appPrefs.roleFeatures)
        val mergedFeatures = defaultFeatures() + appPrefs.features
        context.waterPreferencesDataStore.edit { prefs ->
            prefs[Keys.SCHEMA_VERSION] = appPrefs.schemaVersion
            prefs.remove(Keys.SESSION)
            if (appPrefs.session != null) {
                val raw = json.encodeToString(Session.serializer(), appPrefs.session)
                prefs[Keys.ENCRYPTED_SESSION] = SecurityManager.encryptSessionPayload(context, raw)
            } else {
                prefs.remove(Keys.ENCRYPTED_SESSION)
            }
            prefs[Keys.FEATURES] = json.encodeToString(featuresSerializer, mergedFeatures)
            prefs[Keys.ROLE_FEATURES] = json.encodeToString(roleFeaturesSerializer, sanitizedRoleFeatures)
            prefs[Keys.SETTINGS] = json.encodeToString(AppSettings.serializer(), appPrefs.settings)
            prefs[Keys.REMOTE_SYNC_CONFIGURED] = appPrefs.isRemoteSyncConfigured
            prefs[Keys.MIGRATED_TO_ROOM_V1] = true
            prefs[Keys.MIGRATION_VERIFIED_AT] = verifiedAt
            prefs.remove(Keys.LEGACY_APP_STATE)
        }
    }

    private fun decodePreferences(prefs: Preferences): AppPreferences {
        val schemaVersion = prefs[Keys.SCHEMA_VERSION] ?: 1
        val encryptedRaw = prefs[Keys.ENCRYPTED_SESSION]?.let {
            SecurityManager.decryptSessionPayload(context, it)
        }
        val sessionJson = encryptedRaw ?: prefs[Keys.SESSION]
        val session = sessionJson?.let {
            runCatching { json.decodeFromString(Session.serializer(), it) }.getOrNull()
        }
        val features = prefs[Keys.FEATURES]?.let {
            runCatching { json.decodeFromString(featuresSerializer, it) }.getOrNull()
        } ?: defaultFeatures()
        val roleFeatures = prefs[Keys.ROLE_FEATURES]?.let {
            runCatching { json.decodeFromString(roleFeaturesSerializer, it) }.getOrNull()
        } ?: defaultRoleFeatures()
        val settings = prefs[Keys.SETTINGS]?.let {
            runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull()
        } ?: AppSettings()
        val remoteSync = prefs[Keys.REMOTE_SYNC_CONFIGURED] ?: false
        return AppPreferences(
            schemaVersion = schemaVersion,
            session = session,
            features = defaultFeatures() + features,
            roleFeatures = sanitizeRoleFeatures(roleFeatures),
            settings = settings,
            isRemoteSyncConfigured = remoteSync
        )
    }

    private fun sanitizeRoleFeatures(raw: Map<String, Map<String, Boolean>>): Map<String, Map<String, Boolean>> {
        val devRoleFeatures = raw[Role.DEVELOPER.name].orEmpty() +
            developerProtectedRoutes.associateWith { true }
        return raw + (Role.DEVELOPER.name to devRoleFeatures)
    }
}
