package com.oneisland.core.tasks

import java.util.Locale

/**
 * Recognises well-known source apps for labels, fallback marks and accent
 * colours. It does not bundle third-party artwork: the app always prefers the
 * real launcher icon from PackageManager and only uses these values as a
 * visual/text fallback.
 */
object BrandResolver {
    data class Brand(
        val label: String,
        val mark: String,
        /** ARGB accent colour as an unsigned Long so this file stays Android-free. */
        val accentArgb: Long = 0xFF4B8BFF
    )

    fun resolve(packageName: String, appLabel: String = ""): Brand {
        val pkg = packageName.lowercase(Locale.ROOT)
        val label = appLabel.trim()
        val haystack = "$pkg ${label.lowercase(Locale.ROOT)}"
        return when {
            haystack.contains("kfc") || haystack.contains("肯德基") ->
                Brand("KFC", "K", 0xFFE4002B)
            haystack.contains("mcdonald") || haystack.contains("mcd") || haystack.contains("麦当劳") ->
                Brand("McDonald's", "M", 0xFFFFC72C)
            haystack.contains("starbucks") || haystack.contains("星巴克") ->
                Brand("Starbucks", "S", 0xFF00704A)
            haystack.contains("luckin") || label.contains("瑞幸") ->
                Brand("瑞幸咖啡", "瑞", 0xFF1E3A8A)
            haystack.contains("ubereats") || haystack.contains("uber eats") ->
                Brand("Uber Eats", "U", 0xFF06C167)
            haystack.contains("doordash") || haystack.contains("door dash") ->
                Brand("DoorDash", "D", 0xFFFF3008)
            haystack.contains("foodpanda") || haystack.contains("food panda") ->
                Brand("foodpanda", "P", 0xFFD70F64)
            haystack.contains("meituan") || haystack.contains("sankuai") || label.contains("美团") ->
                Brand("美团", "美", 0xFFFFD100)
            haystack.contains("eleme") || label.contains("饿了么") || label.contains("饿了吗") ->
                Brand("饿了么", "饿", 0xFF0093FF)
            haystack.contains("google.android.apps.maps") || label.contains("google maps") ->
                Brand("Google Maps", "G", 0xFF4285F4)
            haystack.contains("autonavi") || label.contains("高德") || label.contains("amap") ->
                Brand("高德地图", "高", 0xFF00A6FF)
            haystack.contains("baidumap") || label.contains("百度地图") ->
                Brand("百度地图", "百", 0xFF2932E1)
            haystack.contains("tencent.map") || label.contains("腾讯地图") ->
                Brand("腾讯地图", "腾", 0xFF12B7F5)
            haystack.contains("waze") -> Brand("Waze", "W", 0xFF33CCFF)
            haystack.contains("here.app.maps") || label.contains("here wego") ->
                Brand("HERE WeGo", "H", 0xFF00AFAA)
            haystack.contains("spotify") -> Brand("Spotify", "S", 0xFF1DB954)
            haystack.contains("youtube.music") || label.contains("youtube music") ->
                Brand("YouTube Music", "Y", 0xFFFF0033)
            haystack.contains("apple.music") || label.contains("apple music") ->
                Brand("Apple Music", "A", 0xFFFA2D48)
            haystack.contains("qqmusic") || haystack.contains("qq music") || label.contains("qq音乐") ->
                Brand("QQ音乐", "Q", 0xFF31C27C)
            haystack.contains("netease") || haystack.contains("cloudmusic") || label.contains("网易云音乐") ->
                Brand("网易云音乐", "云", 0xFFC20C0C)
            haystack.contains("samsung.music") || label.contains("samsung music") || label.contains("三星音乐") ->
                Brand("Samsung Music", "S", 0xFF1428A0)
            else -> {
                val fallback = label.ifBlank { packageName.substringAfterLast('.').ifBlank { packageName } }
                Brand(
                    label = fallback.take(22),
                    mark = fallback.trim().firstOrNull()?.uppercase(Locale.ROOT) ?: "•"
                )
            }
        }
    }

    fun isFoodSource(packageName: String, appLabel: String = ""): Boolean {
        val haystack = "${packageName.lowercase(Locale.ROOT)} ${appLabel.lowercase(Locale.ROOT)}"
        val keywords = listOf(
            "kfc", "肯德基", "mcdonald", "麦当劳", "mcd", "starbucks", "星巴克",
            "luckin", "瑞幸", "coffee", "咖啡",
            "ubereats", "uber eats", "doordash", "foodpanda", "meituan", "sankuai", "美团",
            "eleme", "饿了么", "waimai", "外卖", "fooddelivery", "takeout", "delivery", "配送"
        )
        return keywords.any(haystack::contains)
    }

    fun isNavigationSource(packageName: String, appLabel: String = ""): Boolean {
        val haystack = "${packageName.lowercase(Locale.ROOT)} ${appLabel.lowercase(Locale.ROOT)}"
        val packages = listOf(
            "com.google.android.apps.maps", "com.autonavi.minimap", "com.baidu.baidumap",
            "com.tencent.map", "com.waze", "com.here.app.maps", "com.samsung.android.maps",
            "com.huawei.maps.app", "ru.yandex.yandexnavi", "com.tomtom.gplay.navapp",
            "com.sygic.aura", "com.mapfactor.navigator", "com.navfree.android.osm.and"
        )
        if (packages.any { haystack.contains(it) }) return true
        val labelKeywords = listOf(
            "google maps", "waze", "高德", "amap", "百度地图", "腾讯地图", "here wego",
            "petal maps", "tomtom", "sygic", "yandex navigator", "导航"
        )
        return labelKeywords.any(haystack::contains)
    }

    fun isMusicSource(packageName: String, appLabel: String = ""): Boolean {
        val haystack = "${packageName.lowercase(Locale.ROOT)} ${appLabel.lowercase(Locale.ROOT)}"
        val keywords = listOf(
            "spotify", "music", "qqmusic", "netease", "cloudmusic", "apple.music",
            "youtube.music", "samsung.music", "音乐", "podcast", "soundcloud", "deezer", "tidal"
        )
        return keywords.any(haystack::contains)
    }
}
