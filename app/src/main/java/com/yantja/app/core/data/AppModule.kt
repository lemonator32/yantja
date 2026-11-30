package com.yantja.app.core.data

import android.content.Context
import com.yantja.app.R
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** A scope that lives as long as the process: work launched here finishes even when the screen that started it closes. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemUTC()

    @Provides
    @DefaultJournalName
    fun provideDefaultJournalName(@ApplicationContext context: Context): String =
        context.getString(R.string.default_journal_name)
}

/** The localised name of the journal created when the user writes before making one. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DefaultJournalName
