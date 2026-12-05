package com.ordo.app

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.ordo.app.core.database.OrdoDatabase
import com.ordo.app.widget.WidgetScheduler
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

@HiltAndroidApp
class OrdoApplication : Application() {
    @Inject lateinit var widgetScheduler: WidgetScheduler

    override fun onCreate() {
        super.onCreate()
        widgetScheduler.ensureHourlyRefresh()
    }
}

@Module
@InstallIn(SingletonComponent::class)
object OrdoModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): OrdoDatabase =
        Room.databaseBuilder(context, OrdoDatabase::class.java, "ordo.db").build()

    @Provides @Singleton
    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .followSslRedirects(false).build()
}
