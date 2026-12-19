package com.bazassistant.app.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfMonitorTest {
    @Test fun calculatesP50AndP95UsingNearestRank() {
        val values = listOf(10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 90.0, 100.0)
        assertEquals(50.0, PerfMonitor.percentile(values, 0.50), 0.001)
        assertEquals(100.0, PerfMonitor.percentile(values, 0.95), 0.001)
    }

    @Test fun emptyPercentileIsZero() {
        assertEquals(0.0, PerfMonitor.percentile(emptyList(), 0.95), 0.001)
    }

    @Test fun csvContainsOnlyTimingMetadataAndNoTranscriptOrAudio() {
        val csv = PerfMonitor.formatCsv(
            listOf(
                PerfMonitor.CsvRecord("local", mapOf("asr_done" to 123.456, "action_done" to 130.0)),
                PerfMonitor.CsvRecord("cloud", mapOf("ai_request" to 140.0, "ai_first_token" to 420.0))
            ),
            "0.1.0", "GigaAM-v4 CTC INT8"
        )
        val lines = csv.trim().lines()
        assertTrue(lines.first().startsWith("route,app_version,asr_model,"))
        assertTrue(lines[1].startsWith("local,"))
        assertTrue(lines[2].startsWith("cloud,"))
        assertTrue(csv.contains("123.456"))
        assertTrue(csv.contains("GigaAM-v4 CTC INT8"))
        assertTrue(!csv.contains("transcript", ignoreCase = true))
        assertTrue(!csv.contains("audio_data", ignoreCase = true))
        assertTrue(!csv.contains("recognized text", ignoreCase = true))
    }
}
