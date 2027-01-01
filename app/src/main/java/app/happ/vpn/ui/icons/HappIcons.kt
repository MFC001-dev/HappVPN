package app.happ.vpn.ui.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Flat 24x24 stroke glyphs drawn directly on a canvas: single white colour, no tint, no
 * elevation. Holes use [PathFillType.EvenOdd] so a ring is a real ring.
 */
private val IconSize: Dp = 24.dp

@Composable
fun GearIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val path = Path().apply {
            fillType = PathFillType.EvenOdd
            val cx = size.width / 2
            val cy = size.height / 2
            val teeth = 8
            val outer = size.width * 0.44f
            val inner = size.width * 0.32f
            val step = 360f / teeth
            for (i in 0 until teeth) {
                val centre = i * step
                addPolar(cx, cy, inner, centre - step / 2 - 5f)
                addPolar(cx, cy, outer, centre - step / 2 + 5f)
                addPolar(cx, cy, outer, centre + step / 2 - 5f)
                addPolar(cx, cy, inner, centre + step / 2 + 5f)
            }
            close()
            val r = size.width * 0.14f
            addOval(Rect(Offset(cx - r, cy - r), Offset(cx + r, cy + r)))
        }
        drawPath(path, tint)
    }
}

@Composable
fun PlusIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val stroke = Stroke(width = size.width / 12f, cap = StrokeCap.Butt)
        val inset = size.width * 0.2f
        drawLine(tint, Offset(inset, size.height / 2), Offset(size.width - inset, size.height / 2), stroke.width, stroke.cap)
        drawLine(tint, Offset(size.width / 2, inset), Offset(size.width / 2, size.height - inset), stroke.width, stroke.cap)
    }
}

@Composable
fun PowerIcon(modifier: Modifier = Modifier.size(IconSize), tint: Color = Color.White, strokeWidth: Float = 2.2f) {
    Canvas(modifier = modifier) {
        val w = size.width * (strokeWidth / 24f)
        drawArc(
            color = tint,
            startAngle = -60f,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(size.width * 0.14f, size.height * 0.14f),
            size = Size(size.width * 0.72f, size.height * 0.72f),
            style = Stroke(width = w)
        )
        drawLine(
            tint,
            Offset(size.width / 2, size.height * 0.06f),
            Offset(size.width / 2, size.height * 0.44f),
            w,
            StrokeCap.Butt
        )
    }
}

@Composable
fun ChevronIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 12f
        drawLine(tint, Offset(size.width * 0.38f, size.height * 0.2f), Offset(size.width * 0.7f, size.height * 0.5f), w)
        drawLine(tint, Offset(size.width * 0.7f, size.height * 0.5f), Offset(size.width * 0.38f, size.height * 0.8f), w)
    }
}

@Composable
fun CloseIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 13f
        val inset = size.width * 0.25f
        drawLine(tint, Offset(inset, inset), Offset(size.width - inset, size.height - inset), w)
        drawLine(tint, Offset(size.width - inset, inset), Offset(inset, size.height - inset), w)
    }
}

@Composable
fun TrashIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 14f
        drawLine(tint, Offset(size.width * 0.16f, size.height * 0.24f), Offset(size.width * 0.84f, size.height * 0.24f), w)
        drawLine(tint, Offset(size.width * 0.38f, size.height * 0.1f), Offset(size.width * 0.62f, size.height * 0.1f), w)
        val body = Path().apply {
            moveTo(size.width * 0.26f, size.height * 0.36f)
            lineTo(size.width * 0.74f, size.height * 0.36f)
            lineTo(size.width * 0.7f, size.height * 0.9f)
            lineTo(size.width * 0.3f, size.height * 0.9f)
            close()
        }
        drawPath(body, tint, style = Stroke(width = w))
    }
}

@Composable
fun CopyIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 15f
        val front = Path().apply {
            addRect(
                androidx.compose.ui.geometry.Rect(
                    Offset(size.width * 0.14f, size.height * 0.32f),
                    Size(size.width * 0.56f, size.height * 0.56f)
                )
            )
        }
        drawPath(front, tint, style = Stroke(width = w))
        drawLine(tint, Offset(size.width * 0.42f, size.height * 0.14f), Offset(size.width * 0.86f, size.height * 0.14f), w)
        drawLine(tint, Offset(size.width * 0.86f, size.height * 0.14f), Offset(size.width * 0.86f, size.height * 0.58f), w)
    }
}

@Composable
fun PasteIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 15f
        val body = Path().apply {
            moveTo(size.width * 0.2f, size.height * 0.22f)
            lineTo(size.width * 0.2f, size.height * 0.9f)
            lineTo(size.width * 0.8f, size.height * 0.9f)
            lineTo(size.width * 0.8f, size.height * 0.22f)
        }
        drawPath(body, tint, style = Stroke(width = w))
        drawLine(tint, Offset(size.width * 0.36f, size.height * 0.1f), Offset(size.width * 0.64f, size.height * 0.1f), w)
        drawLine(tint, Offset(size.width * 0.36f, size.height * 0.22f), Offset(size.width * 0.36f, size.height * 0.1f), w)
        drawLine(tint, Offset(size.width * 0.64f, size.height * 0.22f), Offset(size.width * 0.64f, size.height * 0.1f), w)
    }
}

