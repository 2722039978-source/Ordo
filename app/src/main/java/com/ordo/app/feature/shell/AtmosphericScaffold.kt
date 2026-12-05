@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.ordo.app.feature.shell

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.designsystem.FieldInk
import com.ordo.app.core.designsystem.LocalFieldInk
import com.ordo.app.core.designsystem.OrdoTheme
import com.ordo.app.core.designsystem.SwissPill
import com.ordo.app.core.designsystem.localInk
import com.ordo.app.core.domain.SpectrumEnd
import com.ordo.app.core.domain.SpectrumStart
import com.ordo.app.core.motion.OrdoSharedKeys
import com.ordo.app.core.motion.OrdoSprings
import com.ordo.app.core.motion.PinchToMorph
import com.ordo.app.core.shader.AtmosphericFieldCanvas
import com.ordo.app.core.shader.RippleEvent
import com.ordo.app.feature.detail.CourseDetailContent
import com.ordo.app.feature.hub.HubScreen
import com.ordo.app.feature.importer.ImporterContent
import com.ordo.app.feature.matrix.MatrixScreen
import com.ordo.app.feature.palette.PaletteContent
import com.ordo.app.feature.stream.StreamScreen

@Composable
fun AtmosphericScaffold(model: OrdoViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val controls = state.controls
    val palette = state.settings.palette
    val effects = remember { SnackbarHostState() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        if (uri != null) model.dispatch(OrdoIntent.Export(uri))
    }
    val field = remember { FieldInk() }
    val tiltCallback: (Offset) -> Unit = remember(field) { { field.tilt = it } }
    var ripple by remember { mutableStateOf<RippleEvent?>(null) }
    val pulse: (Offset) -> Unit = remember { { point -> ripple = RippleEvent(point, SystemClock.elapsedRealtime()) } }
    var scrubbing by remember { mutableStateOf(false) }
    var pinch by remember { mutableFloatStateOf(0f) }
    val settle = remember { Animatable(0f) }
    LaunchedEffect(pinch) {
        if (pinch > 0f) settle.snapTo(pinch) else settle.animateTo(0f, OrdoSprings.MorphContainer.spec())
    }
    val remaining by animateFloatAsState(controls.mode.scrim, OrdoSprings.MorphContainer.spec(), label = "结构暗幕")
    val phaseTarget = ((state.displayedMinute - SpectrumStart).toFloat() / (SpectrumEnd - SpectrumStart)).coerceIn(0f, 1f)
    val settledPhase by animateFloatAsState(phaseTarget, OrdoSprings.TimeScrubber.spec(), label = "天空时相")
    val phase = if (scrubbing) phaseTarget else settledPhase
    val current = rememberUpdatedState(controls)
    val back = { model.dispatch(OrdoIntent.Back) }
    BackHandler(controls.overlay != null || controls.mode != OrdoMode.STREAM, onBack = back)

    val view = LocalView.current
    val activity = LocalActivity.current
    val barBottom = ContrastPolarityEngine.on(field.colorAt(0.5f, 0.98f)).color == ContrastPolarityEngine.darkInk
    val barTop = ContrastPolarityEngine.on(field.colorAt(0.5f, 0.02f)).color == ContrastPolarityEngine.darkInk
    SideEffect {
        field.palette = palette
        field.phase = phase
        field.scrim = remaining
        activity?.let {
            val bars = WindowCompat.getInsetsController(it.window, view)
            bars.isAppearanceLightStatusBars = barTop
            bars.isAppearanceLightNavigationBars = barBottom
        }
    }
    LaunchedEffect(model) {
        model.notices.collect { notice ->
            val choice = effects.showSnackbar(
                message = notice.text, actionLabel = if (notice.undo != null) "撤销" else null,
                duration = if (notice.undo != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (choice == SnackbarResult.ActionPerformed) notice.undo?.let { model.dispatch(OrdoIntent.Restore(it)) }
        }
    }

    OrdoTheme(palette) {
        CompositionLocalProvider(LocalFieldInk provides field) {
            SharedTransitionLayout(Modifier.fillMaxSize()) {
                val shared = this
                LookaheadScope {
                    Box(
                        Modifier.fillMaxSize().onSizeChanged { field.rootSize = it }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                                    val scene = current.value
                                    val canPinch = scene.overlay == null && scene.mode != OrdoMode.HUB
                                    var totalZoom = 1f
                                    var twoFingers = false
                                    var moved = false
                                    var end = down.position
                                    var consumed = down.isConsumed
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.changes.count { it.pressed && it.previousPressed } >= 2 && canPinch) {
                                            twoFingers = true
                                            totalZoom *= event.calculateZoom()
                                            pinch = PinchToMorph.progress(totalZoom, scene.mode == OrdoMode.STREAM)
                                            event.changes.forEach { it.consume() }
                                        }
                                        event.changes.firstOrNull { it.id == down.id }?.let { change ->
                                            end = change.position
                                            moved = moved || (end - down.position).getDistance() > viewConfiguration.touchSlop
                                        }
                                        val final = awaitPointerEvent(PointerEventPass.Final)
                                        consumed = consumed || final.changes.any { it.isConsumed }
                                    } while (event.changes.any { it.pressed })
                                    if (twoFingers && PinchToMorph.canCommit(pinch)) {
                                        model.dispatch(OrdoIntent.SwitchMode(
                                            if (scene.mode == OrdoMode.STREAM) OrdoMode.MATRIX else OrdoMode.STREAM
                                        ))
                                    } else if (!twoFingers && !moved && !consumed && scene.overlay == null) pulse(end)
                                    pinch = 0f
                                }
                            }
                    ) {
                        AtmosphericFieldCanvas(
                            palette, state.settings.operator, state.settings.cellDp,
                            state.weather?.vectorValue() ?: state.settings.scene,
                            phase, remaining, ripple, scrubbing || pinch > 0f, Modifier.fillMaxSize(),
                            onTiltChanged = tiltCallback
                        )
                        AnimatedContent(
                            targetState = controls.mode,
                            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                                .graphicsLayer {
                                    val scale = 1f - 0.12f * maxOf(pinch, settle.value)
                                    scaleX = scale
                                    scaleY = scale
                                },
                            transitionSpec = {
                                (fadeIn(OrdoSprings.MorphContainer.spec()) togetherWith
                                    fadeOut(OrdoSprings.MorphContainer.spec())).using(SizeTransform(clip = false) { _, _ ->
                                    OrdoSprings.MorphContainer.spec()
                                })
                            },
                            label = "光谱形态"
                        ) { mode ->
                            val transition = SceneTransition(shared, this, controls.mode == mode,
                                (controls.overlay as? OrdoOverlay.Detail)?.courseId)
                            SceneFrame(mode, transition, model::dispatch) {
                                when (mode) {
                                    OrdoMode.STREAM -> StreamScreen(state, transition, model::dispatch, pulse) { scrubbing = it }
                                    OrdoMode.MATRIX -> MatrixScreen(state, transition, model::dispatch) {
                                        export.launch("ORDO-${state.today}.ics")
                                    }
                                    OrdoMode.HUB -> HubScreen(state, transition, model::dispatch, pulse)
                                }
                            }
                        }

                        AnimatedContent(
                            targetState = controls.overlay, modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                (slideInVertically(OrdoSprings.SheetDetent.spec()) { it / 3 } + fadeIn(OrdoSprings.SheetDetent.spec()))
                                    .togetherWith(slideOutVertically(OrdoSprings.SheetDetent.spec()) { it / 4 } +
                                        fadeOut(OrdoSprings.SheetDetent.spec())).using(null)
                            },
                            label = "底部浮层"
                        ) { overlay ->
                            if (overlay != null) {
                                val transition = SceneTransition(shared, this, true, null)
                                val course = (overlay as? OrdoOverlay.Detail)?.let { detail ->
                                    state.schedule?.courses?.firstOrNull { it.id == detail.courseId }
                                }
                                val sheet = if (course != null) transition.anchor(OrdoSharedKeys.course(course.id)) else Modifier
                                BottomSheet(sheet, back) {
                                    when (overlay) {
                                        is OrdoOverlay.Detail -> if (course != null) {
                                            CourseDetailContent(course, overlay, state, model::dispatch, pulse)
                                        }
                                        is OrdoOverlay.Importer -> state.schedule?.let { data ->
                                            ImporterContent(
                                                palette, data.term.date(), data.term.sections(),
                                                data.courses.map { it.importItem() }, overlay.tab, state.settings.mockVision,
                                                { model.dispatch(OrdoIntent.MockVision(it)) }, model.vision, model::importSchedule, back
                                            )
                                        }
                                        OrdoOverlay.Palette -> PaletteContent(state, model::dispatch)
                                    }
                                }
                            } else Box(Modifier.fillMaxSize())
                        }
                        SnackbarHost(effects, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(bottom = 64.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneFrame(
    mode: OrdoMode, transition: SceneTransition, dispatch: (OrdoIntent) -> Unit,
    content: @Composable () -> Unit
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        val (ink, measure) = localInk(defaultY = 0.92f)
        val shape = RoundedCornerShape(50)
        Row(
            transition.anchor(OrdoSharedKeys.ModeCapsule, Modifier.padding(bottom = 7.dp, top = 6.dp))
                .then(measure).clip(shape).background(ink.color.copy(alpha = 0.08f))
                .border(1.dp, ink.color.copy(alpha = ink.hairline), shape).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OrdoMode.entries.forEach { item ->
                SwissPill(item.label, { dispatch(OrdoIntent.SwitchMode(item)) }, active = item == mode, compact = true, ink = ink.color)
            }
        }
    }
}

@Composable
private fun BottomSheet(modifier: Modifier, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val density = LocalDensity.current
    val shift = remember { Animatable(0f) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val field = LocalFieldInk.current
    val panelColor = field.palette.stops.first().copy(alpha = 0.96f)
    val ink = ContrastPolarityEngine.on(field.palette.stops.first())
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.36f))) {
        Box(Modifier.matchParentSize().clickable(onClickLabel = "关闭浮层", onClick = onClose))
        Column(
            modifier.align(Alignment.BottomCenter).widthIn(max = 620.dp).fillMaxWidth()
                .heightIn(max = maxHeight * 0.90f)
                .graphicsLayer { translationY = maxOf(shift.value, dragged) }
                .clip(shape).background(panelColor).border(1.dp, ink.color.copy(alpha = ink.hairline), shape)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.fillMaxWidth().height(27.dp).semantics { contentDescription = "向下拖动关闭浮层" }
                    .draggable(
                        rememberDraggableState { dragged = (dragged + it).coerceAtLeast(0f) },
                        Orientation.Vertical,
                        onDragStarted = { dragged = shift.value; shift.snapTo(0f) },
                        onDragStopped = { velocity ->
                            if (dragged > with(density) { 60.dp.toPx() } || velocity > 850f) onClose()
                            else {
                                shift.snapTo(dragged)
                                dragged = 0f
                                shift.animateTo(0f, OrdoSprings.SheetDetent.spec())
                            }
                        }
                    ), contentAlignment = Alignment.Center
            ) {
                Spacer(Modifier.width(40.dp).height(4.dp).clip(RoundedCornerShape(50)).background(ink.color.copy(alpha = .42f)))
            }
            CompositionLocalProvider(LocalContentColor provides ink.color) { content() }
        }
    }
}
