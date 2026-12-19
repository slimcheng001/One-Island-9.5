package com.oneisland.notifications

import com.oneisland.core.events.OrderProgress
import java.util.Locale

/**
 * Conservative order / food-delivery parser. It only reports a pickup code or
 * order id when an explicit label is present in the source text; no numeric
 * string is guessed to be a code.
 */
object OrderNotificationParser {
    data class Parsed(
        val progress: OrderProgress,
        val pickupCode: String?,
        val providerOrderId: String?,
        val isDelivery: Boolean,
        val hasOrderSignal: Boolean
    )

    private val pickupCodePattern = Regex(
        "(?:取餐码|取餐号|取餐号码|取餐编号|取餐验证码|取货码|取货号|提货码|提货号|" +
            "pickup\\s*(?:code|number|no\\.?|pin)|pick-?up\\s*code|collection\\s*code|order\\s*code)" +
            "\\s*(?:[:：#]|为|是|\\bis\\b)?\\s*#?\\s*([A-Za-z]{0,3}-?\\d[A-Za-z0-9-]{0,8})",
        RegexOption.IGNORE_CASE
    )

    private val orderIdPatterns = listOf(
        Regex(
            "(?:订单号|订单编号|订单号码|订单ID|order\\s*(?:number|no\\.?|id))" +
                "\\s*(?:[:：#]|为|是|\\bis\\b)?\\s*#?\\s*([A-Za-z0-9-]{4,24})",
            RegexOption.IGNORE_CASE
        ),
        Regex("\\border\\s*#\\s*(\\d{3,16})", RegexOption.IGNORE_CASE)
    )

    private val chineseOrderSignals = listOf(
        "订单", "取餐", "取货", "提货", "备餐", "外卖", "配送", "骑手", "下单", "接单", "餐品", "取号"
    )
    private val englishOrderSignal = Regex(
        "\\b(?:order|orders|pickup|pick-up|delivery|restaurant|courier|rider|takeout|takeaway)\\b"
    )
    private val readyFoodPhrase = Regex(
        "\\b(?:food|meal)\\s+is\\s+ready\\b|\\bready\\s+(?:for|to)\\s+(?:pick[- ]?up|collect|collection)\\b"
    )

    private val chineseCancel = listOf("已取消", "取消订单", "订单取消", "订单已取消", "取消成功")
    private val chinesePickedUp = listOf("已取餐", "已取货", "已领取", "取餐成功", "取货成功", "已核销")
    private val chineseDelivered = listOf("已送达", "配送完成", "已签收", "送达成功", "已交付")
    private val chineseReady = listOf(
        "可取餐", "请取餐", "请到店取餐", "请前往取餐", "待取餐", "取餐准备好", "已备好",
        "餐品已备好", "餐已备好", "可以取餐", "您的餐已准备好", "餐品已准备好", "已可取", "已准备好",
        "已配好", "餐已配好", "已出餐", "出餐完成", "已经备好"
    )
    private val chineseReadyPattern = Regex("请(?:到|前往|凭)[^\\n，。,；;]{0,14}取餐")
    private val chinesePreparing = listOf(
        "制作中", "正在准备", "正在制作", "备餐中", "正在备餐", "商家备餐", "烹饪中",
        "配餐中", "准备取餐", "正在配餐"
    )
    private val chineseConfirmed = listOf(
        "已确认", "订单已接受", "商家已接单", "订单已接单", "已接单", "商家接单", "订单已确认", "已接受订单"
    )
    private val chinesePlaced = listOf(
        "已下单", "下单成功", "订单已提交", "提交成功", "订单已创建", "订单提交成功"
    )

