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

    @Test fun emptyNotificationIsIgnored() {
        assertNull(NotificationTaskParser.parse("", "", ""))
    }

    @Test fun duplicateTextIsCollapsed() {
        val parsed = NotificationTaskParser.parse("Order", "Preparing", "Preparing")
        assertEquals("Order\\nPreparing", parsed?.details)
        assertEquals(OrderProgress.PREPARING, parsed?.progress)
    }
}
