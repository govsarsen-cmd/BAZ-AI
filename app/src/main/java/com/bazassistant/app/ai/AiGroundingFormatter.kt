package com.bazassistant.app.ai

import java.net.URLEncoder
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

data class AiGroundingSource(
    val title: String,
    val url: String,
    val snippet: String = ""
)

/** Parsed grounding metadata returned with a completed Gemini Interaction. */
data class AiGroundingMetadata(
    val sources: List<AiGroundingSource> = emptyList(),
    val searchQueries: List<String> = emptyList(),
    val searchSuggestionsHtml: String? = null
)

/** Formats verified Google Search metadata as visible, tappable links in the chat transcript. */
object AiGroundingFormatter {
    /**
     * Google Search suggestions are HTML supplied by a remote service. Keep only a tiny
     * formatting allow-list and Google Search links; never load remote subresources or scripts.
     */
    fun sanitizeSearchSuggestionsHtml(html: String): String? {
        if (html.isBlank() || html.length > MAX_SUGGESTIONS_LENGTH) return null

        var source = html.replace(Regex("""(?is)<!--.*?-->"""), "")
        // Remove active content before parsing so text inside scripts or embedded documents
        // is not displayed as if it were a legitimate suggestion.
        listOf(
            "script", "style", "iframe", "object", "embed", "svg", "math",
            "form", "textarea", "select", "button", "video", "audio",
            "canvas", "template", "noscript"
        ).forEach { tag ->
            source = source.replace(
                Regex("""(?is)<$tag\b[^>]*>.*?</$tag\s*>"""),
                ""
            )
            source = source.replace(
                Regex("""(?is)<$tag\b[^>]*>.*$"""),
                ""
            )
        }

        val tagPattern = Regex("""(?is)<(/?)([a-z][a-z0-9]*)\b([^>]*)>""")
        val hrefPattern = Regex("""(?is)\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
        val allowedTags = setOf("b", "strong", "i", "em", "br", "p", "div", "span", "ul", "ol", "li")
        val output = StringBuilder()
        var cursor = 0
        var safeAnchorOpen = false

        fun appendText(value: String) {
            output.append(value.replace("<", "&lt;").replace(">", "&gt;"))
        }

        for (match in tagPattern.findAll(source)) {
            if (output.length >= MAX_SANITIZED_SUGGESTIONS_LENGTH) break
            appendText(source.substring(cursor, match.range.first))
            cursor = match.range.last + 1

            val closing = match.groupValues[1] == "/"
            val name = match.groupValues[2].lowercase()
            val attributes = match.groupValues[3]

            when {
                name == "a" && closing -> {
                    if (safeAnchorOpen) {
                        output.append("</a>")
                        safeAnchorOpen = false
                    }
                }
                name == "a" -> {
                    val hrefMatch = hrefPattern.find(attributes)
                    val href = hrefMatch?.let { groups ->
                        groups.groupValues.drop(1).firstOrNull(String::isNotEmpty)
                    }?.replace("&amp;", "&")
                    val safeUrl = href?.let(::safeGoogleSearchUrl)
                    if (safeUrl != null && !safeAnchorOpen) {
                        output.append("<a href=\"")
                            .append(safeUrl.replace("&", "&amp;").replace("\"", "&quot;"))
                            .append("\">")
                        safeAnchorOpen = true
                    }
                }
                name in allowedTags && name != "br" -> {
                    output.append(if (closing) "</$name>" else "<$name>")
                }
                name == "br" && !closing -> output.append("<br>")
            }
        }

        if (cursor < source.length && output.length < MAX_SANITIZED_SUGGESTIONS_LENGTH) {
            appendText(source.substring(cursor))
        }
        if (safeAnchorOpen) output.append("</a>")
        return output.toString().take(MAX_SANITIZED_SUGGESTIONS_LENGTH)
            .takeIf { it.isNotBlank() }
    }

    private fun safeGoogleSearchUrl(value: String): String? = try {
        val uri = URI(value.trim())
        val host = uri.host?.lowercase()
        if (uri.scheme.equals("https", ignoreCase = true) &&
            (host == "google.com" || host == "www.google.com") &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null &&
            uri.path == "/search"
        ) value.trim() else null
    } catch (_: Exception) {
        null
    }

    private const val MAX_SUGGESTIONS_LENGTH = 8_000
    private const val MAX_SANITIZED_SUGGESTIONS_LENGTH = 12_000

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

    /**
     * Plain-text equivalent for voice-assistant screens that do not render Markdown.
     * URLs are retained as visible links; callers can enable platform link handling.
     */
    fun appendToAnswerPlainText(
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
                append("\n\nПоисковые запросы Google:")
                safeQueries.forEach { query ->
                    val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                    append("\n• ")
                    append(query)
                    append(" — https://www.google.com/search?q=")
                    append(encoded)
                }
            }
            if (safeSources.isNotEmpty()) {
                append("\n\nИсточники:")
                safeSources.forEach { source ->
                    val title = source.title.ifBlank { source.url }
                        .replace('\n', ' ').replace('\r', ' ').take(180)
                    append("\n• ")
                    append(title)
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

/**
 * Parses the completed Interactions API resource. Streaming completion events carry
 * usage and status, but not the assembled steps; retrieve these from the stored resource.
 */
object GeminiGroundingMetadataParser {
    fun queriesFromSearchCallDelta(delta: JSONObject?): List<String> {
        val arguments = delta?.optJSONObject("arguments") ?: return emptyList()
        return extractQueries(arguments)
    }

    fun parseInteraction(interaction: JSONObject): AiGroundingMetadata {
        val sources = linkedMapOf<String, AiGroundingSource>()
        val queries = linkedSetOf<String>()
        var suggestions: String? = null
        val steps = interaction.optJSONArray("steps") ?: JSONArray()

        for (index in 0 until steps.length()) {
            val step = steps.optJSONObject(index) ?: continue
            when (step.optString("type")) {
                "google_search_call" -> {
                    extractQueries(step.optJSONObject("arguments")).forEach(queries::add)
                }
                "google_search_result" -> {
                    val results = step.optJSONArray("result")
                    if (results != null) {
                        for (resultIndex in 0 until results.length()) {
                            val result = results.optJSONObject(resultIndex) ?: continue
                            val url = result.optString("url").trim()
                            if (isWebUrl(url)) {
                                val title = result.optString("title").ifBlank { url }
                                val snippet = result.optString("snippet")
                                sources[url] = AiGroundingSource(title, url, snippet)
                            }
                            if (suggestions.isNullOrBlank()) {
                                val html = result.optString("search_suggestions")
                                if (html.isNotBlank() && html.length <= MAX_SUGGESTIONS_LENGTH) {
                                    suggestions = html
                                }
                            }
                        }
                    }
                    if (suggestions.isNullOrBlank()) {
                        val html = step.optString("search_suggestions")
                        if (html.isNotBlank() && html.length <= MAX_SUGGESTIONS_LENGTH) {
                            suggestions = html
                        }
                    }
                }
                "model_output" -> {
                    val content = step.optJSONArray("content") ?: continue
                    for (contentIndex in 0 until content.length()) {
                        val block = content.optJSONObject(contentIndex) ?: continue
                        val annotations = block.optJSONArray("annotations") ?: continue
                        for (annotationIndex in 0 until annotations.length()) {
                            val annotation = annotations.optJSONObject(annotationIndex) ?: continue
                            if (annotation.optString("type") != "url_citation") continue
                            val url = annotation.optString("url").trim()
                            if (!isWebUrl(url)) continue
                            val title = annotation.optString("title").ifBlank { url }
                            sources[url] = AiGroundingSource(title, url)
                        }
                    }
                }
            }
        }

        return AiGroundingMetadata(
            sources = sources.values.take(8),
            searchQueries = queries.map { it.trim().take(200) }.filter(String::isNotEmpty).take(4),
            searchSuggestionsHtml = suggestions
        )
    }

    private fun extractQueries(arguments: JSONObject?): List<String> {
        if (arguments == null) return emptyList()
        val queries = linkedSetOf<String>()
        val array = arguments.optJSONArray("queries")
        if (array != null) {
            for (index in 0 until array.length()) {
                array.optString(index).trim()
                    .takeIf { it.isNotEmpty() }?.let(queries::add)
            }
        }
        arguments.optString("query").trim()
            .takeIf { it.isNotEmpty() }?.let(queries::add)
        return queries.toList()
    }

    private fun isWebUrl(value: String): Boolean = try {
        val uri = URI(value.trim())
        (uri.scheme.equals("https", ignoreCase = true) ||
            uri.scheme.equals("http", ignoreCase = true)) && !uri.host.isNullOrBlank()
    } catch (_: Exception) {
        false
    }

    private const val MAX_SUGGESTIONS_LENGTH = 8_000
}

