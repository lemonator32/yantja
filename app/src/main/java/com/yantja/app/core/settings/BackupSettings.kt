package com.yantja.app.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class BackupFrequency(val days: Long) { Daily(1), Weekly(7) }

/** Automatic backups (docs/EXPORT_AND_BACKUP.md, "Automatic backups"). Off until the user picks a folder. */
data class BackupSettings(
    /** The folder's tree URI, which Yantja holds a persistable permission for. */
    val folder: String? = null,
    val enabled: Boolean = false,
    val frequency: BackupFrequency = BackupFrequency.Daily,
    val keep: Int = DEFAULT_KEEP,
    val chargingOnly: Boolean = true,
    /** When backups were last turned on, so that "overdue" has a starting point before the first success. */
    val enabledAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastFailureAt: Long? = null,
) {
    val isOn: Boolean get() = enabled && folder != null

    /** The last run failed (or none has succeeded yet and one has failed). */
    val lastRunFailed: Boolean get() = lastFailureAt != null && lastFailureAt > (lastSuccessAt ?: Long.MIN_VALUE)

    companion object {
        const val DEFAULT_KEEP = 7
        val KEEP_CHOICES = listOf(3, 7, 14, 30)
    }
}

@Singleton
class BackupSettingsStore @Inject constructor(private val store: DataStore<Preferences>) {
    val settings: Flow<BackupSettings> = store.data.map { prefs ->
        BackupSettings(
            folder = prefs[FOLDER],
            enabled = prefs[ENABLED] ?: false,
            frequency = BackupFrequency.entries.firstOrNull { it.name == prefs[FREQUENCY] } ?: BackupFrequency.Daily,
            keep = prefs[KEEP]?.takeIf { it >= 1 } ?: BackupSettings.DEFAULT_KEEP,
            chargingOnly = prefs[CHARGING_ONLY] ?: true,
            enabledAt = prefs[ENABLED_AT],
            lastSuccessAt = prefs[LAST_SUCCESS],
            lastFailureAt = prefs[LAST_FAILURE],
        )
    }.distinctUntilChanged()

    suspend fun current(): BackupSettings = settings.first()

    /** Choosing a folder turns backups on. */
    suspend fun setFolder(uri: String, now: Long) {
        store.edit {
            it[FOLDER] = uri
            if (it[ENABLED] != true) it[ENABLED_AT] = now
            it[ENABLED] = true
        }
    }

    suspend fun setEnabled(enabled: Boolean, now: Long) {
        store.edit {
            if (enabled && it[ENABLED] != true) it[ENABLED_AT] = now
            it[ENABLED] = enabled
        }
    }

    suspend fun setFrequency(frequency: BackupFrequency) {
        store.edit { it[FREQUENCY] = frequency.name }
    }

    suspend fun setKeep(keep: Int) {
        store.edit { it[KEEP] = keep.coerceAtLeast(1) }
    }

    suspend fun setChargingOnly(chargingOnly: Boolean) {
        store.edit { it[CHARGING_ONLY] = chargingOnly }
    }

    suspend fun recordSuccess(at: Long) {
        store.edit { it[LAST_SUCCESS] = at }
    }

    suspend fun recordFailure(at: Long) {
        store.edit { it[LAST_FAILURE] = at }
    }

    private companion object {
        val FOLDER = stringPreferencesKey("backup_folder")
        val ENABLED = booleanPreferencesKey("backup_enabled")
        val FREQUENCY = stringPreferencesKey("backup_frequency")
        val KEEP = intPreferencesKey("backup_keep")
        val CHARGING_ONLY = booleanPreferencesKey("backup_charging_only")
        val ENABLED_AT = longPreferencesKey("backup_enabled_at")
        val LAST_SUCCESS = longPreferencesKey("backup_last_success")
        val LAST_FAILURE = longPreferencesKey("backup_last_failure")
    }
}
