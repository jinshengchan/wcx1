package com.Johnny.wcx.activity.settings.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.WcxIcons
import java.time.LocalDate

@Composable
internal fun TodayBanner(
    day: LocalDate, counts: String, opened: Boolean, toggle: () -> Unit,
) {
    val themed = AiTone.themed
    val background = if (themed) listOf(AiTone.panel, AiTint.BLUE.background)
        else listOf(Color(0xFFE1EEFF), Color(0xFFEAF3FF), Color(0xFFDCEAFF))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
        .background(Brush.linearGradient(background)).clickable(onClick = toggle)) {
        PlaneArt(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.414f).height(160.dp)
            .alpha(if (themed) .72f else 1f))
        Column(Modifier.fillMaxWidth(.618f).heightIn(min = 160.dp)
            .padding(start = 18.dp, top = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val blue = if (themed) AiTone.accent else Color(0xFF3864A9)
                Icon(WcxIcons.Calendar, null, Modifier.size(16.dp), blue)
                Spacer(Modifier.width(7.dp))
                Text(aiDay(day), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = blue, lineHeight = 20.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("今日概览", fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp, color = AiTone.ink)
                AiHint(counts)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (opened) "收起今日记录" else "查看今日记录", fontSize = 14.sp,
                    lineHeight = 21.sp, fontWeight = FontWeight.Bold, color = AiTint.BLUE.ink)
                Spacer(Modifier.width(5.dp))
                Icon(WcxIcons.ArrowRight, null, Modifier.size(16.dp), AiTint.BLUE.ink)
            }
        }
    }
}

// Small, resolution-independent illustrations; no bundled screenshot, avatar, or sample record.
@Composable
private fun PlaneArt(modifier: Modifier) {
    Canvas(modifier) {
        // The backdrop extends to x=184; fitting the original 150-wide box cuts off the circle.
        fitBannerArt(188f, 160f) {
            drawCircle(Color(0xFFCFE3FF), 65f, Offset(119f, 88f))
            drawPath(Path().apply {
                moveTo(18f, 144f)
                cubicTo(19f, 126f, 34f, 118f, 51f, 122f)
                cubicTo(55f, 104f, 73f, 100f, 80f, 114f)
                cubicTo(95f, 110f, 111f, 112f, 114f, 130f)
                cubicTo(130f, 126f, 140f, 132f, 143f, 144f)
                close()
            }, Color.White.copy(alpha = .45f))
            drawPath(Path().apply {
                moveTo(5f, 149f)
                cubicTo(36f, 143f, 52f, 136f, 56f, 122f)
                cubicTo(62f, 98f, 35f, 98f, 36f, 113f)
                cubicTo(38f, 127f, 55f, 123f, 68f, 104f)
            }, Color(0xFF649BFA), style = Stroke(1.6f, cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 5f))))
            drawPath(polygon(30f, 75f, 132f, 34f, 98f, 126f, 79f, 104f, 49f, 90f), Color(0xFFB3D0FC))
            drawPath(polygon(26f, 69f, 132f, 27f, 59f, 78f), Color(0xFF8EB8FF))
            drawPath(polygon(58f, 77f, 132f, 27f, 67f, 108f), Color(0xFF3067CF))
            drawPath(polygon(67f, 108f, 72f, 82f, 87f, 94f), Color(0xFF194DAF))
            drawPath(polygon(72f, 83f, 132f, 27f, 95f, 115f), Color(0xFF528BFA))
            drawCircle(Color(0xFF7DAFFF), 3f, Offset(66f, 22f))
            drawPath(star(35f, 39f, 12f), Color.White)
            drawPath(star(124f, 106f, 8f), Color.White)
        }
    }
}

/** Keep the full drawing inside the rounded card, without stretching or moving the text. */
private fun DrawScope.fitBannerArt(width: Float, height: Float, draw: DrawScope.() -> Unit) {
    val inset = 8.dp.toPx()
    val factor = minOf((size.width - 2 * inset) / width, (size.height - 2 * inset) / height)
    if (factor <= 0f) return
    translate((size.width - width * factor) / 2, (size.height - height * factor) / 2) {
        scale(factor, factor, Offset.Zero, draw)
    }
}

private fun polygon(vararg xy: Float) = Path().apply {
    moveTo(xy[0], xy[1])
    for (i in 2 until xy.size step 2) lineTo(xy[i], xy[i + 1])
    close()
}

private fun star(x: Float, y: Float, r: Float): Path {
    val d = r / 4
    return polygon(x, y-r, x+d, y-d, x+r, y, x+d, y+d, x, y+r, x-d, y+d, x-r, y, x-d, y-d)
}

@Composable
internal fun ArchiveLandscape(modifier: Modifier) {
    Canvas(modifier.alpha(if (AiTone.themed) .32f else 1f)) {
        fitBannerArt(134f, 107f) {
            drawCircle(Color(0xFFFFF2D0), 36f, Offset(81f, 39f))
            drawPath(Path().apply {
                moveTo(0f, 61f)
                cubicTo(25f, 39f, 45f, 39f, 68f, 54f)
                lineTo(134f, 30f)
                lineTo(134f, 82f)
                close()
            }, Color(0xFFE4F1F0))
            drawPath(polygon(36f, 73f, 100f, 39f, 134f, 60f, 134f, 88f), Color(0xFFB9E1D9))
            drawPath(polygon(53f, 86f, 89f, 75f, 134f, 53f, 134f, 107f), Color(0xFF93CAC2))
            drawPath(Path().apply {
                moveTo(70f, 19f)
                quadraticTo(73f, 16f, 77f, 21f)
                quadraticTo(80f, 16f, 84f, 18f)
                moveTo(91f, 29f)
                quadraticTo(94f, 27f, 97f, 31f)
                quadraticTo(99f, 27f, 102f, 29f)
            }, Color(0xFF6E9EAA), style = Stroke(1.5f))
        }
    }
}
