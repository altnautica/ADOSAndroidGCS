package com.altnautica.gcs.feature.cockpit.band

import com.altnautica.gcs.core.agent.model.api.BatteryHealth
import kotlinx.serialization.json.Json

/** A `GET /api/v1/battery` body in the agent's full wire shape. */
internal object BatteryHealthFixture {
    private val json = Json { ignoreUnknownKeys = true }

    /** One pack whose time-to-reserve projection is [state] with [etaS] seconds. */
    fun pack(state: String, etaS: Long? = null, remainingPct: Int? = null): String =
        """{"id":0,"source":"mavlink","stale":false,"cells_plausible":true,"cell_voltages_v":[],""" +
            """"remaining_pct":${remainingPct ?: "null"},""" +
            """"prediction":{"state":"$state","eta_s":${etaS ?: "null"}},"anomalies":[],"history":[]}"""

    fun health(
        enabled: Boolean = true,
        stale: Boolean = false,
        reservePercent: Int = 22,
        updatedAtMs: Long = 0,
        packs: List<String> = emptyList(),
    ): BatteryHealth = json.decodeFromString(
        BatteryHealth.serializer(),
        """{"enabled":$enabled,"stale":$stale,"updated_at_ms":$updatedAtMs,""" +
            """"thresholds":{"enabled":$enabled,"low_cell_mv":3500,"critical_cell_mv":3300,""" +
            """"cell_divergence_mv":100,"voltage_drop_mv_per_s":500,"temp_spike_dc_per_s":20,""" +
            """"predictive_window_s":30,"reserve_percent":$reservePercent},""" +
            """"packs":[${packs.joinToString(",")}]}""",
    )
}
