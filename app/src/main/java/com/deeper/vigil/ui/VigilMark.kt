package com.deeper.vigil.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import com.deeper.vigil.ui.theme.VigilColors

/**
 * The Vigil mark, drawn as paths rather than loaded from a bitmap, so it stays sharp at any size.
 * The geometry is the same as the launcher icon: one shield, one eye, one even stroke.
 */
@Composable
fun VigilMark(modifier: Modifier = Modifier, tint: Color = VigilColors.Accent) {
    Canvas(modifier = modifier) {
        val unit = size.minDimension / 108f
        fun p(x: Float, y: Float) = Offset(x * unit, y * unit)

        val stroke = Stroke(
            width = 3.3f * unit,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        val shield = Path().apply {
            moveTo(54f * unit, 24f * unit)
            lineTo(32f * unit, 34f * unit)
            lineTo(32f * unit, 55f * unit)
            cubicTo(32f * unit, 68.5f * unit, 41f * unit, 80f * unit, 54f * unit, 85f * unit)
            cubicTo(67f * unit, 80f * unit, 76f * unit, 68.5f * unit, 76f * unit, 55f * unit)
            lineTo(76f * unit, 34f * unit)
            close()
        }
        drawPath(shield, color = tint, style = stroke)

        val eye = Path().apply {
            moveTo(38f * unit, 57f * unit)
            cubicTo(45f * unit, 48f * unit, 63f * unit, 48f * unit, 70f * unit, 57f * unit)
            cubicTo(63f * unit, 66f * unit, 45f * unit, 66f * unit, 38f * unit, 57f * unit)
            close()
        }
        drawPath(eye, color = tint, style = stroke)

        drawCircle(
            color = tint,
            radius = 7.5f * unit,
            center = p(54f, 57f),
            style = Stroke(width = 3.0f * unit),
        )
    }
}
