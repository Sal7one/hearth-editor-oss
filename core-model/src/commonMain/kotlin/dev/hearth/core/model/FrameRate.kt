package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
data class FrameRate(val numerator: Int, val denominator: Int = 1) {
    init {
        require(numerator in 1..240_000 && denominator in 1..100_000)
        require(numerator.toLong() <= 240L * denominator) { "Export frame rate exceeds 240 fps" }
    }
}
