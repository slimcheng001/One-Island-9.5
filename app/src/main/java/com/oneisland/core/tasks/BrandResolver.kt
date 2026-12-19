package com.oneisland.core.tasks

/** Maps known notification package names to a recognizable short label/icon letter.
 * This is text fallback branding; licensed artwork assets are intentionally not bundled yet.
 */
object BrandResolver {
    data class Brand(val label: String, val mark: String)

    fun resolve(packageName: String): Brand = when {
        packageName.contains("kfc", ignoreCase = true) -> Brand("KFC", "K")
        packageName.contains("mcdonald", ignoreCase = true) -> Brand("McDonald's", "M")
        packageName.contains("starbucks", ignoreCase = true) -> Brand("Starbucks", "S")
        packageName.contains("ubereats", ignoreCase = true) -> Brand("Uber Eats", "U")
        packageName.contains("doordash", ignoreCase = true) -> Brand("DoorDash", "D")
        packageName.contains("foodpanda", ignoreCase = true) -> Brand("foodpanda", "P")
        packageName.contains("meituan", ignoreCase = true) -> Brand("美团", "美")
        packageName.contains("eleme", ignoreCase = true) -> Brand("饿了么", "饿")
        else -> Brand(packageName.substringAfterLast('.').take(14), "•")
    }
}
