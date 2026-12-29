package dev.hearth.core.model

import kotlinx.serialization.Serializable

@Serializable
data class CanvasSpec(val width: Int, val height: Int) {
    init {
        require(width in 1..32768 && height in 1..32768)
    }
}
