package com.oneisland.notifications

/**
 * Android-free snapshot of the visible notification fields. Keeping extraction
 * separate from parsing lets all classification rules run in JVM unit tests.
 */
data class NotificationSnapshot(
    val packageName: String,
    val key: String,
    val postTimeMillis: Long,
    val title: String = "",
    val text: String = "",
    val bigText: String = "",
    val subText: String = "",
    val summaryText: String = "",
    val infoText: String = "",
    val tickerText: String = "",
    val textLines: List<String> = emptyList(),
    val isGroupSummary: Boolean = false,
    val isOngoing: Boolean = false,
    val category: String? = null,
    val hasMediaSession: Boolean = false,
    val sourceLabel: String = ""
) {
    /** Expanded content with duplicate/overlapping representations collapsed. */
    val contentLines: List<String>
        get() {
            val primary = if (bigText.isNotBlank()) bigText else text
            val raw = buildList {
                if (primary.isNotBlank()) add(primary)
                if (text.isNotBlank() && !primary.contains(text.trim())) add(text)
                if (bigText.isNotBlank() && primary != bigText && !text.contains(bigText.trim())) add(bigText)
                if (subText.isNotBlank()) add(subText)
                if (summaryText.isNotBlank()) add(summaryText)
                if (infoText.isNotBlank()) add(infoText)
                if (tickerText.isNotBlank()) add(tickerText)
                addAll(textLines)
            }
            return raw.asSequence()
                .flatMap { it.lineSequence() }
                .map { clean(it) }
                .filter { it.isNotEmpty() && it != clean(title) }
                .distinct()
                .toList()
        }

    val contentText: String get() = contentLines.joinToString("\n")

    /** Title + content, used only for parsing signals and codes. */
    val analysisText: String
        get() = buildList {
            if (title.isNotBlank()) add(clean(title))
            addAll(contentLines)
        }.joinToString("\n")

    private fun clean(value: String): String =
        value.replace('\u00A0', ' ').replace('\u202F', ' ').trim()
}
