@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.ordo.app.feature.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.ordo.app.core.database.CourseOccurrence
import com.ordo.app.core.database.primaryCourse
import com.ordo.app.core.motion.OrdoSharedKeys
import com.ordo.app.core.motion.OrdoSprings
import java.time.LocalDate

private val MorphBounds = BoundsTransform { _, _ -> OrdoSprings.MorphContainer.spec() }

@Composable
internal fun rememberActiveHero(state: OrdoUiState): CourseOccurrence? {
    val schedule = state.schedule
    val date = state.today
    val minute = state.displayedMinute
    val preview = state.controls.previewMinute != null
    return remember(schedule, date, minute, preview) { schedule?.primaryCourse(date, minute, preview) }
}

@Composable
internal fun rememberSceneTransition(
    shared: SharedTransitionScope,
    visibility: AnimatedVisibilityScope,
    isTarget: Boolean,
    detail: OrdoOverlay.Detail?,
    activeHero: CourseOccurrence?,
    previousDetail: OrdoOverlay.Detail? = null
) = remember(shared, visibility, isTarget, detail, activeHero, previousDetail) {
    SceneTransition(shared, visibility, isTarget, detail, activeHero, previousDetail)
}

@Stable
class SceneTransition internal constructor(
    private val shared: SharedTransitionScope,
    private val visibility: AnimatedVisibilityScope,
    private val isTarget: Boolean,
    private val detail: OrdoOverlay.Detail?,
    internal val activeHero: CourseOccurrence?,
    previousDetail: OrdoOverlay.Detail?
) {
    private val detailAnchor = detail ?: previousDetail

    @Composable
    fun anchor(key: String, modifier: Modifier = Modifier): Modifier = with(shared) {
        modifier.sharedBounds(rememberSharedContentState(key), visibility, boundsTransform = MorphBounds)
    }

    @Composable
    fun course(id: Long, date: LocalDate, modifier: Modifier, content: @Composable (Modifier) -> Unit) {
        val selectedId = detailAnchor?.courseId ?: activeHero?.course?.id
        val selectedDate = detailAnchor?.date ?: activeHero?.date
        if (id != selectedId || date != selectedDate) {
            content(modifier)
            return
        }

        // An ordinary matrix card joins the shared transition as the detail sheet opens.
        // Start it visible so Compose can capture its outgoing bounds on that first frame.
        val openingDetail = detail != null && detail.courseId == id && detail.date == date
        val displayed = isTarget && !openingDetail
        val courseVisibility = remember(id, date) { MutableTransitionState(true) }
        courseVisibility.targetState = displayed
        AnimatedVisibility(
            visibleState = courseVisibility, modifier = modifier,
            enter = fadeIn(OrdoSprings.MorphContainer.spec()), exit = fadeOut(OrdoSprings.MorphContainer.spec())
        ) {
            val courseScope = this
            with(shared) {
                content(
                    Modifier.sharedBounds(
                        rememberSharedContentState(OrdoSharedKeys.course(id)),
                        courseScope,
                        boundsTransform = MorphBounds
                    )
                )
            }
        }
    }
}