@Composable
fun QrIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 14f
        fun finder(x: Float, y: Float) {
            val left = size.width * x
            val top = size.height * y
            val side = size.width * 0.3f
            drawRect(tint, Offset(left, top), Size(side, side), style = Stroke(width = w))
            drawRect(tint, Offset(left + side * 0.3f, top + side * 0.3f), Size(side * 0.4f, side * 0.4f))
        }
        finder(0.1f, 0.1f)
        finder(0.6f, 0.1f)
        finder(0.1f, 0.6f)
        drawRect(tint, Offset(size.width * 0.62f, size.height * 0.62f), Size(size.width * 0.12f, size.height * 0.12f))
        drawRect(tint, Offset(size.width * 0.8f, size.height * 0.8f), Size(size.width * 0.1f, size.height * 0.1f))
    }
}

@Composable
fun RefreshIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 14f
        drawArc(
            color = tint,
            startAngle = 40f,
            sweepAngle = 280f,
            useCenter = false,
            topLeft = Offset(size.width * 0.16f, size.height * 0.16f),
            size = Size(size.width * 0.68f, size.height * 0.68f),
            style = Stroke(width = w)
        )
        val tip = Path().apply {
            moveTo(size.width * 0.82f, size.height * 0.2f)
            lineTo(size.width * 0.92f, size.height * 0.44f)
            lineTo(size.width * 0.66f, size.height * 0.44f)
            close()
        }
        drawPath(tip, tint)
    }
}

@Composable
fun SubscriptionIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 15f
        val page = Path().apply {
            moveTo(size.width * 0.2f, size.height * 0.08f)
            lineTo(size.width * 0.58f, size.height * 0.08f)
            lineTo(size.width * 0.8f, size.height * 0.3f)
            lineTo(size.width * 0.8f, size.height * 0.92f)
            lineTo(size.width * 0.2f, size.height * 0.92f)
            close()
        }
        drawPath(page, tint, style = Stroke(width = w))
        drawLine(tint, Offset(size.width * 0.32f, size.height * 0.46f), Offset(size.width * 0.68f, size.height * 0.46f), w)
        drawLine(tint, Offset(size.width * 0.32f, size.height * 0.62f), Offset(size.width * 0.68f, size.height * 0.62f), w)
    }
}

@Composable
fun JsonIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 15f
        val left = Path().apply {
            moveTo(size.width * 0.42f, size.height * 0.08f)
            cubicTo(
                size.width * 0.22f, size.height * 0.08f,
                size.width * 0.32f, size.height * 0.42f,
                size.width * 0.14f, size.height * 0.5f
            )
            cubicTo(
                size.width * 0.32f, size.height * 0.58f,
                size.width * 0.22f, size.height * 0.92f,
                size.width * 0.42f, size.height * 0.92f
            )
        }
        val right = Path().apply {
            moveTo(size.width * 0.58f, size.height * 0.08f)
            cubicTo(
                size.width * 0.78f, size.height * 0.08f,
                size.width * 0.68f, size.height * 0.42f,
                size.width * 0.86f, size.height * 0.5f
            )
            cubicTo(
                size.width * 0.68f, size.height * 0.58f,
                size.width * 0.78f, size.height * 0.92f,
                size.width * 0.58f, size.height * 0.92f
            )
        }
        drawPath(left, tint, style = Stroke(width = w))
        drawPath(right, tint, style = Stroke(width = w))
    }
}

@Composable
fun EditIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 15f
        val pencil = Path().apply {
            moveTo(size.width * 0.74f, size.height * 0.14f)
            lineTo(size.width * 0.86f, size.height * 0.26f)
            lineTo(size.width * 0.34f, size.height * 0.78f)
            lineTo(size.width * 0.14f, size.height * 0.86f)
            lineTo(size.width * 0.22f, size.height * 0.66f)
            close()
        }
        drawPath(pencil, tint, style = Stroke(width = w))
    }
}

/** Console prompt — the logs button in the top bar (Windows 1.0.6 layout). */
@Composable
fun ConsoleIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier.size(IconSize)) {
        val w = size.width / 12f
        drawLine(
            tint,
            Offset(size.width * 0.18f, size.height * 0.22f),
            Offset(size.width * 0.42f, size.height * 0.48f),
            w,
            StrokeCap.Round
        )
        drawLine(
            tint,
            Offset(size.width * 0.42f, size.height * 0.48f),
            Offset(size.width * 0.18f, size.height * 0.74f),
            w,
            StrokeCap.Round
        )
        drawLine(
            tint,
            Offset(size.width * 0.50f, size.height * 0.78f),
            Offset(size.width * 0.82f, size.height * 0.78f),
            w,
            StrokeCap.Round
        )
    }
}

/** Speedometer glyph — kept for older screens; ping buttons now use ping_symbol.png. */
@Composable
fun PingIcon(modifier: Modifier = Modifier.size(IconSize), tint: Color = Color.White) {
    Canvas(modifier = modifier) {
        val w = size.minDimension / 12f
        val inset = size.minDimension * 0.14f
        drawArc(
            color = tint,
            startAngle = 150f,
            sweepAngle = 240f,
            useCenter = false,
            topLeft = Offset(inset, inset * 0.7f),
            size = Size(size.width - inset * 2, size.height - inset * 1.4f),
            style = Stroke(width = w, cap = StrokeCap.Round)
        )
        val cx = size.width / 2f
        val cy = size.height * 0.58f
        drawLine(
            tint,
            Offset(cx, cy),
            Offset(size.width * 0.70f, size.height * 0.34f),
            w,
            StrokeCap.Round
        )
        drawCircle(tint, radius = w * 0.85f, center = Offset(cx, cy))
    }
}

private fun Path.addPolar(cx: Float, cy: Float, radius: Float, degrees: Float) {
    val radians = Math.toRadians(degrees.toDouble())
    lineTo(cx + radius * cos(radians).toFloat(), cy + radius * sin(radians).toFloat())
}
