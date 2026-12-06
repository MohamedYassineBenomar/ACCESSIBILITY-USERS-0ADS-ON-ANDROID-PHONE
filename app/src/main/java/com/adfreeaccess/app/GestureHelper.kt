package com.adfreeaccess.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.Handler
import kotlin.math.abs

/** Performs finger gestures on the screen on behalf of the user. */
internal class GestureHelper(
    private val service: AccessibilityService,
    private val handler: Handler
) {
    private val density get() = service.resources.displayMetrics.density

    /**
     * Drags the list up by (fromY - toY) pixels, then holds the finger still for a moment
     * before lifting it, so the list stops exactly there instead of flinging further.
     * Returns the time the whole gesture takes.
     */
    fun dragVertical(x: Float, fromY: Float, toY: Float, done: (Result) -> Unit): Long {
        val duration = moveTime(abs(fromY - toY), density)
        val move = Path().apply {
            moveTo(x, fromY)
            lineTo(x, toY)
        }
        val stroke = StrokeDescription(move, 0, duration, true)
        dispatch(GestureDescription.Builder().addStroke(stroke).build()) { result ->
            if (result != Result.DONE) {
                done(result)
                return@dispatch
            }
            val hold = Path().apply {
                moveTo(x, toY)
                lineTo(x, toY - 1f)
            }
            val end = stroke.continueStroke(hold, 0, HOLD_MS, false)
            dispatch(GestureDescription.Builder().addStroke(end).build(), done)
        }
        return duration + HOLD_MS
    }

    /** A quick swipe from right to left, like moving to the next story. */
    fun swipeLeft(fromX: Float, toX: Float, y: Float, done: (Result) -> Unit): Long {
        val path = Path().apply {
            moveTo(fromX, y)
            lineTo(toX, y)
        }
        dispatch(GestureDescription.Builder().addStroke(StrokeDescription(path, 0, SWIPE_MS)).build(), done)
        return SWIPE_MS
    }

    /** A quick flick up, like moving to the next full-screen video (Shorts, Reels). */
    fun flickUp(x: Float, fromY: Float, toY: Float, done: (Result) -> Unit): Long {
        val path = Path().apply {
            moveTo(x, fromY)
            lineTo(x, toY)
        }
        dispatch(GestureDescription.Builder().addStroke(StrokeDescription(path, 0, FLICK_MS)).build(), done)
        return FLICK_MS
    }

    /** A single tap. */
    fun tap(x: Float, y: Float, done: (Result) -> Unit): Long {
        val path = Path().apply { moveTo(x, y) }
        dispatch(GestureDescription.Builder().addStroke(StrokeDescription(path, 0, TAP_MS)).build(), done)
        return TAP_MS
    }

    private fun dispatch(gesture: GestureDescription, done: (Result) -> Unit) {
        val accepted = try {
            service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = done(Result.DONE)
                override fun onCancelled(gestureDescription: GestureDescription?) = done(Result.CANCELLED)
            }, handler)
        } catch (e: RuntimeException) {
            false
        }
        if (!accepted) handler.post { done(Result.REJECTED) }
    }

    /** DONE: finished. CANCELLED: interrupted, usually by the user's own finger. REJECTED: not allowed here. */
    enum class Result { DONE, CANCELLED, REJECTED }

    companion object {
        const val HOLD_MS = 150L
        const val SWIPE_MS = 200L
        const val FLICK_MS = 160L
        const val TAP_MS = 50L

        private fun moveTime(distancePx: Float, density: Float): Long =
            (distancePx / density * 1.6f).toLong().coerceIn(200L, 700L)

        /** Total time [dragVertical] takes for a drag of [distancePx]. */
        fun dragDuration(distancePx: Float, density: Float): Long = moveTime(distancePx, density) + HOLD_MS
    }
}
