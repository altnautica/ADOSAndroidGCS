package com.altnautica.gcs.feature.node.agent

import com.altnautica.gcs.feature.node.R

/** Names for config keys whose schema title says too little beside other settings ("Base M"). */
internal val FIELD_TITLES: Map<String, Int> = mapOf(
    "swarm.return_heights.base_m" to R.string.agent_field_return_base,
    "swarm.return_heights.step_m" to R.string.agent_field_return_step,
    "swarm.return_heights.max_m" to R.string.agent_field_return_max,
)
