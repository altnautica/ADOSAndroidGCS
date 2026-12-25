package com.altnautica.gcs.core.skills.hud

import com.altnautica.gcs.core.skills.spec.SetupStringsSpec

/**
 * The mark beside a bottom-row AGL that is not a ground measurement of this moment, from its
 * `agl_source`: `agl.source.held` over the last measured ground, `agl.source.ekf` for the height
 * above home (also for a source this build does not know); null for a rangefinder height.
 */
fun SetupStringsSpec.aglMark(source: String?): String? = when (source) {
    "rangefinder" -> null
    "held" -> SpecText(this).text("agl.source.held")
    else -> SpecText(this).text("agl.source.ekf")
}
