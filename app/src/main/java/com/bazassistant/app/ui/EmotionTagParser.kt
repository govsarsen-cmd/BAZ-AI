package com.bazassistant.app.ui

/**
 * Incremental parser for emotion markers embedded in SSE text deltas.
 *
 * Only lowercase ASCII tags of 1..10 characters are treated as markers.
 * Known tags become Effect events; unknown well-formed tags are discarded.
 * Other bracketed text is preserved verbatim.
 */
class EmotionTagParser(
    private val maxPendingChars: Int = 12
) {
    sealed interface Event {
        data class Text(val value: String) : Event
        data class Effect(val tag: String) : Event
    }

    companion object {
        val ALLOWED_TAGS: Set<String> = setOf(
            "laugh", "chuckle", "sigh", "hmm", "gasp", "snort"
        )
    }

    private val pending = StringBuilder()
    private val text = StringBuilder()
    var unknownTagCount: Int = 0
        private set

    /** Feed one arbitrary SSE content fragment. */
    @Synchronized
    fun feed(fragment: String): List<Event> {
        val events = mutableListOf<Event>()
        fragment.forEach { char ->
            if (pending.isEmpty()) {
                if (char == '[') {
                    pending.append(char)
                } else {
                    text.append(char)
                }
                return@forEach
            }

            when {
                char == '[' -> {
                    // A nested opening bracket means the previous candidate was ordinary text.
                    text.append(pending)
                    pending.setLength(0)
                    pending.append('[')
                }
                char == ']' -> {
                    pending.append(char)
                    val candidate = pending.substring(1, pending.length - 1)
                    if (candidate.matches(Regex("[a-z]{1,10}"))) {
                        if (candidate in ALLOWED_TAGS) {
                            flushText(events)
                            events += Event.Effect(candidate)
                        } else {
                            unknownTagCount++
                        }
                    } else {
                        text.append(pending)
                    }
                    pending.setLength(0)
                }
                else -> {
                    pending.append(char)
                    if (pending.length - 1 > maxPendingChars) {
                        text.append(pending)
                        pending.setLength(0)
                    }
                }
            }
        }
        flushText(events)
        return events
    }

    /** Flush an unfinished marker as literal text at end of stream. */
    @Synchronized
    fun finish(): List<Event> {
        if (pending.isNotEmpty()) {
            text.append(pending)
            pending.setLength(0)
        }
        val events = mutableListOf<Event>()
        flushText(events)
        return events
    }

    private fun flushText(events: MutableList<Event>) {
        if (text.isNotEmpty()) {
            events += Event.Text(text.toString())
            text.setLength(0)
        }
    }
}
