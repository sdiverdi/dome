package com.sdiverdi.dome.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Press and hold to talk: [onStart] when the hold begins, [onRelease] when the finger lifts.
 * With [afterLongPress] the hold only begins after the long-press timeout without the finger
 * moving, so taps, scrolls and swipes on the same element still work.
 */
fun Modifier.holdToTalk(
    key: Any?,
    afterLongPress: Boolean,
    onStart: () -> Unit,
    onRelease: () -> Unit,
): Modifier = pointerInput(key, afterLongPress) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        if (afterLongPress) {
            var ended = false
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                // Returns on lift, or when a scroll or swipe takes over the gesture.
                waitForUpOrCancellation()
                ended = true
            }
            if (ended) return@awaitEachGesture
        }
        onStart()
        // Keep the gesture to ourselves until the finger lifts, so nothing scrolls meanwhile.
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
            if (event.changes.none { it.pressed }) break
        }
        onRelease()
    }
}
