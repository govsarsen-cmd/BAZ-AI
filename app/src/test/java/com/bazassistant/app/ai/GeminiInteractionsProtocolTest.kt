package com.bazassistant.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiInteractionsProtocolTest {
    @Test
    fun streamingEndpointRequestsServerSentEvents() {
        val url = GeminiInteractionsProtocol.streamingUrl()

        assertEquals("https", url.scheme)
        assertEquals("generativelanguage.googleapis.com", url.host)
        assertEquals("/v1beta/interactions", url.encodedPath)
        assertEquals("sse", url.queryParameter("alt"))
        assertNull(url.queryParameter("key"))
        assertTrue(url.toString().startsWith("https://"))
    }
}
