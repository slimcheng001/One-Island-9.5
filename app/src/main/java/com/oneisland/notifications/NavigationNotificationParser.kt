package com.oneisland.notifications

import com.oneisland.core.tasks.BrandResolver
import java.util.Locale

/**
 * Extracts only navigation information that is actually present in notification
 * text. Many navigation apps render directions in custom RemoteViews that are
 * not visible to NotificationListenerService; in that case the event still
 * carries the visible title/body without inventing a turn or destination.
 */
object NavigationNotificationParser {
    data class Parsed(
        val instruction: String?,
        val distance: String?,
        val eta: String?,
        val destination: String?
    ) {
        val hasDetails: Boolean
            get() = !instruction.isNullOrBlank() || !distance.isNullOrBlank() ||
                !eta.isNullOrBlank() || !destination.isNullOrBlank()
    }

    private val categoryNavigation = setOf("navigation", "nav")

    private val chineseInstruction = Regex(
        "左转|右转|直行|掉头|靠左|靠右|靠中间|稍向左|稍向右|左前方|右前方|" +
            "进入|驶入|驶出|上高速|下高速|出高速|环岛|匝道|前方|继续直行|继续行驶|变道|汇入|出口"
    )
    private val englishInstruction = Regex(
        "(?i)\\b(?:turn\\s+(?:left|right)|keep\\s+(?:left|right)|continue(?:\\s+straight)?|" +
            "go\\s+straight|straight\\s+ahead|merge|take\\s+(?:the\\s+)?(?:next\\s+)?exit|" +
            "exit\\s+(?:at|onto)|roundabout|u-?turn|slight\\s+(?:left|right)|bear\\s+(?:left|right)|" +
            "head\\s+(?:north|south|east|west)|onto|stay\\s+on|use\\s+(?:the\\s+)?(?:left|right)\\s+lane)\\b"
    )
    /** Words that are navigation-only enough to classify an unknown package as navigation. */
    private val strongChineseInstruction = Regex(
        "左转|右转|直行|掉头|靠左|靠右|靠中间|稍向左|稍向右|左前方|右前方|环岛|匝道|" +
            "上高速|下高速|出高速|变道|汇入|(?:前方|继续)[^\\n]{0,12}(?:米|公里|km|左转|右转|直行)"
    )
    private val strongEnglishInstruction = Regex(
        "(?i)\\b(?:turn\\s+(?:left|right)|keep\\s+(?:left|right)|go\\s+straight|straight\\s+ahead|" +
            "continue\\s+straight|merge|take\\s+(?:the\\s+)?(?:next\\s+)?exit|exit\\s+(?:at|onto)|" +
            "roundabout|u-?turn|slight\\s+(?:left|right)|bear\\s+(?:left|right)|" +
            "head\\s+(?:north|south|east|west)|stay\\s+on|use\\s+(?:the\\s+)?(?:left|right)\\s+lane)\\b"
    )

    private val distancePattern = Regex(
        "(?<![\\d.])(\\d+(?:\\.\\d+)?)\\s*" +
            "(km|公里|千米|米|kilometers?|kilometres?|miles?|mi|meters?|metres?|m|" +
            "英尺|feet|ft|码|yards?|yd)(?![A-Za-z])",
        RegexOption.IGNORE_CASE
    )

    private val clockEtaPattern = Regex(
        "(?i)(?:预计|到达时间|到达|eta|arrival|arrive(?:\\s+at)?|arriving\\s+at)" +
            "\\s*[:：]?\\s*(?:约|大约|at|around)?\\s*(\\d{1,2}[:：]\\d{2}\\s*(?:am|pm)?)"
    )
    private val durationEtaPattern = Regex(
        "(?i)(?:预计到达|到达还需|剩余时间|还需|剩余|约需|eta|arrival\\s+in|arrive\\s+in|remaining)" +
            "\\s*[:：]?\\s*(\\d+\\s*(?:小时|分钟|h|hr|hrs|hour|hours|min|mins|minute|minutes)" +
            "(?:\\s*\\d+\\s*(?:分钟|min|mins|minutes))?)"
    )
    private val arrivalDurationPattern = Regex(
        "(?i)(\\d+\\s*(?:分钟|min|mins|minute|minutes))\\s*(?:后到达|到达|to\\s+destination)"
    )
    /** Google Maps' documented subText shape: "13 min · 4.6 mi · 11:55 ETA". */
    private val suffixClockEtaPattern = Regex(
        "(?i)(\\d{1,2}[:：]\\d{2}\\s*(?:am|pm)?)\\s*ETA\\b"
    )

