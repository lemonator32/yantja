package com.yantja.app.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.yantja.app.core.settings.SettingsModule
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.io.File
import javax.inject.Singleton

/**
 * Hilt tests get settings in a fresh temporary file. DataStore allows one instance per file per process, and every
 * test builds a new singleton component.
 */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [SettingsModule::class])
object TestSettingsModule {
    @Provides
    @Singleton
    fun provideDataStore(): DataStore<Preferences> = testDataStore()
}

fun testDataStore(): DataStore<Preferences> {
    val dir = File.createTempFile("settings", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    return PreferenceDataStoreFactory.create { File(dir, "test.preferences_pb") }
}
