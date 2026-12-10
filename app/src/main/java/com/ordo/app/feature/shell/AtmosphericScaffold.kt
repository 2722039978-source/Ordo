package com.ordo.app.feature.shell

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import com.ordo.app.core.motion.OrdoSprings
import com.ordo.app.core.motion.PinchToMorph
import com.ordo.app.core.shader.AtmosphericFieldCanvas
import com.ordo.app.core.shader.AtmosphericOptics
import com.ordo.app.core.shader.RippleEvent
import com.ordo.app.feature.detail.CourseDetailContent
import com.ordo.app.feature.hub.HubScreen
import com.ordo.app.feature.importer.ImporterContent
import com.ordo.app.feature.matrix.MatrixScreen
import com.ordo.app.feature.palette.PaletteContent
import com.ordo.app.feature.stream.StreamScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
fun AtmosphericScaffold(model: OrdoViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val controls = state.controls
    val palette = state.settings.palette
    val effects = remember { SnackbarHostState() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        if (uri != null) model.dispatch(OrdoIntent.Export(uri))
    }
    val paletteState = rememberUpdatedState(palette)
    val ripple = remember { mutableStateOf<RippleEvent?>(null) }
    val rippleProvider = remember { { ripple.value } }
    val pulse: (Offset) -> Unit = remember { { point -> ripple.value = RippleEvent(point, SystemClock.elapsedRealtime()) } }
    LaunchedEffect(Unit) {
        snapshotFlow { ripple.value }.collectLatest { event ->
            if (event != null) {
                val end = event.launchedMillis + (AtmosphericOptics.RippleDurationSeconds * 1000).toLong()
                delay((end - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                if (ripple.value === event) ripple.value = null
            }
        }
    }
    val scrubbing = remember { mutableStateOf(false) }
    val pinch = remember { mutableFloatStateOf(0f) }
    val pinching = remember { mutableStateOf(false) }
    val settle = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    val scrimTarget = controls.mode.scrim
    val remaining = remember { Animatable(scrimTarget) }
    LaunchedEffect(scrimTarget) {
        if (remaining.value != scrimTarget) remaining.animateTo(scrimTarget, OrdoSprings.MorphContainer.spec())
    }
    val phaseTarget = ((state.displayedMinute - SpectrumStart).toFloat() / (SpectrumEnd - SpectrumStart)).coerceIn(0f, 1f)
    val phaseTargetState = rememberUpdatedState(phaseTarget)
    val settledPhase = remember { Animatable(phaseTarget) }
    LaunchedEffect(phaseTarget) {
        if (scrubbing.value) settledPhase.snapTo(phaseTarget)
        else if (settledPhase.value != phaseTarget) settledPhase.animateTo(phaseTarget, OrdoSprings.TimeScrubber.spec())
    }
    val timePhaseProvider = remember { { if (scrubbing.value) phaseTargetState.value else settledPhase.value } }
    val matrixScrimProvider = remember { { remaining.value } }
    val field = remember { FieldInk({ paletteState.value }, timePhaseProvider, matrixScrimProvider) }
    val tiltCallback: (Offset) -> Unit = remember(field) { { field.tilt = it } }

    val frameRateDemand = remember { mutableStateOf(false) }
    val setFrameRateDemand = remember { { active: Boolean -> frameRateDemand.value = active } }
    val pointerActive = remember { mutableStateOf(false) }
    val sheetMoving = remember { mutableStateOf(false) }
    val onSheetMotion = remember { { active: Boolean -> sheetMoving.value = active } }
    val scrollObserver = remember(scope) { ScrollFrameDemand(scope) }
    val sceneTransition = updateTransition(controls.mode, label = "光谱形态")
    val sceneOffset = with(LocalDensity.current) { 24.dp.roundToPx() }
    val current = rememberUpdatedState(controls)
    val back = { model.dispatch(OrdoIntent.Back) }
    val interactionActive: () -> Boolean = remember(sceneTransition, scrollObserver) {
        {
            pointerActive.value || scrollObserver.active || scrubbing.value || sheetMoving.value ||
                pinch.floatValue > 0f || settle.isRunning || remaining.isRunning || settledPhase.isRunning ||
                sceneTransition.hasVisualMotion()
        }
    }
    BackHandler(controls.overlay != null || controls.mode != OrdoMode.STREAM, onBack = back)
    FieldSystemBars(field)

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
            FrameRateBox(
                frameRateDemand,
                Modifier.fillMaxSize().onSizeChanged { field.rootSize = it }.nestedScroll(scrollObserver)
                    .pointerInput(Unit) {
                        var settleJob: Job? = null
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                            pointerActive.value = true
                            try {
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
                                        if (!twoFingers) {
                                            settleJob?.cancel()
                                            pinching.value = true
                                            twoFingers = true
                                        }
                                        totalZoom *= event.calculateZoom()
                                        pinch.floatValue = PinchToMorph.progress(totalZoom, scene.mode == OrdoMode.STREAM)
                                        event.changes.forEach { it.consume() }
                                    }
                                    event.changes.firstOrNull { it.id == down.id }?.let { change ->
                                        end = change.position
                                        moved = moved || (end - down.position).getDistance() > viewConfiguration.touchSlop
                                    }
                                    val final = awaitPointerEvent(PointerEventPass.Final)
                                    consumed = consumed || final.changes.any { it.isConsumed }
                                } while (event.changes.any { it.pressed })
                                if (twoFingers && PinchToMorph.canCommit(pinch.floatValue)) {
                                    model.dispatch(OrdoIntent.SwitchMode(
                                        if (scene.mode == OrdoMode.STREAM) OrdoMode.MATRIX else OrdoMode.STREAM
                                    ))
                                } else if (!twoFingers && !moved && !consumed && scene.overlay == null) pulse(end)
                            } finally {
                                if (pinching.value) {
                                    pinching.value = false
                                    val released = pinch.floatValue
                                    settleJob = scope.launch {
                                        settle.snapTo(released)
                                        pinch.floatValue = 0f
                                        if (released > 0f) settle.animateTo(0f, OrdoSprings.MorphContainer.spec())
                                    }
                                }
                                pointerActive.value = false
                            }
                        }
                    }
            ) {
                AtmosphericFieldCanvas(
                    palette, state.settings.operator, state.settings.cellDp,
                    state.weather?.vectorValue() ?: state.settings.scene,
                    timePhaseProvider, matrixScrimProvider, rippleProvider, interactionActive, Modifier.fillMaxSize(),
                    onTiltChanged = tiltCallback, onRefreshDemandChanged = setFrameRateDemand
                )
                Column(
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        sceneTransition.AnimatedContent(
                            modifier = sceneTransition.activeFrameRateVote().fillMaxSize().graphicsLayer {
                                val live = pinch.floatValue
                                val progress = if (pinching.value || live > 0f) live else settle.value
                                val scale = 1f - 0.12f * progress
                                scaleX = scale
                                scaleY = scale
                            },
                            transitionSpec = {
                                val dir = targetState.ordinal.compareTo(initialState.ordinal)
                                val enter = fadeIn(tween(210, delayMillis = 65, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(spring(dampingRatio = 0.92f, stiffness = 460f)) { dir * sceneOffset } +
                                    scaleIn(spring(dampingRatio = 0.92f, stiffness = 460f), initialScale = 0.98f)
                                val exit = fadeOut(tween(95, easing = FastOutLinearInEasing)) +
                                    slideOutHorizontally(tween(110)) { -dir * sceneOffset }
                                (enter togetherWith exit).using(null)
                            }
                        ) { mode ->
                            when (mode) {
                                OrdoMode.STREAM -> StreamScreen(state, model::dispatch, pulse) { scrubbing.value = it }
                                OrdoMode.MATRIX -> MatrixScreen(state, model::dispatch) {
                                    export.launch("ORDO-${state.today}.ics")
                                }
                                OrdoMode.HUB -> HubScreen(state, model::dispatch, pulse)
                            }
                        }
                    }
                    ModeNavigation(controls.mode, model::dispatch)
                }

                BottomSheet(controls.overlay, back, onSheetMotion) { overlay ->
                    when (overlay) {
                        is OrdoOverlay.Detail -> {
                            state.schedule?.courses?.firstOrNull { it.id == overlay.courseId }?.let { course ->
                                CourseDetailContent(course, overlay, state, model::dispatch, pulse)
                            }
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
                SnackbarHost(
                    effects, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(bottom = 64.dp)
                )
            }
        }
    }
}

private class ScrollFrameDemand(private val scope: CoroutineScope) : NestedScrollConnection {
    var active by mutableStateOf(false)
        private set
    private var lastScrollMillis = 0L

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed == Offset.Zero) return Offset.Zero
        lastScrollMillis = SystemClock.elapsedRealtime()
        if (!active) {
            active = true
            scope.launch {
                var remaining = 80L
                while (remaining > 0L) {
                    delay(remaining)
                    remaining = lastScrollMillis + 80L - SystemClock.elapsedRealtime()
                }
                active = false
            }
        }
        return Offset.Zero
    }
}

