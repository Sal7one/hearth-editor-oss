package com.sal7one.heartheditor

import dev.hearth.core.automation.BragStory
import kotlinx.serialization.json.*

internal data class LaunchCue(val start: Long, val end: Long, val review: Long)

internal data class CraftLaunchReview(
    val story: BragStory, val cues: List<LaunchCue>, val focus: Int = 0,
) {
    val tick get() = cues[focus].review

    companion object {
        /** Keep the native frame ticks intact. Never infer placement from display time. */
        fun read(story: BragStory, raw: String, frame: Long): CraftLaunchReview {
            require(story.valid() && frame > 0 && raw.length <= 2048)
            val cues = Json.parseToJsonElement(raw).jsonArray.map { element ->
                fun tick(key: String) = element.jsonObject.getValue(key).jsonPrimitive.let {
                    require(!it.isString && it.long >= 0 && it.long % frame == 0L)
                    it.long
                }
                LaunchCue(tick("start"), tick("end"), tick("review")).also {
                    require(it.review in it.start until it.end)
                }
            }
            require(cues.size == 5 && cues.first().start == 0L && cues.zipWithNext().all { (a,b) -> a.end == b.start })
            return CraftLaunchReview(story, cues)
        }
    }
}
