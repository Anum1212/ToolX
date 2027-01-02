package com.toolx.app.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope

/**
 * Drag to draw a box, from exactly where the finger went down. `detectDragGestures` reports the
 * start only once the finger has moved past the touch slop, which left the first letter of a
 * redacted word uncovered. Plain taps are not consumed.
 */
suspend fun PointerInputScope.detectBoxDrag(
    onDrag: (start: Offset, end: Offset) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val start = down.position
    val first = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
    onDrag(start, first.position)
    val finished = drag(first.id) { change -> change.consume(); onDrag(start, change.position) }
    if (finished) onEnd() else onCancel()
}
