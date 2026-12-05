package com.ordo.app.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.WeatherVector
import com.ordo.app.feature.importer.format.ImportedCourseItem
import java.time.LocalDate
import kotlinx.serialization.json.Json

internal val OrdoJson = Json { ignoreUnknownKeys = true }

@Entity(tableName = "courses", indices = [Index(value = ["dayOfWeek", "startMinutes"])])
data class CourseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val shortCode: String,
    val location: String,
    val instructor: String,
    val dayOfWeek: Int,
    val startNode: Int,
    val endNode: Int,
    val startMinutes: Int,
    val endMinutes: Int,
    val weeksJson: String,
    val weekLabel: String,
    val paletteStopIndex: Int,
    val isOutdoor: Boolean,
    val noteAllWeeks: String = "",
    val noteThisWeekJson: String = "{}"
) {
    init { require(paletteStopIndex in 0..4) }

    fun weeks(): List<Int> = OrdoJson.decodeFromString(weeksJson)
    fun weekNotes(): Map<Int, String> = OrdoJson.decodeFromString(noteThisWeekJson)

    fun importItem() = ImportedCourseItem(
        title = title, shortCode = shortCode, dayOfWeek = dayOfWeek, startNode = startNode,
        endNode = endNode, weeks = weeks(), location = location, instructor = instructor,
        note = noteAllWeeks, startMinutes = startMinutes, endMinutes = endMinutes
    )
}

enum class TaskKind { DDL, EXAM }

@Entity(
    tableName = "tasks",
    foreignKeys = [ForeignKey(
        entity = CourseEntity::class, parentColumns = ["id"], childColumns = ["courseId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("courseId"), Index("isCompleted", "dueEpochMillis")]
)
data class DdlTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val courseId: Long,
    val title: String,
    val kind: String = TaskKind.DDL.name,
    val dueEpochMillis: Long,
    val isCompleted: Boolean = false,
    val priority: Int = 1,
    val endEpochMillis: Long? = null,
    val location: String = ""
) {
    val isExam: Boolean get() = kind == TaskKind.EXAM.name
}

@Entity(tableName = "term")
data class TermEntity(
    @PrimaryKey val id: Int = 1,
    val name: String,
    val startDate: String,
    val totalWeeks: Int,
    val sectionsJson: String
) {
    fun date(): LocalDate = LocalDate.parse(startDate)
    fun sections(): List<SectionTimeSlot> = OrdoJson.decodeFromString(sectionsJson)
}

@Entity(tableName = "weather_cache")
data class WeatherForecastEntity(
    @PrimaryKey val id: String,
    val vector: String,
    val district: String,
    val description: String,
    val feelsLikeC: Int,
    val temperatureC: Int,
    val windDegrees: Float,
    val windKph: Int,
    val windLevel: Int,
    val humidity: Int,
    val uvIndex: Int,
    val visibilityKm: Float,
    val pressureHpa: Int,
    val aqi: Int?,
    val updatedAt: Long,
    val daysJson: String
) {
    fun vectorValue(): WeatherVector = WeatherVector.valueOf(vector)
    fun days(): List<ForecastDay> = OrdoJson.decodeFromString(daysJson)
}

data class DeletedCourse(val course: CourseEntity, val tasks: List<DdlTaskEntity>)
