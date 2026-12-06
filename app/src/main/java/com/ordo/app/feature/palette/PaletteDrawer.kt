package com.ordo.app.feature.palette

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.AtmosphericPalettes
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.designsystem.OrdoGlyph
import com.ordo.app.core.designsystem.SwissPill
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.feature.shell.OrdoIntent
import com.ordo.app.feature.shell.OrdoUiState

@Composable
fun PaletteContent(state: OrdoUiState, dispatch: (OrdoIntent) -> Unit) {
    val settings = state.settings
    val active = settings.palette
    val haptic = LocalHapticFeedback.current
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 17.dp, end = 17.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("大气色票", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Bold)
            SwissPill("", { dispatch(OrdoIntent.Back) }, compact = true, icon = OrdoGlyph.Close, description = "关闭色票抽屉")
        }
        AtmosphericPalettes.all.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                pair.forEach { palette ->
                    Poster(palette, active == palette, Modifier.weight(1f)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        dispatch(OrdoIntent.UsePalette(palette.id))
                    }
                }
            }
        }
        Text("点阵算子", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldOperator.entries.forEach { operator ->
                SwissPill(operator.label, { dispatch(OrdoIntent.Operator(operator)) },
                    Modifier.weight(1f), compact = true, active = settings.operator == operator)
            }
        }
        Text("网格间距 · ${settings.cellDp} dp", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(12, 16, 20).forEach { step ->
                SwissPill("${step} dp", { dispatch(OrdoIntent.Grid(step)) }, Modifier.weight(1f), compact = true, active = settings.cellDp == step)
            }
            if (active.defaultCellDp == 14) SwissPill("14 dp", { dispatch(OrdoIntent.Grid(14)) },
                Modifier.weight(1f), compact = true, active = settings.cellDp == 14, description = "冲绳正午默认间距 14 dp")
        }
    }
}

@Composable
private fun Poster(palette: AtmosphericPalette, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = remember(palette) { ContrastPolarityEngine.on(ContrastPolarityEngine.sample(palette, .80f)) }
    val shape = RoundedCornerShape(15.dp)
    val artwork = remember(palette) {
        Modifier.drawWithCache {
            val poster = obtainGraphicsLayer()
            val gradient = Brush.verticalGradient(palette.stops)
            poster.record {
                drawRect(gradient)
                val gap = 8.dp.toPx()
                val radius = 0.65.dp.toPx()
                val rows = (size.height / gap).toInt()
                val columns = (size.width / gap).toInt()
                for (row in 0..rows) {
                    val y = (row + .5f) * gap
                    val color = ContrastPolarityEngine.on(ContrastPolarityEngine.sample(palette, y / size.height)).color
                    val brightDot = color.copy(alpha = .43f)
                    val dimDot = color.copy(alpha = .20f)
                    for (column in 0..columns) {
                        val dot = if ((row * 3 + column) % 5 == 0) brightDot else dimDot
                        drawCircle(dot, radius, Offset((column + .5f) * gap, y))
                    }
                }
            }
            onDrawBehind { drawLayer(poster) }
        }
    }
    Box(modifier.height(103.dp).clip(shape).then(artwork)
        .border(if (active) 2.dp else 1.dp, if (active) LocalContentColor.current else ink.color.copy(alpha = ink.hairline), shape)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { selected = active; contentDescription = "${palette.chineseName}，${palette.name}" },
        contentAlignment = Alignment.BottomStart
    ) {
        Column(Modifier.padding(9.dp)) {
            Telemetry(palette.name, 15.sp, color = ink.color, weight = FontWeight.Black, tracking = (-.03).em)
            Text(palette.chineseName, fontSize = 10.sp, color = ink.color)
        }
    }
}
