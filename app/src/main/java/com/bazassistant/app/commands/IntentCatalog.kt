package com.bazassistant.app.commands

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

data class IntentDefinition(
    val id: String,
    val handler: String,
    val patterns: List<String>,
    val enabled: Boolean = true
)

data class IntentMatch(
    val definition: IntentDefinition,
    val slots: Map<String, String>,
    val normalizedText: String,
    val specificity: Int = 0
)

fun interface LocalCommandHandler {
    fun handle(match: IntentMatch): CommandOutcome
}

/**
 * Data-driven intent catalogue. Add a JSON definition and register its handler;
 * the microphone/ASR voice loop does not need to know about individual commands.
 */
class IntentCatalog private constructor(private val definitions: List<IntentDefinition>) {
    fun match(rawText: String): IntentMatch? {
        val text = normalize(rawText)
        return definitions.asSequence()
            .filter { it.enabled }
            .flatMap { definition -> definition.patterns.asSequence().map { definition to it } }
            .mapNotNull { (definition, pattern) -> matchPattern(definition, pattern, text) }
            .sortedByDescending { candidate -> candidate.specificity }
            .firstOrNull()
    }

    private fun matchPattern(definition: IntentDefinition, rawPattern: String, text: String): IntentMatch? {
        val pattern = normalize(rawPattern)
        val slotRegex = Regex("\\{([a-zA-Z0-9_]+)\\}")
        val slotNames = mutableListOf<String>()
        val regex = StringBuilder("^")
        var cursor = 0

        slotRegex.findAll(pattern).forEach { slot ->
            regex.append(Regex.escape(pattern.substring(cursor, slot.range.first)))
            regex.append("(.+?)")
            slotNames += slot.groupValues[1]
            cursor = slot.range.last + 1
        }
        regex.append(Regex.escape(pattern.substring(cursor)))
        regex.append(36.toChar())

        val match = Regex(regex.toString()).matchEntire(text) ?: return null
        val slots = slotNames.mapIndexed { index, name ->
            name to match.groupValues[index + 1].trim()
        }.toMap()
        if (slots.values.any { it.isBlank() }) return null

        val specificity = pattern.replace(slotRegex, "").length
        return IntentMatch(definition, slots, text, specificity)
    }

    companion object {
        fun fromAssets(context: Context, assetPath: String = "commands/intent_catalog.json"): IntentCatalog {
            val json = context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val array = JSONArray(json)
            val definitions = (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val patternsJson = item.optJSONArray("patterns") ?: JSONArray()
                val patterns = (0 until patternsJson.length()).map { patternsJson.optString(it) }
                    .filter { it.isNotBlank() }
                val id = item.optString("id").trim()
                val handler = item.optString("handler").trim()
                if (id.isBlank() || handler.isBlank() || patterns.isEmpty()) null
                else IntentDefinition(id, handler, patterns, item.optBoolean("enabled", true))
            }
            return IntentCatalog(definitions)
        }

        private fun normalize(raw: String): String =
            Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT)
                .replace('ё', 'е')
                .replace(Regex("[^\\p{L}\\p{N}{}+*/%().,\\-\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
    }

    private fun normalize(raw: String): String = Companion.normalize(raw)
}

class CommandHandlerRegistry {
    private val handlers = linkedMapOf<String, LocalCommandHandler>()

    fun register(key: String, handler: LocalCommandHandler) {
        require(key.isNotBlank()) { "Handler key must not be blank" }
        handlers[key] = handler
    }

    fun dispatch(catalog: IntentCatalog, text: String): CommandOutcome? {
        val match = catalog.match(text) ?: return null
        return handlers[match.definition.handler]?.handle(match)
    }

    fun registeredHandlers(): Set<String> = handlers.keys.toSet()
}
