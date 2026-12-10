package com.ordo.app.feature.shell

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ordo.app.core.database.CourseEntity
import com.ordo.app.core.database.DeletedCourse
import com.ordo.app.core.database.OrdoSettings
import com.ordo.app.core.database.ScheduleStore
import com.ordo.app.core.database.SettingsStore
import com.ordo.app.core.database.StoredSchedule
import com.ordo.app.core.database.WeatherForecastEntity
import com.ordo.app.core.database.coursesOn
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.WeatherVector
import com.ordo.app.core.domain.minutesOfDay
import com.ordo.app.core.domain.weekNumber
import com.ordo.app.core.network.VisionRepository
import com.ordo.app.core.network.WeatherRepository
import com.ordo.app.feature.importer.format.ImportedCourseItem
import com.ordo.app.feature.importer.format.ImportedSchedulePayload
import com.ordo.app.widget.WidgetScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class OrdoMode(val label: String, val scrim: Float) {
    STREAM("光谱流", 0f), MATRIX("课表", 0.72f), HUB("气象", 0.70f)
}

sealed interface OrdoOverlay {
    data class Detail(val courseId: Long, val week: Int, val date: LocalDate) : OrdoOverlay
    data class Importer(val tab: Int) : OrdoOverlay
    data object Palette : OrdoOverlay
}

data class OrdoControls(
    val mode: OrdoMode = OrdoMode.STREAM,
    val overlay: OrdoOverlay? = null,
    val selectedWeek: Int? = null,
    val previewMinute: Int? = null,
    val locating: Boolean = false
)

data class OrdoUiState(
    val controls: OrdoControls = OrdoControls(),
    val settings: OrdoSettings = OrdoSettings(),
    val schedule: StoredSchedule? = null,
    val weather: WeatherForecastEntity? = null,
    val forecast: List<ForecastDay> = emptyList(),
    val now: ZonedDateTime = ZonedDateTime.now()
) {
    val today: LocalDate get() = now.toLocalDate()
    val actualWeek: Int get() = schedule?.let { weekNumber(it.term.date(), today) } ?: 14
    val week: Int get() = controls.selectedWeek ?: actualWeek
    val minute: Int get() = minutesOfDay(now.hour, now.minute)
    val displayedMinute: Int get() = controls.previewMinute ?: minute
    val todayWeather: ForecastDay? get() = forecast.firstOrNull { it.date == today.toString() }
    val todayCourses: List<CourseEntity> get() = schedule?.coursesOn(today).orEmpty()
    val totalWeeks: Int get() = schedule?.term?.totalWeeks ?: 20
}

sealed interface OrdoIntent {
    data class SwitchMode(val mode: OrdoMode) : OrdoIntent
    data class SetWeek(val week: Int?) : OrdoIntent
    data class Scrub(val minute: Int?) : OrdoIntent
    data class Open(val overlay: OrdoOverlay) : OrdoIntent
    data object Back : OrdoIntent
    data class Weekends(val enabled: Boolean) : OrdoIntent
    data class UsePalette(val id: String) : OrdoIntent
    data class Operator(val operator: FieldOperator) : OrdoIntent
    data class Grid(val dp: Int) : OrdoIntent
    data object ResetPaletteVisualDefaults : OrdoIntent
    data class Scene(val scene: WeatherVector) : OrdoIntent
    data object UseLiveWeather : OrdoIntent
    data class MockVision(val enabled: Boolean) : OrdoIntent
    data object Locate : OrdoIntent
    data class Export(val uri: Uri) : OrdoIntent
    data class Toggle(val id: Long) : OrdoIntent
    data class SetStop(val id: Long, val stop: Int) : OrdoIntent
    data class Note(val id: Long, val week: Int?, val value: String) : OrdoIntent
    data class Edit(val id: Long, val item: ImportedCourseItem) : OrdoIntent
    data class Copy(val id: Long) : OrdoIntent
    data class Delete(val id: Long) : OrdoIntent
    data class Restore(val data: DeletedCourse) : OrdoIntent
}

data class OrdoNotice(val text: String, val undo: DeletedCourse? = null)

