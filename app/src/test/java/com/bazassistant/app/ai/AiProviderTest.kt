package com.bazassistant.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderTest {
    @Test
    fun cloudflareOffersCurrentModelsAndNotDeprecatedKimi() {
        assertTrue("@cf/zai-org/glm-4.7-flash" in AiProvider.CLOUDFLARE.models)
        assertTrue("@cf/google/gemma-4-26b-a4b-it" in AiProvider.CLOUDFLARE.models)
        assertFalse("@cf/moonshotai/kimi-k2.6" in AiProvider.CLOUDFLARE.models)
    }

    @Test
    fun defaultModelExistsInEachProviderModelList() {
        AiProvider.values().forEach { provider ->
            assertTrue(
                "${provider.displayName} default model is missing from its model list",
                provider.defaultModel in provider.models
            )
        }
    }
}
