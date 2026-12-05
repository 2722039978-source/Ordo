package com.ordo.app.core.database

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM courses ORDER BY dayOfWeek, startMinutes, id")
    suspend fun courses(): List<CourseEntity>

    @Query("SELECT * FROM courses WHERE id = :id")
    suspend fun course(id: Long): CourseEntity?

    @Insert suspend fun addCourse(course: CourseEntity): Long
    @Update suspend fun updateCourse(course: CourseEntity)
    @Update suspend fun updateCourses(courses: List<CourseEntity>)
    @Query("DELETE FROM courses WHERE id = :id")
    suspend fun deleteCourse(id: Long)

    @Query("SELECT * FROM tasks ORDER BY isCompleted, dueEpochMillis, priority DESC, id")
    suspend fun tasks(): List<DdlTaskEntity>

    @Query("SELECT * FROM tasks WHERE courseId = :id")
    suspend fun tasksFor(id: Long): List<DdlTaskEntity>

    @Query("UPDATE tasks SET isCompleted = NOT isCompleted WHERE id = :id")
    suspend fun toggleTask(id: Long)

    @Insert suspend fun addTasks(tasks: List<DdlTaskEntity>)

    @Query("SELECT * FROM term WHERE id = 1")
    suspend fun term(): TermEntity?

    @Upsert suspend fun saveTerm(term: TermEntity)
}

@Dao
interface WeatherDao {
    @Query("SELECT * FROM weather_cache")
    fun observe(): Flow<List<WeatherForecastEntity>>

    @Query("SELECT * FROM weather_cache WHERE id = :id")
    suspend fun get(id: String): WeatherForecastEntity?

    @Upsert suspend fun save(forecasts: List<WeatherForecastEntity>)
}

@Database(
    entities = [CourseEntity::class, DdlTaskEntity::class, TermEntity::class, WeatherForecastEntity::class],
    version = 1,
    exportSchema = true
)
abstract class OrdoDatabase : RoomDatabase() {
    abstract fun schedule(): ScheduleDao
    abstract fun weather(): WeatherDao
}