@Composable
private fun FieldSystemBars(field: FieldInk) {
    val view = LocalView.current
    val activity = LocalActivity.current
    val barTop by remember(field) {
        derivedStateOf(structuralEqualityPolicy()) { ContrastPolarityEngine.on(field.colorAt(0.5f, 0.02f)).color == ContrastPolarityEngine.darkInk }
    }
    val barBottom by remember(field) {
        derivedStateOf(structuralEqualityPolicy()) { ContrastPolarityEngine.on(field.colorAt(0.5f, 0.98f)).color == ContrastPolarityEngine.darkInk }
    }
    LaunchedEffect(activity, view, barTop, barBottom) {
        val window = activity?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, view)
        if (bars.isAppearanceLightStatusBars != barTop) bars.isAppearanceLightStatusBars = barTop
        if (bars.isAppearanceLightNavigationBars != barBottom) bars.isAppearanceLightNavigationBars = barBottom
    }
}

private fun <S> Transition<S>.hasVisualMotion(): Boolean = isRunning || currentState != targetState

@Composable
private fun <S> Transition<S>.activeFrameRateVote(): Modifier {
    val active by remember(this) { derivedStateOf(structuralEqualityPolicy()) { hasVisualMotion() } }
    return highRefreshVote(active)
}

private fun highRefreshVote(active: Boolean): Modifier =
    if (active) Modifier.preferredFrameRate(FrameRateCategory.High) else Modifier

