package com.oneisland.notifications

import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.OrderProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationEventParserTest {
    private val now = 20_000L

    private fun snapshot(
        pkg: String,
        title: String,
        text: String = "",
        bigText: String = "",
        label: String = "",
        key: String = "key-1",
        ongoing: Boolean = false,
        category: String? = null,
        media: Boolean = false,
        groupSummary: Boolean = false,
        lines: List<String> = emptyList(),
        postTime: Long = 10_000L
    ) = NotificationSnapshot(
        packageName = pkg,
        key = key,
        postTimeMillis = postTime,
        title = title,
        text = text,
        bigText = bigText,
        textLines = lines,
        isGroupSummary = groupSummary,
        isOngoing = ongoing,
        category = category,
        hasMediaSession = media,
        sourceLabel = label
    )

    private fun parse(snapshot: NotificationSnapshot, options: NotificationParseOptions = NotificationParseOptions()) =
        NotificationEventParser.parse(snapshot, options, now)

    @Test
    fun kfcPickupCodeBecomesPickupEvent() {
        val result = parse(snapshot("com.kfc.app", "肯德基", "已可取餐，取餐码：A038", label = "肯德基"))
        val draft = result.draft!!
        assertEquals(IslandEventType.PICKUP, result.type)
        assertEquals(IslandEventType.PICKUP, draft.type)
        assertEquals(OrderProgress.READY_FOR_PICKUP, draft.progress)
        assertEquals("A038", draft.pickupCode)
        assertEquals("肯德基", draft.title)
        assertEquals("已可取餐，取餐码：A038", draft.body)
        assertEquals("肯德基", draft.sourceLabel)
        assertEquals("notif:com.kfc.app:key-1", draft.identityKey)
        assertEquals(10_000L, draft.receivedAtMillis)
        assertEquals(now, draft.nowMillis)
    }

    @Test
    fun mcdonaldsOrderIdIsExtractedAndDedupeIdentityUsesIt() {
        val result = parse(
            snapshot(
                "com.mcdonalds.app.cn",
                "McDonald's",
                "Your order #123456 has been accepted and is being prepared",
                label = "McDonald's"
            )
        )
        val draft = result.draft!!
        assertEquals(IslandEventType.ORDER, draft.type)
        assertEquals(OrderProgress.PREPARING, draft.progress)
        assertEquals("123456", draft.providerOrderId)
        assertEquals("order:com.mcdonalds.app.cn:123456", draft.identityKey)
        assertNull(draft.pickupCode)
    }

    @Test
    fun deliveryStatusWithRiderBecomesDeliveryEvent() {
        val result = parse(snapshot("com.sankuai.meituan", "美团外卖", "骑手已取餐，正在配送中", label = "美团"))
        val draft = result.draft!!
        assertEquals(IslandEventType.DELIVERY, draft.type)
        assertEquals(OrderProgress.PICKED_UP, draft.progress)
        assertNull(draft.pickupCode)
    }

    @Test
    fun kfcReadyWithoutCodeBecomesPickupEvent() {
        val result = parse(snapshot("com.kfc.app", "KFC", "Your food is ready", label = "KFC"))
        val draft = result.draft!!
        assertEquals(IslandEventType.PICKUP, draft.type)
        assertEquals(OrderProgress.READY_FOR_PICKUP, draft.progress)
        assertNull(draft.pickupCode)
    }

    @Test
    fun chinesePickupCodeAndOrderIdUseProviderIdentity() {
        val result = parse(
            snapshot(
                "com.mcdonalds.app.cn",
                "麦当劳",
                "订单号：202612190001\n已可取餐，取餐码：A038\n请到店取餐",
                label = "麦当劳"
            )
        )
        val draft = result.draft!!
        assertEquals(IslandEventType.PICKUP, draft.type)
        assertEquals(OrderProgress.READY_FOR_PICKUP, draft.progress)
        assertEquals("A038", draft.pickupCode)
        assertEquals("202612190001", draft.providerOrderId)
        assertEquals("order:com.mcdonalds.app.cn:202612190001", draft.identityKey)
    }

    @Test
    fun nonOrderNotificationBecomesGeneralEventInsteadOfBeingDropped() {
        val result = parse(snapshot("com.example.chat", "Alice", "See you at 8", label = "Chat"))
        val draft = result.draft!!
        assertEquals(IslandEventType.GENERAL, draft.type)
        assertEquals("Alice", draft.title)
        assertEquals("See you at 8", draft.body)
        assertEquals("notif:com.example.chat:key-1", draft.identityKey)
    }

    @Test
    fun generalNotificationsCanBeDisabled() {
        val result = parse(
            snapshot("com.example.chat", "Alice", "See you at 8"),
            NotificationParseOptions(generalNotificationsEnabled = false)
        )
        assertNull(result.draft)
        assertEquals(IslandEventType.GENERAL, result.type)
        assertEquals("general_disabled", result.ignoredReason)
    }

    @Test
    fun groupSummaryIsIgnored() {
        val result = parse(snapshot("com.example.chat", "Alice", "Hello", groupSummary = true))
        assertNull(result.draft)
        assertEquals("group_summary", result.ignoredReason)
    }

    @Test
    fun emptyNotificationIsIgnored() {
        val result = parse(snapshot("com.example.chat", "", ""))
        assertNull(result.draft)
        assertEquals("empty", result.ignoredReason)
    }

    @Test
    fun mediaStyleNotificationIsDelegatedToMediaSessionWhenAvailable() {
        val result = parse(
            snapshot("com.spotify.music", "Song", "Artist", label = "Spotify", media = true)
        )
        assertNull(result.draft)
        assertEquals("media_session_managed", result.ignoredReason)
    }

    @Test
    fun mediaStyleNotificationFallsBackToGeneralWhenMediaSessionsUnavailable() {
        val result = parse(
            snapshot("com.spotify.music", "Song", "Artist", label = "Spotify", media = true),
            NotificationParseOptions(mediaSessionsEnabled = false)
        )
        assertEquals(IslandEventType.GENERAL, result.draft?.type)
        assertEquals("Song", result.draft?.title)
        assertEquals("Artist", result.draft?.body)
    }

    @Test
    fun mediaStyleNotificationStillFallsBackWhenMediaIsDisabled() {
        val result = parse(
            snapshot("com.spotify.music", "Song", "Artist", label = "Spotify", media = true),
            NotificationParseOptions(mediaSessionsEnabled = false)
        )
        assertTrue(result.draft != null)
        assertEquals("media_session_managed", parse(
            snapshot("com.spotify.music", "Song", "Artist", media = true),
            NotificationParseOptions(mediaSessionsEnabled = true)
        ).ignoredReason)
    }

    @Test
    fun googleMapsNavigationUsesVisibleDetails() {
        val result = parse(
            snapshot(
                "com.google.android.apps.maps",
                "Navigation",
                "Turn right onto Market St • 200 m",
                label = "Google Maps",
                ongoing = true
            )
        )
        val draft = result.draft!!
        assertEquals(IslandEventType.NAVIGATION, draft.type)
        assertEquals("Turn right onto Market St", draft.navigationInstruction)
        assertEquals("200 m", draft.navigationDistance)
        assertNull(draft.destination)
    }

    @Test
    fun amapNavigationUsesDestinationEtaAndDistance() {
        val result = parse(
            snapshot(
                "com.autonavi.minimap",
                "高德地图",
                "前往 北京南站\n前方300米右转\n预计18:30到达\n剩余 5 分钟",
                label = "高德地图",
                ongoing = true
            )
        )
        val draft = result.draft!!
        assertEquals(IslandEventType.NAVIGATION, draft.type)
        assertEquals("北京南站", draft.destination)
        assertEquals("前方300米右转", draft.navigationInstruction)
        assertEquals("300米", draft.navigationDistance)
        assertEquals("18:30", draft.navigationEta)
    }

    @Test
    fun ongoingNavigationWithoutDetailsKeepsOnlyRealNotificationText() {
        val result = parse(
            snapshot(
                "com.google.android.apps.maps",
                "Google Maps",
                "Navigation is active",
                label = "Google Maps",
                ongoing = true
            )
        )
        val draft = result.draft!!
        assertEquals(IslandEventType.NAVIGATION, draft.type)
        assertEquals("Google Maps", draft.title)
        assertEquals("Navigation is active", draft.body)
        assertNull(draft.destination)
        assertNull(draft.navigationInstruction)
        assertNull(draft.navigationDistance)
        assertNull(draft.navigationEta)
    }

    @Test
    fun navigationRecognitionCanBeTurnedOffWithoutDroppingTheNotification() {
        val result = parse(
            snapshot(
                "com.autonavi.minimap",
                "高德地图",
                "前往 北京南站\n前方300米右转",
                label = "高德地图",
                ongoing = true
            ),
            NotificationParseOptions(navigationRecognitionEnabled = false)
        )
        assertEquals(IslandEventType.GENERAL, result.draft?.type)
        assertNull(result.draft?.destination)
    }

    @Test
    fun navigationPromoIsNotForcedIntoNavigationEvent() {
        val result = parse(
            snapshot("com.google.android.apps.maps", "Google Maps", "Discover nearby restaurants", label = "Google Maps")
        )
        assertEquals(IslandEventType.GENERAL, result.type)
    }

    @Test
    fun unknownPackageWithRealTurnInstructionBecomesNavigation() {
        val result = parse(
            snapshot("com.example.rides", "Driver", "Turn right onto Main St in 200 m")
        )
        assertEquals(IslandEventType.NAVIGATION, result.draft?.type)
        assertEquals("Turn right onto Main St in 200 m", result.draft?.navigationInstruction)
        assertEquals("200 m", result.draft?.navigationDistance)
    }

    @Test
    fun marketingWordsLikeEnterAndAheadDoNotBecomeNavigation() {
        val result = parse(snapshot("com.example.shop", "今日福利", "点击进入活动，前方优惠等你来"))
        assertEquals(IslandEventType.GENERAL, result.type)
    }

    @Test
    fun blankTitleFallsBackToSourceLabel() {
        val result = parse(snapshot("com.example.notes", "", "Buy milk", label = "Notes"))
        val draft = result.draft!!
        assertEquals(IslandEventType.GENERAL, draft.type)
        assertEquals("Notes", draft.title)
        assertEquals("Buy milk", draft.body)
    }

    @Test
    fun pickupCodePhraseWithoutDigitsDoesNotInventACode() {
        val result = parse(
            snapshot("com.kfc.app", "KFC", "Pickup code will be sent after preparation", label = "KFC")
        )
        val draft = result.draft!!
        assertNull(draft.pickupCode)
        assertFalse(draft.body.contains("A038"))
    }

    @Test
    fun orderTotalNumberIsNotPresentedAsPickupCode() {
        val result = parse(snapshot("com.kfc.app", "KFC", "Your order total is 1234", label = "KFC"))
        val draft = result.draft!!
        assertNull(draft.pickupCode)
        assertNull(draft.providerOrderId)
        assertEquals(OrderProgress.UNKNOWN, draft.progress)
    }

    @Test
    fun futurePostTimeIsClampedToCurrentTime() {
        val result = parse(
            snapshot("com.example.chat", "Alice", "Hello", postTime = now + 60_000L)
        )
        assertEquals(now, result.draft!!.receivedAtMillis)
    }

    @Test
    fun realChinaKfcAndMcDonaldsPackagesRouteToFoodEvents() {
        val kfc = parse(
            snapshot(
                "com.yek.android.kfc.activitys",
                "肯德基",
                "您的餐已配好，请取餐。",
                label = "肯德基"
            )
        ).draft!!
        assertEquals(IslandEventType.PICKUP, kfc.type)
        assertEquals(OrderProgress.READY_FOR_PICKUP, kfc.progress)

        val mcd = parse(
            snapshot(
                "com.mcdonalds.gma.cn",
                "麦当劳",
                "配餐中",
                label = "麦当劳"
            )
        ).draft!!
        assertEquals(IslandEventType.ORDER, mcd.type)
        assertEquals(OrderProgress.PREPARING, mcd.progress)
    }

    @Test
    fun googleMapsDocumentedExtrasFormatRoutesToNavigation() {
        val snapshot = snapshot(
            "com.google.android.apps.maps",
            "100 yd",
            "High St towards Blah",
            label = "Google Maps",
            ongoing = true,
            postTime = 10_000L
        ).copy(subText = "13 min · 4.6 mi · 11:55 ETA")
        val result = parse(snapshot)
        val draft = result.draft!!
        assertEquals(IslandEventType.NAVIGATION, draft.type)
        assertEquals("High St towards Blah", draft.navigationInstruction)
        assertEquals("100 yd", draft.navigationDistance)
        assertEquals("11:55", draft.navigationEta)
    }
}
