package com.yantja.app.core.database

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Provides the database itself. Tests replace this module with an in-memory database. */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): YantjaDatabase =
        Room.databaseBuilder(context, YantjaDatabase::class.java, YantjaDatabase.NAME)
            .addMigrations(*ALL_MIGRATIONS)
            .build()
}

@Module
@InstallIn(SingletonComponent::class)
object DaoModule {
    @Provides
    fun provideJournalDao(database: YantjaDatabase): JournalDao = database.journalDao()

    @Provides
    fun provideEntryDao(database: YantjaDatabase): EntryDao = database.entryDao()

    @Provides
    fun provideTagDao(database: YantjaDatabase): TagDao = database.tagDao()

    @Provides
    fun provideAttachmentDao(database: YantjaDatabase): AttachmentDao = database.attachmentDao()
}
