package com.yantja.app.testing

import com.yantja.app.core.database.DatabaseModule
import com.yantja.app.core.database.YantjaDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton

/** Hilt tests get a fresh in-memory database instead of the app's file. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DatabaseModule::class])
object TestDatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(): YantjaDatabase = inMemoryDatabase()
}
