@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.ordo.app.feature.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ordo.app.core.motion.OrdoSharedKeys
import com.ordo.app.core.motion.OrdoSprings

private val MorphBounds = BoundsTransform { _, _ -> OrdoSprings.MorphContainer.spec() }

class SceneTransition(
    private val shared: SharedTransitionScope,
    private val visibility: AnimatedVisibilityScope,
    private val isTarget: Boolean,
    private val detailId: Long?
) {
    @Composable
    fun anchor(key: String, modifier: Modifier = Modifier): Modifier = with(shared) {
        modifier.sharedBounds(rememberSharedContentState(key), visibility, boundsTransform = MorphBounds)
    }

    @Composable
    fun course(id: Long, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
        AnimatedVisibility(
            visible = isTarget && id != detailId, modifier = modifier,
            enter = fadeIn(OrdoSprings.MorphContainer.spec()), exit = fadeOut(OrdoSprings.MorphContainer.spec())
        ) {
            val animation = this
            with(shared) {
                Box(
                    Modifier.sharedBounds(rememberSharedContentState(OrdoSharedKeys.course(id)), animation, boundsTransform = MorphBounds),
                    content = content
                )
            }
        }
    }
}