@Composable
private fun FrameRateBox(
    demand: State<Boolean>, modifier: Modifier, content: @Composable BoxScope.() -> Unit
) {
    Box(modifier.then(highRefreshVote(demand.value)), content = content)
}

@Composable
private fun ModeNavigation(mode: OrdoMode, dispatch: (OrdoIntent) -> Unit) {
    val (fieldInk, measure) = localInk(defaultY = 0.92f)
    val surface by animateColorAsState(
        targetValue = if (fieldInk.color == ContrastPolarityEngine.lightInk) {
            LocalFieldInk.current.palette.stops.first().copy(alpha = 0.74f)
        } else {
            Color.White.copy(alpha = 0.68f)
        },
        animationSpec = tween(180), label = "底部导航底色"
    )
    val (ink, inactiveFill) = modeNavigationColors(surface)
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.padding(bottom = 7.dp, top = 6.dp).then(measure).clip(shape).background(surface)
            .border(1.dp, ink.copy(alpha = 0.24f), shape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OrdoMode.entries.forEach { item ->
            SwissPill(
                item.label, { dispatch(OrdoIntent.SwitchMode(item)) }, active = item == mode,
                compact = true, ink = ink, inactiveFill = inactiveFill
            )
        }
    }
}

internal data class ModeNavigationColors(val ink: Color, val inactiveFill: Color)

internal fun modeNavigationColors(surface: Color): ModeNavigationColors {
    // Keep the labels legible while the translucent surface crosses through intermediate tones.
    // These sRGB channel limits give at least 4.5:1 against the text, even over black or white.
    return if (surface.luminance() < 0.24f) {
        val brightest = surface.compositeOver(Color.White).let { maxOf(it.red, it.green, it.blue) }
        val alpha = 1f - 0.435f / brightest.coerceAtLeast(0.435f)
        ModeNavigationColors(ContrastPolarityEngine.lightInk, Color.Black.copy(alpha = alpha.coerceAtLeast(0.10f)))
    } else {
        val darkest = surface.compositeOver(Color.Black).let { minOf(it.red, it.green, it.blue) }
        val alpha = (0.50f - darkest) / (1f - darkest).coerceAtLeast(0.50f)
        ModeNavigationColors(ContrastPolarityEngine.darkInk, Color.White.copy(alpha = alpha.coerceAtLeast(0.10f)))
    }
}

private const val SheetScrimOpacity = 0.44f

