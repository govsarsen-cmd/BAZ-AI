package com.bazassistant.app.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderModelsTest {
    @Test
    fun cloudflareModelChoicesExcludeDeprecatedAndPaidOnlyKimiModel() {
        assertFalse(AiProvider.CLOUDFLARE.models.contains("@cf/moonshotai/kimi-k2.6"))
        assertTrue(AiProvider.CLOUDFLARE.models.contains("@cf/zai-org/glm-4.7-flash"))
        assertTrue(AiProvider.CLOUDFLARE.models.contains("@cf/google/gemma-4-26b-a4b-it"))
    }
}
