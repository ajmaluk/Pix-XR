package dev.kurucan.vision

import kotlin.math.PI
import kotlin.math.abs

/**
 * Textbook One Euro Filter for low-jitter, low-latency hand ray smoothing.
 * Pure Kotlin, zero allocations in hot path.
 */
class OneEuroFilter(
    private val minCutoffHz: Float = 1.4f,
    private val beta: Float = 0.08f,
    private val dCutoffHz: Float = 1.0f,
) {
    private var initialized = false
    private var lastValue = 0f
    private var lastDeriv = 0f

    fun filter(value: Float, dtSec: Float): Float {
        if (!value.isFinite()) return lastValue
        if (!initialized || dtSec <= 0f) {
            initialized = true
            lastValue = value
            lastDeriv = 0f
            return value
        }
        val dt = dtSec.coerceIn(1e-4f, 0.25f)
        val rate = 1f / dt
        val rawDeriv = (value - lastValue) * rate
        val edAlpha = smoothingFactor(rate, dCutoffHz)
        val deriv = edAlpha * rawDeriv + (1f - edAlpha) * lastDeriv
        val cutoff = minCutoffHz + beta * abs(deriv)
        val alpha = smoothingFactor(rate, cutoff)
        val filtered = alpha * value + (1f - alpha) * lastValue
        lastValue = filtered
        lastDeriv = deriv
        return filtered
    }

    fun reset() {
        initialized = false
        lastValue = 0f
        lastDeriv = 0f
    }

    companion object {
        private fun smoothingFactor(rateHz: Float, cutoffHz: Float): Float {
            val r = 2f * PI.toFloat() * cutoffHz * (1f / rateHz)
            return r / (r + 1f)
        }
    }
}