@Composable
private fun BottomSheet(
    activeOverlay: OrdoOverlay?, onClose: () -> Unit, onMotion: (Boolean) -> Unit,
    content: @Composable ColumnScope.(OrdoOverlay) -> Unit
) {
    val open = activeOverlay != null
    val currentOpen = rememberUpdatedState(open)
    var lastOverlay by remember { mutableStateOf<OrdoOverlay?>(null) }
    val position = remember { Animatable(1f, visibilityThreshold = 0.001f) }
    var dragged by remember { mutableStateOf<Float?>(null) }
    val scrim = animateFloatAsState(
        targetValue = if (open) SheetScrimOpacity else 0f,
        animationSpec = tween(if (open) 220 else 180), label = "底部浮层暗幕"
    )
    SideEffect {
        if (activeOverlay != null) lastOverlay = activeOverlay
    }
    LaunchedEffect(open) {
        if (open || lastOverlay != null) {
            dragged?.let {
                position.snapTo(it)
                dragged = null
            }
            if (open) {
                position.animateTo(0f, OrdoSprings.SheetDetent.spec())
            } else {
                position.animateTo(1f, tween(200, easing = FastOutLinearInEasing))
                lastOverlay = null
            }
        }
    }
    val moving by remember {
        derivedStateOf(structuralEqualityPolicy()) {
            val isOpen = currentOpen.value
            val scrimTarget = if (isOpen) SheetScrimOpacity else 0f
            val panelPending = if (isOpen) position.value != 0f else lastOverlay != null
            position.isRunning || panelPending || dragged != null || scrim.value != scrimTarget
        }
    }
    LaunchedEffect(onMotion) {
        snapshotFlow { moving }.collect(onMotion)
    }

    if (!open && lastOverlay == null && !moving) return
    Box(Modifier.fillMaxSize().then(highRefreshVote(moving))) {
        val dismissOnTap = if (open) {
            Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "关闭浮层", onClick = onClose)
        } else Modifier
        Box(Modifier.matchParentSize().drawBehind { drawRect(Color.Black, alpha = scrim.value) }.then(dismissOnTap))

        if (open || lastOverlay != null) {
            val renderedSheet = rememberGraphicsLayer()
            Box(
                Modifier.matchParentSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top = 16.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                if (activeOverlay != null) {
                    val panelColor = LocalFieldInk.current.palette.stops.first().copy(alpha = 1f)
                    val ink = ContrastPolarityEngine.on(panelColor)
                    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                    val dismissDistance = with(LocalDensity.current) { 60.dp.toPx() }
                    Column(
                        Modifier.widthIn(max = 620.dp).fillMaxWidth()
                            .graphicsLayer { translationY = size.height * (dragged ?: position.value).coerceIn(0f, 1f) }
                            .drawWithContent {
                                renderedSheet.record { this@drawWithContent.drawContent() }
                                drawLayer(renderedSheet)
                            }
                            .clip(shape).background(panelColor).border(1.dp, ink.color.copy(alpha = ink.hairline), shape)
                            .pointerInput(Unit) {
                                // The live panel sits above the scrim, including where it has no buttons.
                                awaitPointerEventScope { while (true) awaitPointerEvent() }
                            }
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .imePadding(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier.fillMaxWidth().height(27.dp).semantics { contentDescription = "向下拖动关闭浮层" }
                                .draggable(
                                    rememberDraggableState { delta ->
                                        val height = renderedSheet.size.height.coerceAtLeast(1)
                                        dragged = ((dragged ?: position.value) + delta / height).coerceIn(0f, 1f)
                                    },
                                    Orientation.Vertical,
                                    onDragStarted = {
                                        dragged = position.value.coerceIn(0f, 1f)
                                        position.stop()
                                    },
                                    onDragStopped = { velocity ->
                                        if (!currentOpen.value) return@draggable
                                        dragged?.let { released ->
                                            if (released * renderedSheet.size.height > dismissDistance || velocity > 850f) {
                                                onClose()
                                            } else {
                                                position.snapTo(released)
                                                dragged = null
                                                position.animateTo(0f, OrdoSprings.SheetDetent.spec())
                                            }
                                        }
                                    }
                                )
                        ) {
                            Spacer(
                                Modifier.align(Alignment.TopCenter).padding(top = 9.dp).width(40.dp).height(4.dp)
                                    .clip(RoundedCornerShape(50)).background(ink.color.copy(alpha = 0.42f))
                            )
                        }
                        CompositionLocalProvider(LocalContentColor provides ink.color) { content(activeOverlay) }
                    }
                } else {
                    // Only the last drawn frame slides out. All controls leave composition immediately.
                    Box(Modifier.matchParentSize().drawBehind {
                        val sheet = renderedSheet.size
                        val fraction = (dragged ?: position.value).coerceIn(0f, 1f)
                        translate((size.width - sheet.width) / 2f, size.height - sheet.height * (1f - fraction)) {
                            drawLayer(renderedSheet)
                        }
                    })
                }
            }
        }
    }
}