    private val englishCancel = Regex("\\bcancel(?:led|ed|lation)?\\b")
    private val englishPickedUp = Regex("\\bpicked\\s*up\\b|\\bcollected\\b|\\bpicked-up\\b")
    private val englishDelivered = Regex("\\bdelivered\\b|\\bdelivery\\s+(?:complete|completed|successful)\\b")
    private val englishReady = Regex(
        "\\bready\\s+(?:for|to)\\s+(?:pick[- ]?up|collect|collection)\\b|" +
            "\\b(?:food|meal)\\s+is\\s+ready\\b|\\byour\\s+order\\s+is\\s+ready\\b|" +
            "\\border\\s+is\\s+ready\\b|\\bready\\s+for\\s+you\\b"
    )
    private val englishPreparing = Regex(
        "\\bpreparing\\b|\\bbeing\\s+prepared\\b|\\bin\\s+progress\\b|\\bcooking\\b|\\bpreparation\\b"
    )
    private val englishConfirmed = Regex(
        "\\bconfirmed\\b|\\baccepted\\b|\\border\\s+(?:accepted|confirmed)\\b|\\bmerchant\\s+accepted\\b"
    )
    private val englishPlaced = Regex(
        "\\border\\s+(?:placed|submitted|received|created)\\b|\\breceived\\s+your\\s+order\\b|" +
            "\\bthank\\s+you\\s+for\\s+your\\s+order\\b|\\bwe(?:'ve|\\s+have)\\s+received\\s+your\\s+order\\b"
    )

    private val chineseDeliverySignals = listOf(
        "外卖", "配送", "骑手", "送达", "派送", "配送中", "已发出", "正在送往", "骑手已取餐"
    )
    private val englishDelivery = Regex(
        "\\b(?:delivery|deliver(?:ed|ing|y)?|courier|rider|driver|dasher|on\\s+the\\s+way)\\b"
    )

    fun parse(title: String, content: String, knownFoodSource: Boolean = false): Parsed? {
        val full = listOf(title.trim(), content.trim())
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (full.isBlank()) return null
        val lower = full.lowercase(Locale.ROOT)

        val pickupCode = findPickupCode(full)
        val providerOrderId = findProviderOrderId(full)
        val progress = detectProgress(lower)
        val hasOrderSignal = hasOrderSignal(lower)
        val isOrder = pickupCode != null || providerOrderId != null || hasOrderSignal ||
            (knownFoodSource && progress != OrderProgress.UNKNOWN)
        if (!isOrder) return null

        return Parsed(
            progress = progress,
            pickupCode = pickupCode,
            providerOrderId = providerOrderId,
            isDelivery = chineseDeliverySignals.any(lower::contains) || englishDelivery.containsMatchIn(lower),
            hasOrderSignal = hasOrderSignal
        )
    }

    internal fun detectProgress(lower: String): OrderProgress = when {
        chineseCancel.any(lower::contains) || englishCancel.containsMatchIn(lower) -> OrderProgress.CANCELLED
        chinesePickedUp.any(lower::contains) || englishPickedUp.containsMatchIn(lower) -> OrderProgress.PICKED_UP
        chineseDelivered.any(lower::contains) || englishDelivered.containsMatchIn(lower) -> OrderProgress.DELIVERED
        chineseReady.any(lower::contains) || chineseReadyPattern.containsMatchIn(lower) ||
            englishReady.containsMatchIn(lower) -> OrderProgress.READY_FOR_PICKUP
        chinesePreparing.any(lower::contains) || englishPreparing.containsMatchIn(lower) -> OrderProgress.PREPARING
        chineseConfirmed.any(lower::contains) || englishConfirmed.containsMatchIn(lower) -> OrderProgress.CONFIRMED
        chinesePlaced.any(lower::contains) || englishPlaced.containsMatchIn(lower) -> OrderProgress.PLACED
        else -> OrderProgress.UNKNOWN
    }

    private fun hasOrderSignal(lower: String): Boolean =
        chineseOrderSignals.any(lower::contains) ||
            englishOrderSignal.containsMatchIn(lower) ||
            readyFoodPhrase.containsMatchIn(lower)

    private fun findPickupCode(full: String): String? =
        pickupCodePattern.findAll(full).mapNotNull { match ->
            val code = match.groupValues.getOrNull(1)?.trim()?.trimEnd('-') ?: return@mapNotNull null
            if (code.length in 3..8 && code.any(Char::isDigit)) code else null
        }.firstOrNull()

    private fun findProviderOrderId(full: String): String? =
        orderIdPatterns.asSequence().flatMap { pattern ->
            pattern.findAll(full).mapNotNull { match ->
                val id = match.groupValues.getOrNull(1)?.trim()?.trimEnd('-') ?: return@mapNotNull null
                if (id.length in 3..24 && id.any(Char::isDigit)) id else null
            }
        }.firstOrNull()
}
