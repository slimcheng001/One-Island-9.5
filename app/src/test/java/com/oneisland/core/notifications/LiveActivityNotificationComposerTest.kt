package com.oneisland.core.notifications

import com.oneisland.core.events.IslandEvent
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.OrderProgress
import com.oneisland.core.events.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveActivityNotificationComposerTest {
    private fun event(
        id: String,
        type: IslandEventType,
        progress: OrderProgress = OrderProgress.UNKNOWN,
        priority: Int = 84,
        sourceLabel: String = "Test App",
        sourcePackage: String = "test.app",
        title: String = "Title",
        body: String = "",
        pickupCode: String? = null,
        providerOrderId: String? = null,
        navigationInstruction: String? = null,
        navigationDistance: String? = null,
        navigationEta: String? = null,
        destination: String? = null,
        playbackStatus: PlaybackStatus = PlaybackStatus.UNKNOWN,
        updatedAtMillis: Long = 1_000L,
        expiresAtMillis: Long? = 10_000L
    ): IslandEvent = IslandEvent(
        id = id,
        identityKey = id,
        type = type,
        sourcePackage = sourcePackage,
        sourceLabel = sourceLabel,
        title = title,
        body = body,
        progress = progress,
        pickupCode = pickupCode,
        providerOrderId = providerOrderId,
        destination = destination,
        navigationInstruction = navigationInstruction,
        navigationDistance = navigationDistance,
        navigationEta = navigationEta,
        playbackStatus = playbackStatus,
        priority = priority,
        createdAtMillis = 1_000L,
        updatedAtMillis = updatedAtMillis,
        expiresAtMillis = expiresAtMillis
    )

    @Test
    fun pickupUsesRealCodeAsCriticalText() {
        val kfc = event(
            id = "pickup:kfc",
            type = IslandEventType.PICKUP,
            progress = OrderProgress.READY_FOR_PICKUP,
            priority = 92,
            sourceLabel = "肯德基",
            sourcePackage = "com.yek.android.kfc.activitys",
            title = "肯德基",
            body = "您的餐已配好，请取餐。取餐码：A038",
            pickupCode = "A038"
        )
        val content = LiveActivityNotificationComposer.compose(listOf(kfc))
        assertNotNull(content)
        content!!
        assertEquals("pickup:kfc", content.topEventId)
        assertEquals("肯德基 · 可取餐", content.title)
        assertEquals("取餐码 A038", content.text)
        assertEquals("A038", content.shortCriticalText)
        assertEquals(LiveActivityNotificationComposer.CATEGORY_PROGRESS, content.category)
        assertEquals("完成", content.completeActionLabel)
        assertEquals(listOf("pickup:kfc"), content.includedEventIds)
    }

    @Test
    fun navigationWinsPriorityAndUsesEtaForStatusChip() {
        val navigation = event(
            id = "nav:amap",
            type = IslandEventType.NAVIGATION,
            priority = 96,
            sourceLabel = "高德地图",
            sourcePackage = "com.autonavi.minimap",
            navigationInstruction = "右转进入 Market St",
            navigationDistance = "200 m",
            navigationEta = "3 min",
            destination = "公司"
        )
        val pickup = event(
            id = "pickup:kfc",
            type = IslandEventType.PICKUP,
            progress = OrderProgress.READY_FOR_PICKUP,
            priority = 92,
            sourceLabel = "肯德基",
            pickupCode = "A038"
        )
        val order = event(
            id = "order:mcd",
            type = IslandEventType.ORDER,
            progress = OrderProgress.PREPARING,
            priority = 84,
            sourceLabel = "麦当劳",
            providerOrderId = "88001122"
        )
        val content = LiveActivityNotificationComposer.compose(listOf(order, pickup, navigation))!!
        assertEquals("nav:amap", content.topEventId)
        assertEquals("高德地图 · 导航中", content.title)
        assertEquals("3 min", content.shortCriticalText)
        assertEquals(LiveActivityNotificationComposer.CATEGORY_NAVIGATION, content.category)
        assertEquals("结束", content.completeActionLabel)
        assertTrue(content.text.startsWith("右转进入 Market St · 200 m · 3 min"))
        assertTrue(content.text.endsWith("另有 2 项"))
        assertEquals(listOf("nav:amap", "pickup:kfc", "order:mcd"), content.includedEventIds)
        assertTrue(content.bigText.contains("• 高德地图 · 右转进入 Market St · 200 m · 3 min"))
        assertTrue(content.bigText.contains("• 肯德基 · 取餐码 A038"))
        assertTrue(content.bigText.contains("• 麦当劳 · 制作中 · 订单 88001122"))
    }

    @Test
    fun navigationFallsBackToDistanceThenDestinationThenNeutralLabel() {
        val distanceOnly = event(
            id = "nav:1", type = IslandEventType.NAVIGATION, priority = 96,
            navigationInstruction = "靠左行驶", navigationDistance = "1.2 km"
        )
        assertEquals("1.2 km", LiveActivityNotificationComposer.shortCriticalFor(distanceOnly))
        val instructionOnly = event(
            id = "nav:2", type = IslandEventType.NAVIGATION, priority = 96,
            navigationInstruction = "Ahead, turn right"
        )
        assertEquals("导航中", LiveActivityNotificationComposer.shortCriticalFor(instructionOnly))
        val destinationOnly = event(
            id = "nav:3", type = IslandEventType.NAVIGATION, priority = 96,
            destination = "机场"
        )
        assertEquals("机场", LiveActivityNotificationComposer.shortCriticalFor(destinationOnly))
        assertNull(LiveActivityNotificationComposer.compose(emptyList()))
    }

    @Test
    fun chatsMusicAndFinishedOrdersAreNotLiveActivities() {
        val general = event(id = "chat", type = IslandEventType.GENERAL, priority = 32, body = "See you at 8")
        val music = event(id = "music", type = IslandEventType.MUSIC, priority = 88, playbackStatus = PlaybackStatus.PLAYING)
        val delivered = event(id = "order-delivered", type = IslandEventType.ORDER, progress = OrderProgress.DELIVERED)
        val cancelled = event(id = "pickup-cancelled", type = IslandEventType.PICKUP, progress = OrderProgress.CANCELLED)
        val pickedUpOrder = event(id = "order-picked", type = IslandEventType.ORDER, progress = OrderProgress.PICKED_UP)
        val deliveredDelivery = event(id = "delivery-delivered", type = IslandEventType.DELIVERY, progress = OrderProgress.DELIVERED)
        val cancelledDelivery = event(id = "delivery-cancelled", type = IslandEventType.DELIVERY, progress = OrderProgress.CANCELLED)

        val content = LiveActivityNotificationComposer.compose(
            listOf(general, music, delivered, cancelled, pickedUpOrder, deliveredDelivery, cancelledDelivery)
        )
        assertNull(content)
        assertFalse(LiveActivityNotificationComposer.isLiveEligible(general))
        assertFalse(LiveActivityNotificationComposer.isLiveEligible(music))
        assertTrue(LiveActivityNotificationComposer.eligibleEvents(listOf(general, music, pickedUpOrder, delivered)).isEmpty())
    }

    @Test
    fun courierPickedUpDeliveryIsStillLiveTracking() {
        val delivery = event(
            id = "delivery:meituan",
            type = IslandEventType.DELIVERY,
            progress = OrderProgress.PICKED_UP,
            priority = 84,
            sourceLabel = "美团外卖",
            body = "骑手已取餐，正在配送中",
            providerOrderId = "88001122"
        )
        val content = LiveActivityNotificationComposer.compose(listOf(delivery))!!
        assertEquals("delivery:meituan", content.topEventId)
        assertEquals("美团外卖 · 已取餐", content.title)
        assertEquals("骑手已取餐，正在配送中 · 订单 88001122", content.text)
        assertEquals("已取餐", content.shortCriticalText)
    }

    @Test
    fun genericOrderUsesStatusAndOrderNumber() {
        val order = event(
            id = "order:mcd",
            type = IslandEventType.ORDER,
            progress = OrderProgress.PREPARING,
            priority = 84,
            sourceLabel = "麦当劳",
            providerOrderId = "88001122",
            body = "配餐中，订单号：88001122"
        )
        val content = LiveActivityNotificationComposer.compose(listOf(order))!!
        assertEquals("麦当劳 · 制作中", content.title)
        assertEquals("制作中 · 订单 88001122", content.text)
        assertEquals("制作中", content.shortCriticalText)
    }

    @Test
    fun dismissalSuppressesOnlyWhileTheSameActivitiesStayEligible() {
        val pickup = event(id = "pickup", type = IslandEventType.PICKUP, progress = OrderProgress.READY_FOR_PICKUP)
        val navigation = event(id = "nav", type = IslandEventType.NAVIGATION, priority = 96)
        assertTrue(
            LiveActivityNotificationComposer.isSuppressedByDismissal(
                listOf(pickup, navigation), setOf("pickup", "nav")
            )
        )
        assertFalse(
            LiveActivityNotificationComposer.isSuppressedByDismissal(
                listOf(pickup, navigation), setOf("pickup")
            )
        )
        assertFalse(LiveActivityNotificationComposer.isSuppressedByDismissal(listOf(pickup), emptySet()))
        assertFalse(LiveActivityNotificationComposer.isSuppressedByDismissal(emptyList(), setOf("pickup")))
    }

    @Test
    fun bigTextListsAtMostSixEventsAndReportsTheRest() {
        val events = (1..8).map { index ->
            event(
                id = "order:$index",
                type = IslandEventType.ORDER,
                progress = OrderProgress.CONFIRMED,
                priority = 84,
                sourceLabel = "Restaurant $index",
                providerOrderId = "order-$index",
                updatedAtMillis = 1_000L + index
            )
        }
        val content = LiveActivityNotificationComposer.compose(events)!!
        assertEquals(8, content.includedEventIds.size)
        assertEquals(6, content.bigText.lines().count { it.startsWith("• ") })
        assertTrue(content.bigText.lines().last().startsWith("另有 2 项实时活动"))
        assertTrue(content.text.endsWith("另有 7 项"))
        assertEquals("Restaurant 8 · 商家已接单", content.title)
    }

    @Test
    fun longStatusChipValuesAreBoundedAndNormalized() {
        val navigation = event(
            id = "nav:long",
            type = IslandEventType.NAVIGATION,
            priority = 96,
            navigationEta = "11:55 ETA\nsecond line"
        )
        val critical = LiveActivityNotificationComposer.shortCriticalFor(navigation)!!
        assertFalse(critical.contains("\n"))
        assertTrue(critical.codePointCount(0, critical.length) <= LiveActivityNotificationComposer.MAX_CRITICAL_LENGTH)
    }

    @Test
    fun expirationUsesLatestExpiryAmongIncludedEvents() {
        val first = event(id = "pickup", type = IslandEventType.PICKUP, progress = OrderProgress.READY_FOR_PICKUP, expiresAtMillis = 5_000L)
        val second = event(id = "nav", type = IslandEventType.NAVIGATION, priority = 96, expiresAtMillis = 25_000L)
        val content = LiveActivityNotificationComposer.compose(listOf(first, second))!!
        assertEquals(25_000L, content.maxExpiresAtMillis)
    }
}
