package com.bazassistant.app.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiGroundingMetadataParserTest {
    @Test
    fun readsSearchQueriesFromNestedStreamingDeltaArguments() {
        val delta = JSONObject(
            """
            {
              "type": "google_search_call",
              "arguments": {
                "queries": ["Android release date", "official Android release"]
              }
            }
            """.trimIndent()
        )

        assertEquals(
            listOf("Android release date", "official Android release"),
            GeminiGroundingMetadataParser.queriesFromSearchCallDelta(delta)
        )
    }

    @Test
    fun ignoresIncorrectTopLevelQueryShape() {
        val delta = JSONObject(
            """{"type":"google_search_call","queries":["not the documented shape"]}"""
        )

        assertTrue(GeminiGroundingMetadataParser.queriesFromSearchCallDelta(delta).isEmpty())
    }

    @Test
    fun parsesSearchResultSourcesCitationsQueriesAndSuggestions() {
        val interaction = JSONObject(
            """
            {
              "steps": [
                {
                  "type": "google_search_call",
                  "arguments": {
                    "queries": ["latest Android version", "Android official release"]
                  }
                },
                {
                  "type": "google_search_result",
                  "result": [
                    {
                      "url": "https://developer.android.com/about/versions",
                      "title": "Android versions",
                      "snippet": "Official Android releases"
                    }
                  ],
                  "search_suggestions": "<div>Search suggestions</div>"
                },
                {
                  "type": "model_output",
                  "content": [
                    {
                      "type": "text",
                      "annotations": [
                        {
                          "type": "url_citation",
                          "url": "https://source.example.org/article",
                          "title": "Grounded citation"
                        },
                        {
                          "type": "url_citation",
                          "url": "https://developer.android.com/about/versions",
                          "title": "Duplicate citation"
                        }
                      ]
                    }
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val metadata = GeminiGroundingMetadataParser.parseInteraction(interaction)

        assertEquals(
            listOf("latest Android version", "Android official release"),
            metadata.searchQueries
        )
        assertEquals(2, metadata.sources.size)
        assertTrue(metadata.sources.any { it.url == "https://developer.android.com/about/versions" })
        assertTrue(metadata.sources.any { it.title == "Grounded citation" })
        assertEquals("<div>Search suggestions</div>", metadata.searchSuggestionsHtml)
    }

    @Test
    fun filtersUnsafeUrlsAndOversizedSuggestions() {
        val oversizedHtml = "x".repeat(8_001)
        val interaction = JSONObject(
            """
            {
              "steps": [
                {
                  "type": "google_search_result",
                  "result": [
                    {"url": "javascript:alert(1)", "title": "Unsafe"},
                    {"url": "https://safe.example.org/page", "title": "Safe"}
                  ],
                  "search_suggestions": "$oversizedHtml"
                }
              ]
            }
            """.trimIndent()
        )

        val metadata = GeminiGroundingMetadataParser.parseInteraction(interaction)

        assertEquals(listOf("https://safe.example.org/page"), metadata.sources.map { it.url })
        assertFalse(metadata.searchSuggestionsHtml != null)
    }
}
