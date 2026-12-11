package com.openvibes.icongallery.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The same dark gallery wall as the web app: warm near-black, off-white, one gilt. */
object Ink {
    val bg = Color(0xFF131210)
    val panel = Color(0xFF1B1A17)
    val panel2 = Color(0xFF252320)
    val line = Color(0xFF33302B)
    val text = Color(0xFFF3EFE6)
    val dim = Color(0xFFA69F92)
    val gilt = Color(0xFFF2B632)
    val onGilt = Color(0xFF1A1405)
    val bad = Color(0xFFFF7A66)
    val frame = Color(0xFF2B2925)
}

@Composable
fun GalleryTheme(content: @Composable () -> Unit) {
    val t = Typography()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ink.gilt, onPrimary = Ink.onGilt, secondary = Ink.gilt, onSecondary = Ink.onGilt, tertiary = Ink.gilt,
            background = Ink.bg, onBackground = Ink.text, surface = Ink.bg, onSurface = Ink.text, surfaceTint = Ink.bg,
            surfaceVariant = Ink.panel2, onSurfaceVariant = Ink.dim, surfaceContainer = Ink.panel, surfaceContainerHigh = Ink.panel2,
            surfaceContainerHighest = Ink.panel2, surfaceContainerLow = Ink.panel, surfaceContainerLowest = Ink.bg,
            outline = Color(0xFF57524A), outlineVariant = Ink.line, error = Ink.bad, onError = Ink.bg,
            secondaryContainer = Ink.panel2, onSecondaryContainer = Ink.text, primaryContainer = Ink.panel2, onPrimaryContainer = Ink.text,
            inverseSurface = Ink.panel2, inverseOnSurface = Ink.text, inversePrimary = Ink.gilt,
        ),
        typography = t.copy(
            headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
            headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
            titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
            titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
            bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp), bodyMedium = t.bodyMedium.copy(letterSpacing = 0.sp),
            bodySmall = t.bodySmall.copy(letterSpacing = 0.sp), labelLarge = t.labelLarge.copy(letterSpacing = 0.sp),
        ),
        content = content,
    )
}

private val ease = CubicBezierEasing(.36f, 0f, .3f, 1f)

/** Pictures are hung one after another as a wall opens, and swing on their nail when touched. */
fun Modifier.hung(n: Int, fresh: Boolean): Modifier = composed {
    val inPlace = remember { Animatable(if (fresh) 0f else 1f) }
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (inPlace.value < 1f) {
            delay((n.coerceAtMost(14) * 22).toLong())
            inPlace.animateTo(1f, tween(420, easing = ease))
        }
    }
    graphicsLayer {
        val p = inPlace.value
        alpha = p
        translationY = (1 - p) * 10.dp.toPx()
        rotationZ = (1 - p) * -.8f + turn.value
        transformOrigin = TransformOrigin(.5f, -.12f)
    }.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            scope.launch {
                turn.animateTo(0f, keyframes {
                    durationMillis = 850
                    1.6f at 180 using ease
                    -1f at 400 using ease
                    .45f at 620 using ease
                })
            }
        }
    }
}
