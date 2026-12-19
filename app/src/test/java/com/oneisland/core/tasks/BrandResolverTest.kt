package com.oneisland.core.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandResolverTest {
    @Test
    fun realChinaFoodPackagesAreRecognizedFromPackageOrLabel() {
        assertEquals("KFC", BrandResolver.resolve("com.yek.android.kfc.activitys", "肯德基").label)
        assertEquals("McDonald's", BrandResolver.resolve("com.mcdonalds.gma.cn", "麦当劳").label)
        assertEquals("美团", BrandResolver.resolve("com.sankuai.meituan.takeoutnew", "美团外卖").label)
        assertEquals("饿了么", BrandResolver.resolve("me.ele", "饿了么").label)
        assertEquals("瑞幸咖啡", BrandResolver.resolve("com.luckin.coffee", "瑞幸咖啡").label)

        assertTrue(BrandResolver.isFoodSource("com.yek.android.kfc.activitys", "肯德基"))
        assertTrue(BrandResolver.isFoodSource("com.mcdonalds.gma.cn", "麦当劳"))
        assertTrue(BrandResolver.isFoodSource("com.sankuai.meituan.takeoutnew", "美团外卖"))
        assertTrue(BrandResolver.isFoodSource("me.ele", "饿了么"))
        assertTrue(BrandResolver.isFoodSource("com.luckin.coffee", "瑞幸咖啡"))
        assertFalse(BrandResolver.isFoodSource("com.example.chat", "Chat"))
    }

    @Test
    fun globalDeliveryAndCoffeeLabelsAreRecognized() {
        assertEquals("Uber Eats", BrandResolver.resolve("com.ubercab.eats", "Uber Eats").label)
        assertEquals("DoorDash", BrandResolver.resolve("com.dd.doordash", "DoorDash").label)
        assertEquals("foodpanda", BrandResolver.resolve("com.global.foodpanda.android", "foodpanda").label)
        assertEquals("Starbucks", BrandResolver.resolve("com.starbucks.mobilecard", "Starbucks").label)
        assertTrue(BrandResolver.isFoodSource("com.global.foodpanda.android", "foodpanda"))
        assertTrue(BrandResolver.isFoodSource("com.dd.doordash", "DoorDash"))
    }

    @Test
    fun navigationPackagesAreRecognized() {
        listOf(
            "com.google.android.apps.maps" to "Google Maps",
            "com.autonavi.minimap" to "高德地图",
            "com.baidu.BaiduMap" to "百度地图",
            "com.waze" to "Waze",
            "com.here.app.maps" to "HERE WeGo"
        ).forEach { (pkg, label) ->
            assertTrue("Expected navigation source: $pkg", BrandResolver.isNavigationSource(pkg, label))
            assertEquals(label, BrandResolver.resolve(pkg, label).label)
            assertFalse("Navigation source must not look like food: $pkg", BrandResolver.isFoodSource(pkg, label))
        }
        assertFalse(BrandResolver.isNavigationSource("com.example.chat", "Chat"))
        assertTrue(BrandResolver.isNavigationSource("com.example.app", "高德地图"))
    }

    @Test
    fun musicSourcesAreRecognized() {
        assertTrue(BrandResolver.isMusicSource("com.spotify.music", "Spotify"))
        assertTrue(BrandResolver.isMusicSource("com.google.android.apps.youtube.music", "YouTube Music"))
        assertTrue(BrandResolver.isMusicSource("com.tencent.qqmusic", "QQ音乐"))
        assertTrue(BrandResolver.isMusicSource("com.netease.cloudmusic", "网易云音乐"))
        assertTrue(BrandResolver.isMusicSource("com.sec.android.app.music", "Samsung Music"))
        assertFalse(BrandResolver.isMusicSource("com.example.chat", "Chat"))
    }

    @Test
    fun unknownPackageFallsBackToRealAppLabelAndInitial() {
        val brand = BrandResolver.resolve("com.example.notes", "My Notes")
        assertEquals("My Notes", brand.label)
        assertEquals("M", brand.mark)
        val bare = BrandResolver.resolve("com.example.notes")
        assertEquals("notes", bare.label)
        assertEquals("N", bare.mark)
    }
}
