package com.altnautica.gcs.core.agent.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class SharedNodeTest {

    private fun encode(json: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())

    private val full = """{"v":1,"name":"drone-1","deviceId":"abc123","host":"http://192.168.1.50:8080",""" +
        """"tailnetUrl":"https://drone-1.example-tailnet.ts.net","apiKey":"k0123456789abcdef"}"""

    @Test
    fun `decodes an unpadded base64url payload`() {
        assertEquals(
            SharedNode(
                v = 1,
                name = "drone-1",
                deviceId = "abc123",
                host = "http://192.168.1.50:8080",
                tailnetUrl = "https://drone-1.example-tailnet.ts.net",
                apiKey = "k0123456789abcdef",
            ),
            SharedNode.decode(encode(full)),
        )
    }

    @Test
    fun `a tailnet address alone is enough`() {
        val node = SharedNode.decode(encode("""{"v":1,"deviceId":"abc123","tailnetUrl":"https://drone-1.example-tailnet.ts.net","apiKey":"k"}"""))
        assertEquals("https://drone-1.example-tailnet.ts.net", node?.tailnetUrl)
        assertNull(node?.host)
    }

    @Test
    fun `rejects payloads it cannot trust`() {
        assertNull(SharedNode.decode("not base64 !"))
        assertNull(SharedNode.decode(encode("not json")))
        assertNull(SharedNode.decode(encode("""{"v":2,"deviceId":"abc123","host":"http://192.168.1.50:8080","apiKey":"k"}""")))
        assertNull(SharedNode.decode(encode("""{"v":1,"deviceId":"","host":"http://192.168.1.50:8080","apiKey":"k"}""")))
        assertNull(SharedNode.decode(encode("""{"v":1,"deviceId":"abc123","host":"http://192.168.1.50:8080","apiKey":""}""")))
        assertNull(SharedNode.decode(encode("""{"v":1,"deviceId":"abc123","apiKey":"k"}""")))
        assertNull(SharedNode.decode(encode("""{"v":1,"deviceId":"abc123","tailnetUrl":"http://drone-1.example-tailnet.ts.net","apiKey":"k"}""")))
    }

    @Test
    fun `finds the import value in a fragment`() {
        val payload = encode(full)
        assertEquals(payload, SharedNode.payloadFromFragment("import=$payload"))
        assertEquals(payload, SharedNode.payloadFromFragment("x=1&import=$payload"))
        assertNull(SharedNode.payloadFromFragment(null))
        assertNull(SharedNode.payloadFromFragment("import="))
        assertNull(SharedNode.payloadFromFragment("other=1"))
    }

    @Test
    fun `the key never appears in its text form`() {
        assertFalse(SharedNode.decode(encode(full)).toString().contains("k0123456789abcdef"))
    }
}
