package com.oneisland.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationNotificationParserTest {
    private fun snapshot(
        pkg: String,
        title: String = "",
        text: String = "",
        bigText: String = "",
        subText: String = "",
        label: String = "",
        ongoing: Boolean = true,
        category: String? = null
    ) = NotificationSnapshot(
        packageName = pkg,
        key = "nav-key",
        postTimeMillis = 1_000L,
        title = title,
        text = text,
        bigText = bigText,
        subText = subText,
        isOngoing = ongoing,
        category = category,
        sourceLabel = label
    )

    @Test
    fun googleMapsTitleDistanceAndSubTextShapeAreParsed() {
        // Documented by Gadgetbridge's GoogleMapsNotificationHandler:
        // android.title = "100 yd", android.text = road/instruction,
        // android.subText = "13 min · 4.6 mi · 11:55 ETA".
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.google.android.apps.maps",
                title = "100 yd",
                text = "High St towards Blah",
                subText = "13\u00A0min · 4.6\u00A0mi · 11:55\u00A0ETA",
                label = "Google Maps",
                ongoing = true
            )
        )
        assertNotNull(parsed)
        assertEquals("High St towards Blah", parsed!!.instruction)
        assertEquals("100 yd", parsed.distance)
        assertEquals("11:55", parsed.eta)
        assertNull(parsed.destination)
    }

    @Test
    fun googleMapsDistanceOnlyTitleWithoutInstructionTextStaysHonest() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.google.android.apps.maps",
                title = "100 yd",
                text = "",
                subText = "13 min · 4.6 mi · 11:55 ETA",
                label = "Google Maps",
                ongoing = true
            )
        )
        assertNotNull(parsed)
        assertNull(parsed!!.instruction)
        assertEquals("100 yd", parsed.distance)
        assertEquals("11:55", parsed.eta)
    }

    @Test
    fun englishNavigationExtractsInstructionDistanceAndEta() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.waze",
                title = "Waze",
                text = "Turn left onto King St • 300 m • ETA 4 min",
                label = "Waze"
            )
        )
        assertNotNull(parsed)
        assertEquals("Turn left onto King St", parsed!!.instruction)
        assertEquals("300 m", parsed.distance)
        assertEquals("4 min", parsed.eta)
        assertNull(parsed.destination)
    }

    @Test
    fun clockEtaIsExtractedFromArriveAt() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.google.android.apps.maps",
                title = "Navigation",
                text = "Continue straight • 2 km • Arrive at 6:30 PM",
                label = "Google Maps"
            )
        )
        assertNotNull(parsed)
        assertEquals("Continue straight", parsed!!.instruction)
        assertEquals("2 km", parsed.distance)
        assertEquals("6:30 PM", parsed.eta)
    }

    @Test
    fun chineseDestinationEtaInstructionAndDistance() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.autonavi.minimap",
                title = "高德地图",
                text = "前往 北京南站\n前方300米右转\n预计18:30到达\n剩余 5 分钟",
                label = "高德地图"
            )
        )
        assertNotNull(parsed)
        assertEquals("北京南站", parsed!!.destination)
        assertEquals("前方300米右转", parsed.instruction)
        assertEquals("300米", parsed.distance)
        assertEquals("18:30", parsed.eta)
    }

    @Test
    fun navigationToTitleIsUsedAsDestination() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.google.android.apps.maps",
                title = "Navigation to Home",
                text = "Turn right onto Main St",
                label = "Google Maps"
            )
        )
        assertNotNull(parsed)
        assertEquals("Home", parsed!!.destination)
        assertEquals("Turn right onto Main St", parsed.instruction)
    }

    @Test
    fun bareToWordDoesNotInventADestination() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.google.android.apps.maps",
                title = "Navigation",
                text = "Turn left onto Main St to Home",
                label = "Google Maps"
            )
        )
        assertNotNull(parsed)
        assertNull(parsed!!.destination)
        assertEquals("Turn left onto Main St to Home", parsed.instruction)
    }

    @Test
    fun durationEtaAloneIsExtracted() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.baidu.BaiduMap",
                title = "百度地图",
                text = "继续直行\n剩余 8 分钟",
                label = "百度地图"
            )
        )
        assertNotNull(parsed)
        assertEquals("8 分钟", parsed!!.eta)
        assertEquals("继续直行", parsed.instruction)
    }

    @Test
    fun timeValueIsNotMistakenForDistance() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.waze",
                title = "Waze",
                text = "Turn left • 2 min",
                label = "Waze"
            )
        )
        assertNotNull(parsed)
        assertEquals("Turn left", parsed!!.instruction)
        assertNull(parsed.distance)
        assertNull(parsed.eta)
    }

    @Test
    fun categoryNavigationIsHonouredForUnknownPackage() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.example.maps",
                title = "Trip",
                text = "Moving",
                category = "navigation"
            )
        )
        assertNotNull(parsed)
        assertTrue(!parsed!!.hasDetails)
    }

    @Test
    fun unknownPackageGenericArrivalMessageIsNotNavigation() {
        assertNull(
            NavigationNotificationParser.parse(
                snapshot("com.example.shop", title = "Delivery", text = "Your package has arrived", ongoing = false)
            )
        )
    }

    @Test
    fun unknownPackageContinuingShoppingIsNotNavigation() {
        assertNull(
            NavigationNotificationParser.parse(
                snapshot("com.example.shop", title = "Promo", text = "Continue shopping for deals", ongoing = false)
            )
        )
    }

    @Test
    fun unknownPackageWithStrongTurnInstructionIsNavigation() {
        val parsed = NavigationNotificationParser.parse(
            snapshot("com.example.rides", title = "Driver", text = "In 200 m, turn right onto Main St")
        )
        assertNotNull(parsed)
        assertEquals("In 200 m, turn right onto Main St", parsed!!.instruction)
        assertEquals("200 m", parsed.distance)
    }

    @Test
    fun knownNavigationPromoWithoutContextIsNotNavigation() {
        assertNull(
            NavigationNotificationParser.parse(
                snapshot(
                    "com.google.android.apps.maps",
                    title = "Google Maps",
                    text = "Discover nearby restaurants",
                    label = "Google Maps",
                    ongoing = false
                )
            )
        )
    }

    @Test
    fun knownNavigationOngoingWithoutDetailsStillReturnsHonestEvent() {
        val parsed = NavigationNotificationParser.parse(
            snapshot(
                "com.google.android.apps.maps",
                title = "Google Maps",
                text = "Navigation is active",
                label = "Google Maps",
                ongoing = true
            )
        )
        assertNotNull(parsed)
        assertTrue(!parsed!!.hasDetails)
    }

    @Test
    fun emptyTextIsNotNavigation() {
        assertNull(
            NavigationNotificationParser.parse(
                snapshot("com.google.android.apps.maps", title = "", text = "", label = "Google Maps")
            )
        )
    }
}
