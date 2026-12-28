package com.altnautica.gcs.radio.rx.auxlanes

/** The vectors the agent's encoders produced (`ground-vectors/aux-lane.txt`). */
internal object GroundVectors {
    private fun lines() = checkNotNull(javaClass.classLoader!!.getResource("ground-vectors/aux-lane.txt")).readText().lines()

    fun load(): Map<String, ByteArray> =
        lines().filter { it.startsWith("VECTOR ") }.associate { line -> line.split(' ').let { it[1] to hex(it[2]) } }

    /** The JSON body of the sealed relay secret made from the `offer_*` vectors. */
    fun offerJson(): String = lines().single { it.startsWith("OFFERJSON ") }.substringAfter(' ')

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
