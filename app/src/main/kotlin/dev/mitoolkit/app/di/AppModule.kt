package dev.mitoolkit.app.di

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Hilt DI module for app-level bindings.
 * AppPreferences and other @Singleton classes are injected directly via
 * constructor injection — no explicit @Provides needed here for them.
 *
 * Add provider methods here as new data sources and repositories are built.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule
