package com.ordo.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.AlarmManagerCompat
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker.Result as WorkResult
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ordo.app.core.database.ScheduleStore
import com.ordo.app.core.database.SettingsStore
import com.ordo.app.core.database.StoredSchedule
import com.ordo.app.core.database.nextBoundary
import com.ordo.app.core.network.WeatherRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetScheduler(): WidgetScheduler
    fun scheduleStore(): ScheduleStore
}

internal fun Context.widgetEntryPoint(): WidgetEntryPoint =
    EntryPointAccessors.fromApplication(applicationContext, WidgetEntryPoint::class.java)

@Singleton
class WidgetScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val schedules: ScheduleStore,
    private val settings: SettingsStore,
    private val weather: WeatherRepository,
) {
    private val widgetManager by lazy { AppWidgetManager.getInstance(context) }
    private val work by lazy { WorkManager.getInstance(context) }
    private val alarms by lazy { context.getSystemService(AlarmManager::class.java) }
    private val providers = listOf(
        ComponentName(context, NextClassTicketReceiver::class.java),
        ComponentName(context, SpectrumTimelineReceiver::class.java),
        ComponentName(context, MatrixDdlBoardReceiver::class.java),
    )
    private val boundaryIntent
        get() = Intent(context, WidgetRefreshReceiver::class.java).setAction(BoundaryAction)
    private val refreshLock = Mutex()
    private val mutablePoster = MutableStateFlow<WidgetPoster?>(null)
    internal val poster = mutablePoster.asStateFlow()
    private var hourlyRegistered = false
    private var alarmAt: Long? = null
    private var alarmIsExact = false

    @Synchronized
    fun ensureHourlyRefresh() {
        if (hourlyRegistered || !hasWidgets()) return
        val refresh = PeriodicWorkRequestBuilder<WidgetHourlyWorker>(1, TimeUnit.HOURS).build()
        work.enqueueUniquePeriodicWork(HourlyWork, ExistingPeriodicWorkPolicy.KEEP, refresh)
        hourlyRegistered = true
    }

    fun requestRefresh() {
        if (!hasWidgets()) return
        val refresh = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
        work.enqueueUniqueWork(RefreshWork, ExistingWorkPolicy.APPEND_OR_REPLACE, refresh)
    }

    suspend fun scheduleNextBoundary() {
        withContext(Dispatchers.IO) {
            refreshLock.withLock {
                if (hasWidgets()) setBoundary(schedules.snapshot(), force = false)
            }
        }
    }

    internal suspend fun attach(): WidgetPoster = withContext(Dispatchers.IO) {
        ensureHourlyRefresh()
        refreshLock.withLock {
            val current = mutablePoster.value ?: readPoster().also { mutablePoster.value = it }
            if (hasWidgets()) setBoundary(current.schedule, force = false)
            current
        }
    }

    internal suspend fun refreshNow(forceBoundary: Boolean = false) {
        val refresh = withContext(Dispatchers.IO) {
            refreshLock.withLock {
                if (!hasWidgets()) return@withLock false
                val current = readPoster()
                mutablePoster.value = current
                setBoundary(current.schedule, forceBoundary)
                true
            }
        }
        if (refresh) {
            NextClassTicketWidget().updateAll(context)
            SpectrumTimelineWidget().updateAll(context)
            MatrixDdlBoardWidget().updateAll(context)
        }
    }

    internal suspend fun refreshHourly() {
        if (!hasWidgets()) return
        try {
            weather.refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(LogTag, "The cached forecast will be used for widget refresh", error)
        }
        refreshNow()
    }

    internal suspend fun onDeleted(widgetId: Int) {
        withContext(Dispatchers.IO) {
            refreshLock.withLock {
                if (hasWidgets(widgetId)) return@withLock
                clearWorkIfEmpty(widgetId)
                val pending = PendingIntent.getBroadcast(
                    context, BoundaryRequest, boundaryIntent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                if (pending != null) {
                    alarms?.cancel(pending)
                    pending.cancel()
                }
                alarmAt = null
                mutablePoster.value = null
            }
        }
    }

    internal fun hasWidgets(ignoredId: Int = AppWidgetManager.INVALID_APPWIDGET_ID): Boolean =
        providers.any { component -> widgetManager.getAppWidgetIds(component).any { it != ignoredId } }

    @Synchronized
    private fun clearWorkIfEmpty(ignoredId: Int) {
        if (hasWidgets(ignoredId)) return
        work.cancelUniqueWork(RefreshWork)
        work.cancelUniqueWork(HourlyWork)
        hourlyRegistered = false
    }

    private suspend fun readPoster(): WidgetPoster {
        val options = settings.current()
        val schedule = schedules.snapshot()
        val forecast = weather.selectedWeather(options)
        return WidgetPoster(schedule, options, forecast, ZonedDateTime.now().withSecond(0).withNano(0))
    }

    private fun setBoundary(schedule: StoredSchedule, force: Boolean) {
        val manager = alarms ?: return
        val now = ZonedDateTime.now()
        val time = schedule.nextBoundary(now).toInstant().toEpochMilli()
        val requestedExact = AlarmManagerCompat.canScheduleExactAlarms(manager)
        if (!force && time == alarmAt && requestedExact == alarmIsExact) return
        val pending = PendingIntent.getBroadcast(
            context, BoundaryRequest, boundaryIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        var exact = requestedExact
        if (exact) {
            try {
                manager.setExact(AlarmManager.RTC, time, pending)
            } catch (_: SecurityException) {
                exact = false
            }
        }
        if (!exact) manager.setWindow(AlarmManager.RTC, time, TimeUnit.MINUTES.toMillis(10), pending)
        alarmAt = time
        alarmIsExact = exact
    }

    internal companion object {
        const val BoundaryAction = "com.ordo.app.widget.COURSE_BOUNDARY"
        const val LogTag = "OrdoWidgets"
        private const val BoundaryRequest = 320
        private const val HourlyWork = "ordo-widget-hourly"
        private const val RefreshWork = "ordo-widget-refresh"
    }
}

class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            WidgetScheduler.BoundaryAction, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }
        val scheduler = context.widgetEntryPoint().widgetScheduler()
        if (!scheduler.hasWidgets()) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                scheduler.ensureHourlyRefresh()
                val completed = withTimeoutOrNull(7_500L) {
                    scheduler.refreshNow(forceBoundary = true)
                    true
                }
                if (completed != true) scheduler.requestRefresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(WidgetScheduler.LogTag, "Deferring widget update after broadcast", error)
                scheduler.requestRefresh()
            } finally {
                pending.finish()
            }
        }
    }
}

class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runWidgetWork { refreshNow() }
}

class WidgetHourlyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = runWidgetWork { refreshHourly() }
}

private suspend fun CoroutineWorker.runWidgetWork(block: suspend WidgetScheduler.() -> Unit): WorkResult {
    return try {
        applicationContext.widgetEntryPoint().widgetScheduler().block()
        WorkResult.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(WidgetScheduler.LogTag, "Widget worker could not refresh", error)
        if (runAttemptCount < 2) WorkResult.retry() else WorkResult.success()
    }
}
