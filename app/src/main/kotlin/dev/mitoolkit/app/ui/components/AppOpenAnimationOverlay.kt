package dev.mitoolkit.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mitoolkit.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen 3-stage HyperOS-style app-open sequence (~1.8s) displaying the three
 * intro artworks with smooth Ken Burns scale, crossfade transitions, radial glow,
 * and a final reveal into the main UI.
 */
@Composable
fun AppOpenAnimationOverlay(
    onFinished: () -> Unit
) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val scope = rememberCoroutineScope()

    val frame1Alpha = remember { Animatable(0f) }
    val frame1Scale = remember { Animatable(1.08f) }

    val frame2Alpha = remember { Animatable(0f) }
    val frame2Scale = remember { Animatable(1.06f) }

    val frame3Alpha = remember { Animatable(0f) }
    val frame3Scale = remember { Animatable(1.06f) }

    val glowAlpha = remember { Animatable(0f) }
    val containerAlpha = remember { Animatable(1f) }
    val containerScale = remember { Animatable(1f) }

    var activeStep by remember { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }

    fun finishWithFade() {
        if (finishing) return
        finishing = true
        scope.launch {
            launch {
                containerScale.animateTo(
                    targetValue = 1.04f,
                    animationSpec = tween(240, easing = FastOutSlowInEasing)
                )
            }
            containerAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(240, easing = FastOutSlowInEasing)
            )
            currentOnFinished()
        }
    }

    LaunchedEffect(Unit) {
        // Stage 1: Xiaomi HyperOS (0 ms -> ~620 ms)
        activeStep = 0
        launch {
            frame1Alpha.animateTo(1f, tween(200, easing = LinearOutSlowInEasing))
        }
        launch {
            frame1Scale.animateTo(1f, tween(640, easing = FastOutSlowInEasing))
        }
        launch {
            glowAlpha.animateTo(0.28f, tween(320, easing = FastOutSlowInEasing))
        }
        delay(500L)

        // Stage 2: Xiaomi HyperOS Blue (~500 ms -> ~1160 ms)
        activeStep = 1
        launch {
            frame1Alpha.animateTo(0f, tween(210, easing = FastOutSlowInEasing))
        }
        launch {
            frame2Alpha.animateTo(1f, tween(220, easing = LinearOutSlowInEasing))
        }
        launch {
            frame2Scale.animateTo(1f, tween(660, easing = FastOutSlowInEasing))
        }
        launch {
            glowAlpha.animateTo(0.45f, tween(300, easing = FastOutSlowInEasing))
        }
        delay(600L)

        // Stage 3: XIAOMI Reveal (~1100 ms -> ~1800 ms)
        activeStep = 2
        launch {
            frame2Alpha.animateTo(0f, tween(210, easing = FastOutSlowInEasing))
        }
        launch {
            frame3Alpha.animateTo(1f, tween(220, easing = LinearOutSlowInEasing))
        }
        launch {
            frame3Scale.animateTo(1f, tween(660, easing = FastOutSlowInEasing))
        }
        launch {
            glowAlpha.animateTo(0.15f, tween(400, easing = FastOutSlowInEasing))
        }
        delay(680L)

        finishWithFade()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = containerAlpha.value
                scaleX = containerScale.value
                scaleY = containerScale.value
            }
            .background(Color.Black)
            // Block touches from passing through to the underlying screen while animating
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        // Subtle HyperOS ambient blue glow behind the artwork
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = glowAlpha.value }
        ) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF1A73E8).copy(alpha = 0.35f),
                        Color.Transparent
                    ),
                    center = center.copy(y = size.height * 0.36f),
                    radius = size.minDimension * 0.85f
                )
            )
        }

        // Frame 1
        if (frame1Alpha.value > 0.001f) {
            Image(
                painter = painterResource(id = R.drawable.intro_frame_1),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = frame1Alpha.value
                        scaleX = frame1Scale.value
                        scaleY = frame1Scale.value
                    }
            )
        }

        // Frame 2
        if (frame2Alpha.value > 0.001f) {
            Image(
                painter = painterResource(id = R.drawable.intro_frame_2),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = frame2Alpha.value
                        scaleX = frame2Scale.value
                        scaleY = frame2Scale.value
                    }
            )
        }

        // Frame 3
        if (frame3Alpha.value > 0.001f) {
            Image(
                painter = painterResource(id = R.drawable.intro_frame_3),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = frame3Alpha.value
                        scaleX = frame3Scale.value
                        scaleY = frame3Scale.value
                    }
            )
        }

        // Bottom 3-step indicator dots
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 26.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(3) { index ->
                val active = index == activeStep
                Box(
                    modifier = Modifier
                        .size(width = if (active) 20.dp else 6.dp, height = 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (active) Color(0xFF2979FF)
                            else Color.White.copy(alpha = 0.3f)
                        )
                )
            }
        }

        // Subtle Skip pill
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(18.dp)
                .clickable { finishWithFade() },
            shape = RoundedCornerShape(50),
            color = Color.White.copy(alpha = 0.14f)
        ) {
            Text(
                text = "Skip",
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
    }
}
