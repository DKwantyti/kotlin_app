package com.university.messenger.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ServerUrlTest {
    @Test
    fun normalizesDebugAndHostedAddresses() {
        assertEquals("http://10.0.2.2:8080", normalizeServerUrl(" http://10.0.2.2:8080/ ", allowHttp = true))
        assertEquals("https://example.test/api", normalizeServerUrl("HTTPS://EXAMPLE.test:443/api/", allowHttp = false))
    }

    @Test
    fun rejectsInvalidOrDisallowedAddresses() {
        for (address in listOf("10.0.2.2:8080", "https://example.test:0", "https://example.test:65536",
            "https://name:secret@example.test", "https://example.test/?q=test", "https://example.test/#fragment")) {
            assertNull(normalizeServerUrl(address, allowHttp = true), address)
        }
        assertNull(normalizeServerUrl("http://10.0.2.2:8080", allowHttp = false))
    }
}
