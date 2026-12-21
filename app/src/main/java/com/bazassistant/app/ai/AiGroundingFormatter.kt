package com.bazassistant.app.ai

import java.net.URLEncoder
import java.net.URI

data class AiGroundingSource(
    val title: String,
    val url: String,
    val snippet: String = ""
)

data class AiGroundingMetadata(
    val sources: List<AiGroundingSource>,
    val searchQueries: List<String>,
    val searchSuggestionsHtml: String? = null
)

/** Formats verified Google Search metadata as visible, tappable links in the chat transcript. */
object AiGroundingFormatter {
    fun appendToAnswer(
        answer: String,
        sources: List<AiGroundingSource>,
        searchQueries: List<String>
    ): String {
        val safeSources = sources
            .filter { isWebUrl(it.url) }
            .distinctBy { it.url }
            .take(8)
        val safeQueries = searchQueries
            .map { it.replace('\n', ' ').replace('\r', ' ').trim().take(200) }
            .filter(String::isNotEmpty)
            .distinct()
            .take(4)

        if (safeSources.isEmpty() && safeQueries.isEmpty()) return answer.trim()

        return buildString {
            append(answer.trim())
            if (safeQueries.isNotEmpty()) {
                append("\n\n**Поисковые запросы Google:**")
                safeQueries.forEach { query ->
                    val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                    append("\n- ")
                    append(query)
                    append(" — https://www.google.com/search?q=")
                    append(encoded)
                }
            }
            if (safeSources.isNotEmpty()) {
                append("\n\n**Источники:**")
                safeSources.forEach { source ->
                    append("\n- ")
                    append(source.title.ifBlank { source.url }.replace('\n', ' ').replace('\r', ' ').replace("*", "").take(180))
                    append(" — ")
                    append(source.url)
                }
            }
        }.trim()
    }

    private fun isWebUrl(value: String): Boolean = try {
        val uri = URI(value.trim())
        (uri.scheme.equals("https", ignoreCase = true) ||
            uri.scheme.equals("http", ignoreCase = true)) && !uri.host.isNullOrBlank()
    } catch (_: Exception) {
        false
    }
}
