package com.ordo.app.feature.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.ordo.app.core.database.CourseOccurrence
import com.ordo.app.core.database.primaryCourse

@Composable
internal fun rememberActiveHero(state: OrdoUiState): CourseOccurrence? {
    val schedule = state.schedule
    val date = state.today
    val minute = state.displayedMinute
    val preview = state.controls.previewMinute != null
    return remember(schedule, date, minute, preview) { schedule?.primaryCourse(date, minute, preview) }
}
