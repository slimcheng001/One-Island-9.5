package com.oneisland.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSnapshotTest {
    private fun snapshot(
        title: String = "Title",
        text: String = "",
        bigText: String = "",
        subText: String = "",
        summaryText: String = "",
        infoText: String = "",
        ticker: String = "",
        lines: List<String> = emptyList()
    ) = NotificationSnapshot(
        packageName = "com.example.app",
        key = "key",
        postTimeMillis = 1_000L,
        title = title,
        text = text,
        bigText = bigText,
        subText = subText,
        summaryText = summaryText,
        infoText = infoText,
        tickerText = ticker,
        textLines = lines
    )

    @Test
    fun bigTextReplacesContainedShortText() {
        val value = snapshot(text = "Hello", bigText = "Hello\nSecond line")
        assertEquals(listOf("Hello", "Second line"), value.contentLines)
    }

    @Test
    fun textAndBigTextAreBothKeptWhenTheyDiffer() {
        val value = snapshot(text = "Short", bigText = "A much longer expanded body")
        assertEquals(listOf("A much longer expanded body", "Short"), value.contentLines)
    }

    @Test
    fun titleDuplicateIsNotRepeatedInBody() {
        val value = snapshot(title = "Alice", text = "Alice", bigText = "Alice\nHello there")
        assertEquals(listOf("Hello there"), value.contentLines)
        assertFalse(value.contentText.contains("Alice\nAlice"))
    }

    @Test
    fun additionalFieldsAreIncluded() {
        val value = snapshot(
            text = "Body",
            subText = "Sub",
            summaryText = "Summary",
            infoText = "Info",
            ticker = "Ticker",
            lines = listOf("Line 1", "Line 2")
        )
        assertEquals(
            listOf("Body", "Sub", "Summary", "Info", "Ticker", "Line 1", "Line 2"),
            value.contentLines
        )
    }

    @Test
    fun testLinesAndRepeatedValuesAreDeduplicated() {
        val value = snapshot(text = "Hello", bigText = "Hello", subText = "Sub", lines = listOf("Sub", "Line"))
        assertEquals(listOf("Hello", "Sub", "Line"), value.contentLines)
    }

    @Test
    fun tickerIsUsedWhenPrimaryBodyIsMissing() {
        val value = snapshot(title = "Title", ticker = "Ticker only")
        assertEquals(listOf("Ticker only"), value.contentLines)
        assertTrue(value.analysisText.startsWith("Title\n"))
    }

    @Test
    fun emptyTitleAndBodyProduceEmptyBody() {
        val value = snapshot(title = "", text = "   ")
        assertTrue(value.contentLines.isEmpty())
        assertEquals("", value.contentText)
    }
}
