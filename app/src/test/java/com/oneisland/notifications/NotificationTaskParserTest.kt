package com.oneisland.notifications

import com.oneisland.core.tasks.OrderProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationTaskParserTest {
    @Test fun detectsChinesePickupCodeAndReadyStatus() {
        val parsed = NotificationTaskParser.parse("肯德基订单", "已可取餐，取餐码：A038", "")
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed?.progress)
        assertEquals("A038", parsed?.pickupCode)
    }

    @Test fun detectsEnglishPickupCode() {
        val parsed = NotificationTaskParser.parse("Order update", "Ready for pickup. Pickup code: 7124", "")
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed?.progress)
        assertEquals("7124", parsed?.pickupCode)
    }

    @Test fun detectsChinesePickupCodeSynonyms() {
        val parsed = NotificationTaskParser.parse("取餐通知", "请凭提货码 ZX91 领取", "")
        assertEquals("ZX91", parsed?.pickupCode)
    }

    @Test fun foodReadyPhraseIsRecognizedAsPickupReady() {
        val parsed = NotificationTaskParser.parse("KFC", "Your food is ready", "")
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed?.progress)
    }

    @Test fun terminalCancellationWinsOverReadyPhrase() {
        val parsed = NotificationTaskParser.parse("Order", "Ready for pickup, but order cancelled", "")
        assertEquals(OrderProgress.CANCELLED, parsed?.progress)
    }

    @Test fun genericPickupMentionDoesNotImplyReady() {
        val parsed = NotificationTaskParser.parse("Order", "Your order includes pickup instructions", "")
        assertEquals(OrderProgress.UNKNOWN, parsed?.progress)
    }

    @Test fun deliveredIsRecognized() {
        val parsed = NotificationTaskParser.parse("Order", "Order delivered", "")
        assertEquals(OrderProgress.DELIVERED, parsed?.progress)
    }

    @Test fun unrelatedNotificationIsIgnored() {
        assertNull(NotificationTaskParser.parse("Special offer", "Save 20% today", ""))
    }

    @Test fun orderNotificationWithoutKnownStatusIsKept() {
        val parsed = NotificationTaskParser.parse("Order #123", "Your order details are available", "")
        assertEquals(OrderProgress.UNKNOWN, parsed?.progress)
    }

    @Test fun emptyNotificationIsIgnored() {
        assertNull(NotificationTaskParser.parse("", "", ""))
    }

    @Test fun duplicateTextIsCollapsed() {
        val parsed = NotificationTaskParser.parse("Order", "Preparing", "Preparing")
        assertEquals("Order\nPreparing", parsed?.details)
        assertEquals(OrderProgress.PREPARING, parsed?.progress)
    }
}
