package xyz.cmplx.recall.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

// The two small animations the games use. Both are short and carry information (a card turning
// over, right or wrong); neither repeats or waits for the player.

/**
 * Turns its content over like a card: it starts edge-on (rotated 90° around the vertical axis) and
 * rotates flat in a quarter of a second. `key` changes once per card, which restarts the animation.
 *
 * Animatable holds a Float that a coroutine animates; reading `.value` inside graphicsLayer means only
 * the drawing step reruns each frame, not the whole composable.
 */
@Composable
fun FlipIn(key: Any, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val angle = remember(key) { Animatable(90f) }
    LaunchedEffect(key) { angle.animateTo(0f, tween(durationMillis = 250)) }
    Box(
        modifier.graphicsLayer {
            rotationY = angle.value
            cameraDistance = 12f * density // without this the near edge looks stretched mid-turn
        },
    ) { content() }
}

/**
 * A short colour pulse behind its content after an answer: green for right, vermilion for wrong,
 * fading out over 0.7 seconds. `right` null (no answer yet) shows nothing.
 */
@Composable
fun Pulse(key: Any, right: Boolean?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val n = Notes.current
    val strength = remember(key) { Animatable(if (right == null) 0f else 0.22f) }
    LaunchedEffect(key) { strength.animateTo(0f, tween(durationMillis = 700)) }
    val color = if (right == true) n.right else n.accent
    Box(modifier.background(color.copy(alpha = strength.value), ButtonShape)) { content() }
}
