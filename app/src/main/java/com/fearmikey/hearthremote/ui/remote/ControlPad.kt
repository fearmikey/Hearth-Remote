package com.fearmikey.hearthremote.ui.remote

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fearmikey.hearthremote.R
import com.fearmikey.hearthremote.core.api.RemoteKey
import com.fearmikey.hearthremote.data.SwipeMode
import com.fearmikey.hearthremote.data.TouchSensitivity
import com.fearmikey.hearthremote.remote.classifySwipe
import com.fearmikey.hearthremote.remote.isTap
import com.fearmikey.hearthremote.remote.SwipeInput
import kotlin.math.abs

/**
 * Touchpad. [SwipeMode.TOUCH]: once a finger moves past the touch slop, its travel goes to [onSwipe],
 * which moves a touch on the TV's pad (see TouchGlide). [SwipeMode.ARROWS]: one arrow press per swipe.
 * A short touch that doesn't move is a tap: SELECT.
 */
@Composable
fun Touchpad(
    swipeMode: SwipeMode,
    sensitivity: TouchSensitivity,
    onSwipe: (SwipeInput) -> Unit,
    onArrow: (RemoteKey) -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var finger by remember { mutableStateOf<Offset?>(null) }
    val glow = MaterialTheme.colorScheme.primary
    val hint = stringResource(if (swipeMode == SwipeMode.TOUCH) R.string.remote_touchpad_hint else R.string.remote_touchpad_hint_arrows)
    Box(
        modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics { contentDescription = hint }
            .drawBehind {
                finger?.let { drawCircle(glow.copy(alpha = 0.18f), radius = 46.dp.toPx(), center = it) }
                finger?.let { drawCircle(glow.copy(alpha = 0.35f), radius = 18.dp.toPx(), center = it) }
            }
            .pointerInput(swipeMode, sensitivity) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val start = down.position
                    val t0 = down.uptimeMillis
                    var streaming = false
                    var last = start
                    finger = start
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            val dx = ch.position.x - start.x
                            val dy = ch.position.y - start.y
                            val moved = abs(dx) > slop || abs(dy) > slop
                            // The lift can carry the last stretch of a fast swipe, or all of it.
                            if (swipeMode == SwipeMode.TOUCH) {
                                if (streaming) {
                                    onSwipe(SwipeInput.Drag((ch.position.x - last.x) / density, (ch.position.y - last.y) / density))
                                } else if (moved) {
                                    streaming = true
                                    // Travel since the touch-down point, so the slop distance isn't lost.
                                    onSwipe(SwipeInput.Begin(dx / density, dy / density, sensitivity.unitsPerDp))
                                }
                                last = ch.position
                            }
                            ch.consume()
                            if (!ch.pressed) {
                                when {
                                    streaming -> Unit // released below
                                    isTap(dx, dy, ch.uptimeMillis - t0, slop) -> onSelect()
                                    swipeMode == SwipeMode.ARROWS -> classifySwipe(dx, dy, slop * 2)?.let(onArrow)
                                }
                                break
                            }
                            finger = ch.position
                        }
                    } finally {
                        // Also when the gesture is cancelled: the TV must never keep a finger on its pad.
                        if (streaming) onSwipe(SwipeInput.Release)
                        finger = null
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (finger == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Icon(Icons.Default.TouchApp, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(8.dp))
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Arrow ring with a center select button, sized to the space it gets. */
@Composable
fun DPad(onKey: (RemoteKey) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val d = minOf(maxWidth, maxHeight, 320.dp)
        val ring = d * 0.30f
        Box(
            Modifier.size(d).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            val off = d / 2 - ring / 2 - 4.dp
            // One arrow glyph, rotated: the TV's left is left in every layout direction.
            ArrowButton(0f, R.string.remote_up, ring, Modifier.offset(y = -off)) { onKey(RemoteKey.UP) }
            ArrowButton(180f, R.string.remote_down, ring, Modifier.offset(y = off)) { onKey(RemoteKey.DOWN) }
            ArrowButton(270f, R.string.remote_left, ring, Modifier.offset(x = -off)) { onKey(RemoteKey.LEFT) }
            ArrowButton(90f, R.string.remote_right, ring, Modifier.offset(x = off)) { onKey(RemoteKey.RIGHT) }
            Surface(
                onClick = { onKey(RemoteKey.SELECT) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(d * 0.36f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.remote_select), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ArrowButton(rotation: Float, label: Int, size: Dp, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.size(size)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Default.KeyboardArrowUp, stringResource(label), Modifier.size(size * 0.5f).rotate(rotation), tint = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Round remote button with a small label; [onLongClick] for hold actions (Home -> Control Center). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RemoteButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    emphasized: Boolean = false,
) {
    Column(modifier.widthIn(min = 64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val container = if (emphasized) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer
        val content = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (enabled) container else container.copy(alpha = 0.4f))
                .combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = label,
                    onClick = onClick,
                    onLongClick = onLongClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = if (enabled) content else content.copy(alpha = 0.4f))
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
