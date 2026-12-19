package com.oneisland.notifications

import com.oneisland.core.events.OrderProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderNotificationParserTest {
    private fun parsed(title: String, content: String, knownFood: Boolean = false): OrderNotificationParser.Parsed =
        OrderNotificationParser.parse(title, content, knownFood)
            ?: error("Expected an order parse result for: $title / $content")

    @Test
    fun chineseLabelsSupportColonIsAndHashVariants() {
        assertEquals("A038", parsed("取餐通知", "取餐码：A038").pickupCode)
        assertEquals("A038", parsed("订单", "取餐码为 A038").pickupCode)
        assertEquals("A038", parsed("订单", "取餐码是A038").pickupCode)
        assertEquals("A038", parsed("订单", "取餐码 #A038").pickupCode)
        assertEquals("A-038", parsed("订单", "取餐码：A-038").pickupCode)
        assertEquals("7124", parsed("订单", "取餐号 7124").pickupCode)
    }

    @Test
    fun englishLabelsSupportColonIsAndNoCode() {
        assertEquals("A038", parsed("Order", "Pickup code: A038").pickupCode)
        assertEquals("A038", parsed("Order", "Pickup code is A038").pickupCode)
        assertEquals("7124", parsed("Order", "pickup number: 7124").pickupCode)
        assertEquals("A12", parsed("Order", "Collection code A12").pickupCode)
    }

    @Test
    fun pickupCodePhrasesWithoutAConcreteCodeAreNotInvented() {
        assertNull(parsed("KFC", "Pickup code will be sent shortly").pickupCode)
        assertNull(parsed("KFC", "Pickup code is not ready yet").pickupCode)
        assertNull(parsed("订单", "取餐码将在备好后发送").pickupCode)
        assertNull(parsed("订单", "取餐码：暂无").pickupCode)
    }

    @Test
    fun longNumbersAndOrderNumbersAreNotPickupCodes() {
        assertNull(parsed("订单", "取餐码：1234567890123").pickupCode)
        assertNull(parsed("订单", "订单号：202612190001").pickupCode)
        assertNull(parsed("Order", "Order total is 1234").pickupCode)
        assertNull(parsed("Order", "Your order is being prepared").pickupCode)
    }

    @Test
    fun providerOrderIdRequiresExplicitLabelOrHash() {
        assertEquals("202612190001", parsed("订单", "订单号：202612190001").providerOrderId)
        assertEquals("A123456", parsed("Order", "Order ID: A123456").providerOrderId)
        assertEquals("123", parsed("Order", "Order #123").providerOrderId)
        assertNull(parsed("Order", "Order total is 1234").providerOrderId)
        assertNull(parsed("Order", "In order to help you").providerOrderId)
    }

    @Test
    fun chineseStatusSynonymsMapToProgress() {
        assertEquals(OrderProgress.CANCELLED, parsed("订单", "订单已取消").progress)
        assertEquals(OrderProgress.PICKED_UP, parsed("订单", "已取餐").progress)
        assertEquals(OrderProgress.DELIVERED, parsed("订单", "已送达").progress)
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed("订单", "餐品已准备好").progress)
        assertEquals(OrderProgress.PREPARING, parsed("订单", "商家正在制作").progress)
        assertEquals(OrderProgress.CONFIRMED, parsed("订单", "商家已接单").progress)
        assertEquals(OrderProgress.PLACED, parsed("订单", "下单成功").progress)
    }

    @Test
    fun englishStatusSynonymsMapToProgress() {
        assertEquals(OrderProgress.CANCELLED, parsed("Order", "Your order was cancelled").progress)
        assertEquals(OrderProgress.PICKED_UP, parsed("Order", "Order picked up").progress)
        assertEquals(OrderProgress.DELIVERED, parsed("Order", "Order delivered").progress)
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed("Order", "Your order is ready to collect").progress)
        assertEquals(OrderProgress.PREPARING, parsed("Order", "Your order is being prepared").progress)
        assertEquals(OrderProgress.CONFIRMED, parsed("Order", "Your order has been confirmed").progress)
        assertEquals(OrderProgress.PLACED, parsed("Order", "We have received your order").progress)
    }

    @Test
    fun cancellationWinsWhenOldAndNewStatusesCoexist() {
        val result = parsed("Order", "Ready for pickup, but order cancelled")
        assertEquals(OrderProgress.CANCELLED, result.progress)
    }

    @Test
    fun genericPickupMentionDoesNotImplyReady() {
        val result = parsed("Order", "Your order includes pickup instructions")
        assertEquals(OrderProgress.UNKNOWN, result.progress)
        assertNull(result.pickupCode)
    }

    @Test
    fun knownFoodSourceWithStatusButNoOrderWordIsAccepted() {
        val result = parsed("KFC", "Your food is ready", knownFood = true)
        assertEquals(OrderProgress.READY_FOR_PICKUP, result.progress)
    }

    @Test
    fun genericPromoWithoutOrderSignalIsNotAnOrder() {
        assertNull(OrderNotificationParser.parse("Special offer", "Save 20% today"))
        assertNull(OrderNotificationParser.parse("KFC", "New coupon available"))
        assertNull(OrderNotificationParser.parse("KFC", "20% off your next meal", knownFoodSource = false))
    }

    @Test
    fun unrelatedMessageWithFoodBrandButNoOrderSignalIsNotAnOrder() {
        assertNull(OrderNotificationParser.parse("肯德基", "优惠券即将过期", knownFoodSource = true))
    }

    @Test
    fun deliverySignalIsDetectedForDeliveryClassification() {
        val delivery = parsed("美团外卖", "骑手正在配送中")
        assertTrue(delivery.isDelivery)

        val pickup = parsed("KFC", "Your order is ready for pickup")
        assertFalse(pickup.isDelivery)
    }

    @Test
    fun emptyInputReturnsNull() {
        assertNull(OrderNotificationParser.parse("", "", knownFoodSource = true))
        assertNull(OrderNotificationParser.parse("   ", "\n", knownFoodSource = true))
    }

    @Test
    fun realChinesePromptAndStatusWordingIsRecognized() {
        // McDonald's China in-app prompt quoted by media; Meituan wording from
        // open-source classifier fixtures; Luckin code example from CodeRing tests.
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed("麦当劳", "您的餐已配好，请取餐。", true).progress)
        assertEquals(OrderProgress.PREPARING, parsed("麦当劳", "配餐中", true).progress)
        assertEquals(OrderProgress.READY_FOR_PICKUP, parsed("肯德基", "请取餐", true).progress)

        val meituanReady = parsed("美团外卖", "您的订单已出餐，取餐码 A16，请到店取餐", true)
        assertEquals(OrderProgress.READY_FOR_PICKUP, meituanReady.progress)
        assertEquals("A16", meituanReady.pickupCode)

        val luckin = parsed("瑞幸咖啡", "瑞幸咖啡 取餐码 3208 请到吧台取餐")
        assertEquals(OrderProgress.READY_FOR_PICKUP, luckin.progress)
        assertEquals("3208", luckin.pickupCode)
    }

    @Test
    fun meituanDeliveryAndVoucherWordingMapsToUsefulProgress() {
        val placed = parsed("美团外卖", "您的外卖订单（会员套餐）已下单，预计25分钟送达", true)
        assertEquals(OrderProgress.PLACED, placed.progress)
        assertTrue(placed.isDelivery)

        val delivering = parsed("美团外卖", "您的订单骑手已取餐，正在配送中", true)
        assertEquals(OrderProgress.PICKED_UP, delivering.progress)
        assertTrue(delivering.isDelivery)

        val delivered = parsed("美团外卖", "您的外卖已送达，祝您用餐愉快！", true)
        assertEquals(OrderProgress.DELIVERED, delivered.progress)

        val redeemed = parsed("美团", "您购买的会员套餐已核销，祝您用餐愉快", true)
        assertEquals(OrderProgress.PICKED_UP, redeemed.progress)

        val preparing = parsed("美团", "您的餐品：尊享会员套餐请准备取餐", true)
        assertEquals(OrderProgress.PREPARING, preparing.progress)
    }
}