    private val chineseDestination = Regex(
        "(?:目的地|前往|去往|导航到|导航至|终点|导航目的地)\\s*[:：]?\\s*([^\\n•·|,，;；。]{2,40})"
    )
    private val englishDestination = Regex(
        "(?i)(?:destination|heading\\s+to|navigating\\s+to|navigation\\s+to|route\\s+to|driving\\s+to)" +
            "\\s*[:：]?\\s*([^\\n•·|,;。]{2,40})"
    )

    private val chineseKeywords = listOf(
        "导航", "路线", "前方", "左转", "右转", "直行", "掉头", "靠左", "靠右", "匝道",
        "环岛", "出口", "剩余", "公里", "预计到达", "目的地", "前往"
    )
    private val englishKeywords = Regex(
        "(?i)\\b(?:navigation|navigating|route|destination|turn\\s+(?:left|right)|" +
            "keep\\s+(?:left|right)|go\\s+straight|continue\\s+straight|merge|exit|roundabout|" +
            "u-?turn|eta|arriv(?:e|ing|al)|remaining|miles?|kilometers?|km)\\b"
    )
    private val explicitNavigationWord = Regex("(?i)导航|\\bnavigation\\b|\\bnavigating\\b")

    fun parse(snapshot: NotificationSnapshot): Parsed? {
        val full = snapshot.analysisText
        if (full.isBlank()) return null
        val knownSource = BrandResolver.isNavigationSource(snapshot.packageName, snapshot.sourceLabel)
        val categoryIsNavigation = snapshot.category?.lowercase(Locale.ROOT) in categoryNavigation
        val segments = full.split(Regex("[\\n•·|]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val matchedInstruction = segments.firstOrNull {
            chineseInstruction.containsMatchIn(it) || englishInstruction.containsMatchIn(it)
        }?.take(160)
        // Google Maps puts the next-turn distance in EXTRA_TITLE and the road /
        // instruction in EXTRA_TEXT ("High St towards Blah"). When the title is a
        // pure distance, the visible text is the instruction even without a word
        // like "turn" or "onto".
        val title = snapshot.title.trim()
        val titleIsDistance = title.isNotEmpty() && distancePattern.matchEntire(title) != null
        val fallbackInstruction = if (knownSource && titleIsDistance && snapshot.text.isNotBlank()) {
            snapshot.text.trim().take(160)
        } else {
            null
        }
        val instruction = matchedInstruction ?: fallbackInstruction
        val strongInstruction = segments.any {
            strongChineseInstruction.containsMatchIn(it) || strongEnglishInstruction.containsMatchIn(it)
        }
        val distance = distancePattern.find(full)?.value?.trim()?.takeIf { it.isNotEmpty() }
        val eta = findEta(full)
        val destination = findDestination(full)

        val hasKeyword = chineseKeywords.any(full::contains) || englishKeywords.containsMatchIn(full)
        val knownContext = knownSource && (snapshot.isOngoing || categoryIsNavigation || hasKeyword)
        val explicitContext = categoryIsNavigation || explicitNavigationWord.containsMatchIn(full)
        // Unknown packages need an unambiguous turn/route instruction; words like
        // "进入" or "前方" alone are common in marketing and must stay general.
        val instructionContext = strongInstruction || (knownSource && instruction != null)
        if (!knownContext && !explicitContext && !instructionContext) return null

        return Parsed(
            instruction = instruction,
            distance = distance,
            eta = eta,
            destination = destination
        )
    }

    private fun findEta(full: String): String? {
        clockEtaPattern.find(full)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        suffixClockEtaPattern.find(full)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        durationEtaPattern.find(full)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        arrivalDurationPattern.find(full)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }

    private fun findDestination(full: String): String? {
        val chinese = chineseDestination.find(full)?.groupValues?.getOrNull(1)?.trim()
        if (!chinese.isNullOrEmpty()) return chinese.trimEnd('。', '.', ' ', ',', '，')
        val english = englishDestination.find(full)?.groupValues?.getOrNull(1)?.trim()
        if (!english.isNullOrEmpty()) return english.trimEnd('。', '.', ' ', ',', '，')
        return null
    }
}
