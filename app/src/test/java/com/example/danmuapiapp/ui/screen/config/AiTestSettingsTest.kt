package com.example.danmuapiapp.ui.screen.config

import org.junit.Assert.*
import org.junit.Test

class AiTestSettingsTest {
    @Test fun unsavedDecisionSettingsAreScopedToTheProbe() {
        val original = AiTestSettings(listOf("openai", "systemone", "jev", "gemini-decision"), "openai", "", "")
        for (protocol in original.protocols) {
            val payload = original.copy(provider = protocol, baseUrl = " https://example.org/v1 ", model = " group/test ")
                .payload(" dummy ")
            assertEquals(protocol, payload.getString("aiProvider"))
            assertEquals("https://example.org/v1", payload.getString("aiBaseUrl"))
            assertEquals("group/test", payload.getString("aiModel"))
            assertEquals("dummy", payload.getString("aiApiKey"))
        }
        assertEquals("openai", original.provider)
        assertEquals(2, original.payload("dummy").length())
    }

    @Test fun legacyCoreWithNoProviderOnlyReceivesTheKey() {
        val payload = AiTestSettings(emptyList(), "openai", " ", "").payload("dummy")
        assertEquals(setOf("aiApiKey"), payload.keys().asSequence().toSet())
    }
}
