package dev.mitoolkit.app.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.mitoolkit.app.data.local.db.DownloadDao
import dev.mitoolkit.app.data.local.db.MiToolkitDatabase
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkAndDbModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MiToolkitDatabase =
        Room.databaseBuilder(
            context,
            MiToolkitDatabase::class.java,
            "mitoolkit.db"
        ).fallbackToDestructiveMigration().build()

    @Provides
    fun provideDownloadDao(db: MiToolkitDatabase): DownloadDao = db.downloadDao()
}
