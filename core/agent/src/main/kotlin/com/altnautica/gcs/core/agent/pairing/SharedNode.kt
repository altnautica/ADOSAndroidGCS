package com.altnautica.gcs.core.agent.pairing

import com.altnautica.gcs.core.agent.http.AgentJson
import kotlinx.serialization.Serializable
import java.util.Base64

/**
 * A node shared from another ground control station by a link
 * `<origin>/pair#import=<base64url(JSON)>`. It carries the node's access key, so
 * it travels only in the URL fragment and is never logged.
 */
@Serializable
data class SharedNode(
    val v: Int,
    val name: String? = null,
    val deviceId: String,
    /** LAN base such as `http://192.168.1.50:8080`. */
    val host: String? = null,
    /** HTTPS base on the operator's tailnet, such as `https://drone-1.example-tailnet.ts.net`. */
    val tailnetUrl: String? = null,
    val apiKey: String,
) {
    override fun toString(): String = "SharedNode(v=$v, name=$name, deviceId=$deviceId, host=$host, tailnetUrl=$tailnetUrl)"

    companion object {
        const val VERSION = 1
        private const val IMPORT_KEY = "import"

        /** The `import` value of a URL fragment such as `import=eyJ2Ijox...`; null when absent. */
        fun payloadFromFragment(fragment: String?): String? =
            fragment?.split('&')
                ?.firstOrNull { it.substringBefore('=') == IMPORT_KEY }
                ?.substringAfter('=', "")
                ?.takeIf { it.isNotBlank() }

        /**
         * Decodes an `import` payload (base64url, padding optional). Null when it is not
         * valid base64url JSON of a version this app reads, or lacks a device id, a key,
         * or any address.
         */
        fun decode(payload: String): SharedNode? {
            val bytes = runCatching { Base64.getUrlDecoder().decode(payload.trim().trimEnd('=')) }.getOrNull() ?: return null
            val node = runCatching { AgentJson.json.decodeFromString(serializer(), bytes.decodeToString()) }.getOrNull() ?: return null
            if (node.v != VERSION || node.deviceId.isBlank() || node.apiKey.isBlank()) return null
            if (node.host.isNullOrBlank() && node.tailnetUrl.isNullOrBlank()) return null
            if (node.tailnetUrl != null && !node.tailnetUrl.startsWith("https://")) return null
            return node
        }
    }
}
