package com.auxi.app.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil

/** One motion timeline drives the pill, its colors and the arrow. */
internal class NavigationMotion(initialTab: Int) {
    var fraction by mutableFloatStateOf(if (initialTab == 0) 0f else 1f)
        private set
    var angle by mutableFloatStateOf(if (initialTab == 0) 0f else 180f)
        private set

    fun dragBy(delta: Float) {
        val next = (fraction + delta).coerceIn(0f, 1f)
        angle += abs(next - fraction) * 180f
        fraction = next
    }

    suspend fun settle(tab: Int, reducedMotion: Boolean) {
        val from = fraction
        val fromAngle = angle
        val target = if (tab == 0) 0f else 1f
        val orientation = if (tab == 0) 0f else 180f
        val targetAngle = orientation + 360f * ceil((fromAngle - orientation) / 360f)
        if (reducedMotion) {
            fraction = target
            angle = targetAngle
            return
        }
        animate(0f, 1f, animationSpec = spring(dampingRatio = 1f, stiffness = 400f)) { value, _ ->
            val p = value.coerceIn(0f, 1f)
            fraction = from + (target - from) * p
            angle = fromAngle + (targetAngle - fromAngle) * p
        }
        fraction = target
        angle = targetAngle
    }
}
