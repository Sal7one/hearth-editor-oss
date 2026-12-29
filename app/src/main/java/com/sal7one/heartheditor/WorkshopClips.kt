package com.sal7one.heartheditor

import dev.hearth.feature.craft.CraftWorkspaceState
import kotlinx.serialization.json.*

/** Track ordinals are turn-local. Do not send clip IDs, titles or source paths to a provider. */
internal data class WorkshopClip(
    val id: String, val ref: String, val start: Long, val duration: Long,
    val selected: Boolean, val editable: Boolean,
) {
    fun publicFacts() = buildJsonObject {
        put("ref", ref)
        put("from", start / 254_016_000_000.0)
        put("duration", duration / 254_016_000_000.0)
        put("selected", selected)
        put("editable", editable)
    }
}

private val lane = Regex("[VA][1-9][0-9]{0,2}")

internal fun CraftWorkspaceState.workshopClips(): List<WorkshopClip> =
    clips.filter { lane.matches(it.track) && it.start >= 0 && it.duration > 0 }
        .groupBy { it.track }.flatMap { (track, items) ->
            items.sortedBy { it.start }.mapIndexed { index, item ->
                WorkshopClip(item.id, "$track.${index + 1}", item.start, item.duration, item.selected,
                    item.enabled == true && item.trackEnabled == true && item.trackLocked == false)
            }
        }.sortedByDescending { it.selected }.take(40)