@HiltViewModel
class OrdoViewModel @Inject constructor(
    private val application: Application,
    private val store: ScheduleStore,
    private val settings: SettingsStore,
    private val weather: WeatherRepository,
    private val widgets: WidgetScheduler,
    val vision: VisionRepository
) : ViewModel() {
    private val controls = MutableStateFlow(OrdoControls())
    private var locating: Job? = null
    private val notifications = Channel<OrdoNotice>(Channel.BUFFERED)
    val notices = notifications.receiveAsFlow()
    private val clock = flow {
        while (true) {
            emit(ZonedDateTime.now())
            delay(60_000L - Math.floorMod(System.currentTimeMillis(), 60_000L))
        }
    }
    private val forecast = weather.weather.map { it to it?.days().orEmpty() }
    val state = combine(controls, settings.values, store.schedule, forecast, clock) { control, options, data, atmosphere, now ->
        OrdoUiState(control, options, data, atmosphere.first, atmosphere.second, now)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0), OrdoUiState())

    init {
        action("读取本地课表失败") {
            store.ensureSeeded()
            widgets.scheduleNextBoundary()
        }
        viewModelScope.launch {
            clock.map { it.toLocalDate() }.distinctUntilChanged().collect { refreshWeatherSilently() }
        }
    }

    fun dispatch(event: OrdoIntent) {
        when (event) {
            is OrdoIntent.SwitchMode -> controls.update { it.copy(mode = event.mode, overlay = null) }
            is OrdoIntent.SetWeek -> controls.update { it.copy(selectedWeek = event.week) }
            is OrdoIntent.Scrub -> controls.update { it.copy(previewMinute = event.minute) }
            is OrdoIntent.Open -> controls.update { it.copy(overlay = event.overlay) }
            OrdoIntent.Back -> controls.update {
                if (it.overlay != null) it.copy(overlay = null) else it.copy(mode = OrdoMode.STREAM)
            }
            is OrdoIntent.Weekends -> action { settings.sevenDays(event.enabled) }
            is OrdoIntent.UsePalette -> action { settings.selectPalette(event.id); widgets.requestRefresh() }
            is OrdoIntent.Operator -> action { settings.selectOperator(event.operator); widgets.requestRefresh() }
            is OrdoIntent.Grid -> action { settings.selectGrid(event.dp); widgets.requestRefresh() }
            OrdoIntent.ResetPaletteVisualDefaults -> action {
                settings.resetPaletteVisualDefaults()
                widgets.requestRefresh()
            }
            is OrdoIntent.Scene -> action {
                locating?.cancel()
                settings.selectScene(event.scene)
                weather.ensurePresets()
                widgets.requestRefresh()
            }
            OrdoIntent.UseLiveWeather -> action {
                locating?.cancel()
                settings.useLiveWeather()
                refreshWeatherSilently()
                widgets.requestRefresh()
            }
            is OrdoIntent.MockVision -> action { settings.mockVision(event.enabled) }
            OrdoIntent.Locate -> locate()
            is OrdoIntent.Export -> action("导出日历失败") {
                val calendar = store.exportCalendar()
                withContext(Dispatchers.IO) {
                    val output = application.contentResolver.openOutputStream(event.uri, "wt") ?: error("无法打开输出文件")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(calendar) }
                }
                notify("已导出课表和考试")
            }
            is OrdoIntent.Toggle -> action { store.toggleTask(event.id); widgets.requestRefresh() }
            is OrdoIntent.SetStop -> action { store.setStop(event.id, event.stop); widgets.requestRefresh() }
            is OrdoIntent.Note -> action { store.setNote(event.id, event.week, event.value); notify("已保存备注") }
            is OrdoIntent.Edit -> action { store.edit(event.id, event.item); widgets.requestRefresh(); notify("已保存课程") }
            is OrdoIntent.Copy -> action {
                val id = store.duplicate(event.id)
                controls.update {
                    val detail = it.overlay as? OrdoOverlay.Detail
                    it.copy(overlay = detail?.copy(courseId = id))
                }
                widgets.requestRefresh()
                notify("已复制课程")
            }
            is OrdoIntent.Delete -> action {
                store.remove(event.id)?.let { deleted ->
                    controls.update { it.copy(overlay = null) }
                    widgets.requestRefresh()
                    notify("已删除课程及关联待办", deleted)
                }
            }
            is OrdoIntent.Restore -> action {
                store.restore(event.data)
                widgets.requestRefresh()
                notify("课程和待办已恢复")
            }
        }
    }

    suspend fun importSchedule(payload: ImportedSchedulePayload) {
        val count = store.commit(payload)
        controls.update { it.copy(overlay = null, mode = OrdoMode.MATRIX, selectedWeek = null) }
        widgets.requestRefresh()
        notify(if (count == 0) "课表已合并，重复项已跳过" else "已导入 ${count} 项课表与考试")
    }

    private suspend fun refreshWeatherSilently() {
        runCatching { weather.refresh(onlyIfStale = true) }
            .onFailure { if (it is CancellationException) throw it }
    }

    private fun locate() {
        if (controls.value.locating) return
        controls.update { it.copy(locating = true) }
        locating = action("暂时无法更新定位天气，已保留当前预报") {
            try {
                weather.locate()
                widgets.requestRefresh()
            } finally {
                controls.update { it.copy(locating = false) }
            }
        }
    }

    private fun action(message: String? = null, block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                notify(message ?: (exception as? IllegalArgumentException)?.message ?: "操作失败，请重试")
            }
        }

    private suspend fun notify(text: String, undo: DeletedCourse? = null) = notifications.send(OrdoNotice(text, undo))
}
