package com.bazassistant.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BazModelInstallValidationTest {
    @Test
    fun modelSizeLimitsAreInclusiveAtBothEnds() {
        assertFalse(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.MODEL_MIN_BYTES - 1,
            BazModelInstallValidation.MODEL_MIN_BYTES,
            BazModelInstallValidation.MODEL_MAX_BYTES
        ))
        assertTrue(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.MODEL_MIN_BYTES,
            BazModelInstallValidation.MODEL_MIN_BYTES,
            BazModelInstallValidation.MODEL_MAX_BYTES
        ))
        assertTrue(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.MODEL_MAX_BYTES,
            BazModelInstallValidation.MODEL_MIN_BYTES,
            BazModelInstallValidation.MODEL_MAX_BYTES
        ))
        assertFalse(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.MODEL_MAX_BYTES + 1,
            BazModelInstallValidation.MODEL_MIN_BYTES,
            BazModelInstallValidation.MODEL_MAX_BYTES
        ))
    }

    @Test
    fun tokenAndVadRangesMatchTheInstallerLimits() {
        assertTrue(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.TOKENS_MIN_BYTES,
            BazModelInstallValidation.TOKENS_MIN_BYTES,
            BazModelInstallValidation.TOKENS_MAX_BYTES
        ))
        assertTrue(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.TOKENS_MAX_BYTES,
            BazModelInstallValidation.TOKENS_MIN_BYTES,
            BazModelInstallValidation.TOKENS_MAX_BYTES
        ))
        assertTrue(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.VAD_MIN_BYTES,
            BazModelInstallValidation.VAD_MIN_BYTES,
            BazModelInstallValidation.VAD_MAX_BYTES
        ))
        assertTrue(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.VAD_MAX_BYTES,
            BazModelInstallValidation.VAD_MIN_BYTES,
            BazModelInstallValidation.VAD_MAX_BYTES
        ))
        assertFalse(BazModelInstallValidation.isValidSize(
            BazModelInstallValidation.VAD_MAX_BYTES + 1,
            BazModelInstallValidation.VAD_MIN_BYTES,
            BazModelInstallValidation.VAD_MAX_BYTES
        ))
    }
}
